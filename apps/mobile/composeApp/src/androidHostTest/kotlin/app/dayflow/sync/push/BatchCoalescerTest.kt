package app.dayflow.sync.push

import app.dayflow.data.CategorySeed
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.GOAL
import app.dayflow.sync.SyncEntity.LIST
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_SERIES
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.values
import app.dayflow.sync.rules.text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules inside one batch (`docs/SYNC_PROTOCOL.md` section 5, rules 2 to 4), without a database. */
class BatchCoalescerTest {
    private val task = key(TASK, 1)
    private val other = key(TASK, 2)
    private var seq = 0L
    private var tx = 0L
    private var known = mapOf<RowKey, RowKnowledge>()

    private class Change(val key: RowKey, val kind: String, val columns: List<Triple<String?, String?, String?>>, val base: Long?, val from: String?)

    private fun create(key: RowKey, from: String? = null) = Change(key, CREATE, listOf(Triple(null, null, null)), null, from)
    private fun delete(key: RowKey, base: Long? = null) = Change(key, DELETE, listOf(Triple(null, null, null)), base, null)

    /** The columns of one statement. */
    private fun update(key: RowKey, vararg columns: Triple<String, String?, String?>) = Change(key, UPDATE, columns.toList(), null, null)

    private fun transaction(vararg changes: Change, group: String? = null, intent: String = """{"kind":"edit"}""", origin: String = "user"): PendingTransaction {
        tx++
        val entries = changes.flatMap { change ->
            change.columns.map { (column, from, to) ->
                PendingEntry(++seq, tx, change.key, change.kind, origin, column, from ?: change.from, to, change.base, group, mapOf("title" to "Image", "name" to "Image"))
            }
        }
        return PendingTransaction(tx, entries, group, intent.takeIf { group != null })
    }

    private fun batch(vararg transactions: PendingTransaction, cursor: Long = 1) =
        BatchCoalescer(cursor) { known[it] ?: RowKnowledge(1, untouched = false) }.apply {
            transactions.forEach {
                assertTrue(accepts(it))
                add(it)
            }
            assertEquals(changes.sumOf { it.operations.size }, changeCount)
        }

    private fun BatchCoalescer.summary() = changes.map { change ->
        val ops = change.operations.joinToString { "${it.kind} ${it.key.id.takeLast(3).trimStart('0')}" }
        if (change.groupId == null) ops else "{$ops}"
    }

    private fun title(from: String?, to: String?) = Triple("title", from, to)

    @Test
    fun updatesKeepTheFirstFromAndTheLastToOfEachUnit() {
        val batch = batch(
            transaction(update(task, title("A", "B"), Triple("priority", "low", "high"))),
            transaction(update(task, title("B", "C"))),
        )
        val operation = batch.changes.single().operations.single()
        assertEquals(mapOf("title" to UnitChange(json("A"), json("C")), "priority" to UnitChange(json("low"), json("high"))), operation.units)
        assertEquals(1, operation.baseRevision)
    }

    @Test
    fun aCreateTakesInItsUpdates() {
        val batch = batch(transaction(create(task)), transaction(update(task, title("Image", "B"))))
        assertEquals("B", batch.changes.single().operations.single().values?.text("title"))
        assertEquals(1, batch.changeCount)
    }

    @Test
    fun aRandomRowCreatedAndDeletedHereLeavesNothing() {
        val batch = batch(transaction(create(task)), transaction(update(task, title("Image", "B"))), transaction(delete(task)))
        assertEquals(emptyList(), batch.changes)
        assertEquals(setOf(1L, 2L, 3L), batch.cancelled)
        assertEquals(0, batch.changeCount)
        assertEquals(0L, batch.bytes)
    }

    @Test
    fun aRowOtherDevicesCanHoldIsDeletedByValue() {
        val seeded = category(CategorySeed.defaults.first().first)
        listOf(generatedKey(TASK, 1), seeded).forEach { key ->
            val operation = batch(transaction(create(key)), transaction(delete(key, base = 9))).changes.single().operations.single()
            assertEquals(DELETE, operation.kind)
            assertNull(operation.baseRevision)
            assertEquals("Image", operation.base?.text(if (key.entity == CATEGORY) "name" else "title"))
        }
    }

    /** The server may hold it since before the reset. */
    @Test
    fun aCreateWithABaseIsDeletedByThatBase() {
        val batch = batch(transaction(create(task, from = """{"title":"Sent"}""")), transaction(delete(task)))
        assertEquals(values("title" to "Sent"), batch.changes.single().operations.single().base)
        assertEquals(emptySet(), batch.cancelled)
    }

    @Test
    fun updatesBeforeADeleteAreNotSent() {
        val operation = batch(transaction(update(task, title("A", "B"))), transaction(delete(task, base = 7))).changes.single().operations.single()
        assertEquals(DELETE to 7L, operation.kind to operation.baseRevision)
        assertEquals(2, operation.entries.size)
    }

    @Test
    fun anUndoneChangeIsDroppedOnlyWhenItHidesNothing() {
        fun undone(cursor: Long) =
            batch(transaction(update(task, title("A", "B"))), transaction(update(task, title("B", "A"))), cursor = cursor)
        assertEquals(emptyList(), undone(cursor = 1).changes)
        assertEquals(2, undone(cursor = 1).cancelled.size)

        // A pull in between may have kept the local title over a newer one: only the server's answer can tell.
        val sent = undone(cursor = 5).changes.single().operations.single()
        assertEquals(mapOf("title" to UnitChange(json("A"), json("A"))), sent.units)
    }

