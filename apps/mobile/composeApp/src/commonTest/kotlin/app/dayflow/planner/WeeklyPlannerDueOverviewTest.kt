package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** The "Due today" and "Overdue" overview on the current week and its link to the weekly list (O1 to O3, AC-23, AC-24). */
class WeeklyPlannerDueOverviewTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.viewModel() = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)

    private fun date(text: String) = LocalDate.parse(text)

    private fun due(
        id: String,
        on: String,
        week: WeekStart = thisWeek,
        createdMinute: Int = 0,
        completed: Boolean = false,
        category: Category = TestCategories.WORK_TASKS,
    ): Task = testTask(
        id,
        category = category,
        weekStart = week,
        createdAt = Instant.parse("2026-12-01T08:00:00Z") + createdMinute.minutes,
        completedAt = if (completed) Instant.parse("2026-12-08T08:00:00Z") else null,
        dueDate = date(on),
    )

    private fun WeeklyPlannerViewModel.rows() = uiState.plannerRows()

    private fun WeeklyPlannerViewModel.overview() = assertIs<DueOverviewState.Loaded>(uiState.dueOverview)

    private fun List<PlannerRow>.dueRows() = filter {
        it is PlannerRow.DueTodayHeader || it is PlannerRow.DueItem || it is PlannerRow.DueTodayToggle ||
            it is PlannerRow.OverdueHeader || it is PlannerRow.DueFailed
    }

    // What the overview contains

    @Test
    fun overviewHoldsUnfinishedTasksDueTodayAndOverdueFromAnyWeekInDueOrder() = runTest {
        tasks.seed(
            // Equal day and priority: ids and creation times agree, so the order holds with the V2 id tie-break (B19).
            due("today2Later", "2026-12-09", createdMinute = 5),
            due("today1NextWeek", "2026-12-09", week = nextWeek, createdMinute = 1),
            due("overdueOld", "2026-11-20", week = thisWeek.previous().previous(), createdMinute = 3),
            due("overdueYesterday", "2026-12-08"),
            due("future", "2026-12-10"),
            due("doneToday", "2026-12-09", completed = true),
            due("doneOverdue", "2026-12-01", completed = true),
            testTask("undated", weekStart = thisWeek),
        )
        val vm = viewModel()
        runCurrent()

        val overview = vm.overview()
        assertEquals(listOf("today1NextWeek", "today2Later"), overview.dueToday.map { it.id.value })
        assertEquals(listOf("overdueOld", "overdueYesterday"), overview.overdue.map { it.id.value })
    }

    @Test
    fun theOverviewShowsAtMostThreeTasksDueTodayThenShowAllAndOverdueStartsCollapsed() = runTest {
        tasks.seed(
            due("t1", "2026-12-09", createdMinute = 1),
            due("t2", "2026-12-09", createdMinute = 2),
            due("t3", "2026-12-09", createdMinute = 3),
            due("t4", "2026-12-09", createdMinute = 4),
            due("o1", "2026-12-07"),
            due("o2", "2026-12-08"),
        )
        val vm = viewModel()
        runCurrent()

        val rows = vm.rows().dueRows()

        assertEquals(PlannerRow.DueTodayHeader(4), rows[0])
        assertEquals(listOf("t1", "t2", "t3"), rows.filterIsInstance<PlannerRow.DueItem>().map { it.task.id.value })
        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = false), rows[4])
        assertEquals(PlannerRow.OverdueHeader(2, isExpanded = false), rows[5])
        assertEquals(6, rows.size)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(PlannerRow.DueTodayHeader(4), vm.rows().first())
    }

    @Test
    fun showAllAndOverdueExpandInlineAndCollapseAgain() = runTest {
        tasks.seed(
            due("t1", "2026-12-09", createdMinute = 1),
            due("t2", "2026-12-09", createdMinute = 2),
            due("t3", "2026-12-09", createdMinute = 3),
            due("t4", "2026-12-09", createdMinute = 4),
            due("o1", "2026-12-08"),
        )
        val vm = viewModel()
        runCurrent()

        vm.toggleDueTodayExpanded()
        vm.toggleOverdueExpanded()
        val expanded = vm.rows().dueRows()
        assertEquals(listOf("t1", "t2", "t3", "t4"), expanded.filterIsInstance<PlannerRow.DueItem>().filter { it.section == DueSection.TODAY }.map { it.task.id.value })
        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = true), expanded.single { it is PlannerRow.DueTodayToggle })
        assertEquals(PlannerRow.OverdueHeader(1, isExpanded = true), expanded.single { it is PlannerRow.OverdueHeader })
        assertEquals(listOf("o1"), expanded.filterIsInstance<PlannerRow.DueItem>().filter { it.section == DueSection.OVERDUE }.map { it.task.id.value })

        vm.toggleOverdueExpanded()
        assertTrue(vm.rows().dueRows().none { it is PlannerRow.DueItem && it.section == DueSection.OVERDUE })
    }

    @Test
    fun sectionsWithNothingInThemAreHidden() = runTest {
        tasks.seed(due("o1", "2026-12-08"), due("future", "2026-12-12"))
        val vm = viewModel()
        runCurrent()
        assertEquals(listOf<PlannerRow>(PlannerRow.OverdueHeader(1, isExpanded = false)), vm.rows().dueRows())

        val other = FakeTaskOperations(clock).apply { seed(due("t1", "2026-12-09")) }
        val onlyToday = WeeklyPlannerViewModel(other, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        runCurrent()
        assertTrue(onlyToday.rows().dueRows().none { it is PlannerRow.OverdueHeader })
        assertEquals(PlannerRow.DueTodayHeader(1), onlyToday.rows().first())

        val empty = WeeklyPlannerViewModel(FakeTaskOperations(clock), clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        runCurrent()
        assertEquals(emptyList(), empty.rows().dueRows())
        assertEquals(PlannerRow.EmptyWeek, empty.rows().first())
    }

    @Test
    fun otherWeeksShowNoOverviewAndTheCurrentWeekShowsItAgain() = runTest {
        tasks.seed(due("t1", "2026-12-09"), due("o1", "2026-12-08"))
        val vm = viewModel()
        runCurrent()

        vm.showNextWeek()
        runCurrent()
        assertEquals(emptyList(), vm.rows().dueRows())
        vm.showPreviousWeek()
        vm.showPreviousWeek()
        runCurrent()
        assertEquals(emptyList(), vm.rows().dueRows())

        vm.showCurrentWeek()
        runCurrent()
        assertEquals(PlannerRow.DueTodayHeader(1), vm.rows().first())
    }

    // The same task in the overview and in its category (O2, O3, AC-24)

    @Test
    fun aTaskAssignedToNextWeekAndDueTodayIsInTheOverviewButNotInThisWeeksCounts() = runTest {
        val crossWeek = due("cross", "2026-12-09", week = nextWeek, category = TestCategories.FITNESS)
        tasks.seed(crossWeek, testTask("plain", weekStart = thisWeek, category = TestCategories.FITNESS))
        val vm = viewModel()
        runCurrent()

        assertEquals(listOf(crossWeek), vm.overview().dueToday)
        val fitness = vm.loaded().groups.single { it.category == TestCategories.FITNESS }
        assertEquals(1, fitness.totalCount)
        assertEquals(listOf("plain"), fitness.tasks.map { it.id.value })

        vm.showNextWeek()
        runCurrent()
        val nextFitness = vm.loaded().groups.single { it.category == TestCategories.FITNESS }
        assertEquals(listOf(crossWeek), nextFitness.tasks)
        assertEquals(1, nextFitness.totalCount)
        assertEquals(emptyList(), vm.rows().dueRows())
    }

    @Test
    fun completingFromTheOverviewMakesOneStorageCallAndUpdatesBothPlaces() = runTest {
        val crossWeek = due("cross", "2026-12-09", week = nextWeek, category = TestCategories.FITNESS)
        tasks.seed(crossWeek)
        val vm = viewModel()
        runCurrent()

        vm.setCompleted(vm.overview().dueToday.single(), completed = true)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertEquals(emptyList(), vm.overview().dueToday)
        vm.showNextWeek()
        runCurrent()
        val group = vm.loaded().groups.single { it.category == TestCategories.FITNESS }
        assertEquals(1, group.completedCount)
        assertTrue(group.tasks.single().isCompleted)
        assertEquals(1, tasks.completeCalls)
    }

    @Test
    fun completingFromTheListRemovesTheTaskFromTheOverview() = runTest {
        tasks.seed(due("t1", "2026-12-09"))
        val vm = viewModel()
        runCurrent()

        vm.setCompleted(vm.shownTasks().single(), completed = true)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(emptyList(), vm.overview().dueToday)
        assertTrue(vm.shownTasks().single().isCompleted)
    }

    @Test
    fun theOverviewRowsKeepThePendingGuardAgainstDoubleCompletion() = runTest {
        tasks.seed(due("t1", "2026-12-09"))
        val vm = viewModel()
        runCurrent()
        val task = vm.overview().dueToday.single()

        vm.setCompleted(task, completed = true)
        vm.setCompleted(task, completed = true)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
    }

    @Test
    fun anOverviewTaskCountsAsShownForTheSwipeToggle() = runTest {
        tasks.seed(due("cross", "2026-12-09", week = nextWeek))
        val vm = viewModel()
        runCurrent()

        vm.toggleCompletionBySwipe(vm.overview().dueToday.single())
        runCurrent()

        assertEquals(1, tasks.completeCalls)
    }

    // The due overview's own failure and retry

    @Test
    fun aFailedDueQueryShowsOneRetryRowWhileTheWeekStillLoadsAndRetryRecovers() = runTest {
        tasks.failObserveDue = IllegalStateException("due query")
        tasks.seed(testTask("w", weekStart = thisWeek), due("d", "2026-12-09", week = nextWeek))
        val vm = viewModel()
        runCurrent()

        assertEquals(DueOverviewState.Failed, vm.uiState.dueOverview)
        assertEquals(listOf<PlannerRow>(PlannerRow.DueFailed), vm.rows().dueRows())
        assertEquals(listOf("w"), vm.shownTasks().map { it.id.value })

        tasks.failObserveDue = null
        vm.retryDueOverview()
        runCurrent()

        assertEquals(listOf("d"), vm.overview().dueToday.map { it.id.value })
    }

    @Test
    fun retryDoesNothingWhileTheOverviewHasNotFailed() = runTest {
        val vm = viewModel()
        runCurrent()
        val observed = tasks.observedDueDates.size

        vm.retryDueOverview()
        runCurrent()

        assertEquals(observed, tasks.observedDueDates.size)
    }

    // Date change

    @Test
    fun aNewDayResetsTheExpansionFlagsAndRecomputesTheSections() = runTest {
        tasks.seed(
            due("a", "2026-12-09", createdMinute = 1),
            due("b", "2026-12-09", createdMinute = 2),
            due("c", "2026-12-09", createdMinute = 3),
            due("d", "2026-12-09", createdMinute = 4),
            due("e", "2026-12-10"),
        )
        val vm = viewModel()
        runCurrent()
        vm.toggleDueTodayExpanded()
        vm.toggleOverdueExpanded()

        clock.now = Instant.parse("2026-12-10T00:00:05Z")
        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(false, vm.uiState.isDueTodayExpanded)
        assertEquals(false, vm.uiState.isOverdueExpanded)
        assertEquals(listOf("e"), vm.overview().dueToday.map { it.id.value })
        assertEquals(listOf("a", "b", "c", "d"), vm.overview().overdue.map { it.id.value })
        assertEquals(PlannerRow.OverdueHeader(4, isExpanded = false), vm.rows().dueRows().last())
    }

    @Test
    fun reopeningPutsATaskBackInTheOverviewAndFutureOnesStayOut() = runTest {
        tasks.seed(due("t1", "2026-12-09"), due("later", "2026-12-20"))
        val vm = viewModel()
        runCurrent()

        vm.setCompleted(vm.overview().dueToday.single(), completed = true)
        runCurrent()
        vm.setCompleted(vm.shownTasks().single { it.id.value == "t1" }, completed = false)
        runCurrent()

        assertEquals(listOf("t1"), vm.overview().dueToday.map { it.id.value })
        assertNull(vm.uiState.message)
    }

    // Show all / Show fewer (prompt 002 item 3)

    private fun seedDueToday(count: Int) = tasks.seed(
        *(1..count).map { due("t$it", "2026-12-09", createdMinute = it) }.toTypedArray(),
    )

    private fun WeeklyPlannerViewModel.todayRows() =
        rows().dueRows().filterIsInstance<PlannerRow.DueItem>().filter { it.section == DueSection.TODAY }

    @Test
    fun showFewerReturnsToTheThreeRowPreviewOnTheSameScreen() = runTest {
        seedDueToday(5)
        val vm = viewModel()
        runCurrent()

        vm.toggleDueTodayExpanded()
        assertEquals(5, vm.todayRows().size)
        assertEquals(PlannerRow.DueTodayToggle(5, isExpanded = true), vm.rows().single { it is PlannerRow.DueTodayToggle })

        vm.toggleDueTodayExpanded()
        assertEquals(listOf("t1", "t2", "t3"), vm.todayRows().map { it.task.id.value })
        assertEquals(PlannerRow.DueTodayToggle(5, isExpanded = false), vm.rows().single { it is PlannerRow.DueTodayToggle })
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun completingWhileExpandedUpdatesTheCountAndDropsTheToggleAtThree() = runTest {
        seedDueToday(5)
        val vm = viewModel()
        runCurrent()
        vm.toggleDueTodayExpanded()

        vm.setCompleted(vm.overview().dueToday.first { it.id.value == "t5" }, completed = true)
        runCurrent()
        assertEquals(PlannerRow.DueTodayHeader(4), vm.rows().first())
        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = true), vm.rows().single { it is PlannerRow.DueTodayToggle })
        assertEquals(4, vm.todayRows().size)

        vm.setCompleted(vm.overview().dueToday.first { it.id.value == "t4" }, completed = true)
        runCurrent()

        assertEquals(PlannerRow.DueTodayHeader(3), vm.rows().first())
        assertEquals(listOf("t1", "t2", "t3"), vm.todayRows().map { it.task.id.value })
        assertTrue(vm.rows().none { it is PlannerRow.DueTodayToggle })
        assertEquals(false, vm.uiState.isDueTodayExpanded)
    }

    @Test
    fun afterTheToggleDisappearsAFourthTaskStartsAsTheThreeRowPreview() = runTest {
        seedDueToday(4)
        val vm = viewModel()
        runCurrent()
        vm.toggleDueTodayExpanded()
        vm.setCompleted(vm.overview().dueToday.first { it.id.value == "t4" }, completed = true)
        runCurrent()
        assertTrue(vm.rows().none { it is PlannerRow.DueTodayToggle })

        vm.setCompleted(vm.shownTasks().first { it.id.value == "t4" }, completed = false)
        runCurrent()

        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = false), vm.rows().single { it is PlannerRow.DueTodayToggle })
        assertEquals(3, vm.todayRows().size)
    }

    @Test
    fun theExpandedFlagSurvivesOpeningAndClosingTheEditor() = runTest {
        seedDueToday(5)
        val vm = viewModel()
        runCurrent()
        vm.toggleDueTodayExpanded()

        vm.startEditing(vm.shownTasks().first { it.id.value == "t2" })
        assertEquals(true, vm.uiState.isDueTodayExpanded)
        vm.requestCloseEditor()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(true, vm.uiState.isDueTodayExpanded)
        assertEquals(5, vm.todayRows().size)
    }

    @Test
    fun aNewDayCollapsesTheOverviewEvenWhenFourAreDueOnTheNewDay() = runTest {
        tasks.seed(
            *listOf("a", "b", "c", "d").map { due(it, "2026-12-09", createdMinute = it[0].code) }.toTypedArray(),
            *listOf("e", "f", "g", "h").map { due(it, "2026-12-10", createdMinute = it[0].code) }.toTypedArray(),
        )
        val vm = viewModel()
        runCurrent()
        vm.toggleDueTodayExpanded()
        assertEquals(true, vm.uiState.isDueTodayExpanded)

        clock.now = Instant.parse("2026-12-10T00:00:05Z")
        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(false, vm.uiState.isDueTodayExpanded)
        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = false), vm.rows().single { it is PlannerRow.DueTodayToggle })
        assertEquals(3, vm.todayRows().size)
    }
}
