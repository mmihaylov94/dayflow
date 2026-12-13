package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

internal fun week(date: String): WeekStart = WeekStart.containing(LocalDate.parse(date))

internal fun WeeklyPlannerViewModel.loaded(): WeekContent.Loaded = assertIs(uiState.content)

internal fun WeeklyPlannerViewModel.shownTasks(): List<Task> = loaded().groups.flatMap { it.tasks }

class WeeklyPlannerWeekNavigationTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.viewModel(zone: TimeZone = TimeZone.UTC) =
        WeeklyPlannerViewModel(tasks, clock, { zone }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)

    @Test
    fun opensOnCurrentWeekInDeviceTimeZone() = runTest {
        clock.now = Instant.parse("2026-12-06T23:30:00Z")

        val sofia = viewModel(TimeZone.of("Europe/Sofia")).uiState
        val utc = viewModel(TimeZone.UTC).uiState

        assertEquals(week("2026-12-07"), sofia.selectedWeek)
        assertEquals(week("2026-12-07"), sofia.currentWeek)
        assertEquals(week("2026-11-30"), utc.selectedWeek)
        assertEquals(week("2026-11-30"), utc.currentWeek)
    }

    @Test
    fun startsLoadingThenShowsLoadedContent() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        tasks.seed(task)
        val vm = viewModel()

        assertEquals(WeekContent.Loading(thisWeek), vm.uiState.content)
        assertEquals(null, vm.uiState.editor)
        assertEquals(null, vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())

        runCurrent()

        assertEquals(thisWeek, vm.loaded().week)
        assertEquals(listOf(task), vm.shownTasks())
    }

    @Test
    fun loadedWeekShowsSixCategoryGroups() = runTest {
        val fitness = testTask("f", category = TestCategories.FITNESS, weekStart = thisWeek)
        val work = testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(fitness, work, testTask("other", weekStart = thisWeek.next()))
        val vm = viewModel()
        runCurrent()

        val content = vm.loaded()
        assertEquals(TestCategories.all.toList(), content.groups.map { it.category })
        assertEquals(listOf(work), content.groups.first().tasks)
        assertEquals(listOf(fitness), content.groups.single { it.category == TestCategories.FITNESS }.tasks)
        assertFalse(content.isEmpty)
    }

    @Test
    fun emptyWeekIsReportedEmpty() = runTest {
        tasks.seed(testTask("other", weekStart = thisWeek.previous()))
        val vm = viewModel()
        runCurrent()

        assertTrue(vm.loaded().isEmpty)
        assertEquals(TestCategories.all.size, vm.loaded().groups.size)
    }

    @Test
    fun nextAndPreviousCrossYearBoundary() = runTest {
        clock.now = Instant.parse("2026-12-30T12:00:00Z")
        val january = testTask("jan", weekStart = week("2027-01-04"))
        tasks.seed(january)
        val vm = viewModel()
        runCurrent()

        vm.showNextWeek()
        assertEquals(week("2027-01-04"), vm.uiState.selectedWeek)
        assertEquals(WeekContent.Loading(week("2027-01-04")), vm.uiState.content)
        runCurrent()
        assertEquals(listOf(january), vm.shownTasks())
        assertEquals("4–10 Jan 2027", EnglishWeekRangeFormat.format(vm.uiState.selectedWeek))

        vm.showPreviousWeek()
        runCurrent()
        assertEquals(week("2026-12-28"), vm.loaded().week)
        assertEquals("28 Dec 2026 – 3 Jan 2027", EnglishWeekRangeFormat.format(vm.uiState.selectedWeek))
    }

    @Test
    fun showCurrentWeekReturnsFromDistantWeek() = runTest {
        val vm = viewModel()
        runCurrent()
        repeat(3) { vm.showNextWeek() }
        vm.showPreviousWeek()
        runCurrent()
        assertEquals(thisWeek.next().next(), vm.loaded().week)

        vm.showCurrentWeek()
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(thisWeek, vm.loaded().week)
    }

    @Test
    fun showCurrentWeekUsesClockAtTimeOfTap() = runTest {
        val vm = viewModel()
        runCurrent()

        clock.advanceBy(7.days)
        vm.showCurrentWeek()

        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(thisWeek.next(), vm.uiState.currentWeek)
    }

    @Test
    fun selectingAlreadySelectedWeekKeepsContent() = runTest {
        val vm = viewModel()
        runCurrent()
        val loaded = vm.loaded()

        vm.showCurrentWeek()
        vm.showWeek(thisWeek)
        runCurrent()

        assertSame(loaded, vm.uiState.content)
        assertEquals(listOf(thisWeek), tasks.observedWeeks)
    }

    @Test
    fun switchingWeeksStopsObservingPreviousWeek() = runTest {
        val vm = viewModel()
        runCurrent()

        vm.showNextWeek()
        runCurrent()
        tasks.seed(testTask("late", weekStart = thisWeek))
        runCurrent()

        assertEquals(listOf(thisWeek, thisWeek.next()), tasks.observedWeeks)
        assertEquals(1, tasks.activeObservers)
        assertEquals(thisWeek.next(), vm.loaded().week)
        assertTrue(vm.loaded().isEmpty)
    }

    @Test
    fun lateEmissionFromPreviousWeekIsNeverShown() = runTest {
        tasks.seed(testTask("a", weekStart = thisWeek))
        val gate = tasks.gateWeek(thisWeek)
        val vm = viewModel()
        runCurrent()
        assertEquals(WeekContent.Loading(thisWeek), vm.uiState.content)

        vm.showNextWeek()
        gate.complete(Unit)
        runCurrent()

        assertEquals(thisWeek.next(), vm.loaded().week)
        assertTrue(vm.loaded().isEmpty)
    }

    @Test
    fun rapidNavigationAwayAndBackShowsTheWeek() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        tasks.seed(task)
        val vm = viewModel()
        runCurrent()

        vm.showNextWeek()
        vm.showPreviousWeek()
        runCurrent()

        assertEquals(thisWeek, vm.loaded().week)
        assertEquals(listOf(task), vm.shownTasks())
    }

    @Test
    fun loadFailureShowsFailedAndRetryReloads() = runTest {
        tasks.failObserve = IllegalStateException("Unknown category id")
        val vm = viewModel()
        runCurrent()
        assertEquals(WeekContent.Failed(thisWeek), vm.uiState.content)

        tasks.failObserve = null
        vm.retryLoading()
        assertEquals(WeekContent.Loading(thisWeek), vm.uiState.content)
        runCurrent()

        assertEquals(thisWeek, vm.loaded().week)
        val loaded = vm.uiState.content
        vm.retryLoading()
        runCurrent()
        assertSame(loaded, vm.uiState.content)
        assertEquals(listOf(thisWeek, thisWeek), tasks.observedWeeks)
    }

    @Test
    fun navigationStillWorksAfterLoadFailure() = runTest {
        tasks.failObserve = IllegalStateException("disk I/O error")
        val vm = viewModel()
        runCurrent()
        assertEquals(WeekContent.Failed(thisWeek), vm.uiState.content)

        tasks.failObserve = null
        vm.showNextWeek()
        runCurrent()

        assertEquals(thisWeek.next(), vm.loaded().week)
    }

    @Test
    fun tasksStayInTheirWeekWhenCurrentWeekChanges() = runTest {
        val unfinished = testTask("a", weekStart = thisWeek)
        tasks.seed(unfinished)
        val vm = viewModel()
        runCurrent()

        clock.advanceBy(7.days)
        vm.showCurrentWeek()
        runCurrent()
        assertEquals(thisWeek.next(), vm.uiState.currentWeek)
        assertTrue(vm.loaded().isEmpty)

        vm.showPreviousWeek()
        runCurrent()
        assertEquals(listOf(unfinished), vm.shownTasks())
    }

    @Test
    fun selectedWeekIsKeptAcrossEditorOpenAndClose() = runTest {
        val vm = viewModel()
        vm.showNextWeek()
        runCurrent()
        val content = vm.uiState.content

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.requestCloseEditor()
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertSame(content, vm.uiState.content)

        vm.startNewTask(TestCategories.RANDOM.id)
        vm.updateTitle("Water plants")
        vm.save()
        runCurrent()

        assertEquals(null, vm.uiState.editor)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(listOf("Water plants"), vm.shownTasks().map { it.title })
    }
}