    @Test
    fun generatedThroughOnlyAdvances() {
        val series = key(TASK_SERIES, 4)
        fun advance(from: String, to: String) = transaction(update(series, Triple(GENERATED_THROUGH, from, to)), origin = "generated")
        val operation = batch(advance("2027-01-04", "2027-02-01"), advance("2027-02-01", "2027-01-20")).changes.single().operations.single()
        assertEquals(json("2027-02-01"), operation.units.getValue(GENERATED_THROUGH).to)
    }

    private fun move(from: String, to: String) = arrayOf(
        Triple("week_start", "2027-01-04", "2027-01-04"),
        Triple("due_date", from, to),
        Triple("planned_time", "10:00", "10:00"),
    )

    @Test
    fun aReminderTravelsWithTheDayOnlyWhenEveryChangeOfItWasDerived() {
        fun reminder(from: String, to: String) = Triple(REMINDER, from, to)
        val first = transaction(update(task, *move("2027-01-04", "2027-01-05"), reminder("2027-01-04T09:00", "2027-01-05T09:00")))
        val moved = batch(first).changes.single().operations.single()
        assertEquals(setOf(SCHEDULE), moved.units.keys)
        assertEquals(UnitChange(json("2027-01-04T09:00"), json("2027-01-05T09:00")), moved.shift)
        val schedule = moved.toJson("1").field(SCHEDULE)
        assertTrue("dependent" in schedule)

        val chosen = batch(first, transaction(update(task, reminder("2027-01-05T09:00", "2027-01-05T08:00")))).changes.single().operations.single()
        assertEquals(setOf(SCHEDULE, REMINDER), chosen.units.keys)
        assertNull(chosen.shift)
    }

    @Test
    fun aGroupIsNeverFoldedAndNothingFoldsAcrossIt() {
        val batch = batch(
            transaction(create(task)),
            transaction(update(task, title("Image", "B")), update(other, title("X", "Y")), group = "g"),
            transaction(update(task, title("B", "C"))),
        )
        assertEquals(listOf("create 1", "{update 1, update 2}", "update 1"), batch.summary())
        assertEquals("Image", batch.changes.first().operations.single().values?.text("title"))
        assertEquals(4, batch.changeCount)
    }

    @Test
    fun aBatchIsCutBeforeADeleteOfACreateItCannotFoldWith() {
        fun cut(first: PendingTransaction, second: PendingTransaction) = !batch(first).accepts(second)
        assertTrue(cut(transaction(create(task)), transaction(delete(task), group = "g")))
        assertTrue(cut(transaction(create(task), group = "g"), transaction(delete(task))))
        assertTrue(cut(transaction(create(task), group = "g"), transaction(delete(task), group = "h")))
        assertFalse(cut(transaction(create(task)), transaction(delete(task))))
        assertFalse(cut(transaction(update(task, title("A", "B"))), transaction(delete(task), group = "g")))
        // The group changed the row in between.
        assertFalse(batch(transaction(create(task)), transaction(update(task, title("Image", "B")), group = "g")).accepts(transaction(delete(task))))
    }

    @Test
    fun aGroupKeepsItsOwnCreateAndDeleteTogether() {
        assertEquals(listOf("{update 2}"), batch(transaction(create(task), update(other, title("A", "B")), delete(task), group = "g")).summary())
    }

    /** Folding it into the create would name the goal before it exists. */
    @Test
    fun anUpdateThatNamesALaterRowIsSentAfterIt() {
        val goal = key(GOAL, 7)
        val batch = batch(transaction(create(task)), transaction(create(goal)), transaction(update(task, Triple("goal_id", null, goal.id))))
        assertEquals(listOf("create 1", "create 7", "update 1"), batch.summary())
    }

    @Test
    fun aNameIsTakenAfterItWasGivenUp() {
        val (one, two) = category("one") to category("two")
        fun rename(key: RowKey, from: String, to: String) = transaction(update(key, Triple("name", from, to)))
        val batch = batch(rename(one, "A", "B"), rename(two, "C", "D"), rename(one, "B", "C"))
        assertEquals(listOf("update one", "update two", "update one"), batch.summary())
    }

    @Test
    fun aDeletedRowCreatedAgainIsSentAsBoth() {
        assertEquals(listOf("delete 1", "create 1"), batch(transaction(delete(task, base = 1)), transaction(create(task))).summary())
    }

    @Test
    fun theBytesCoverWhatIsSent() {
        val batch = batch(
            transaction(create(task)),
            transaction(update(other, title("А", "Русский 😀")), group = "00000000-0000-4000-8000-000000000001", intent = """{"kind":"edit","note":"Ж"}"""),
        )
        val sent = batch.changes.map { change ->
            val operations = change.operations.map { it.toJson("1") }
            change.groupId?.let { groupJson(it, wireIntent(change.intent), operations) } ?: operations.single()
        }
        assertTrue(batch.bytes >= sent.sumOf { it.toString().encodeToByteArray().size + 1 })
    }

    @Test
    fun aWaitingChangeHoldsWhatDependsOnIt() {
        val (list, item) = key(LIST, 1) to key(LIST_ITEM, 2)
        val held = HeldChanges(parked = setOf(1L), rows = emptyList())
        assertTrue(held.holds(transaction(create(list), update(other, title("A", "B")))))
        // It refers to a row that a waiting change created.
        val inList = transaction(create(item))
        assertFalse(held.holds(inList))
        val named = PendingTransaction(9, listOf(PendingEntry(9, 9, item, CREATE, "user", null, null, null, null, null, mapOf("list_id" to list.id))), null, null)
        assertTrue(held.holds(named))
        // Transitive: the item waits now, and so does everything on it.
        assertTrue(held.holds(transaction(update(item, title("A", "B")), update(task, title("A", "B")))))
        assertTrue(held.holds(transaction(update(task, title("B", "C")))))
        assertFalse(held.holds(transaction(update(key(TASK, 3), title("A", "B")))))
    }
}
