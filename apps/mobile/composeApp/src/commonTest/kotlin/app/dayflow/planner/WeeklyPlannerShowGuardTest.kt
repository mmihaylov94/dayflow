package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/** "Show" never navigates while an editor is open (AC-104): the week, the tab and the editor stay as they are. */
class WeeklyPlannerShowGuardTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)
    private val target = testTask("target", weekStart = nextWeek, category = TestCategories.FITNESS)
    private val other = testTask("other", weekStart = thisWeek)

    private fun TestScope.vm(): WeeklyPlannerViewModel {
        tasks.seed(target, other)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    @Test
    fun showTaskInWeekIsIgnoredWhileAnEditorIsOpen() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Inbox)
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.showTaskInWeek(nextWeek, TestCategories.FITNESS.id, target.id)
        runCurrent()

        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertNotNull(vm.uiState.editor)
        assertNull(vm.uiState.pendingReveal)
    }

    @Test
    fun showTaskInWeekWithNoEditorOpensTheWeekAndRevealsTheTask() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Inbox)

        vm.showTaskInWeek(nextWeek, TestCategories.FITNESS.id, target.id)
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(nextWeek, vm.uiState.selectedWeek)
        assertEquals(target.id, vm.uiState.pendingReveal?.taskId)
    }

    @Test
    fun aSavedToWeekMessagesShowIsIgnoredWhileAnEditorIsOpenAndTheMessageIsConsumed() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("New")
        vm.moveEditorToNextWeek()
        vm.save()
        runCurrent()
        val message = assertNotNull(vm.uiState.message as? PlannerMessage.SavedToWeek)
        vm.startEditing(other)

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek, "Show did not navigate under the editor")
        assertNotNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
    }

    @Test
    fun aMovedTasksMessagesShowIsIgnoredWhileAnEditorIsOpen() = runTest {
        val vm = vm()
        vm.openReview()
        val old = testTask("old", weekStart = thisWeek.previous())
        tasks.seed(old)
        runCurrent()
        vm.toggleReviewSelection(old)
        vm.openMoveChooser()
        vm.moveChooserToNextWeek()
        vm.confirmMove()
        runCurrent()
        val message = assertNotNull(vm.uiState.message as? PlannerMessage.MovedTasks)
        vm.startEditing(other)

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(PlannerDestination.Review, vm.uiState.destination)
        assertNotNull(vm.uiState.editor)
    }

    @Test
    fun openingATaskInPlaceIsIgnoredWhileAnEditorIsOpen() = runTest {
        val vm = vm()
        vm.startEditing(other)

        vm.openTaskInPlace(target.id)
        runCurrent()

        assertEquals(other.id.value, (vm.uiState.editor?.target as? EditorTarget.Existing)?.id?.value)
    }
}
