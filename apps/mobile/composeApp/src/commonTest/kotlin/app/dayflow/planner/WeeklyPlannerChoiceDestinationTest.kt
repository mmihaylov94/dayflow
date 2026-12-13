package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Review finding m1: only Weekly and Backlog draw the open-subtasks dialog, so a "needs a choice" answer that arrives
 * after the user has moved to another screen is dropped (nothing was written) instead of staying set but invisible.
 */
class WeeklyPlannerChoiceDestinationTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.vm(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    /** A Weekly checklist task with one of its two items open. */
    private fun openChecklistTask(): Task {
        val task = testTask("c", weekStart = week("2026-12-07"))
        tasks.seedChecklistTask(
            task,
            listOf(
                testChecklistItem("x1", "Bread", checkedAt = Instant.parse("2026-12-08T10:00:00Z")),
                testChecklistItem("x2", "Eggs", position = 1),
            ),
        )
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    @Test
    fun aChoiceAnswerArrivingAwayFromWeeklyAndBacklogIsDroppedAndWritesNothing() = runTest {
        val vm = vm()
        val task = openChecklistTask()
        val gate = CompletableDeferred<Unit>()
        tasks.changeGate = gate

        vm.setCompleted(task, true)
        runCurrent()
        vm.selectTab(PlannerTab.Profile)
        runCurrent()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
        gate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.subtaskChoice, "the Profile page does not draw the dialog")
        assertTrue(task.id !in vm.uiState.pendingCompletion)
        assertNull(tasks.tasks.single().completedAt, "nothing was written")
        assertEquals(listOf(false, true), tasks.checklistOf(task.id).map { it.checkedAt == null })

        // Back on Weekly the checkbox works again and asks as usual.
        tasks.changeGate = null
        vm.selectTab(PlannerTab.Week)
        runCurrent()
        vm.setCompleted(task, true)
        runCurrent()
        assertEquals(SubtaskChoicePrompt(task.id, task.title, open = 1, total = 2), vm.uiState.subtaskChoice)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertNull(vm.uiState.subtaskChoice)
        assertEquals(listOf(null, null, OpenSubtaskChoice.KEEP_OPEN), tasks.completeChoices)
    }

    @Test
    fun aChoiceAnswerArrivingOnBacklogStillOpensTheDialog() = runTest {
        val vm = vm()
        val task = openChecklistTask()
        val gate = CompletableDeferred<Unit>()
        tasks.changeGate = gate

        vm.setCompleted(task, true)
        runCurrent()
        vm.selectTab(PlannerTab.Inbox)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertEquals(SubtaskChoicePrompt(task.id, task.title, open = 1, total = 2), vm.uiState.subtaskChoice)
    }
}
