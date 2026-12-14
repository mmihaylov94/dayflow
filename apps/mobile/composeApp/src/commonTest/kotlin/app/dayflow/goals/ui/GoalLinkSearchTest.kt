package app.dayflow.goals.ui

import app.dayflow.goals.GoalId
import app.dayflow.planner.SEARCH_DEBOUNCE
import app.dayflow.planner.SearchResultsState
import app.dayflow.planner.TaskSearchViewModel
import app.dayflow.planner.searchSections
import app.dayflow.task.CompletionFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/**
 * The Goals link sheet's search (D-113): a second, independent [TaskSearchViewModel] over the same search seam, so it
 * matches, filters and defaults exactly like Search, and its results feed [GoalsViewModel.requestLink].
 */
class GoalLinkSearchTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val lastWeek = WeekStart.containing(LocalDate.parse("2026-11-30"))
    private val done = Instant.parse("2026-12-08T10:00:00Z")
    private val tasks = FakeTaskOperations(clock)
    private val search = FakeTaskSearch(tasks)
    private val categories = FakeCategoryOperations()
    private val preferences = FakePlannerPreferences()
    private val goals = FakeGoalOperations(clock, tasks)

    private fun TestScope.newSearch() = TaskSearchViewModel(search, categories, preferences, backgroundScope).also { runCurrent() }

    private fun TestScope.type(vm: TaskSearchViewModel, text: String) {
        vm.updateText(text)
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private fun TaskSearchViewModel.ids(): List<String> =
        assertIs<SearchResultsState.Loaded>(uiState.results).tasks.map { it.id.value }

    @Test
    fun itStartsOnTheHintWithTheFieldFocusedAndIsIndependentOfSearch() = runTest {
        tasks.seed(testTask("a", title = "Run 5 km", weekStart = thisWeek))
        val searchScreen = newSearch()
        val linkSheet = newSearch()

        assertEquals(SearchResultsState.Hint, linkSheet.uiState.results)
        assertTrue(linkSheet.uiState.requestsFieldFocus)
        type(linkSheet, "run")

        assertEquals(listOf("a"), linkSheet.ids())
        assertEquals("", searchScreen.uiState.text, "Search's own state is untouched")
        assertEquals(SearchResultsState.Hint, searchScreen.uiState.results)

        linkSheet.openFilterSheet()
        linkSheet.closeFilterSheet()
        assertEquals(listOf("a"), linkSheet.ids(), "the filter sheet keeps the search")

        linkSheet.reset()
        runCurrent()
        assertEquals(SearchResultsState.Hint, linkSheet.uiState.results, "closing the sheet starts over")
        assertEquals("", linkSheet.uiState.text)
        assertTrue(linkSheet.uiState.requestsFieldFocus)
    }

    @Test
    fun textMatchesTitlesNotesAndSubtasksInEnglishAndBulgarianIgnoringCase() = runTest {
        tasks.seed(
            testTask("title", title = "Quarterly REPORT", weekStart = thisWeek),
            testTask("notes", title = "Prepare", notes = "draft the report outline", weekStart = null),
            testTask("bg", title = "Купи мляко", weekStart = lastWeek),
            testTask("other", title = "Call bank", weekStart = thisWeek),
        )
        tasks.seedChecklistTask(testTask("sub", title = "Weekly review", weekStart = thisWeek), listOf(testChecklistItem("i", "Send report")))
        val vm = newSearch()

        type(vm, "report")
        assertEquals(setOf("title", "notes", "sub"), vm.ids().toSet())

        type(vm, "МЛЯКО")
        assertEquals(listOf("bg"), vm.ids())
    }

    @Test
    fun combinedFiltersTheBacklogAllWeeksAndCompletedNarrowTheResults() = runTest {
        tasks.seed(
            testTask("w-high", category = TestCategories.WORK_TASKS, priority = TaskPriority.HIGH, weekStart = thisWeek),
            testTask("w-low", category = TestCategories.WORK_TASKS, priority = TaskPriority.LOW, weekStart = thisWeek),
            testTask("f-high", category = TestCategories.FITNESS, priority = TaskPriority.HIGH, weekStart = lastWeek),
            testTask("w-done", category = TestCategories.WORK_TASKS, priority = TaskPriority.HIGH, weekStart = null, completedAt = done),
            testTask("w-backlog", category = TestCategories.WORK_TASKS, priority = TaskPriority.HIGH, weekStart = null),
        )
        val vm = newSearch()

        vm.toggleCategory(TestCategories.WORK_TASKS.id)
        vm.togglePriority(TaskPriority.HIGH)
        runCurrent()
        assertEquals(setOf("w-high", "w-done", "w-backlog"), vm.ids().toSet(), "category and priority together")

        vm.selectScheduling(SchedulingFilter.Backlog)
        runCurrent()
        assertEquals(setOf("w-done", "w-backlog"), vm.ids().toSet())

        vm.selectStatus(CompletionFilter.COMPLETED)
        runCurrent()
        assertEquals(listOf("w-done"), vm.ids())

        vm.clearFilters()
        vm.selectScheduling(SchedulingFilter.All)
        vm.togglePriority(TaskPriority.HIGH)
        runCurrent()
        val results = assertIs<SearchResultsState.Loaded>(vm.uiState.results).tasks
        assertEquals(setOf("w-high", "f-high", "w-done", "w-backlog"), results.map { it.id.value }.toSet(), "all weeks and the Backlog")
        assertEquals(listOf(null, thisWeek, lastWeek), searchSections(results).map { it.week }, "Backlog first, then weeks newest first")
    }

    @Test
    fun showCompletedIsTheDefaultStatusAndAnExplicitStatusOverridesItWithoutWritingIt() = runTest {
        tasks.seed(testTask("open", title = "Run", weekStart = thisWeek), testTask("done", title = "Run again", weekStart = thisWeek, completedAt = done))
        preferences.setShowCompleted(false)
        val vm = newSearch()

        type(vm, "run")
        assertEquals(listOf("open"), vm.ids(), "Show completed off hides completed tasks by default")

        vm.selectStatus(CompletionFilter.ALL)
        runCurrent()
        assertEquals(setOf("open", "done"), vm.ids().toSet())
        vm.selectStatus(CompletionFilter.COMPLETED)
        runCurrent()
        assertEquals(listOf("done"), vm.ids())
        assertEquals(listOf(false), preferences.showCompletedWrites, "only the test's own write: the sheet never writes it")
    }

    @Test
    fun aSearchResultLinksThroughTheGoalAndShowsItsNewLinkLive() = runTest {
        goals.seed(testGoal("g", name = "Fitness"), testGoal("o", name = "Read"))
        tasks.seed(testTask("free", title = "Run 5 km", weekStart = thisWeek), testTask("taken", title = "Run 10 km", weekStart = null, goalId = GoalId("o")))
        val sheet = newSearch()
        val vm = GoalsViewModel(goals, backgroundScope).also { runCurrent() }
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.openPicker()

        type(sheet, "run")
        val results = assertIs<SearchResultsState.Loaded>(sheet.uiState.results).tasks
        assertEquals(GoalId("o"), results.single { it.id == TaskId("taken") }.goalId, "rows know each task's goal")
        vm.requestLink(results.single { it.id == TaskId("free") })
        runCurrent()

        val updated = assertIs<SearchResultsState.Loaded>(sheet.uiState.results).tasks
        assertEquals(GoalId("g"), updated.single { it.id == TaskId("free") }.goalId, "the row now reads Linked to this goal")
        assertEquals(1, vm.detail().linkedTasks.size)

        vm.requestLink(updated.single { it.id == TaskId("taken") })
        assertEquals(TaskId("taken"), vm.uiState.picker?.replaceConfirmation?.id, "a task on another goal asks first")
    }

    private fun GoalsViewModel.detail() = assertIs<GoalDetailState.Loaded>(uiState.detail).detail
}
