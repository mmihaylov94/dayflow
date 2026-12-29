package app.dayflow.data

import app.dayflow.lists.ListKind
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Subtask Clone, Delete, Undo and Convert on the real repository (AC-TA15 to AC-TA29): the M3 flag rule, completion never
 * changed by an add or a removal, template protection on a recurring occurrence, and the conversion's atomic rollback.
 */
@RunWith(RobolectricTestRunner::class)
class TaskSubtaskActionsRepositoryTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun checklistTask(vararg titles: String, title: String = "Shopping"): Task =
        harness.create(harness.draft(title = title).withChecklist(*titles))

    private suspend fun Task.items(): List<ChecklistItem> = harness.checklist(id)

    private suspend fun Task.stored(): Task = checkNotNull(repository.getTask(id))

    private fun List<ChecklistItem>.view() = map { "${it.title}:${if (it.isChecked) "x" else "-"}${if (it.checkedByCompletion) "!" else ""}" }

    private suspend fun rawTask(task: Task) = checkNotNull(harness.rawTask(task.id))

    private suspend fun tables(): List<List<List<String?>>> = listOf(
        harness.database.rawRows("SELECT * FROM lists ORDER BY id"),
        harness.database.rawRows("SELECT * FROM list_items ORDER BY id"),
        harness.database.rawRows("SELECT * FROM series_checklist_items ORDER BY id"),
        harness.database.rawRows("SELECT * FROM task_series ORDER BY id"),
    )

    // Clone

    @Test
    fun cloneKeepsCompletedParent() = runTest {
        val task = checklistTask("Bread", "Eggs")
        repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)
        val before = rawTask(task)
        harness.clock.advanceBy(10.minutes)

        val cloned = assertIs<ChecklistItemUpdated>(repository.cloneChecklistItem(task.items()[0].id, ChecklistItemId.random()))

        assertFalse(cloned.item.isChecked)
        assertFalse(cloned.item.checkedByCompletion)
        assertEquals(listOf("Bread:x!", "Bread:-", "Eggs:x!"), task.items().view())
        assertEquals(before, rawTask(task), "completed_at and updated_at are as they were (AC-TA19)")
        assertEquals(listOf(task.id), harness.completedTasks().map { it.id })
    }

    @Test
    fun cloneCopiesNoTemplateSource() = runTest {
        val task = harness.create(
            harness.draft().copy(
                contentMode = app.dayflow.task.TaskContentMode.CHECKLIST,
                checklist = listOf(checklistDraftItem("Passport", "list-1", "item-1")),
            ),
        )

        val copy = assertIs<ChecklistItemUpdated>(repository.cloneChecklistItem(task.items().single().id, ChecklistItemId.random())).item

        assertNull(copy.sourceListId)
        assertNull(copy.sourceItemId)
        assertEquals("list-1", task.items()[0].sourceListId)
    }

    // Delete and Undo

    @Test
    fun deletingTheLastOpenItemNeverCompletesTheTask() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])

        assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(task.items()[1].id))

        assertEquals(listOf("Bread:x"), task.items().view())
        assertNull(task.stored().completedAt, "AC-TA18")
        assertEquals(emptyList(), harness.completedTasks())
        assertEquals(listOf(0), task.items().map { it.position })
    }

    private suspend fun tick(item: ChecklistItem, checked: Boolean = true) = repository.setChecklistItemChecked(item.id, checked)

    @Test
    fun m3FlagSequence() = runTest {
        val task = checklistTask("X", "Y", "Z")
        repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)
        val x = task.items()[0]
        val deleted = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(x.id)).deleted
        tick(task.items().single { it.title == "Y" }, checked = false) // reopens the task
        assertNull(task.stored().completedAt)

        assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(deleted))

        assertTrue(task.items().single { it.title == "X" }.isChecked)
        assertFalse(task.items().single { it.title == "X" }.checkedByCompletion, "returns checked and unflagged")
        repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
        repository.reopenTask(task.id)
        assertTrue(task.items().single { it.title == "X" }.isChecked, "a later reopen never unticks X")
        assertNull(task.stored().completedAt)
    }

    @Test
    fun undoOnCompletedParentKeepsIt() = runTest {
        val task = checklistTask("Bread", "Eggs")
        repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
        val deleted = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(task.items()[0].id)).deleted
        val before = rawTask(task)
        harness.clock.advanceBy(5.minutes)

        assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(deleted))

        assertEquals(before, rawTask(task))
        assertEquals(listOf("Bread:-", "Eggs:-"), task.items().view(), "the restored item is open and the task stays completed")
    }

    @Test
    fun undoAfterTheTaskIsGoneIsNotFoundAndWritesNothing() = runTest {
        val task = checklistTask("Bread")
        val deleted = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(task.items()[0].id)).deleted
        repository.deleteTask(task.id)

        assertIs<ChecklistItemNotFound>(repository.restoreChecklistItem(deleted))

        assertEquals(emptyList(), harness.database.rawChecklistItems())
        assertEquals(emptyList(), harness.database.orphanedChecklistItems())
    }

    @Test
    fun deletingAnUnknownItemIsNotFound() = runTest {
        checklistTask("Bread")
        assertIs<ChecklistItemNotFound>(repository.deleteChecklistItem(ChecklistItemId.random()))
    }

    // Template protection (AC-TA20)

    @Test
    fun actionsOnAnOccurrenceTouchNoTemplate() = runTest {
        val list = assertIs<app.dayflow.lists.ListCreated>(
            app.dayflow.data.ListRepository(harness.database, harness.clock).createList("Trip", ListKind.CHECKLIST),
        ).list
        assertIs<app.dayflow.lists.ItemAdded>(app.dayflow.data.ListRepository(harness.database, harness.clock).addItem(list.id, "Passport"))
        val series = harness.create(
            harness.draft(title = "Pack", due = "2026-12-11", repeat = RepeatRule.WEEKLY).withChecklist("Bread", "Eggs", "Milk"),
        )
        harness.prepare("2026-12-05", "2026-12-31")
        val occurrences = harness.tasks().filter { it.title == "Pack" }.sortedBy { it.dueDate }
        assertTrue(occurrences.size >= 3)
        val target = occurrences[1]
        val others = occurrences.filter { it.id != target.id }
        val othersBefore = others.map { it.items().view() to rawTask(it) }
        val shared = tables()
        assertNotNull(series.occurrence)

        // Clone, Delete the copy, Undo, then Convert what came back.
        val copy = assertIs<ChecklistItemUpdated>(repository.cloneChecklistItem(target.items()[0].id, ChecklistItemId.random())).item
        val deleted = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(copy.id)).deleted
        assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(deleted))
        val converted = assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(
                ConversionSource(deleted.restoredId, target.id),
                harness.draft(title = "Extra bread", due = "2026-12-12"),
                harness.clock.today(),
                TaskId.random(),
            ),
        )

        assertTrue(converted.sourceRemoved)
        assertEquals(shared, tables(), "lists, list_items, series_checklist_items and task_series are unchanged")
        assertEquals(listOf("Bread:-", "Eggs:-", "Milk:-"), target.items().view())
        assertEquals(othersBefore, others.map { it.items().view() to rawTask(it) }, "other occurrences are unchanged")
        assertEquals(listOf("Bread", "Eggs", "Milk"), harness.database.rawSeriesChecklistItems().map { it.title })
    }

    // Conversion

    @Test
    fun aConversionRenumbersTheParentAndNeverCompletesIt() = runTest {
        val task = checklistTask("A", "B", "C")
        tick(task.items()[0])
        tick(task.items()[1])

        val result = assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(
                ConversionSource(task.items()[2].id, task.id),
                harness.draft(title = "C as task"),
                harness.clock.today(),
                TaskId.random(),
            ),
        )

        assertTrue(result.sourceRemoved)
        assertEquals(listOf("A:x", "B:x"), task.items().view())
        assertEquals(listOf(0, 1), task.items().map { it.position })
        assertNull(task.stored().completedAt, "AC-TA18: every remaining item is checked but the parent is not completed")
        assertEquals(emptyList(), harness.completedTasks())
        assertNull(result.task.completedAt)
        assertNull(result.task.occurrence)
    }

    @Test
    fun foreignSourceLeftAloneTaskCreated() = runTest {
        val parent = checklistTask("A", "B", title = "Parent")
        val other = checklistTask("O1", "O2", title = "Other")
        val otherBefore = harness.database.rawChecklistItems().filter { it.taskId == other.id.value }

        val result = assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(
                ConversionSource(other.items()[0].id, parent.id),
                harness.draft(title = "Moved"),
                harness.clock.today(),
                TaskId.random(),
            ),
        )

        assertFalse(result.sourceRemoved)
        assertEquals(otherBefore, harness.database.rawChecklistItems().filter { it.taskId == other.id.value })
        assertEquals(listOf("A:-", "B:-"), parent.items().view())
        assertEquals("Moved", result.task.title)
    }

    @Test
    fun aParentThatIsGoneStillCreatesTheTask() = runTest {
        val parent = checklistTask("A", "B")
        val source = ConversionSource(parent.items()[0].id, parent.id)
        repository.deleteTask(parent.id)

        val result = assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(source, harness.draft(title = "A"), harness.clock.today(), TaskId.random()),
        )

        assertFalse(result.sourceRemoved)
        assertNotNull(repository.getTask(result.task.id))
        assertEquals(emptyList(), harness.database.orphanedChecklistItems())
    }

    @Test
    fun aCompletedParentStaysCompletedAfterAConversion() = runTest {
        val task = checklistTask("A", "B")
        repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
        val before = rawTask(task)
        harness.clock.advanceBy(3.minutes)

        assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(
                ConversionSource(task.items()[0].id, task.id),
                harness.draft(title = "A"),
                harness.clock.today(),
                TaskId.random(),
            ),
        )

        assertEquals(before, rawTask(task))
        assertEquals(listOf("B:-"), task.items().view())
    }

    @Test
    fun failingDeleteRollsBackConversion() = runTest {
        val task = checklistTask("A", "B")
        val source = ConversionSource(task.items()[1].id, task.id)
        val id = TaskId.random()
        val tasksBefore = harness.rawSnapshot()
        val itemsBefore = harness.database.rawChecklistItems()
        harness.database.rawExecute(
            "CREATE TRIGGER fail_item_delete BEFORE DELETE ON task_checklist_items BEGIN SELECT RAISE(ABORT, 'boom'); END",
        )

        assertFailsWith<Exception> {
            repository.convertSubtaskToTask(source, harness.draft(title = "B"), harness.clock.today(), id)
        }

        assertNull(repository.getTask(id), "no task exists")
        assertEquals(tasksBefore, harness.rawSnapshot())
        assertEquals(itemsBefore, harness.database.rawChecklistItems())

        harness.database.rawExecute("DROP TRIGGER fail_item_delete")
        val retried = assertIs<SubtaskConverted>(repository.convertSubtaskToTask(source, harness.draft(title = "B"), harness.clock.today(), id))
        assertTrue(retried.sourceRemoved)
        assertEquals(listOf("A:-"), task.items().view())
    }

    @Test
    fun triggerBlocksPlainDelete() = runTest {
        val task = checklistTask("A")
        harness.database.rawExecute(
            "CREATE TRIGGER fail_item_delete BEFORE DELETE ON task_checklist_items BEGIN SELECT RAISE(ABORT, 'boom'); END",
        )

        assertFailsWith<Exception> { repository.deleteChecklistItem(task.items()[0].id) }

        assertEquals(listOf("A:-"), task.items().view())
    }

    @Test
    fun aRepeatedConversionCreatesOneTask() = runTest {
        val task = checklistTask("A", "B")
        val source = ConversionSource(task.items()[0].id, task.id)
        val id = TaskId.random()

        repository.convertSubtaskToTask(source, harness.draft(title = "A"), harness.clock.today(), id)
        repository.convertSubtaskToTask(source, harness.draft(title = "A"), harness.clock.today(), id)

        assertEquals(1, harness.rawTasks().values.count { it.id == id.value })
        assertEquals(listOf("B:-"), task.items().view())
    }

    @Test
    fun noActionMakesAnUnchangedResultForAnExistingCloneId() = runTest {
        val task = checklistTask("A")
        val id = ChecklistItemId.random()
        repository.cloneChecklistItem(task.items()[0].id, id)

        assertIs<ChecklistItemUnchanged>(repository.cloneChecklistItem(task.items()[0].id, id))
        assertEquals(2, task.items().size)
        assertIs<TaskUpdated>(repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL))
    }
}
