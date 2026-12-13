package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.testing.EnglishWeekRangeFormat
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
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    private fun WeeklyPlannerViewModel.shownTask() = shownTasks().single { it.id == task.id }

    /** The Work Tasks header's completed and total counts. */
    private fun WeeklyPlannerViewModel.workTasksCounts(): Pair<Int, Int> =
        uiState.plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category == TestCategories.WORK_TASKS }
            .let { it.completedCount to it.totalCount }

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

    // Swipe to complete

    @Test
    fun swipingAnIncompleteTaskCompletesIt() = runTest {
        val vm = loadedViewModel()

        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertTrue(vm.shownTask().isCompleted)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        assertNull(vm.uiState.message)
    }

    @Test
    fun swipingACompletedTaskReopensIt() = runTest {
        val done = testTask("done", title = "Call bank", weekStart = thisWeek, completedAt = Instant.parse("2026-12-08T09:00:00Z"))
        tasks.seed(done)
        val vm = loadedViewModel()
        val shownDone = vm.shownTasks().single { it.id == done.id }
        assertTrue(shownDone.isCompleted)

        vm.toggleCompletionBySwipe(shownDone)
        runCurrent()

        assertEquals(1, tasks.reopenCalls)
        assertEquals(0, tasks.completeCalls)
        assertFalse(vm.shownTasks().single { it.id == done.id }.isCompleted)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun swipingAStaleIncompleteRowOfACompletedTaskReopensIt() = runTest {
        val vm = loadedViewModel()
        val staleSnapshot = vm.shownTask()
        vm.setCompleted(staleSnapshot, true)
        runCurrent()
        assertEquals(1, tasks.completeCalls)
        assertFalse(staleSnapshot.isCompleted)

        vm.toggleCompletionBySwipe(staleSnapshot)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(1, tasks.reopenCalls)
        assertFalse(vm.shownTask().isCompleted)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun swipingAStaleCompletedRowOfAReopenedTaskCompletesIt() = runTest {
        val vm = loadedViewModel()
        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        val staleSnapshot = vm.shownTask()
        assertTrue(staleSnapshot.isCompleted)
        vm.setCompleted(staleSnapshot, false)
        runCurrent()
        assertFalse(vm.shownTask().isCompleted)

        vm.toggleCompletionBySwipe(staleSnapshot)
        runCurrent()

        assertEquals(2, tasks.completeCalls)
        assertEquals(1, tasks.reopenCalls)
        assertTrue(vm.shownTask().isCompleted)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun swipingTheSameTaskTwiceCompletesThenReopens() = runTest {
        val later = testTask("b", title = "Call venue", weekStart = thisWeek, createdAt = Instant.parse("2026-12-07T09:00:00Z"))
        tasks.seed(later)
        val vm = loadedViewModel()
        assertEquals(listOf(task.id, later.id), vm.shownTasks().map { it.id })
        assertEquals(0 to 2, vm.workTasksCounts())

        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()

        assertEquals(listOf(later.id, task.id), vm.shownTasks().map { it.id })
        assertTrue(vm.shownTask().isCompleted)
        assertEquals(1 to 2, vm.workTasksCounts())

        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()

        assertEquals(listOf(task.id, later.id), vm.shownTasks().map { it.id })
        assertFalse(vm.shownTask().isCompleted)
        assertEquals(0 to 2, vm.workTasksCounts())
        assertEquals(1, tasks.completeCalls)
        assertEquals(1, tasks.reopenCalls)
        assertNull(vm.uiState.message)
    }

    @Test
    fun swipeReopenFailureKeepsTheTaskCompletedAndRetryReopens() = runTest {
        val done = testTask("done", title = "Call bank", weekStart = thisWeek, completedAt = Instant.parse("2026-12-08T09:00:00Z"))
        tasks.seed(done)
        val vm = loadedViewModel()
        tasks.changeFailures += IllegalStateException("disk full")

        vm.toggleCompletionBySwipe(vm.shownTasks().single { it.id == done.id })
        runCurrent()

        val message = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(done.id, message.taskId)
        assertEquals("Call bank", message.title)
        assertFalse(message.completed)
        assertEquals("Couldn't reopen “Call bank”.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals("Retry", PlannerText.messageAction(message))
        assertTrue(vm.shownTasks().single { it.id == done.id }.isCompleted)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        assertEquals(1, tasks.reopenCalls)

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(2, tasks.reopenCalls)
        assertEquals(0, tasks.completeCalls)
        assertFalse(vm.shownTasks().single { it.id == done.id }.isCompleted)
        assertNull(vm.uiState.message)
    }

    @Test
    fun checkboxAndSwipeShareTheInFlightGuard() = runTest {
        val second = testTask("b", title = "Call venue", weekStart = thisWeek)
        tasks.seed(second)
        val vm = loadedViewModel()
        val firstGate = CompletableDeferred<Unit>().also { tasks.changeGate = it }

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()
        firstGate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertTrue(vm.shownTask().isCompleted)

        val secondGate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        val shownSecond = vm.shownTasks().single { it.id == second.id }

        vm.toggleCompletionBySwipe(shownSecond)
        runCurrent()
        vm.setCompleted(shownSecond, false)
        vm.setCompleted(shownSecond, true)
        runCurrent()
        secondGate.complete(Unit)
        runCurrent()

        assertEquals(2, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertTrue(vm.shownTasks().single { it.id == second.id }.isCompleted)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun swipeWhileTheListLagsFollowsTheShownState() = runTest {
        val vm = loadedViewModel()
        tasks.holdEmissions = true

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()
        assertEquals(1, tasks.completeCalls)
        assertTrue(tasks.tasks.single().isCompleted, "storage has completed the task")
        assertFalse(vm.shownTask().isCompleted, "the list has not heard about it yet")
        assertTrue(vm.uiState.pendingCompletion.isEmpty())

        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()

        assertEquals(2, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())

        tasks.holdEmissions = false
        runCurrent()

        assertTrue(vm.shownTask().isCompleted)
    }

    @Test
    fun swipingATaskThatIsNotShownMakesNoCall() = runTest {
        val vm = loadedViewModel()
        val ghost = testTask("ghost", title = "Old task", weekStart = thisWeek)

        vm.toggleCompletionBySwipe(ghost)
        runCurrent()

        assertEquals(0, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun repeatedSwipesWhilePendingSendOneRequest() = runTest {
        val vm = loadedViewModel()
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }

        vm.toggleCompletionBySwipe(vm.shownTask())
        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()
        vm.toggleCompletionBySwipe(vm.shownTask())
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertTrue(vm.shownTask().isCompleted)
    }

    @Test
    fun checkboxReopensATaskCompletedBySwipe() = runTest {
        val vm = loadedViewModel()
        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()

        vm.setCompleted(vm.shownTask(), false)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(1, tasks.reopenCalls)
        assertFalse(vm.shownTask().isCompleted)
    }

    @Test
    fun swipeCompletionFailureShowsRetryableMessageAndKeepsState() = runTest {
        val vm = loadedViewModel()
        tasks.changeFailures += IllegalStateException("disk full")

        vm.toggleCompletionBySwipe(vm.shownTask())
        runCurrent()

        val message = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
        assertEquals("Buy milk", message.title)
        assertTrue(message.completed)
        assertEquals("Retry", PlannerText.messageAction(message))
        assertFalse(vm.shownTask().isCompleted)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(2, tasks.completeCalls)
        assertTrue(vm.shownTask().isCompleted)
        assertNull(vm.uiState.message)
    }

    @Test
    fun taskIsPendingWhileItsCompletionIsPending() = runTest {
        val other = testTask("b", title = "Call venue", weekStart = thisWeek)
        tasks.seed(other)
        val vm = loadedViewModel()
        assertFalse(vm.uiState.isTaskPending(task.id))
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }

        vm.setCompleted(vm.shownTask(), true)
        runCurrent()

        assertTrue(vm.uiState.isTaskPending(task.id))
        assertFalse(vm.uiState.isTaskPending(other.id))

        gate.complete(Unit)
        runCurrent()

        assertFalse(vm.uiState.isTaskPending(task.id))
    }
}
