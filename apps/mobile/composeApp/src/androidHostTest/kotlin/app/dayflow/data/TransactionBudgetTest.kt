package app.dayflow.data

import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.sync.SyncEntity
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.SortKeys
import app.dayflow.task.TaskId
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The 400-change limit of a transaction outside a group (docs/SYNC_PROTOCOL.md, "Transaction size") for every list and
 * category write that can exceed it: 400 changes stay ordinary, 401 are one `edit` group; and a write that changes
 * nothing leaves no entry.
 */
@RunWith(RobolectricTestRunner::class)
class TransactionBudgetTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun database(capture: Boolean = true): DayflowDatabase =
        databases.open(databases.newName()).also { if (capture) it.enableCapture() }

    private fun number(n: Int) = n.toString().padStart(4, '0')

    private suspend fun DayflowDatabase.insertList(items: List<ListItemEntity> = emptyList()) = writeFixture {
        backupDao().insertLists(listOf(ListEntity("list", "Ideas", "list", 1, 1)))
        backupDao().insertListItems(items)
    }

    /** The key of the row at [rank] of four. */
    private fun key(rank: Int): String = SortKeys.initial(4)[rank]

    private fun item(id: String, key: String) = ListItemEntity(id, "list", "Item $id", key, null, null, 1, 1)

    /** [count] tasks with different titles, oldest first. */
    private suspend fun DayflowDatabase.insertTasks(count: Int): Set<TaskId> {
        val ids = List(count) { "t${number(it)}" }
        writeFixture {
            backupDao().insertTasks(
                ids.mapIndexed { i, id -> TaskEntity(id, "Task $id", "task $id", "random", null, null, "2026-12-07", 1_000L + i, 1_000L + i, null) },
            )
        }
        return ids.mapTo(mutableSetOf(), ::TaskId)
    }

    /**
     * The entries, which are one transaction with [changes] changed rows. At most [limit] of them are ordinary; more are
     * one `edit` group of [type], whose intent is returned.
     */
    private suspend fun DayflowDatabase.assertOneTransaction(changes: Int, type: String, limit: Int = MAX_TRANSACTION_CHANGES): JsonObject? {
        val entries = outbox()
        assertEquals(changes, entries.map { it.entity to it.id }.distinct().size)
        assertEquals(1, entries.map { it.tx }.distinct().size)
        val (group, intent) = entries.map { it.group to it.intent }.distinct().single()
        assertCaptureConsistent()
        if (changes <= limit) {
            assertNull(group)
            assertNull(intent)
            return null
        }
        assertNotNull(group)
        val stored = Json.parseToJsonElement(assertNotNull(intent)).jsonObject
        assertEquals("edit" to type, stored.getValue("kind").jsonPrimitive.content to stored.getValue("type").jsonPrimitive.content)
        return stored
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    // The helper

    @Test
    fun aRowCountsOnceHoweverOftenItIsWritten() {
        val changes = WireChanges().add(SyncEntity.TASK, listOf("a", "b")).add(SyncEntity.TASK, listOf("b"))
        assertEquals(2, changes.count)
        assertEquals(3, changes.add(SyncEntity.LIST_ITEM, listOf("a")).count, "another entity's row of the same ID is another change")
        assertTrue(TransactionBudget(limit = 3).fits(changes))
        assertFalse(TransactionBudget(limit = 2).fits(changes))
        assertEquals(400, TransactionBudget().limit)
    }

    // Import

    @Test
    fun anImportOverTheLimitIsOneGroup() = runTest {
        for (count in listOf(400, 401)) {
            val database = database()
            val tasks = database.insertTasks(count)
            database.insertList()

            val result = assertIs<ItemsImported>(ListRepository(database, clock).addFromTasks(ListId("list"), tasks))

            assertEquals(tasks.map { "Task $it" }, result.added.map { it.title })
            val intent = database.assertOneTransaction(count, "items_import") ?: continue
            assertEquals("list", intent.text("listId"))
            assertEquals(tasks.map { it.value }, intent.getValue("taskIds").jsonArray.map { it.jsonPrimitive.content })
        }
    }

    /** Only the added titles count, not every selected task. */
    @Test
    fun theImportCountsWhatItAdds() = runTest {
        for (count in listOf(2, 3)) {
            val database = database()
            val tasks = database.insertTasks(4)
            database.insertList((count until 4).map { item("i$it", key(it)).copy(title = "Task t${number(it)}") })

            val result = assertIs<ItemsImported>(ListRepository(database, clock, budget = TransactionBudget(2)).addFromTasks(ListId("list"), tasks))

            assertEquals(4 - count, result.skippedAlreadyOnList)
            database.assertOneTransaction(count, "items_import", limit = 2)
        }
    }

    /** 64 KiB is the server's limit; an ID holds at most 64 characters. */
    @Test
    fun aLargeImportsIntentFitsTheServersLimit() = runTest {
        for ((count, named) in listOf(900 to true, 901 to false)) {
            val database = database()
            val ids = List(count) { "t${number(it)}".padEnd(64, 'x') }
            database.insertList()
            database.writeFixture {
                backupDao().insertTasks(ids.map { TaskEntity(it, it, it, "random", null, null, null, 1, 1, null) })
            }
            ListRepository(database, clock).addFromTasks(ListId("list"), ids.mapTo(mutableSetOf(), ::TaskId))

            val intent = assertNotNull(database.assertOneTransaction(count, "items_import"))
            assertEquals(named, "taskIds" in intent)
            assertTrue(intent.toString().encodeToByteArray().size <= 64 * 1024)
        }
    }

    // Re-keying after a tie: a row placed between equal keys also moves the tied rows on the smaller side.

    /** Rows with one key: a row moved to index [changes] - 1 of them has one fewer before it than after it and writes [changes] rows. */
    private fun tied(changes: Int): List<String> = List(2 * changes - 1) { "i${number(it)}" }

    @Test
    fun aListMoveBetweenEqualKeysOverTheLimitIsOneGroup() = runTest {
        for (changes in listOf(400, 401)) {
            val database = database()
            val tied = tied(changes)
            database.insertList(tied.map { item(it, "V") } + item("moved", "k"))

            val to = changes - 1
            assertEquals(to, assertIs<ItemUpdated>(ListRepository(database, clock).moveItem(ListItemId("moved"), to)).item.position)

            assertEquals(
                tied.take(to) + "moved" + tied.drop(to),
                database.rawRows("SELECT id FROM list_items ORDER BY sort_key, id").map { it.single() },
            )
            val intent = database.assertOneTransaction(changes, "reorder") ?: continue
            assertEquals("moved" to "$to", intent.text("itemId") to intent.text("toIndex"))
        }
    }

    @Test
    fun aCategoryMoveBetweenEqualKeysOverTheLimitIsOneGroup() = runTest {
        for (changes in listOf(400, 401)) {
            val database = database()
            val tied = tied(changes)
            database.writeFixture {
                backupDao().deleteCategories()
                backupDao().insertCategories(
                    (tied.map { it to "V" } + ("moved" to "k")).map { (id, key) -> CategoryEntity(id, id, id, "label", key, 1, 1, color = "plum") },
                )
            }

            val to = changes - 1
            val moved = assertIs<CategoryWriteResult.Saved>(CategoryRepository(database, clock).moveCategory(CategoryId("moved"), to))
            assertEquals(to, moved.category.position)

            assertEquals(
                tied.take(to) + "moved" + tied.drop(to),
                database.rawRows("SELECT id FROM categories ORDER BY sort_key, id").map { it.single() },
            )
            val intent = database.assertOneTransaction(changes, "reorder") ?: continue
            assertEquals("moved" to "$to", intent.text("categoryId") to intent.text("toIndex"))
        }
    }

    // Moves that need no group, and writes that change nothing

    @Test
    fun aMoveBetweenDifferentKeysIsOneOrdinaryChange() = runTest {
        val database = database()
        database.insertList(List(4) { item("i$it", key(it)) })
        ListRepository(database, clock, budget = TransactionBudget(1)).moveItem(ListItemId("i3"), 1)
        assertNull(database.assertOneTransaction(1, "reorder", limit = 1))
        assertEquals("i3", database.outbox().single().id)

        val other = database()
        CategoryRepository(other, clock, budget = TransactionBudget(1)).moveCategory(CategoryId("random"), 0)
        assertNull(other.assertOneTransaction(1, "reorder", limit = 1))
        assertEquals("random", other.outbox().single().id)
    }

    /** Also among equal keys: the row is already where it should be, so nothing is re-keyed. */
    @Test
    fun aWriteThatChangesNothingLeavesTheOutboxEmpty() = runTest {
        val database = database()
        database.insertList(List(3) { item("i$it", "V") })
        database.insertTasks(1)
        val lists = ListRepository(database, clock)
        val categories = CategoryRepository(database, clock)
        val before = database.liveRows()

        assertIs<ItemUnchanged>(lists.moveItem(ListItemId("i1"), 1))
        assertIs<ItemUnchanged>(lists.editItem(ListItemId("i1"), "Item i1"))
        assertIs<ItemUnchanged>(lists.setItemChecked(ListItemId("i1"), false))
        assertEquals(emptyList(), assertIs<ItemsImported>(lists.addFromTasks(ListId("list"), setOf(TaskId("missing")))).added)
        assertIs<CategoryWriteResult.Unchanged>(categories.moveCategory(CategoryId("events"), 3))
        assertIs<CategoryWriteResult.Unchanged>(categories.renameCategory(CategoryId("events"), "Events"))

        assertEquals(emptyList(), database.outbox())
        assertEquals(before, database.liveRows())
    }

    /** With capture off, as in the everyday app, the limit changes nothing. */
    @Test
    fun withoutCaptureALargeWriteIsAnOrdinaryWrite() = runTest {
        val database = database(capture = false)
        val tasks = database.insertTasks(3)
        database.insertList()
        val result = ListRepository(database, clock, budget = TransactionBudget(2)).addFromTasks(ListId("list"), tasks)
        assertEquals(3, assertIs<ItemsImported>(result).added.size)
        assertEquals(emptyList(), database.outbox())
        assertEquals(0, database.count("sync_tx_context"))
    }
}
