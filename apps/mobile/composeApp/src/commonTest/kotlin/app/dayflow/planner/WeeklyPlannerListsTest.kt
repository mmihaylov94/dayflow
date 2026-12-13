package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import androidx.compose.ui.unit.dp
import app.dayflow.data.TaskOperations
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.testing.EnglishWeekRangeFormat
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The planner's side of Lists: the shortcut chip and its Back (AC-57), opening a linked task's editor over Lists
 * (AC-63, plan 003 disposition 4) and revealing a scheduled task in its week (AC-62, "Scheduled in {range}" Show).
 */
class WeeklyPlannerListsTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)

    private val weekTask = testTask("w", title = "Write roadmap", weekStart = nextWeek, notes = "v2", category = TestCategories.WORK_TASKS)
    private val inboxTask = testTask("i", title = "Pay rent", weekStart = null)
    private val otherTask = testTask("o", title = "Other", weekStart = thisWeek)

    private fun TestScope.loadedViewModel(operations: TaskOperations = tasks): WeeklyPlannerViewModel {
        tasks.seed(weekTask, inboxTask, otherTask)
        return WeeklyPlannerViewModel(operations, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail: TaskDetailState get() = assertNotNull(uiState.detail)

    // AC-57: the Lists chip

    @Test
    fun aColdLaunchOpensTheWeeklyPlannerNotLists() = runTest {
        val vm = loadedViewModel()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun openingListsRecordsTheDestinationAndBackReturnsToTheSameWeek() = runTest {
        val vm = loadedViewModel()
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek

        vm.openLists()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        assertEquals(viewed, vm.uiState.selectedWeek, "opening Lists does not move the viewed week")

        vm.navigateBack()

        assertEquals(PlannerDestination.Profile, vm.uiState.destination, "Back from Lists returns to Profile")
        assertEquals(nextWeek, vm.uiState.selectedWeek)

        vm.navigateBack()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(nextWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun listsDoesNotOpenWhileTheEditorIsOpen() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(otherTask)

        vm.openLists()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    // AC-63: the task over Lists (slice B2: its details page, then Edit task)

    @Test
    fun openTaskInPlaceOpensTheDetailsPageOverListsWithoutNavigating() = runTest {
        val vm = loadedViewModel()
        vm.openLists()

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination, "the list stays underneath")
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the viewed week is left alone")
        assertNull(vm.uiState.editor)
        assertEquals(weekTask.id, vm.detail.taskId)
        assertEquals("Write roadmap", vm.detail.task?.title)

        vm.editFromDetail()
        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertEquals("Write roadmap", vm.editor.fields.title)
        assertEquals(TestCategories.WORK_TASKS.id, vm.editor.fields.category)
        assertEquals("v2", vm.editor.fields.notes)
        assertEquals(nextWeek, vm.editor.fields.week)
        assertFalse(vm.editor.hasUnsavedChanges)
        assertNull(vm.uiState.message)
    }

    @Test
    fun anInboxTaskAlsoOpensInPlaceRatherThanShowingTheInbox() = runTest {
        val vm = loadedViewModel()
        vm.openLists()

        vm.openTaskInPlace(inboxTask.id)
        runCurrent()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        assertEquals(inboxTask.id, vm.detail.taskId)
        assertNull(vm.detail.task?.weekStart)
    }

    @Test
    fun closingTheEditorAndTheDetailsPageLeavesTheUserOnLists() = runTest {
        val vm = loadedViewModel()
        vm.openLists()
        vm.openTaskInPlace(weekTask.id)
        runCurrent()
        vm.editFromDetail()

        vm.requestCloseEditor()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(weekTask.id, vm.detail.taskId, "Cancel returns to the details page")

        vm.closeDetail()
        assertNull(vm.uiState.detail)
        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
    }

    @Test
    fun aMissingTaskShowsTheMessageAndOpensNothing() = runTest {
        val vm = loadedViewModel()
        vm.openLists()

        vm.openTaskInPlace(TaskId("gone"))
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.detail)
        assertEquals("This task no longer exists.", PlannerText.messageText(assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message), EnglishWeekRangeFormat))
        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        assertEquals(0, tasks.editCalls + tasks.createCalls + tasks.deleteCalls)
    }

    @Test
    fun aFailedReadOffersRetryWhichOpensTheTaskInPlace() = runTest {
        var failing = true
        val flaky = object : TaskOperations by tasks {
            override suspend fun getTask(id: TaskId): Task? {
                if (failing) throw IllegalStateException("storage down")
                return tasks.getTask(id)
            }
        }
        val vm = loadedViewModel(flaky)
        vm.openLists()

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertNull(vm.uiState.detail)
        val message = assertIs<PlannerMessage.OpenTaskFailed>(vm.uiState.message)
        assertEquals(weekTask.id, message.taskId)
        assertEquals("Retry", PlannerText.messageAction(message))

        failing = false
        vm.onMessageAction(message)
        runCurrent()

        assertEquals(weekTask.id, vm.detail.taskId)
        assertEquals(PlannerDestination.Lists, vm.uiState.destination, "Retry also opens in place, not through the week")
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertNull(vm.uiState.message)
    }

    @Test
    fun theEditorDoesNotOpenIfTheUserLeftListsWhileTheTaskWasRead() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = object : TaskOperations by tasks {
            override suspend fun getTask(id: TaskId): Task? {
                gate.await()
                return tasks.getTask(id)
            }
        }
        val vm = loadedViewModel(slow)
        vm.openLists()

        vm.openTaskInPlace(weekTask.id)
        runCurrent()
        vm.navigateBack()
        gate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.editor, "nothing opens over a screen the request did not come from")
        assertNull(vm.uiState.detail)
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
    }

    @Test
    fun anEditorThatIsAlreadyOpenIsNeitherReplacedNorQuestioned() = runTest {
        val vm = loadedViewModel()
        vm.openLists()
        vm.startEditing(otherTask)
        vm.updateTitle("Half-typed change")
        val before = vm.editor

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertEquals(before, vm.editor)
        assertFalse(vm.editor.isConfirmingDiscard)
    }

    @Test
    fun openingATaskInPlaceChangesNoTask() = runTest {
        val vm = loadedViewModel()
        vm.openLists()
        val before = tasks.tasks

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertEquals(before, tasks.tasks)
        assertEquals(0, tasks.editCalls + tasks.createCalls + tasks.deleteCalls + tasks.completeCalls + tasks.moveCalls)
    }

    // AC-62: Show reveals the scheduled task in its week

    @Test
    fun showTaskInWeekLeavesListsAndRevealsTheTaskUnderItsCategory() = runTest {
        val vm = loadedViewModel()
        vm.toggleCategory(TestCategories.WORK_TASKS.id)
        vm.openLists()

        vm.showTaskInWeek(nextWeek, TestCategories.WORK_TASKS.id, weekTask.id)
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(nextWeek, vm.uiState.selectedWeek)
        assertNull(vm.uiState.recordedExpansion(TestCategories.WORK_TASKS.id), "the category follows its default rule again")
        assertTrue(vm.uiState.isExpanded(TestCategories.WORK_TASKS.id), "the category holding the task is open")
        assertEquals(listOf(weekTask), vm.shownTasks())
        assertEquals(weekTask.id, assertNotNull(vm.uiState.pendingReveal).taskId)
        assertNull(vm.uiState.message)
    }

    // Text and icons

}
