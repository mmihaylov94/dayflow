package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * The collapsible "Planned today" section (AC-TA54 to AC-TA59): collapsed it is its header and count only, the flag lives
 * for the ViewModel's lifetime and a date change does not reset it, Past planned day keeps its own state, and the
 * overview and category representations of one task share pending state.
 */
class WeeklyPlannerOverviewCollapseTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.vm() =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private fun due(id: String, on: String, minute: Int = 0, completed: Boolean = false): Task = testTask(
        id,
        category = TestCategories.WORK_TASKS,
        weekStart = thisWeek,
        createdAt = Instant.parse("2026-12-01T08:00:00Z") + minute.minutes,
        completedAt = if (completed) Instant.parse("2026-12-08T08:00:00Z") else null,
        dueDate = LocalDate.parse(on),
    )

    private fun WeeklyPlannerViewModel.rows() = uiState.plannerRows()

    private fun List<PlannerRow>.dueRows() = filter {
        it is PlannerRow.DueTodayHeader || it is PlannerRow.DueItem || it is PlannerRow.DueTodayToggle ||
            it is PlannerRow.OverdueHeader
    }

    private fun seedFiveToday(): Unit = tasks.seed(*(1..5).map { due("t$it", "2026-12-09", minute = it) }.toTypedArray())

    // The rows

    @Test
    fun collapsedKeepsOnlyTheHeaderWithItsCountAndNoShowAllOrTaskRows() {
        val overview = DueOverviewState.Loaded(dueToday = (1..5).map { due("t$it", "2026-12-09") }, overdue = emptyList())

        val rows = dueOverviewRows(overview, isDueTodayExpanded = true, isOverdueExpanded = false, isDueTodayCollapsed = true)

        assertEquals(listOf(PlannerRow.DueTodayHeader(5, isCollapsed = true)), rows)
    }

    @Test
    fun expandedRowsAreUnchangedAndTheHeaderIsNotCollapsed() {
        val overview = DueOverviewState.Loaded(dueToday = (1..5).map { due("t$it", "2026-12-09") }, overdue = emptyList())

        val rows = dueOverviewRows(overview, isDueTodayExpanded = false, isOverdueExpanded = false)

        assertEquals(PlannerRow.DueTodayHeader(5, isCollapsed = false), rows.first())
        assertEquals(3, rows.filterIsInstance<PlannerRow.DueItem>().size)
        assertEquals(PlannerRow.DueTodayToggle(5, isExpanded = false), rows.last())
    }

    @Test
    fun theHeaderKeepsOneKeyInBothStatesSoFocusStaysOnIt() {
        assertEquals(PlannerRow.DueTodayHeader(2, isCollapsed = false).key, PlannerRow.DueTodayHeader(2, isCollapsed = true).key)
    }

    @Test
    fun collapsingTodayLeavesPastPlannedDayAlone() {
        val overview = DueOverviewState.Loaded(
            dueToday = listOf(due("t", "2026-12-09")),
            overdue = listOf(due("o1", "2026-12-07"), due("o2", "2026-12-08")),
        )

        val collapsed = dueOverviewRows(overview, false, isOverdueExpanded = true, isDueTodayCollapsed = true)

        assertEquals(PlannerRow.DueTodayHeader(1, isCollapsed = true), collapsed[0])
        assertEquals(PlannerRow.OverdueHeader(2, isExpanded = true), collapsed[1])
        assertEquals(listOf("o1", "o2"), collapsed.filterIsInstance<PlannerRow.DueItem>().map { it.task.id.value })
        assertEquals(DueSection.OVERDUE, collapsed.filterIsInstance<PlannerRow.DueItem>().first().section)
    }

    @Test
    fun aCollapsedSectionWithNothingPlannedTodayShowsNoHeader() {
        val overview = DueOverviewState.Loaded(dueToday = emptyList(), overdue = listOf(due("o", "2026-12-08")))

        val rows = dueOverviewRows(overview, false, false, isDueTodayCollapsed = true)

        assertEquals(listOf(PlannerRow.OverdueHeader(1, isExpanded = false)), rows)
    }

    // The ViewModel

    @Test
    fun theToggleGivesZeroTaskRowsWithTheHeaderAndCountAndBringsThemBack() = runTest {
        seedFiveToday()
        val vm = vm()
        assertEquals(3, vm.rows().filterIsInstance<PlannerRow.DueItem>().size)

        vm.toggleDueTodayCollapsed()

        assertTrue(vm.uiState.isDueTodayCollapsed)
        val collapsed = vm.rows().dueRows()
        assertEquals(listOf(PlannerRow.DueTodayHeader(5, isCollapsed = true)), collapsed)
        assertTrue(vm.rows().any { it is PlannerRow.TaskItem }, "the category rows below are unaffected")

        vm.toggleDueTodayCollapsed()

        assertFalse(vm.uiState.isDueTodayCollapsed)
        assertEquals(3, vm.rows().filterIsInstance<PlannerRow.DueItem>().size)
    }

    @Test
    fun theCountFollowsTheDataWhileCollapsed() = runTest {
        seedFiveToday()
        val vm = vm()
        vm.toggleDueTodayCollapsed()

        vm.setCompleted(tasks.tasks.first { it.id.value == "t1" }, true)
        runCurrent()

        assertEquals(listOf(PlannerRow.DueTodayHeader(4, isCollapsed = true)), vm.rows().dueRows())
    }

    @Test
    fun aNewDayDoesNotResetTheCollapsedFlag() = runTest {
        tasks.seed(due("a", "2026-12-09"), due("b", "2026-12-10"))
        val vm = vm()
        vm.toggleDueTodayCollapsed()

        clock.now = Instant.parse("2026-12-10T00:00:05Z")
        vm.onDateMayHaveChanged()
        runCurrent()

        assertTrue(vm.uiState.isDueTodayCollapsed, "AC-TA56: kept for the ViewModel's lifetime")
        assertEquals(listOf(PlannerRow.DueTodayHeader(1, isCollapsed = true)), vm.rows().dueRows().take(1))
    }

    @Test
    fun aNewViewModelStartsExpandedBecauseTheFlagIsNeverStored() = runTest {
        seedFiveToday()
        val drafts = FakeEditorDraftStore()
        val first = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        runCurrent()
        first.toggleDueTodayCollapsed()

        val second = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        runCurrent()

        assertTrue(first.uiState.isDueTodayCollapsed)
        assertFalse(second.uiState.isDueTodayCollapsed)
    }

    @Test
    fun collapsingTodayLeavesShowAllAndPastPlannedDayStateAlone() = runTest {
        seedFiveToday()
        tasks.seed(due("o", "2026-12-07"))
        val vm = vm()
        vm.toggleDueTodayExpanded()
        vm.toggleOverdueExpanded()

        vm.toggleDueTodayCollapsed()

        assertTrue(vm.uiState.isDueTodayExpanded)
        assertTrue(vm.uiState.isOverdueExpanded)
        assertEquals(
            listOf(PlannerRow.DueTodayHeader(5, isCollapsed = true), PlannerRow.OverdueHeader(1, isExpanded = true)),
            vm.rows().dueRows().filter { it !is PlannerRow.DueItem },
        )
        assertEquals(listOf("o"), vm.rows().filterIsInstance<PlannerRow.DueItem>().map { it.task.id.value })
    }

    @Test
    fun theCollapsedFlagOnlyAffectsTheCurrentWeek() = runTest {
        seedFiveToday()
        val vm = vm()
        vm.toggleDueTodayCollapsed()

        vm.showNextWeek()
        runCurrent()

        assertEquals(emptyList(), vm.rows().dueRows())
        assertTrue(vm.uiState.isDueTodayCollapsed)
    }

    // Shared pending state (AC-TA59) and overview rows' actions (AC-TA57)

    @Test
    fun aTaskInTheOverviewAndItsCategoryShareOnePendingCompletion() = runTest {
        tasks.seed(due("t", "2026-12-09"))
        val vm = vm()
        val overviewTask = assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday.single()
        tasks.changeGate = CompletableDeferred()

        vm.setCompleted(overviewTask, true)
        runCurrent()

        val rows = vm.rows()
        assertTrue(rows.any { it is PlannerRow.DueItem && it.task.id == overviewTask.id })
        assertTrue(rows.any { it is PlannerRow.TaskItem && it.task.id == overviewTask.id })
        assertTrue(vm.uiState.isTaskPending(overviewTask.id), "one flag keyed by the task id serves both rows")
        vm.setCompleted(rows.filterIsInstance<PlannerRow.TaskItem>().single().task, true)
        vm.toggleCompletionBySwipe(overviewTask)
        runCurrent()
        assertEquals(1, tasks.completeCalls, "the other representation cannot start a second completion")

        tasks.changeGate?.complete(Unit)
        runCurrent()

        assertFalse(vm.uiState.isTaskPending(overviewTask.id))
        assertEquals(emptyList(), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday, "the overview updates from storage")
        val inCategory = (vm.uiState.content as WeekContent.Loaded).groups.flatMap { it.tasks }.single()
        assertNotNull(inCategory.completedAt, "so does the category row")
    }

    @Test
    fun anOverviewRowOffersTheSameDeleteCloneAndCompletionPromptAsAWeeklyRow() = runTest {
        val task = due("t", "2026-12-09")
        tasks.seedChecklistTask(task, listOf(testChecklistItem("i1", "One"), testChecklistItem("i2", "Two")))
        val vm = vm()
        val shown = assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday.single()

        vm.toggleCompletionBySwipe(shown)
        runCurrent()
        assertEquals(SubtaskChoicePrompt(shown.id, shown.title, 2, 2), vm.uiState.subtaskChoice)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertNotNull(tasks.tasks.single().completedAt)

        vm.setCompleted(tasks.tasks.single(), false)
        runCurrent()
        vm.requestDelete(shown)
        assertEquals(shown.id, vm.uiState.deleteConfirmation?.taskId)
        vm.dismissDelete()
        vm.cloneTask(shown)
        runCurrent()
        assertEquals(EditorTarget.New, vm.uiState.editor?.target)
        assertNull(tasks.tasks.single().completedAt, "nothing completed behind the prompt, the menu or the dialog")
    }

    @Test
    fun aTapOnAnOverviewRowOpensDetailsAndNothingElse() = runTest {
        tasks.seed(due("t", "2026-12-09"))
        val vm = vm()
        val shown = assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday.single()

        vm.openTask(shown)

        assertEquals(shown.id, vm.uiState.detail?.taskId)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(0, tasks.completeCalls)
    }
}
