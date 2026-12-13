package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** When the ViewModel asks storage to generate recurring occurrences, and the midnight timer (F-3, F-4, F-6, AC-25). */
class WeeklyPlannerGenerationTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private var zone: TimeZone = TimeZone.UTC

    private fun TestScope.viewModel() = WeeklyPlannerViewModel(tasks, clock, { zone }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)

    private fun date(text: String) = LocalDate.parse(text)

    private fun requests(vararg pairs: Pair<String, String>) = pairs.map { (today, through) -> date(today) to date(through) }

    private fun series(id: String, on: String, until: String? = null) =
        Occurrence(SeriesId(id), date(on), RepeatRule.WEEKLY, until?.let(::date))

    // Triggers

    @Test
    fun startUpPreparesThroughTheEndOfNextWeek() = runTest {
        viewModel()
        runCurrent()

        assertEquals(requests("2026-12-09" to "2026-12-20"), tasks.preparedRequests)
    }

    @Test
    fun everyWeekSelectionPreparesThroughTheSelectedWeekIncludingTheSameWeekAgain() = runTest {
        val vm = viewModel()
        runCurrent()

        vm.showNextWeek()
        vm.showWeek(week("2027-03-01"))
        vm.showCurrentWeek()
        vm.showCurrentWeek()
        runCurrent()

        assertEquals(
            requests(
                "2026-12-09" to "2026-12-20",
                "2026-12-09" to "2026-12-20",
                "2026-12-09" to "2027-03-07",
                "2026-12-09" to "2026-12-20",
                "2026-12-09" to "2026-12-20",
            ),
            tasks.preparedRequests,
        )
    }

    @Test
    fun aFarFutureWeekIsCappedAtTheHorizon() = runTest {
        val vm = viewModel()
        runCurrent()

        vm.showWeek(week("2035-06-04"))
        runCurrent()

        assertEquals(date("2027-12-10"), tasks.preparedRequests.last().second)
    }

    // F-3: after a successful recurring save only

    @Test
    fun savingANewRecurringTaskPreparesOnceAfterTheSave() = runTest {
        val vm = viewModel()
        runCurrent()
        val before = tasks.preparedRequests.size

        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        vm.setDueToday()
        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.save()
        assertEquals(before, tasks.preparedRequests.size, "nothing is prepared before storage confirms")
        runCurrent()

        assertEquals(1, tasks.createCalls)
        assertEquals(before + 1, tasks.preparedRequests.size)
        assertEquals(date("2026-12-09") to date("2026-12-20"), tasks.preparedRequests.last())
    }

    @Test
    fun savingATaskThatDoesNotRepeatPreparesNothing() = runTest {
        val vm = viewModel()
        runCurrent()
        val before = tasks.preparedRequests.size

        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        vm.setDueToday()
        vm.save()
        runCurrent()

        assertEquals(1, tasks.createCalls)
        assertEquals(before, tasks.preparedRequests.size)
    }

    @Test
    fun splittingASeriesPreparesButStoppingItDoesNot() = runTest {
        tasks.seed(
            testTask("a", weekStart = thisWeek, dueDate = date("2026-12-09"), occurrence = series("s1", "2026-12-09")),
            testTask("b", weekStart = thisWeek, dueDate = date("2026-12-10"), occurrence = series("s2", "2026-12-10")),
        )
        val vm = viewModel()
        runCurrent()
        val before = tasks.preparedRequests.size

        vm.startEditing(vm.shownTasks().first { it.id.value == "a" })
        vm.updateTitle("Renamed")
        vm.save()
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertEquals(before + 1, tasks.preparedRequests.size, "a split repeats after the saved row")

        vm.startEditing(vm.shownTasks().first { it.id.value == "b" })
        vm.selectRepeat(null)
        vm.save()
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertEquals(before + 1, tasks.preparedRequests.size, "a stopped series no longer repeats")
    }

    @Test
    fun aFailedSaveDoesNotPrepare() = runTest {
        tasks.saveFailures += IllegalStateException("disk")
        val vm = viewModel()
        runCurrent()
        val before = tasks.preparedRequests.size

        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        vm.setDueToday()
        vm.selectRepeat(RepeatRule.DAILY)
        vm.save()
        runCurrent()

        assertEquals(SaveFailure.STORAGE_ERROR, vm.uiState.editor?.failure)
        assertEquals(before, tasks.preparedRequests.size)
    }

    // F-4: failures and slow generation never block loading

    @Test
    fun aFailingPrepareStillLoadsTheWeekAndTheDueOverviewAndTheNextTriggerTriesAgain() = runTest {
        tasks.prepareFailures += IllegalStateException("storage")
        tasks.seed(
            testTask("w", weekStart = thisWeek),
            testTask("d", weekStart = thisWeek.next(), dueDate = date("2026-12-09")),
        )
        val vm = viewModel()
        runCurrent()

        assertEquals(listOf("w"), vm.shownTasks().map { it.id.value })
        assertEquals(listOf("d"), (vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.map { it.id.value })
        assertEquals(1, tasks.preparedRequests.size)

        vm.showNextWeek()
        runCurrent()

        assertEquals(2, tasks.preparedRequests.size)
        assertEquals(listOf("d"), vm.shownTasks().map { it.id.value })
    }

    @Test
    fun aSlowPrepareDoesNotDelayTheWeekOrTheDueOverview() = runTest {
        tasks.prepareGate = CompletableDeferred()
        tasks.seed(testTask("w", weekStart = thisWeek, dueDate = date("2026-12-08")))
        val vm = viewModel()
        runCurrent()

        assertEquals(listOf("w"), vm.shownTasks().map { it.id.value })
        assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview)
    }

    // F-6: the midnight timer

    @Test
    fun theTimerFiresAtLocalMidnightUpdatesTodayAndTheOverviewAndPreparesAgain() = runTest {
        clock.now = Instant.parse("2026-12-09T23:59:30Z")
        tasks.seed(
            testTask("tomorrow", weekStart = thisWeek, dueDate = date("2026-12-10")),
            testTask("today", weekStart = thisWeek, dueDate = date("2026-12-09")),
        )
        val vm = viewModel()
        runCurrent()
        assertEquals(date("2026-12-09"), vm.uiState.today)
        assertEquals(listOf("today"), (vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.map { it.id.value })
        val before = tasks.preparedRequests.size

        clock.now = Instant.parse("2026-12-10T00:00:00Z")
        advanceTimeBy(29.seconds)
        runCurrent()
        assertEquals(date("2026-12-09"), vm.uiState.today, "not before midnight")
        advanceTimeBy(1.seconds)
        runCurrent()

        assertEquals(date("2026-12-10"), vm.uiState.today)
        val overview = vm.uiState.dueOverview as DueOverviewState.Loaded
        assertEquals(listOf("tomorrow"), overview.dueToday.map { it.id.value })
        assertEquals(listOf("today"), overview.overdue.map { it.id.value })
        assertEquals(before + 1, tasks.preparedRequests.size)
        assertEquals(date("2026-12-10"), tasks.preparedRequests.last().first)
    }

    @Test
    fun theTimerRestartsAfterEachFiringForTheFollowingMidnight() = runTest {
        clock.now = Instant.parse("2026-12-09T23:59:30Z")
        val vm = viewModel()
        runCurrent()

        clock.now = Instant.parse("2026-12-10T00:00:00Z")
        advanceTimeBy(30.seconds)
        runCurrent()
        assertEquals(date("2026-12-10"), vm.uiState.today)

        clock.now = Instant.parse("2026-12-11T00:00:00Z")
        advanceTimeBy(24.hours)
        runCurrent()
        assertEquals(date("2026-12-11"), vm.uiState.today)
    }

    @Test
    fun midnightOnSundayMovesAViewOnTheCurrentWeekToTheNewOne() = runTest {
        clock.now = Instant.parse("2026-12-13T23:59:30Z")
        val vm = viewModel()
        runCurrent()
        assertEquals(thisWeek, vm.uiState.selectedWeek)

        clock.now = Instant.parse("2026-12-14T00:00:00Z")
        advanceTimeBy(30.seconds)
        runCurrent()

        assertEquals(week("2026-12-14"), vm.uiState.currentWeek)
        assertEquals(week("2026-12-14"), vm.uiState.selectedWeek)
        assertEquals(week("2026-12-14"), vm.loaded().week)
        assertEquals(date("2026-12-14") to date("2026-12-27"), tasks.preparedRequests.last())
    }

    @Test
    fun aViewOnAnotherWeekStaysThereWhenTheCurrentWeekChanges() = runTest {
        clock.now = Instant.parse("2026-12-13T23:59:30Z")
        val vm = viewModel()
        runCurrent()
        vm.showWeek(week("2026-12-28"))
        runCurrent()

        clock.now = Instant.parse("2026-12-14T00:00:00Z")
        advanceTimeBy(30.seconds)
        runCurrent()

        assertEquals(week("2026-12-14"), vm.uiState.currentWeek)
        assertEquals(week("2026-12-28"), vm.uiState.selectedWeek)
        assertEquals(week("2026-12-28"), vm.loaded().week)
    }

    @Test
    fun theViewFollowsTheNewCurrentWeekOnlyWhileNoEditorDialogOrSheetIsOpen() = runTest {
        fun TestScope.scenario(open: (WeeklyPlannerViewModel) -> Unit): WeeklyPlannerViewModel {
            clock.now = Instant.parse("2026-12-13T12:00:00Z")
            val fresh = viewModel()
            runCurrent()
            open(fresh)
            clock.now = Instant.parse("2026-12-14T00:00:01Z")
            fresh.onDateMayHaveChanged()
            runCurrent()
            return fresh
        }
        tasks.seed(testTask("t", weekStart = thisWeek))

        val editorOpen = scenario { it.startNewTask(TestCategories.FITNESS.id) }
        assertEquals(date("2026-12-14"), editorOpen.uiState.today)
        assertEquals(week("2026-12-14"), editorOpen.uiState.currentWeek)
        assertEquals(thisWeek, editorOpen.uiState.selectedWeek, "editor open")

        val dialogOpen = scenario { it.requestDelete(it.shownTasks().single()) }
        assertEquals(thisWeek, dialogOpen.uiState.selectedWeek, "delete dialog open")

        val sheetOpen = scenario { it.openCategoryChooser() }
        assertEquals(thisWeek, sheetOpen.uiState.selectedWeek, "category sheet open")

        val nothingOpen = scenario { }
        assertEquals(week("2026-12-14"), nothingOpen.uiState.selectedWeek)
    }

    // Date checks from the platform (resume, time and time-zone changes)

    @Test
    fun aDateCheckWithTheSameDateOnlyPreparesAndLeavesTheOverviewAlone() = runTest {
        val vm = viewModel()
        runCurrent()
        val prepared = tasks.preparedRequests.size
        val observed = tasks.observedDueDates.size

        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(prepared + 1, tasks.preparedRequests.size)
        assertEquals(observed, tasks.observedDueDates.size, "the due query is not restarted")
        assertEquals(date("2026-12-09"), vm.uiState.today)
    }

    @Test
    fun aTimeZoneChangeMovesTodayAndRestartsTheDueQuery() = runTest {
        clock.now = Instant.parse("2026-12-09T22:30:00Z")
        tasks.seed(testTask("t", weekStart = thisWeek, dueDate = date("2026-12-10")))
        val vm = viewModel()
        runCurrent()
        assertEquals(date("2026-12-09"), vm.uiState.today)
        assertTrue((vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.isEmpty())

        zone = TimeZone.of("Asia/Tokyo")
        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(date("2026-12-10"), vm.uiState.today)
        assertEquals(listOf("t"), (vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.map { it.id.value })
        assertEquals(date("2026-12-10"), tasks.observedDueDates.last())
        assertEquals(thisWeek, vm.uiState.selectedWeek, "same week in both zones")
    }

    @Test
    fun theDateChangeLeavesEveryTasksWeekAndDeadlineAlone() = runTest {
        val task = testTask("t", weekStart = thisWeek, dueDate = date("2026-12-09"))
        tasks.seed(task)
        val vm = viewModel()
        runCurrent()

        clock.now = Instant.parse("2026-12-14T00:00:01Z")
        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(listOf(task), tasks.tasks)
    }
}
