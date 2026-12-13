package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * "Complete open subtasks too?" at ViewModel level (D-91, AC-TA37 to AC-TA47): the three outcomes from the checkbox and
 * the swipe, on Weekly, the Backlog and the overview, the guards while the prompt shows, and Retry with the chosen action.
 */
class WeeklyPlannerSubtaskChoiceTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")

    private fun TestScope.vm() =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    /** A checklist task whose items are [open] (true: open) in order. */
    private fun checklist(
        id: String,
        vararg open: Boolean,
        week: app.dayflow.task.WeekStart? = thisWeek,
        due: String? = null,
    ): Task {
        val task = testTask(id, title = "Task $id", category = TestCategories.WORK_TASKS, weekStart = week, dueDate = due?.let(LocalDate::parse))
        tasks.seedChecklistTask(
            task,
            open.mapIndexed { i, isOpen -> testChecklistItem("$id-$i", "Item $i", checkedAt = ticked.takeIf { !isOpen }) },
        )
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun items(id: String) = tasks.checklistOf(app.dayflow.task.TaskId(id))

    private fun stored(task: Task) = tasks.tasks.single { it.id == task.id }

    private val WeeklyPlannerViewModel.prompt get() = uiState.subtaskChoice

    // The three outcomes, from the checkbox and from the swipe

    private fun TestScope.outcomes(trigger: (WeeklyPlannerViewModel, Task) -> Unit) {
        // Complete all
        val all = checklist("all", false, true, true)
        // Keep open
        val keep = checklist("keep", false, true, true)
        // Cancel
        val cancel = checklist("cancel", false, true, true)
        val vm = vm()

        trigger(vm, all)
        runCurrent()
        assertEquals(SubtaskChoicePrompt(all.id, all.title, open = 2, total = 3), vm.prompt)
        assertNull(stored(all).completedAt, "nothing is written before the answer")
        assertEquals(listOf<OpenSubtaskChoice?>(null), tasks.completeChoices)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()
        assertNull(vm.prompt)
        assertNotNull(stored(all).completedAt)
        assertEquals(listOf(true, true, true), items("all").map { it.isChecked })
        assertEquals(listOf(false, true, true), items("all").map { it.checkedByCompletion }, "earlier ticks keep their flag state")

        trigger(vm, keep)
        runCurrent()
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertNotNull(stored(keep).completedAt)
        assertEquals(listOf(true, false, false), items("keep").map { it.isChecked }, "no item changes")
        assertEquals(listOf(false, false, false), items("keep").map { it.checkedByCompletion })

        trigger(vm, cancel)
        runCurrent()
        assertNotNull(vm.prompt)
        vm.cancelOpenSubtasks()
        runCurrent()
        assertNull(vm.prompt)
        assertNull(stored(cancel).completedAt)
        assertEquals(listOf(true, false, false), items("cancel").map { it.isChecked })
        assertEquals(listOf(null, OpenSubtaskChoice.COMPLETE_ALL, null, OpenSubtaskChoice.KEEP_OPEN, null), tasks.completeChoices)
    }

    @Test
    fun theCheckboxAsksThenCompletesAllKeepsOpenOrCancels() = runTest {
        outcomes { vm, task -> vm.setCompleted(task, true) }
    }

    @Test
    fun theSwipeAsksThenCompletesAllKeepsOpenOrCancels() = runTest {
        outcomes { vm, task -> vm.toggleCompletionBySwipe(task) }
    }

    @Test
    fun aBacklogTaskAsksToo() = runTest {
        val task = checklist("b", false, true, week = null)
        val vm = vm()

        vm.setCompleted(task, true)
        runCurrent()

        assertEquals(SubtaskChoicePrompt(task.id, task.title, 1, 2), vm.prompt)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()
        assertNotNull(stored(task).completedAt)
    }

    @Test
    fun aPlannedTodayTaskAsksToo() = runTest {
        val task = checklist("t", true, true, due = "2026-12-09")
        val vm = vm()
        assertEquals(listOf(task.id), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday.map { it.id })

        vm.toggleCompletionBySwipe(task)
        runCurrent()

        assertEquals(SubtaskChoicePrompt(task.id, task.title, 2, 2), vm.prompt)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertNotNull(stored(task).completedAt)
        assertEquals(listOf(false, false), items("t").map { it.isChecked })
    }

    @Test
    fun aPastPlannedDayTaskAsksToo() = runTest {
        val task = checklist("o", true, week = thisWeek.previous(), due = "2026-12-03")
        val vm = vm()
        assertEquals(listOf(task.id), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).overdue.map { it.id })

        vm.setCompleted(task, true)
        runCurrent()

        assertNotNull(vm.prompt)
        assertNull(stored(task).completedAt)
    }

    // No prompt without open items (AC-TA41)

    @Test
    fun noPromptWithoutOpenItems() = runTest {
        val notes = testTask("notes", weekStart = thisWeek)
        val empty = checklist("empty")
        val full = checklist("full", false, false)
        tasks.seed(notes)
        val vm = vm()

        listOf(notes, empty, full).forEach { vm.setCompleted(it, true); runCurrent() }

        assertNull(vm.prompt)
        assertEquals(listOf<OpenSubtaskChoice?>(null, null, null), tasks.completeChoices)
        assertTrue(listOf(notes, empty, full).all { stored(it).completedAt != null })
        assertEquals(listOf(true, true), items("full").map { it.isChecked })
        assertEquals(listOf(false, false), items("full").map { it.checkedByCompletion }, "nothing was open to flag")
    }

    @Test
    fun reopeningACompletedTaskNeverAsks() = runTest {
        val task = checklist("r", true, true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()

        vm.setCompleted(stored(task), false)
        runCurrent()

        assertNull(vm.prompt)
        assertNull(stored(task).completedAt)
        assertEquals(listOf(false, false), items("r").map { it.isChecked }, "after Keep open there was nothing to untick")
    }

    // Guards while the prompt shows (AC-TA44)

    @Test
    fun whileThePromptShowsEveryOtherRequestIsIgnored() = runTest {
        val task = checklist("a", true, true)
        val other = checklist("b", true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        assertNotNull(vm.prompt)

        vm.setCompleted(other, true)
        vm.toggleCompletionBySwipe(other)
        vm.setCompleted(task, true)
        vm.requestDelete(other)
        vm.cloneTask(other)
        vm.swipeToWeek(next = true)
        vm.selectTab(PlannerTab.Inbox)
        runCurrent()

        assertEquals(1, tasks.completeCalls, "only the request that opened the prompt reached storage")
        assertNull(vm.uiState.deleteConfirmation)
        assertNull(vm.uiState.editor)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the week does not change")
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(task.id, vm.prompt?.taskId)
    }

    @Test
    fun aDoubleAnswerCompletesOnce() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        tasks.changeGate = CompletableDeferred()

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertTrue(task.id in vm.uiState.pendingCompletion)
        tasks.changeGate?.complete(Unit)
        runCurrent()

        assertEquals(listOf(null, OpenSubtaskChoice.COMPLETE_ALL), tasks.completeChoices)
        assertEquals(listOf(true, true), items("a").map { it.isChecked })
    }

    @Test
    fun anAnswerWithNoPromptIsIgnored() = runTest {
        val task = checklist("a", true)
        val vm = vm()

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        vm.cancelOpenSubtasks()
        runCurrent()

        assertEquals(0, tasks.completeCalls)
        assertNull(stored(task).completedAt)
    }

    @Test
    fun thePromptClearsWhenItsTaskIsNoLongerShown() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        assertNotNull(vm.prompt)

        tasks.deleteTask(task.id)
        runCurrent()

        assertNull(vm.prompt)
        assertEquals(1, tasks.completeCalls)
    }

    @Test
    fun aTaskThatIsNotShownDoesNotOpenAPromptAndIsNotWritten() = runTest {
        val task = checklist("far", true, true, week = thisWeek.next().next())
        val vm = vm()

        vm.setCompleted(task, true)
        runCurrent()

        assertNull(vm.prompt)
        assertNull(stored(task).completedAt)
        assertTrue(task.id !in vm.uiState.pendingCompletion)
    }

    // Retry carries the choice (AC-TA43, M2)

    @Test
    fun aFailedCompleteAllRetriesCompleteAllWithoutAsking() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        tasks.changeFailures.add(RuntimeException("disk"))

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()

        val failed = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(OpenSubtaskChoice.COMPLETE_ALL, failed.choice)
        assertTrue(failed.completed)
        assertNull(stored(task).completedAt)
        vm.onMessageAction(failed)
        runCurrent()

        assertNull(vm.prompt, "the answer is not asked for again")
        assertEquals(listOf(null, OpenSubtaskChoice.COMPLETE_ALL, OpenSubtaskChoice.COMPLETE_ALL), tasks.completeChoices)
        assertNotNull(stored(task).completedAt)
        assertEquals(listOf(true, true), items("a").map { it.isChecked })
    }

    @Test
    fun aFailedKeepOpenRetriesKeepOpen() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        tasks.changeFailures.add(RuntimeException("disk"))
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()

        vm.onMessageAction(assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message))
        runCurrent()

        assertEquals(listOf(null, OpenSubtaskChoice.KEEP_OPEN, OpenSubtaskChoice.KEEP_OPEN), tasks.completeChoices)
        assertNotNull(stored(task).completedAt)
        assertEquals(listOf(false, false), items("a").map { it.isChecked })
    }

    @Test
    fun aFailedRequestMadeWithoutAChoiceRetriesByAskingWhenItemsAreOpen() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        tasks.changeFailures.add(RuntimeException("disk"))
        vm.setCompleted(task, true)
        runCurrent()
        val failed = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertNull(failed.choice)

        vm.onMessageAction(failed)
        runCurrent()

        assertEquals(SubtaskChoicePrompt(task.id, task.title, 2, 2), vm.prompt)
        assertNull(stored(task).completedAt)
    }

    @Test
    fun aFailedRequestWithoutAChoiceRetriesStraightThroughWhenNothingIsOpenAnymore() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        tasks.changeFailures.add(RuntimeException("disk"))
        vm.setCompleted(task, true)
        runCurrent()
        val failed = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        items("a").forEach { tasks.deleteChecklistItem(it.id) }
        assertFalse(stored(task).isCompleted, "removing subtasks never completes the task")

        vm.onMessageAction(failed)
        runCurrent()

        assertNull(vm.prompt, "no open item is left to ask about")
        assertNotNull(stored(task).completedAt)
        assertEquals(listOf<OpenSubtaskChoice?>(null, null), tasks.completeChoices)
    }

    // Automatic rules are unchanged (AC-TA45, AC-TA46)

    @Test
    fun theLastTickOnTheDetailsPageStillCompletesWithoutAPrompt() = runTest {
        val task = checklist("a", false, true)
        val vm = vm()
        vm.openTask(task)
        runCurrent()

        vm.setChecklistItemChecked(items("a")[1].id, true)
        runCurrent()

        assertNull(vm.prompt)
        assertNotNull(stored(task).completedAt)
        assertEquals(listOf(false, true), items("a").map { it.checkedByCompletion }, "the completing tick is flagged")
        assertEquals(0, tasks.completeCalls)
    }

    @Test
    fun anUntickOnACompletedTaskStillReopensAndClearsEveryFlag() = runTest {
        val task = checklist("a", true, true)
        val vm = vm()
        vm.setCompleted(task, true)
        runCurrent()
        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()
        vm.openTask(stored(task))
        runCurrent()

        vm.setChecklistItemChecked(items("a")[0].id, false)
        runCurrent()

        assertNull(stored(task).completedAt)
        assertEquals(listOf(false, false), items("a").map { it.checkedByCompletion })
        assertEquals(listOf(false, true), items("a").map { it.isChecked }, "the other tick stays as the user's own")
    }
}
