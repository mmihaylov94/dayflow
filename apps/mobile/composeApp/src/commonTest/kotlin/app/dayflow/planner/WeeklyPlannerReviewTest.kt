package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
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

/** The review of unfinished tasks from earlier weeks (AC-39 to AC-41). */
class WeeklyPlannerReviewTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val lastWeek = thisWeek.previous()
    private val olderWeek = lastWeek.previous()
    private val tasks = FakeTaskOperations(clock)

    private val older = testTask("older", weekStart = olderWeek)
    private val last1 = testTask("last1", weekStart = lastWeek)
    private val last2 = testTask("last2", weekStart = lastWeek)

    private fun TestScope.loadedViewModel(vararg seeded: Task = arrayOf(older, last1, last2)): WeeklyPlannerViewModel {
        tasks.seed(*seeded)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    private fun WeeklyPlannerViewModel.selection(): Set<String> = uiState.reviewSelection.mapTo(mutableSetOf()) { it.value }

    private fun noWrites() {
        assertEquals(0, tasks.createCalls)
        assertEquals(0, tasks.editCalls)
        assertEquals(0, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertEquals(0, tasks.deleteCalls)
        assertEquals(0, tasks.moveCalls)
    }

    // AC-39: the list

    @Test
    fun theReviewListsUnfinishedTasksOfEarlierWeeksOldestWeekFirstWithNothingSelected() = runTest {
        val thisWeeks = testTask("now", weekStart = thisWeek)
        val finished = testTask("done", weekStart = lastWeek, completedAt = Instant.parse("2026-12-02T10:00:00Z"))
        val inbox = testTask("inbox", weekStart = null)
        val vm = loadedViewModel(older, last1, last2, thisWeeks, finished, inbox)

        vm.openReview()

        assertEquals(PlannerDestination.Review, vm.uiState.destination)
        val rows = reviewRows(vm.uiState.review.loadedTasks, vm.uiState.reviewSelection)
        assertEquals(
            listOf(
                ReviewRow.WeekHeader(olderWeek, 1),
                ReviewRow.Item(older, false),
                ReviewRow.WeekHeader(lastWeek, 2),
                ReviewRow.Item(last1, false),
                ReviewRow.Item(last2, false),
            ),
            rows,
        )
        assertTrue(vm.uiState.reviewSelection.isEmpty())
    }

    @Test
    fun withNothingToReviewTheReviewOpensEmpty() = runTest {
        val vm = loadedViewModel(testTask("now", weekStart = thisWeek))

        vm.openReview()

        assertEquals(PlannerDestination.Review, vm.uiState.destination)
        assertEquals(emptyList(), vm.uiState.review.loadedTasks)
    }

    // AC-40: opening, selecting, clearing and Back write nothing

    @Test
    fun openingSelectingClearingAndGoingBackWriteAndGenerateNothing() = runTest {
        val vm = loadedViewModel()
        val prepared = tasks.preparedRequests.toList()

        vm.openReview()
        vm.toggleReviewSelection(last1)
        vm.selectAllReview()
        vm.clearReviewSelection()
        vm.toggleReviewSelection(older)
        vm.navigateBack()
        runCurrent()

        noWrites()
        assertEquals(prepared, tasks.preparedRequests, "the review generates no occurrences")
        assertEquals(listOf(older, last1, last2).toSet(), tasks.tasks.toSet())
        assertEquals(PlannerDestination.Profile, vm.uiState.destination, "Back from Review returns to Profile")
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun tappingARowTogglesItsSelection() = runTest {
        val vm = loadedViewModel()
        vm.openReview()

        vm.toggleReviewSelection(last1)
        assertEquals(setOf("last1"), vm.selection())
        vm.toggleReviewSelection(older)
        assertEquals(setOf("last1", "older"), vm.selection())
        val selectedRows = reviewRows(vm.uiState.review.loadedTasks, vm.uiState.reviewSelection)
            .filterIsInstance<ReviewRow.Item>().filter { it.isSelected }.map { it.task.id.value }
        assertEquals(setOf("last1", "older"), selectedRows.toSet())

        vm.toggleReviewSelection(last1)
        assertEquals(setOf("older"), vm.selection())
    }

    @Test
    fun selectAllAndClearAffectOnlyTheSelection() = runTest {
        val vm = loadedViewModel()
        vm.openReview()

        vm.selectAllReview()
        assertEquals(setOf("older", "last1", "last2"), vm.selection())
        assertEquals("Move 3 to…", PlannerText.moveSelected(vm.uiState.reviewSelection.size))

        vm.clearReviewSelection()
        assertTrue(vm.uiState.reviewSelection.isEmpty())
        assertEquals("Move to…", PlannerText.moveSelected(0))
        noWrites()
    }

    @Test
    fun aTaskNotInTheReviewCannotBeSelectedAndSelectionOutsideTheReviewIsIgnored() = runTest {
        val outsider = testTask("outsider", weekStart = thisWeek)
        val vm = loadedViewModel()

        vm.toggleReviewSelection(last1) // still on the week screen
        vm.selectAllReview()
        assertTrue(vm.uiState.reviewSelection.isEmpty())

        vm.openReview()
        vm.toggleReviewSelection(outsider)
        assertTrue(vm.uiState.reviewSelection.isEmpty())
    }

    @Test
    fun leavingTheReviewClearsTheSelectionAndOpeningItAgainStartsEmpty() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.selectAllReview()

        vm.navigateBack()
        assertTrue(vm.uiState.reviewSelection.isEmpty())
        vm.openReview()

        assertTrue(vm.uiState.reviewSelection.isEmpty())
    }

    @Test
    fun aTaskThatLeavesTheReviewLeavesTheSelection() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.selectAllReview()

        tasks.completeTask(last1.id)
        runCurrent()

        assertEquals(setOf("older", "last2"), vm.selection())
    }

    @Test
    fun theMoveChooserNeedsASelectionAndOpensOnTheCurrentWeek() = runTest {
        val vm = loadedViewModel()
        vm.openReview()

        vm.openMoveChooser()
        assertNull(vm.uiState.weekChooser)

        vm.toggleReviewSelection(last2)
        vm.toggleReviewSelection(older)
        vm.openMoveChooser()

        assertEquals(WeekChooserState(setOf(last2.id, older.id), thisWeek), vm.uiState.weekChooser)
        noWrites()

        vm.toggleReviewSelection(last1)
        vm.clearReviewSelection()
        vm.selectAllReview()
        assertEquals(setOf("last2", "older"), vm.selection(), "the selection is frozen while the chooser shows")

        vm.dismissWeekChooser()
        assertNull(vm.uiState.weekChooser)
        noWrites()
        assertEquals(setOf("last2", "older"), vm.selection())
    }

    // AC-41: Move

    @Test
    fun moveMakesOneCallForTheSelectionAndOffersShow() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(older)
        vm.toggleReviewSelection(last1)
        vm.openMoveChooser()
        vm.moveChooserToNextWeek()

        vm.confirmMove()
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        assertEquals(setOf(older.id, last1.id), tasks.moveRequests.single().first)
        assertEquals(thisWeek.next(), tasks.moveRequests.single().second)
        assertNull(vm.uiState.weekChooser)
        assertEquals(setOf("last2"), vm.uiState.review.loadedTasks.mapTo(mutableSetOf()) { it.id.value })
        assertTrue(vm.uiState.reviewSelection.isEmpty())
        val message = assertIs<PlannerMessage.MovedTasks>(vm.uiState.message)
        assertEquals(2, message.count)
        assertEquals("Moved 2 tasks to ${EnglishWeekRangeFormat.format(thisWeek.next())}", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals("Show", PlannerText.messageAction(message))
        assertEquals(thisWeek.next(), tasks.tasks.single { it.id == older.id }.weekStart)
        assertEquals(PlannerDestination.Review, vm.uiState.destination)
    }

    @Test
    fun movingOneTaskUsesTheSingularAndKeepsTheOtherSelection() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(last1)
        vm.openMoveChooser()

        vm.confirmMove()
        runCurrent()

        assertEquals("Moved 1 task to ${EnglishWeekRangeFormat.format(thisWeek)}", PlannerText.messageText(assertNotNull(vm.uiState.message), EnglishWeekRangeFormat))
        assertEquals(thisWeek, tasks.tasks.single { it.id == last1.id }.weekStart)
    }

    @Test
    fun showOpensTheWeekTheTasksWereMovedTo() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(last1)
        vm.openMoveChooser()
        vm.moveChooserToNextWeek()
        vm.confirmMove()
        runCurrent()

        vm.onMessageAction(assertNotNull(vm.uiState.message))
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(listOf(last1.id), vm.shownTasks().map { it.id })
    }

    @Test
    fun aDoubleTapOnMoveMakesOneCallAndTheChooserIgnoresInputWhileMoving() = runTest {
        val gate = CompletableDeferred<Unit>()
        tasks.moveGate = gate
        val vm = loadedViewModel()
        vm.openReview()
        vm.selectAllReview()
        vm.openMoveChooser()

        vm.confirmMove()
        vm.confirmMove()
        runCurrent()
        vm.moveChooserToNextWeek()
        vm.selectChooserWeek(olderWeek)
        vm.dismissWeekChooser()
        vm.confirmMove()
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        val chooser = assertNotNull(vm.uiState.weekChooser)
        assertTrue(chooser.isMoving)
        assertEquals(thisWeek, chooser.week)

        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        assertNull(vm.uiState.weekChooser)
        assertEquals(3, assertIs<PlannerMessage.MovedTasks>(vm.uiState.message).count)
        assertTrue(vm.uiState.review.loadedTasks.isEmpty())
    }

    @Test
    fun aFailedMoveClosesTheChooserKeepsTheSelectionAndRetryMovesAgain() = runTest {
        tasks.moveFailures.add(IllegalStateException("disk full"))
        val vm = loadedViewModel()
        vm.openReview()
        vm.selectAllReview()
        vm.openMoveChooser()

        vm.confirmMove()
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        assertNull(vm.uiState.weekChooser)
        assertEquals(setOf("older", "last1", "last2"), vm.selection())
        val failed = assertIs<PlannerMessage.MoveFailed>(vm.uiState.message)
        assertEquals("Couldn't move the tasks.", PlannerText.messageText(failed, EnglishWeekRangeFormat))
        assertEquals("Retry", PlannerText.messageAction(failed))
        assertEquals(3, vm.uiState.review.loadedTasks.size, "nothing moved")

        vm.onMessageAction(failed)
        runCurrent()

        assertEquals(2, tasks.moveCalls)
        assertEquals(tasks.moveRequests[0], tasks.moveRequests[1], "Retry repeats the same ids and week")
        assertEquals(3, assertIs<PlannerMessage.MovedTasks>(vm.uiState.message).count)
        assertTrue(vm.uiState.review.loadedTasks.isEmpty())
    }

    @Test
    fun aFailedSingleMoveSaysTheTask() = runTest {
        tasks.moveFailures.add(IllegalStateException("disk full"))
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(last1)
        vm.openMoveChooser()

        vm.confirmMove()
        runCurrent()

        assertEquals("Couldn't move the task.", PlannerText.messageText(assertNotNull(vm.uiState.message), EnglishWeekRangeFormat))
    }

    @Test
    fun retryWhileAMoveIsStillWaitingStartsNoSecondMove() = runTest {
        tasks.moveFailures.add(IllegalStateException("disk full"))
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(last1)
        vm.openMoveChooser()
        vm.confirmMove()
        runCurrent()
        val failed = assertNotNull(vm.uiState.message)
        val gate = CompletableDeferred<Unit>()
        tasks.moveGate = gate

        vm.onMessageAction(failed)
        runCurrent()
        // The retry is in flight; a second tap on a (re-offered) Retry must not start another move.
        vm.onMessageAction(failed)
        runCurrent()
        assertEquals(2, tasks.moveCalls)

        gate.complete(Unit)
        runCurrent()
        assertEquals(2, tasks.moveCalls)
        assertEquals(thisWeek, tasks.tasks.single { it.id == last1.id }.weekStart)
    }

    @Test
    fun tasksDeletedBeforeTheMoveAreReportedAsGoneWithoutShow() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.selectAllReview()
        vm.openMoveChooser()
        // Everything selected disappears while the chooser is open.
        tasks.deleteTask(older.id)
        tasks.deleteTask(last1.id)
        tasks.deleteTask(last2.id)
        runCurrent()

        vm.confirmMove()
        runCurrent()

        val message = assertIs<PlannerMessage.MovedTasks>(vm.uiState.message)
        assertEquals(0, message.count)
        assertEquals("Those tasks no longer exist.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertNull(PlannerText.messageAction(message))
        assertNull(vm.uiState.weekChooser)
    }

    @Test
    fun theMovedIdsAreTheSameTasksWithTheirFieldsIntact() = runTest {
        // A grandfathered row (due date in the destination week), so the move needs no deadline choice.
        val rich = testTask(
            "rich",
            weekStart = lastWeek,
            notes = "keep me",
            dueDate = kotlinx.datetime.LocalDate.parse("2026-12-09"),
            reminderAt = kotlinx.datetime.LocalDateTime.parse("2026-12-20T09:00"),
        )
        val vm = loadedViewModel(rich)
        vm.openReview()
        vm.toggleReviewSelection(rich)
        vm.openMoveChooser()

        vm.confirmMove()
        runCurrent()

        val moved = tasks.tasks.single()
        assertEquals(TaskId("rich"), moved.id)
        assertEquals(rich.copy(weekStart = thisWeek, updatedAt = moved.updatedAt), moved)
    }

    // R1-8: "Moved N" counts only tasks whose week changed

    @Test
    fun movedCountsOnlyTasksWhoseWeekChanged() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(older)
        vm.toggleReviewSelection(last1)
        vm.openMoveChooser()
        vm.selectChooserWeek(lastWeek) // last1 is already there; older moves.

        vm.confirmMove()
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        val message = assertIs<PlannerMessage.MovedTasks>(vm.uiState.message)
        assertEquals(1, message.count)
        assertEquals("Moved 1 task to ${EnglishWeekRangeFormat.format(lastWeek)}", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals(lastWeek, tasks.tasks.single { it.id == older.id }.weekStart)
        assertNull(vm.uiState.weekChooser)
        assertTrue(vm.uiState.reviewSelection.isEmpty())
    }

    @Test
    fun movingOnlyTasksAlreadyInTheWeekShowsNoMovedMessage() = runTest {
        val vm = loadedViewModel()
        vm.openReview()
        vm.toggleReviewSelection(last1)
        vm.toggleReviewSelection(last2)
        vm.openMoveChooser()
        vm.selectChooserWeek(lastWeek)

        vm.confirmMove()
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        assertNull(vm.uiState.message, "nothing changed week, so nothing is reported as moved")
        assertNull(vm.uiState.weekChooser)
        assertTrue(vm.uiState.reviewSelection.isEmpty())
        assertEquals(lastWeek, tasks.tasks.single { it.id == last1.id }.weekStart)
    }
}
