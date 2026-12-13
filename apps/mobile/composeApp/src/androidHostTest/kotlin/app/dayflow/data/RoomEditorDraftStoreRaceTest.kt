package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What [RoomEditorDraftStoreTest] leaves open of AC-TF23a's storage part: many concurrent saves, clears and loads never
 * mix drafts, never leave stale or missing items and never let a reader see half a draft; items keep their order beyond
 * ten entries and a later save replaces, never appends to, the earlier items.
 */
@RunWith(RobolectricTestRunner::class)
class RoomEditorDraftStoreRaceTest {

    private val databases = TestDatabases()
    private val database = databases.open(databases.newName())
    private val store = RoomEditorDraftStore(database)

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun item(n: Int, title: String) =
        ChecklistDraftItem(ChecklistItemId("88888888-0000-4000-8000-" + n.toString().padStart(12, '0')), title, null, null)

    private fun draft(tag: String, vararg items: ChecklistDraftItem) = EditorDraft(
        targetTaskId = null,
        newTaskId = TaskId("99999999-0000-4000-8000-000000000001"),
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = weekOf("2026-12-07"),
        title = tag,
        category = TestCategories.FITNESS.id,
        notes = "",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = weekOf("2026-12-07"),
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = TestCategories.FITNESS.id,
        initialWeekStart = weekOf("2026-12-07"),
        updatedAt = Instant.parse("2026-12-07T09:00:00Z"),
        items = items.toList(),
    )

    private val none = draft("none")
    private val three = draft("three", item(30, "c"), item(10, "a"), item(20, "b"))
    private val twelve = draft("twelve", *(12 downTo 1).map { item(100 + it, "item $it") }.toTypedArray())

    @Test
    fun manyConcurrentSavesClearsAndLoadsNeverMixDraftsOrLeaveStrayItems() = runBlocking {
        val known = listOf(none, three, twelve)
        repeat(15) { round ->
            coroutineScope {
                val writers = (1..24).map { n ->
                    async(Dispatchers.Default) {
                        when ((n + round) % 4) {
                            0 -> store.clear()
                            1 -> store.save(none)
                            2 -> store.save(three)
                            else -> store.save(twelve)
                        }
                    }
                }
                val readers = (1..12).map {
                    async(Dispatchers.Default) {
                        val seen = store.load()
                        assertTrue(seen == null || seen in known, "a reader saw a mixed draft: $seen")
                    }
                }
                (writers + readers).awaitAll()
            }
            val loaded = store.load()
            val items = database.rawRows("SELECT COUNT(*) FROM editor_draft_items").single()[0]!!.toInt()
            val drafts = database.rawRows("SELECT COUNT(*) FROM editor_draft").single()[0]!!.toInt()
            when (loaded) {
                null -> assertEquals(0 to 0, drafts to items, "round $round: cleared means nothing is left")
                in known -> assertEquals(1 to loaded.items.size, drafts to items, "round $round: ${loaded.title} has exactly its items")
                else -> error("round $round: a mixed draft was stored: $loaded")
            }
        }
    }

    @Test
    fun aLaunchedSaveAndClearQueuedBehindEachOtherAreAppliedWholeInSomeOrder() = runBlocking {
        repeat(20) {
            store.save(none)
            val save = launch(Dispatchers.Default) { store.save(twelve) }
            val clear = launch(Dispatchers.Default) { store.clear() }
            save.join()
            clear.join()

            val loaded = store.load()
            assertTrue(loaded == null || loaded == twelve, "either the clear ran last or the whole save did: $loaded")
        }
    }

    @Test
    fun moreThanTenItemsKeepTheirOrderAndALaterSaveReplacesTheEarlierItems() = runTest {
        store.save(twelve)
        assertEquals((12 downTo 1).map { "item $it" }, store.load()!!.items.map { it.title }, "numeric, not alphabetical, order")

        store.save(three)

        assertEquals(listOf("c", "a", "b"), store.load()!!.items.map { it.title })
        assertEquals(listOf(listOf<String?>("3")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
        assertEquals(listOf("0", "1", "2"), database.rawRows("SELECT position FROM editor_draft_items ORDER BY position").map { it[0] })
    }
}
