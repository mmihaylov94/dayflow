package app.dayflow.planner

import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.task.CompletionFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskPriority
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** Search's state holder (V2 section 3, AC-CS25 to AC-CS39): hint, debounce, filters, status default, range and reset. */
class TaskSearchViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val search = FakeTaskSearch(tasks)
    private val categories = FakeCategoryOperations()
    private val preferences = FakePlannerPreferences()

    private fun TestScope.newViewModel() = TaskSearchViewModel(search, categories, preferences, backgroundScope).also { runCurrent() }

    @Test
    fun blankTextWithoutFiltersShowsTheHintAndRunsNoQuery() = runTest {
        val vm = newViewModel()

        assertEquals(SearchResultsState.Hint, vm.uiState.results)
        assertTrue(search.queries.isEmpty())
        assertEquals(0, vm.uiState.filters.activeCount)
    }

    @Test
    fun textSearchesAfterTheDebounce() = runTest {
        tasks.seed(testTask("m", title = "Buy milk", weekStart = thisWeek), testTask("b", title = "Call bank", weekStart = null))
        val vm = newViewModel()

        vm.updateText("milk")
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds - 1)
        runCurrent()
        assertTrue(search.queries.isEmpty(), "not before the debounce")

        advanceTimeBy(2)
        runCurrent()
        val loaded = assertIs<SearchResultsState.Loaded>(vm.uiState.results)
        assertEquals(listOf("m"), loaded.tasks.map { it.id.value })
        assertEquals(CompletionFilter.ALL, search.queries.last().status, "Show completed on: All by default")
    }

    @Test
    fun filtersApplyAtOnceAndCountActiveGroups() = runTest {
        tasks.seed(testTask("w", category = TestCategories.WORK_TASKS, weekStart = null))
        val vm = newViewModel()

        vm.toggleCategory(TestCategories.WORK_TASKS.id)
        vm.togglePriority(TaskPriority.HIGH)
        vm.togglePriority(TaskPriority.LOW)
        runCurrent()

        assertEquals(2, vm.uiState.filters.activeCount, "priority counts once however many are chosen")
        assertEquals(setOf(TaskPriority.HIGH, TaskPriority.LOW), search.queries.last().priorities)
        assertEquals("Filters, 2 active", PlannerText.filtersLabel(vm.uiState.filters.activeCount))

        vm.selectStatus(CompletionFilter.COMPLETED)
        vm.selectScheduling(SchedulingFilter.Backlog)
        vm.toggleUndated()
        runCurrent()
        assertEquals(5, vm.uiState.filters.activeCount)

        vm.clearFilters()
        runCurrent()
        assertEquals(0, vm.uiState.filters.activeCount)
        assertEquals(SearchResultsState.Hint, vm.uiState.results)
    }

    @Test
    fun statusFollowsShowCompletedUntilChosen() = runTest {
        preferences.setShowCompleted(false)
        val vm = newViewModel()

        vm.updateText("a")
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(CompletionFilter.INCOMPLETE, search.queries.last().status)
        assertEquals(0, vm.uiState.filters.activeCount, "a followed status is not an active filter")

        vm.selectStatus(CompletionFilter.ALL)
        runCurrent()
        assertEquals(CompletionFilter.ALL, search.queries.last().status)
        assertEquals(1, vm.uiState.filters.activeCount)
        assertEquals(listOf(false), preferences.showCompletedWrites, "the preference is never written by Search")
    }

    @Test
    fun anEndBeforeTheStartIsNotAppliedAndASingleBoundIsOpen() = runTest {
        val vm = newViewModel()
        val start = LocalDate.parse("2026-12-10")

        vm.setRangeStart(start)
        runCurrent()
        val open = search.queries.last().plannedDay.range
        assertEquals(start, open?.start)
        assertTrue(open!!.endInclusive > LocalDate.parse("2100-01-01"))

        vm.setRangeEnd(LocalDate.parse("2026-12-08"))
        runCurrent()
        assertTrue(vm.uiState.filters.isRangeInvalid)
        assertNull(vm.uiState.filters.range)
    }

    @Test
    fun aDeletedCategoryLeavesTheSelection() = runTest {
        val vm = newViewModel()
        vm.toggleCategory(TestCategories.RANDOM.id)
        runCurrent()

        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        assertTrue(vm.uiState.filters.categories.isEmpty())
    }

    @Test
    fun aFailedSearchShowsFailureAndRetrySearchesAgain() = runTest {
        search.failObserve = IllegalStateException("disk")
        val vm = newViewModel()
        vm.updateText("x")
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(SearchResultsState.Failed, vm.uiState.results)

        search.failObserve = null
        vm.retry()
        runCurrent()
        assertIs<SearchResultsState.Loaded>(vm.uiState.results)
    }

    @Test
    fun resetClearsTextFiltersAndAsksForFocusAgain() = runTest {
        val vm = newViewModel()
        vm.acknowledgeFieldFocus()
        vm.updateText("milk")
        vm.toggleUndated()

        vm.reset()
        runCurrent()

        assertEquals("", vm.uiState.text)
        assertEquals(SearchFilters(), vm.uiState.filters)
        assertTrue(vm.uiState.requestsFieldFocus)
        assertEquals(SearchResultsState.Hint, vm.uiState.results)
    }
}
