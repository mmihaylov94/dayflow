package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * A task's details page (AC-TF13, AC-TF14, AC-TF15, AC-TF15a; slice B2): a row tap on Weekly, the Inbox or the history
 * opens it over its origin; Edit task opens the editor with no focus; Save returns to the updated page (a moved week
 * offers "Saved to…" with Show); Cancel returns to it unchanged; Back returns to the origin on the same week.
 */
class WeeklyPlannerTaskDetailTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val weekTask = testTask("w", title = "Water plants", weekStart = thisWeek, notes = "Back garden")
    private val inboxTask = testTask("i", title = "Pay rent", weekStart = null)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel {
        tasks.seed(weekTask, inboxTask)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail: TaskDetailState get() = assertNotNull(uiState.detail)

    @Test
    fun aRowTapOpensTheDetailsPageAndBackReturnsToTheSameWeek() = runTest {
        val vm = loadedViewModel()

        vm.openTask(weekTask)

        assertNull(vm.uiState.editor)
        assertEquals(weekTask, vm.detail.task)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        vm.closeDetail()
        assertNull(vm.uiState.detail)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun theInboxAndTheHistoryStayTheOrigin() = runTest {
        val vm = loadedViewModel()
        vm.selectTab(PlannerTab.Inbox)
        vm.openTask(inboxTask)
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        vm.closeDetail()
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)

        vm.selectTab(PlannerTab.Profile)
        vm.openHistory()
        vm.openTask(weekTask)
        assertEquals(PlannerDestination.History, vm.uiState.destination)
        vm.closeDetail()
        assertEquals(PlannerDestination.History, vm.uiState.destination)
    }

    @Test
    fun whileTheDetailsPageShowsOtherEntriesAreIgnored() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)

        vm.openTask(inboxTask)
        vm.startNewTask(Category.FITNESS)
        vm.openCategoryChooser()
        vm.openWeekPicker()

        assertEquals(weekTask.id, vm.detail.taskId)
        assertNull(vm.uiState.editor)
        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertNull(vm.uiState.weekPicker)
    }

    @Test
    fun editTaskOpensTheEditorWithNoFocusAndMoreCollapsed() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)

        vm.editFromDetail()

        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertTrue(vm.editor.fromDetail)
        assertFalse(vm.editor.requestsTitleFocus, "AC-TF14: no focus, keyboard closed")
        assertNull(vm.editor.focusRequest)
        assertFalse(vm.editor.moreExpanded)
        assertFalse(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun saveReturnsToTheUpdatedDetailsPage() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)
        vm.editFromDetail()
        vm.updateTitle("Water the plants")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("Water the plants", vm.detail.task?.title)
        assertNull(vm.uiState.message, "no Saved message when the week did not change")
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun aMovedWeekReturnsToTheDetailsPageWithSavedToAndShow() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)
        vm.editFromDetail()
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        assertEquals(thisWeek.next(), vm.detail.task?.weekStart, "AC-TF15a: the page shows the task where it now is")
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(thisWeek.next(), message.week)
        vm.closeDetail()
        assertEquals(thisWeek, vm.uiState.selectedWeek, "Back returns to the origin on its week")
    }

    @Test
    fun movingToTheInboxFromTheDetailsPageOffersSavedToInbox() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)
        vm.editFromDetail()
        vm.openEditorWeekPicker()
        vm.moveEditorToInbox()

        vm.save()
        runCurrent()

        assertNull(vm.detail.task?.weekStart)
        assertIs<PlannerMessage.SavedToInbox>(vm.uiState.message)
    }

    @Test
    fun cancelReturnsToTheUnchangedDetailsPage() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)
        vm.editFromDetail()
        vm.updateTitle("Changed")

        vm.requestCloseEditor()
        vm.confirmDiscard()

        assertNull(vm.uiState.editor)
        assertEquals(weekTask, vm.detail.task)
        assertEquals(0, tasks.editCalls)
    }

    @Test
    fun aTaskDeletedMeanwhileShowsAsMissingOnTheDetailsPage() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)
        vm.editFromDetail()
        tasks.deleteTask(weekTask.id)
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertEquals(SaveFailure.TASK_MISSING, vm.editor.failure)
        assertTrue(vm.detail.isMissing)
    }

    @Test
    fun aCompletionElsewhereRefreshesTheDetailsPage() = runTest {
        val vm = loadedViewModel()
        vm.openTask(weekTask)

        tasks.completeTask(weekTask.id)
        runCurrent()

        assertNotNull(vm.detail.task?.completedAt)
    }

    @Test
    fun aNewTaskAsksForTitleFocusOnceAndAnEditDoesNot() = runTest {
        val vm = loadedViewModel()
        vm.openCategoryChooser()
        vm.chooseCategory(Category.FITNESS)
        assertTrue(vm.editor.requestsTitleFocus, "FAB then a category: Title focused with the keyboard")
        vm.acknowledgeTitleFocus()
        assertFalse(vm.editor.requestsTitleFocus)
        vm.requestCloseEditor()

        vm.startNewTask(Category.SHOPPING)
        assertTrue(vm.editor.requestsTitleFocus, "a category's plus")
        vm.requestCloseEditor()

        vm.startEditing(weekTask)
        assertFalse(vm.editor.requestsTitleFocus)
    }
}
