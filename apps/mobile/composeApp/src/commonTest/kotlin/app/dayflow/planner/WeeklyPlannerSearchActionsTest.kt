package app.dayflow.planner

import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.testing.today
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
 * Row actions on a Search result whose week is not the selected one (V2 section 3, AC-CS52): the planner ViewModel sees the
 * results through `showSearchResults`, so completion, delete, swipe and Clone work for any week and use the latest state.
 */
class WeeklyPlannerSearchActionsTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val farWeek = week("2026-12-28")
    private val tasks = FakeTaskOperations(clock)
    private val preferences = FakePlannerPreferences()
    private val done = Instant.parse("2026-12-08T09:00:00Z")

    private fun TestScope.newViewModel() = WeeklyPlannerViewModel(
        tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), preferences, backgroundScope,
    ).also { runCurrent() }

    private fun stored(task: Task) = tasks.tasks.single { it.id == task.id }

    /** A checklist task in [farWeek] with one open and one ticked item. */
    private fun farChecklist(): Task {
        val task = testTask("far", title = "Far plan", weekStart = farWeek)
        tasks.seedChecklistTask(task, listOf(testChecklistItem("far-0", "Open"), testChecklistItem("far-1", "Ticked", checkedAt = done)))
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun WeeklyPlannerViewModel.searching(vararg shown: Task) {
        openSearch()
        showSearchResults(shown.toList())
    }

    @Test
    fun theCompletionDialogOpensForAResultInANonSelectedWeekAndSurvivesWeekAndBacklogEmissions() = runTest {
        val far = farChecklist()
        val vm = newViewModel()
        vm.searching(far)

        vm.toggleCompletionBySwipe(far)
        runCurrent()
        val prompt = assertNotNull(vm.uiState.subtaskChoice)
        assertEquals(far.id, prompt.taskId)

        // The selected week and the Backlog emit while the dialog shows; neither lists the far task.
        tasks.seed(testTask("near", weekStart = thisWeek), testTask("pile", weekStart = null))
        vm.showNextWeek()
        runCurrent()
        vm.showPreviousWeek()
        runCurrent()
        assertEquals(prompt, vm.uiState.subtaskChoice, "the dialog stays while Search still shows the task")

        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertNull(vm.uiState.subtaskChoice)
        assertNotNull(stored(far).completedAt)
        assertEquals(listOf<OpenSubtaskChoice?>(null, OpenSubtaskChoice.KEEP_OPEN), tasks.completeChoices)
    }

    @Test
    fun theCompletionDialogClosesWhenTheResultsDropItsTask() = runTest {
        val far = farChecklist()
        val vm = newViewModel()
        vm.searching(far)
        vm.toggleCompletionBySwipe(far)
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)

        vm.showSearchResults(emptyList())

        assertNull(vm.uiState.subtaskChoice, "nothing shows the task any more (AC-TA44)")
        assertNull(stored(far).completedAt, "nothing was written")
    }

    @Test
    fun theDialogIsDroppedWhenSearchStopsShowing() = runTest {
        val far = farChecklist()
        val vm = newViewModel()
        vm.searching(far)
        vm.toggleCompletionBySwipe(far)
        runCurrent()

        vm.showSearchResults(null)

        assertNull(vm.uiState.subtaskChoice)
    }

    @Test
    fun deletingAResultAsksThenLocksTheRowUntilTheResultsDropIt() = runTest {
        val far = testTask("far", title = "Far task", weekStart = farWeek)
        tasks.seed(far)
        val vm = newViewModel()
        vm.searching(far)

        vm.requestDelete(far)
        assertEquals("Far task", assertNotNull(vm.uiState.deleteConfirmation).title)
        assertEquals(1, tasks.tasks.size, "nothing is deleted before the confirmation")
        vm.confirmDelete()
        runCurrent()

        assertTrue(tasks.tasks.isEmpty())
        assertTrue(vm.uiState.isTaskPending(far.id), "locked while Search still lists it")
        vm.requestDelete(far)
        assertNull(vm.uiState.deleteConfirmation, "a second delete is refused while pending")

        vm.showSearchResults(emptyList())

        assertFalse(vm.uiState.isTaskPending(far.id), "released only after the results drop it")
    }

    @Test
    fun aCancelledDeleteKeepsTheTask() = runTest {
        val far = testTask("far", weekStart = farWeek)
        tasks.seed(far)
        val vm = newViewModel()
        vm.searching(far)

        vm.requestDelete(far)
        vm.dismissDelete()
        runCurrent()

        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(0, tasks.deleteCalls)
    }

    @Test
    fun aDeleteStillWaitingForStorageStaysPendingEvenWhenResultsDropTheRow() = runTest {
        val far = testTask("far", weekStart = farWeek)
        tasks.seed(far)
        val gate = CompletableDeferred<Unit>()
        tasks.deleteGate = gate
        val vm = newViewModel()
        vm.searching(far)

        vm.requestDelete(far)
        vm.confirmDelete()
        runCurrent()
        vm.showSearchResults(emptyList())
        assertTrue(vm.uiState.isTaskPending(far.id), "a delete in flight is not released by an emission")

        gate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.isTaskPending(far.id))
    }

    @Test
    fun aSwipeUsesTheLatestShownStateNotTheRowSnapshot() = runTest {
        val far = testTask("far", weekStart = farWeek)
        tasks.seed(far)
        val vm = newViewModel()
        vm.searching(far)
        // Another path completes the task and the results refresh; the row the gesture holds is still the old snapshot.
        tasks.completeTask(far.id)
        vm.showSearchResults(listOf(stored(far)))
        val completeCallsBefore = tasks.completeCalls

        vm.toggleCompletionBySwipe(far)
        runCurrent()

        assertNull(stored(far).completedAt, "the swipe reopened: the opposite of the latest shown state")
        assertEquals(1, tasks.reopenCalls)
        assertEquals(completeCallsBefore, tasks.completeCalls)
    }

    @Test
    fun cloneStartsFromTheLatestShownTask() = runTest {
        val far = testTask("far", title = "Old title", weekStart = farWeek)
        tasks.seed(far)
        val vm = newViewModel()
        vm.searching(far)
        val renamed = far.copy(title = "Renamed title")
        tasks.editTask(far.id, TaskDraft(renamed.title, far.categoryId, null, farWeek), today = clock.today())
        vm.showSearchResults(listOf(stored(far)))

        vm.cloneTask(far)
        runCurrent()

        val editor = assertNotNull(vm.uiState.editor)
        assertEquals("Renamed title", editor.fields.title)
        assertEquals(1, tasks.tasks.size, "nothing is written until Save")
    }

    @Test
    fun aResultNoLongerShownIsLeftAloneBySwipe() = runTest {
        val far = testTask("far", weekStart = farWeek)
        tasks.seed(far)
        val vm = newViewModel()
        vm.searching(far)
        vm.showSearchResults(emptyList())

        vm.toggleCompletionBySwipe(far)
        runCurrent()

        assertEquals(0, tasks.completeCalls + tasks.reopenCalls)
    }

    @Test
    fun reopeningAResultWhileShowCompletedIsOffMakesItVisibleInItsWeek() = runTest {
        val finished = testTask("fin", title = "Finished far", weekStart = farWeek, completedAt = done)
        tasks.seed(finished)
        preferences.setShowCompleted(false)
        val vm = newViewModel()
        assertFalse(vm.uiState.showCompleted)
        vm.searching(finished) // an explicit "Completed" search still lists it
        vm.showWeek(farWeek)
        runCurrent()
        assertNull(vm.uiState.plannerRows().rowIndexOf(finished.id), "hidden in its week while Show completed is off")

        vm.toggleCompletionBySwipe(finished)
        runCurrent()

        assertNull(stored(finished).completedAt)
        assertNotNull(vm.uiState.plannerRows().rowIndexOf(finished.id), "once reopened it is an unfinished row, so it shows")
        assertFalse(vm.uiState.showCompleted, "the preference is unchanged")
        assertTrue(preferences.showCompletedWrites.isEmpty() || preferences.showCompletedWrites == listOf(false))
    }

    @Test
    fun theCheckboxPathCompletesAResultInAnotherWeek() = runTest {
        val far = testTask("far", weekStart = farWeek)
        tasks.seed(far)
        val vm = newViewModel()
        vm.searching(far)

        vm.setCompleted(far, true)
        runCurrent()

        assertNotNull(stored(far).completedAt)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the planner's week did not move")
    }
}
