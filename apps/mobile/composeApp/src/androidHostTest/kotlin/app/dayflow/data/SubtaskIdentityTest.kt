package app.dayflow.data

import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditContext
import app.dayflow.task.Keep
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Resolution
import app.dayflow.task.SortKeys
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskEditConflicts
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.taskBaseline
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The server never accepts a deleted ID again, so a subtask that comes back after its delete was captured is a new one:
 * after Undo, after a move to another task and back, and when the user keeps a subtask that another device deleted.
 */
@RunWith(RobolectricTestRunner::class)
class SubtaskIdentityTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val today = date("2026-12-07")
    private val x = ChecklistItemId("x")

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** How far the synchronization of the changes made so far has come. */
    private enum class Sent { PENDING, FROZEN, ACKNOWLEDGED }

    private fun item(id: String, title: String = "Item $id") = ChecklistDraftItem(ChecklistItemId(id), title)

    private fun draft(title: String, items: List<ChecklistDraftItem>) =
        TaskDraft(title, TestCategories.RANDOM.id, null, weekOf("2026-12-07"), contentMode = TaskContentMode.CHECKLIST, checklist = items)

    /** Task A with the subtasks a, x and c and task B with b, stored before [capture] starts. */
    private inner class Device(val database: DayflowDatabase) {
        val tasks = TaskRepository(database, clock)
        private val history = mutableListOf<Entry>()
        private lateinit var before: Set<String>

        suspend fun start(capture: Boolean = true) = apply {
            assertIs<TaskCreated>(tasks.createTask(draft("A", listOf(item("a"), item("x"), item("c"))), today, TaskId("A")))
            assertIs<TaskCreated>(tasks.createTask(draft("B", listOf(item("b"))), today, TaskId("B")))
            before = ids().toSet()
            if (capture) database.enableCapture()
        }

        suspend fun ids(): List<String> = database.rawRows("SELECT id FROM task_checklist_items").map { it.single()!! }

        /** The ID and task of every stored subtask that began as x. */
        suspend fun moved(): List<Pair<String, String>> =
            database.rawRows("SELECT id, task_id FROM task_checklist_items WHERE title = 'Item x'").map { it[0]!! to it[1]!! }

        suspend fun items(task: String): List<ChecklistDraftItem> =
            database.rawRows("SELECT id, title FROM task_checklist_items WHERE task_id = '$task' ORDER BY sort_key, id").map { item(it[0]!!, it[1]!!) }

        suspend fun save(task: String, movedItems: List<ChecklistItemId> = emptyList(), change: (List<ChecklistDraftItem>) -> List<ChecklistDraftItem>) {
            clock.advanceBy(1.minutes)
            val saved = tasks.editTask(TaskId(task), draft(task, change(items(task))).copy(movedItems = movedItems), ChangeScope.THIS_OCCURRENCE, today)
            assertIs<TaskUpdated>(saved)
        }

        suspend fun delete(id: ChecklistItemId): DeletedSubtask = assertIs<ChecklistItemDeleted>(tasks.deleteChecklistItem(id)).deleted

        suspend fun lastSeq() = database.outbox().lastOrNull()?.seq ?: 0

        /** Notes what was captured since the last call, then sends all of it as far as [sent]. */
        suspend fun send(sent: Sent) {
            history += database.outbox(history.lastOrNull()?.seq ?: 0)
            when (sent) {
                Sent.PENDING -> Unit
                Sent.FROZEN -> {
                    // One batch at a time: the one before it was answered.
                    acknowledge("batch_id IS NOT NULL")
                    database.exec("UPDATE sync_outbox SET batch_id = 'batch', op_id = seq")
                }
                Sent.ACKNOWLEDGED -> acknowledge("1")
            }
        }

        /** A second delete of one ID would fail here: a tombstone is stored once. */
        private suspend fun acknowledge(which: String) = listOf(
            "INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) SELECT entity, entity_id, seq, 'deleted', 1 FROM sync_outbox WHERE kind = 'delete' AND $which",
            "DELETE FROM sync_row_images WHERE seq IN (SELECT seq FROM sync_outbox WHERE $which)",
            "DELETE FROM sync_outbox WHERE $which",
        ).forEach { database.exec(it) }

        /** That a server that takes every change in order ends with exactly the stored subtasks, and never sees an ID again after its delete. */
        suspend fun assertServerAgrees(message: String) {
            val changes = history.filter { it.entity == "task_checklist_item" && it.kind != "update" }.groupBy({ it.id }, { it.kind })
            changes.forEach { (id, kinds) ->
                val valid = if (id in before) listOf(listOf("delete")) else listOf(listOf("create"), listOf("create", "delete"))
                assertTrue(kinds in valid, "$message: $id has $kinds")
            }
            assertEquals(before + changes.keys - changes.filterValues { "delete" in it }.keys, ids().toSet(), message)
            database.assertCaptureConsistent()
        }
    }

    private suspend fun device(capture: Boolean = true) = Device(databases.open(databases.newName())).start(capture)

    // Undo on the details page

    @Test
    fun aRepeatedUndoChangesNothing() = runTest {
        for (capture in listOf(false, true)) device(capture).run {
            tasks.setChecklistItemChecked(x, true)
            val stored = assertNotNull(tasks.getTask(TaskId("A")))
            val deleted = delete(x)
            assertEquals(!capture, deleted.restoredId == x, "a new ID only while changes are captured")
            assertEquals(x, deleted.item.id)

            val restored = assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(deleted))
            assertEquals(deleted.item.copy(id = deleted.restoredId), restored.item, "title, place, tick and source as before")
            assertEquals(stored.checklistProgress, restored.task.checklistProgress)

            val after = database.rawRows("SELECT * FROM task_checklist_items ORDER BY id") to lastSeq()
            repeat(2) { assertEquals(restored.item, assertIs<ChecklistItemUnchanged>(tasks.restoreChecklistItem(deleted)).item) }
            assertEquals(after, database.rawRows("SELECT * FROM task_checklist_items ORDER BY id") to lastSeq())
        }
    }

    @Test
    fun anUndoIsAnInsertOfANewSubtaskHoweverFarTheDeleteWasSent() = runTest {
        for (sent in Sent.entries) device().run {
            val deleted = delete(x)
            send(sent)
            val seq = lastSeq()

            assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(deleted), "$sent")

            assertEquals(listOf("create" to deleted.restoredId.value), database.outbox(seq).map { it.kind to it.id }, "$sent")
            assertEquals(listOf("a", deleted.restoredId.value, "c"), items("A").map { it.id.value }, "$sent")
            send(sent)
            assertIs<ChecklistItemUnchanged>(tasks.restoreChecklistItem(deleted), "$sent")
            assertServerAgrees("$sent")
        }
    }

    /** Only an Undo that was already used can name such an ID; what the user or another device deleted since stays deleted. */
    @Test
    fun aUsedUndoDoesNotBringBackWhatWasDeletedSince() = runTest {
        for (sent in Sent.entries) device().run {
            val first = delete(x)
            tasks.restoreChecklistItem(first)
            val second = delete(first.restoredId)
            send(sent)
            val seq = lastSeq()

            assertIs<ChecklistItemNotFound>(tasks.restoreChecklistItem(first), "$sent")
            assertEquals(emptyList(), database.outbox(seq), "$sent")

            assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(second), "$sent")
            assertEquals(listOf(second.restoredId.value to "A"), moved(), "$sent")
            send(sent)
            assertServerAgrees("$sent")
        }
    }

    // Moves between tasks

    /**
     * Out of the task, back, removed, Undo, out again, back again, removed, Undo. Every save names the subtask by the ID it
     * had at first, as an editor or a draft from before would. The synchronization reaches each state after each write in
     * turn, while the other writes all wait or are all confirmed.
     */
    @Test
    fun aSubtaskMovedBackAndForthStaysOneValidSubtask() = runTest {
        val writes = 12
        for (others in listOf(Sent.PENDING, Sent.ACKNOWLEDGED)) for (sent in Sent.entries) for (at in 0 until writes) {
            if (sent == others && at > 0) continue
            device().run {
                val name = "write $at $sent, others $others"
                var write = 0
                suspend fun step(block: suspend () -> Unit) {
                    block()
                    send(if (write++ == at) sent else others)
                }
                suspend fun move(from: String, to: String) {
                    step { save(from) { items -> items.filter { it.title != "Item x" } } }
                    step { save(to) { it + item("x") } }
                    assertEquals(listOf(to), moved().map { it.second }, name)
                }
                suspend fun removeAndUndo(): DeletedSubtask {
                    lateinit var deleted: DeletedSubtask
                    step { deleted = delete(ChecklistItemId(moved().single().first)) }
                    assertEquals(emptyList(), moved(), name)
                    step { assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(deleted), name) }
                    assertIs<ChecklistItemUnchanged>(tasks.restoreChecklistItem(deleted), name)
                    assertEquals(listOf(deleted.restoredId.value to "A"), moved(), name)
                    return deleted
                }

                move("A", "B")
                move("B", "A")
                val used = removeAndUndo()
                move("A", "B")
                move("B", "A")
                assertIs<ChecklistItemNotFound>(tasks.restoreChecklistItem(used), name)
                removeAndUndo()

                assertEquals(writes, write)
                assertServerAgrees(name)
                assertEquals(setOf("a", "b", "c"), ids().toSet() - moved().single().first, "$name: no other subtask changed")
            }
        }
    }

    /** The other task may be saved first: the subtask is then still stored in the first one. */
    @Test
    fun aSubtaskAddedToAnotherTaskBeforeItLeavesTheFirstIsANewOne() = runTest {
        for (capture in listOf(false, true)) device(capture).run {
            save("B") { it + item("x") }
            save("A") { items -> items.filter { it.id != x } }
            val (id, task) = moved().single()
            assertEquals("B", task)
            assertNotEquals("x", id)
        }
    }

    @Test
    fun aSubtaskThatBecameATaskAndIsSavedAgainIsANewOne() = runTest {
        device().run {
            val edited = items("A")
            val converted = tasks.convertSubtaskToTask(ConversionSource(x, TaskId("A")), draft("x", emptyList()).copy(contentMode = TaskContentMode.NOTES), today, TaskId("X"))
            assertTrue(assertIs<SubtaskConverted>(converted).sourceRemoved)
            save("A") { edited }
            assertNotEquals("x", moved().single().first)
            assertEquals(listOf("Item a", "Item x", "Item c"), items("A").map { it.title })
            send(Sent.PENDING)
            assertServerAgrees("converted")
        }
    }

    // Saving

    /** What another device's delete leaves here. */
    private suspend fun Device.deletedElsewhere(vararg ids: String) = ids.forEach {
        database.writeAs(WriteOrigin.REMOTE, "DELETE FROM task_checklist_items WHERE id = '$it'")
        database.exec("INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task_checklist_item', '$it', 5, 'deleted', 1)")
    }

    @Test
    fun keepingASubtaskRemovedElsewhereInsertsANewOne() = runTest {
        device().run {
            val task = assertNotNull(tasks.getTask(TaskId("A")))
            val stored = assertNotNull(awaitMatching(tasks.observeTaskChecklist(task.id)) { true }).items
            val baseline = taskBaseline(task, stored)
            val mine = draft("A", listOf(item("a"), item("x", "Mine"), item("c")))
            deletedElsewhere("x")
            val seq = lastSeq()

            val asked = assertIs<TaskEditConflicts>(tasks.editTask(task.id, mine, ChangeScope.THIS_OCCURRENCE, today, EditContext(baseline)))
            assertEquals(listOf<Pair<String?, String?>>("x" to null), asked.units.map { it.ref.itemId to it.stored })
            assertEquals(emptyList(), database.outbox(seq))
            val answers = asked.units.map { Resolution(it.ref, it.mine, it.stored, Keep.MINE) }
            assertIs<TaskUpdated>(tasks.editTask(task.id, mine, ChangeScope.THIS_OCCURRENCE, today, EditContext(baseline, answers)))

            val created = database.outbox(seq).single()
            assertEquals("create", created.kind)
            assertNotEquals("x", created.id)
            assertEquals(listOf("a" to "Item a", created.id to "Mine", "c" to "Item c"), items("A").map { it.id.value to it.title })
        }
    }

    /** The replaced ID stands for the subtask among the moved ones too, so the save writes no other row. */
    @Test
    fun aMovedSubtaskKeepsItsPlaceUnderItsNewId() = runTest {
        device().run {
            deletedElsewhere("x")
            val seq = lastSeq()
            save("A", movedItems = listOf(x, ChecklistItemId("c"))) { listOf(item("x"), item("c"), item("a")) }
            assertEquals(listOf("Item x", "Item c", "Item a"), items("A").map { it.title })
            val written = database.outbox(seq)
            assertEquals(listOf("sort_key" to "c", null to moved().single().first), written.map { it.column to it.id })
            assertNotEquals("x", moved().single().first)
            assertEquals(listOf(null), written.map { it.group }.distinct())
        }
    }

    @Test
    fun aSaveOfTheWholeSeriesReplacesATakenIdToo() = runTest {
        device().run {
            val daily = draft("Daily", listOf(item("d1"), item("d2"))).copy(dueDate = date("2026-12-09"), repeat = RepeatSchedule(RepeatRule.DAILY))
            assertIs<TaskCreated>(tasks.createTask(daily, today, TaskId("D")))
            deletedElsewhere("d1")
            assertIs<TaskUpdated>(tasks.editTask(TaskId("D"), daily.copy(title = "Changed"), ChangeScope.THIS_AND_FOLLOWING, today))
            val (first, second) = items("D")
            assertEquals(listOf("Item d1", "Item d2"), listOf(first.title, second.title))
            assertNotEquals("d1", first.id.value)
            assertEquals("d2", second.id.value)
        }
    }

    /** One statement may name 300 IDs. */
    @Test
    fun everyAddedIdOfALargeSaveIsChecked() = runTest {
        device().run {
            val added = List(301) { item("n$it") }
            for (id in listOf("n0", "n299", "n300")) {
                database.exec("INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task_checklist_item', '$id', 5, 'deleted', 1)")
            }
            save("B") { it + added }
            val stored = items("B")
            assertEquals(listOf("Item b") + added.map { it.title }, stored.map { it.title })
            assertEquals(setOf("n0", "n299", "n300"), added.map { it.id.value }.toSet() - stored.map { it.id.value }.toSet())
        }
    }

    /** A replaced row, unlike a deleted one, does not make its ID unusable; and an ID nobody used is kept. */
    @Test
    fun anOrdinaryEditIsCapturedAsBefore() = runTest {
        device().run {
            database.exec("INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task_checklist_item', 'new', 5, 'replaced', 1)")
            save("A", movedItems = listOf(ChecklistItemId("c"))) { listOf(item("c"), item("a", "Renamed"), item("new")) }
            val key = SortKeys.initial(3)
            val entries = database.outbox().map { listOf(it.kind, it.id, it.column, it.from, it.to.takeIf { _ -> it.column != "sort_key" }, it.group) }
            assertEquals(
                setOf<List<String?>>(
                    listOf("delete", "x", null, null, null, null),
                    listOf("update", "c", "sort_key", key[2], null, null),
                    listOf("update", "a", "title", "Item a", "Renamed", null),
                    listOf("create", "new", null, null, null, null),
                ),
                entries.toSet(),
            )
            assertEquals(4, entries.size)
            assertNull(database.outbox().firstOrNull { it.intent != null })
        }
    }
}
