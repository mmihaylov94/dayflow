package app.dayflow.data

import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Manual completion with open subtasks on the real repository (D-91, AC-TA38 to AC-TA53): what each choice writes, that a
 * completed parent with open items persists through restarts and unrelated edits, that checking its remaining items
 * rewrites nothing of the parent, and the AC-TA50 consequence.
 */
@RunWith(RobolectricTestRunner::class)
class TaskCompletionChoiceRepositoryTest {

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

    private suspend fun Task.raw() = checkNotNull(harness.rawTask(id))

    private fun List<ChecklistItem>.view() = map { "${it.title}:${if (it.isChecked) "x" else "-"}${if (it.checkedByCompletion) "!" else ""}" }

    private suspend fun tick(task: Task, title: String, checked: Boolean = true) =
        repository.setChecklistItemChecked(task.items().single { it.title == title }.id, checked)

    /** A task with Bread (ticked), Eggs and Milk, completed with [choice]. */
    private suspend fun completed(choice: OpenSubtaskChoice): Task {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task, "Bread")
        harness.clock.advanceBy(10.minutes)
        assertIs<TaskUpdated>(repository.completeTask(task.id, choice))
        return task
    }

    // The three outcomes (AC-TA38 to AC-TA41)

    @Test
    fun completeAllKeepsEarlierTicksAndWritesCompletedAtOnce() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task, "Bread")
        val bread = task.items()[0].checkedAt
        harness.clock.advanceBy(10.minutes)

        val done = assertIs<TaskUpdated>(repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)).task

        assertEquals(harness.clock.now, done.completedAt)
        assertEquals(listOf("Bread:x", "Eggs:x!", "Milk:x!"), task.items().view())
        assertEquals(bread, task.items()[0].checkedAt, "the earlier tick keeps its time")
        assertEquals(listOf(task.id), harness.completedTasks().map { it.id }, "one History entry")
    }

    @Test
    fun aRepeatedCompletionIsANoOpAfterEitherChoice() = runTest {
        listOf(OpenSubtaskChoice.COMPLETE_ALL, OpenSubtaskChoice.KEEP_OPEN).forEach { choice ->
            val task = checklistTask("A", "B", title = "T-$choice")
            repository.completeTask(task.id, choice)
            val rawBefore = task.raw()
            val itemsBefore = harness.database.rawChecklistItems()
            harness.clock.advanceBy(5.minutes)

            assertIs<TaskUnchanged>(repository.completeTask(task.id, choice))
            assertIs<TaskUnchanged>(repository.completeTask(task.id, null))

            assertEquals(rawBefore, task.raw(), "D-17: completed_at and updated_at are written once")
            assertEquals(itemsBefore, harness.database.rawChecklistItems())
        }
        assertEquals(2, harness.completedTasks().size)
    }

    @Test
    fun askingWritesNothingAndCountsOpenAndTotal() = runTest {
        val task = checklistTask("A", "B", "C")
        tick(task, "A")
        val tasksBefore = harness.rawSnapshot()
        val itemsBefore = harness.database.rawChecklistItems()

        val asked = assertIs<TaskNeedsSubtaskChoice>(repository.completeTask(task.id, null))

        assertEquals(2 to 3, asked.open to asked.total)
        assertEquals(tasksBefore, harness.rawSnapshot())
        assertEquals(itemsBefore, harness.database.rawChecklistItems())
    }

    // Automatic rules unchanged (AC-TA45 to AC-TA47)

    @Test
    fun theLastTickStillCompletesAndFlagsOnlyThatItem() = runTest {
        val task = checklistTask("A", "B")
        tick(task, "A")

        tick(task, "B")

        assertNotNull(task.stored().completedAt)
        assertEquals(listOf("A:x", "B:x!"), task.items().view())
    }

    @Test
    fun anUntickOnACompletedTaskReopensAndClearsEveryFlag() = runTest {
        val task = completed(OpenSubtaskChoice.COMPLETE_ALL)

        tick(task, "Bread", checked = false)

        assertNull(task.stored().completedAt)
        assertEquals(listOf("Bread:-", "Eggs:x", "Milk:x"), task.items().view())
    }

    @Test
    fun aManualReopenUnticksOnlyWhatTheCompletionChecked() = runTest {
        val task = completed(OpenSubtaskChoice.COMPLETE_ALL)

        assertIs<TaskUpdated>(repository.reopenTask(task.id))

        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view())
    }

    @Test
    fun aReopenAfterKeepOpenUnticksNothing() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view())

        repository.reopenTask(task.id)

        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view())
        assertNull(task.stored().completedAt)
    }

    // A completed parent with open items persists (AC-TA48)

    @Test
    fun itStaysCompletedAcrossACloseAndReopenOfTheDatabase() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        val before = task.raw()

        harness.reopen()

        assertEquals(before, task.raw())
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view())
        assertEquals(listOf(task.id), harness.completedTasks().map { it.id })
        assertEquals(emptyList(), harness.weekTasks(weekOf("2026-12-07")).filter { !it.isCompleted })
    }

    @Test
    fun itStaysCompletedAfterUnrelatedEdits() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        val completedAt = task.stored().completedAt
        var current = task.stored()

        fun draft() = draftOf(current)
        suspend fun saved(change: app.dayflow.task.TaskDraft) {
            current = assertIs<TaskUpdated>(
                repository.editTask(task.id, change.copy(contentMode = app.dayflow.task.TaskContentMode.CHECKLIST, notes = null, checklist = harness.checklistDraftOf(current).checklist), today = harness.clock.today()),
            ).task
            assertEquals(completedAt, task.stored().completedAt)
        }

        saved(draft().copy(title = "Renamed"))
        saved(draft().copy(notes = null, priority = app.dayflow.task.TaskPriority.HIGH))
        saved(draft().copy(dueDate = date("2026-12-10")))
        saved(draft().copy(weekStart = weekOf("2026-12-14"), dueDate = null))

        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view(), "no edit wrote a tick")
        assertNotNull(task.stored().completedAt)
    }

    @Test
    fun aReorderSaveKeepsItCompletedAndWritesNoTick() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        val completedAt = task.stored().completedAt
        val reordered = harness.checklistDraftOf(task).let { it.copy(checklist = it.checklist.reversed()) }

        assertIs<TaskUpdated>(repository.editTask(task.id, reordered, today = harness.clock.today()))

        assertEquals(completedAt, task.stored().completedAt)
        assertEquals(listOf("Milk:-", "Eggs:-", "Bread:x"), task.items().view())
    }

    @Test
    fun savingANewItemIntoAKeepOpenTaskKeepsItCompleted() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        val completedAt = task.stored().completedAt
        val withNew = harness.checklistDraftOf(task).let { it.copy(checklist = it.checklist + checklistDraftItem("Coffee")) }

        assertIs<TaskUpdated>(repository.editTask(task.id, withNew, today = harness.clock.today()))

        assertEquals(completedAt, task.stored().completedAt)
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-", "Coffee:-"), task.items().view())
    }

    @Test
    fun aRecreatedRepositoryOverTheSameFileSeesTheSameState() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)

        val second = TaskRepository(harness.database, harness.clock)

        assertEquals(task.stored().completedAt, checkNotNull(second.getTask(task.id)).completedAt)
        assertIs<TaskUnchanged>(second.completeTask(task.id, null))
    }

    // Checking the remaining items of a completed parent (AC-TA49, AC-TA50)

    @Test
    fun checkingTheRemainingItemsWritesOnlyItemRows() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        val rawBefore = task.raw()
        val historyBefore = harness.completedTasks()
        harness.clock.advanceBy(30.minutes)

        assertIs<ChecklistItemUpdated>(tick(task, "Eggs"))
        assertIs<ChecklistItemUpdated>(tick(task, "Milk"))

        assertEquals(rawBefore, task.raw(), "completed_at and updated_at are unchanged")
        assertEquals(listOf("Bread:x", "Eggs:x", "Milk:x"), task.items().view(), "ticks, never flagged")
        assertEquals(historyBefore.map { it.id }, harness.completedTasks().map { it.id }, "no new History entry")
        assertEquals(task.items().map { it.checkedAt }.distinct().size, 2, "the new ticks carry the current time")
    }

    @Test
    fun checkingTheLastRemainingItemDoesNotRecompleteACompletedTask() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        val completedAt = task.stored().completedAt
        tick(task, "Eggs")
        harness.clock.advanceBy(5.minutes)

        tick(task, "Milk")

        assertEquals(completedAt, task.stored().completedAt)
        assertTrue(task.items().none { it.checkedByCompletion })
    }

    @Test
    fun reminderUntouchedWhenCheckingItems() = runTest {
        val task = harness.create(harness.reminderDraft("2026-12-08T09:00").withChecklist("A", "B"))
        assertEquals(listOf(task.id), repository.reminderCandidates().map { it.id })
        repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
        assertEquals(emptyList(), repository.reminderCandidates().map { it.id }, "a completed task has no reminder to deliver")
        val rawBefore = task.raw()

        tick(task, "A")
        tick(task, "B")

        assertEquals(emptyList(), repository.reminderCandidates().map { it.id })
        assertEquals(rawBefore, task.raw(), "the stored reminder is untouched")
    }

    @Test
    fun acTa50ReopenedAllCheckedCompletesViaCheckbox() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)
        tick(task, "Eggs")
        tick(task, "Milk")

        assertIs<TaskUpdated>(repository.reopenTask(task.id))

        assertNull(task.stored().completedAt)
        assertEquals(listOf("Bread:x", "Eggs:x", "Milk:x"), task.items().view(), "open with every item checked")
        val again = task.items()[0]
        assertIs<ChecklistItemUnchanged>(repository.setChecklistItemChecked(again.id, true), "no tick can auto-complete it")
        assertNull(task.stored().completedAt)
        assertIs<TaskUpdated>(repository.completeTask(task.id, null), "the checkbox completes it with no dialog")
        assertNotNull(task.stored().completedAt)
    }

    // Series are unaffected (AC-TA52)

    @Test
    fun keepOpenOnAnOccurrenceLeavesSeries() = runTest {
        val first = harness.create(
            harness.draft(title = "Shopping", due = "2026-12-04", repeat = RepeatRule.WEEKLY).withChecklist("Bread", "Eggs"),
        )
        val templateBefore = harness.database.rawSeriesChecklistItems()
        val seriesBefore = harness.series()

        repository.completeTask(first.id, OpenSubtaskChoice.KEEP_OPEN)
        harness.prepare("2026-12-05", "2026-12-31")

        assertEquals(templateBefore, harness.database.rawSeriesChecklistItems())
        assertEquals(seriesBefore.map { it.id to it.anchorDate }, harness.series().map { it.id to it.anchorDate })
        val dues = harness.tasks().filter { it.title == "Shopping" }.map { it.dueDate.toString() }.sorted()
        assertEquals(listOf("2026-12-04", "2026-12-11", "2026-12-18", "2026-12-25"), dues)
        val generated = harness.tasks().filter { it.title == "Shopping" && it.id != first.id }
        assertTrue(generated.all { t -> harness.database.rawItemTitles(t.id) == listOf("Bread", "Eggs") })
    }

    // Progress (AC-TA53)

    @Test
    fun progressShowsTheRealCountsOnACompletedParent() = runTest {
        val task = completed(OpenSubtaskChoice.KEEP_OPEN)

        assertEquals(app.dayflow.task.ChecklistProgress(1, 3), harness.completedTasks().single().checklistProgress)
        tick(task, "Eggs")
        assertEquals(app.dayflow.task.ChecklistProgress(2, 3), harness.completedTasks().single().checklistProgress)
    }
}
