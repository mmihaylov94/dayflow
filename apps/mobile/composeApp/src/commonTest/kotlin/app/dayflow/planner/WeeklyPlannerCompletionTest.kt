package app.dayflow.planner

import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

class WeeklyPlannerCompletionTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val task = testTask("a", title = "Buy milk", weekStart = thisWeek)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel {
        tasks.seed(task)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }
    }

    private fun WeeklyPlannerViewModel.shownTask() = shownTasks().single { it.id == task.id }

    @Test
    fun completingShowsStoredCompletion() = runTest {
        val vm = loadedViewModel()

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()

        assertTrue(vm.shownTask().isCompleted)
        assertEquals(1, tasks.completeCalls)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        assertNull(vm.uiState.message)
    }

    @Test
    fun reopeningClearsCompletion() = runTest {
        val vm = loadedViewModel()
        vm.setCompleted(vm.shownTask(), true)
        runCurrent()

        vm.setCompleted(vm.shownTask(), false)
        runCurrent()

        assertFalse(vm.shownTask().isCompleted)
        assertEquals(1, tasks.reopenCalls)
    }

    @Test
    fun completionIsNotShownBeforeStorageConfirms() = runTest {
        val vm = loadedViewModel()
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        assertFalse(vm.shownTask().isCompleted)
        assertEquals(setOf(task.id), vm.uiState.pendingCompletion)

        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.shownTask().isCompleted)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun repeatedTogglesWhilePendingSendOneRequest() = runTest {
        val vm = loadedViewModel()
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }

        vm.setCompleted(vm.shownTask(), true)
        vm.setCompleted(vm.shownTask(), true)
        vm.setCompleted(vm.shownTask(), false)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertTrue(vm.shownTask().isCompleted)
    }

    @Test
    fun completionFailureShowsRetryableMessageAndKeepsState() = runTest {
        val vm = loadedViewModel()
        tasks.changeFailures += IllegalStateException("disk full")

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()

        val message = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
        assertEquals("Buy milk", message.title)
        assertTrue(message.completed)
        assertEquals("Retry", PlannerText.messageAction(message))
        assertFalse(vm.shownTask().isCompleted)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun retryActionRepeatsTheOperation() = runTest {
        val vm = loadedViewModel()
        tasks.changeFailures += IllegalStateException("disk full")
        vm.setCompleted(vm.shownTask(), true)
        runCurrent()

        vm.onMessageAction(vm.uiState.message!!)
        assertNull(vm.uiState.message)
        runCurrent()

        assertEquals(2, tasks.completeCalls)
        assertTrue(vm.shownTask().isCompleted)
        assertNull(vm.uiState.message)
    }

    @Test
    fun missingTaskShowsMessage() = runTest {
        val vm = loadedViewModel()
        val ghost = testTask("ghost", title = "Old task", weekStart = thisWeek)

        vm.setCompleted(ghost, true)
        runCurrent()

        val message = assertIs<PlannerMessage.TaskMissing>(vm.uiState.message)
        assertEquals("Old task", message.title)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun messageShownDoesNotClearNewerMessage() = runTest {
        val other = testTask("b", title = "Call venue", weekStart = thisWeek)
        tasks.seed(other)
        val vm = loadedViewModel()
        tasks.changeFailures += IllegalStateException("first")
        tasks.changeFailures += IllegalStateException("second")

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        val first = vm.uiState.message!!
        vm.setCompleted(other, true)
        runCurrent()
        val second = vm.uiState.message!!

        vm.onMessageShown(first)
        assertEquals(second, vm.uiState.message)
        vm.onMessageAction(first)
        runCurrent()
        assertEquals(second, vm.uiState.message)
        assertEquals(2, tasks.completeCalls)

        vm.onMessageShown(second)
        assertNull(vm.uiState.message)
    }

    @Test
    fun repeatedIdenticalFailureIsReportedAgain() = runTest {
        val vm = loadedViewModel()
        tasks.changeFailures += IllegalStateException("first")
        tasks.changeFailures += IllegalStateException("second")

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        val first = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        val second = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)

        assertNotEquals(first.id, second.id)
        assertEquals(first.copy(id = second.id), second)

        vm.onMessageShown(first)
        assertEquals(second, vm.uiState.message)
        vm.onMessageShown(second)
        assertNull(vm.uiState.message)
    }
}
