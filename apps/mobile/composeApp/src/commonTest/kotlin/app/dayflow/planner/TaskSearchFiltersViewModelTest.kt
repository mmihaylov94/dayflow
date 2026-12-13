package app.dayflow.planner

import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TASK_SEARCH_LIMIT
import app.dayflow.task.TaskPriority
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/**
 * Search filters beyond [TaskSearchViewModelTest] (V2 section 3, AC-CS25 to AC-CS33): the query each group builds, the
 * badge, Clear all, a bad range, a deleted category leaving the selection, the blank hint, the debounce and the footer.
 */
class TaskSearchFiltersViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val search = FakeTaskSearch(tasks)
    private val categories = FakeCategoryOperations()
    private val preferences = FakePlannerPreferences()

    private fun TestScope.newViewModel() = TaskSearchViewModel(search, categories, preferences, backgroundScope).also { runCurrent() }

    private fun TestScope.typed(vm: TaskSearchViewModel, text: String) {
        vm.updateText(text)
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private fun loaded(vm: TaskSearchViewModel) = assertIs<SearchResultsState.Loaded>(vm.uiState.results)

    @Test
    fun theQueryOrsWithinAGroupAndAndsAcrossGroups() = runTest {
        tasks.seed(
            testTask("a", title = "Run", category = TestCategories.FITNESS, weekStart = thisWeek, priority = TaskPriority.HIGH),
            testTask("b", title = "Run", category = TestCategories.EVENTS, weekStart = thisWeek, priority = TaskPriority.LOW),
            testTask("c", title = "Run", category = TestCategories.WORK_TASKS, weekStart = thisWeek, priority = TaskPriority.HIGH),
        )
        val vm = newViewModel()

        typed(vm, "run")
        vm.toggleCategory(TestCategories.FITNESS.id)
        vm.toggleCategory(TestCategories.EVENTS.id)
        vm.togglePriority(TaskPriority.HIGH)
        runCurrent()

        val query = search.queries.last()
        assertEquals(setOf(TestCategories.FITNESS.id, TestCategories.EVENTS.id), query.categories)
        assertEquals(setOf(TaskPriority.HIGH), query.priorities)
        assertEquals("run", query.text)
        assertEquals(listOf("a"), loaded(vm).tasks.map { it.id.value })
    }

    @Test
    fun aFilterAloneSearchesWithBlankText() = runTest {
        tasks.seed(testTask("a", category = TestCategories.FITNESS, weekStart = thisWeek), testTask("b", weekStart = null))
        val vm = newViewModel()
        assertEquals(SearchResultsState.Hint, vm.uiState.results)

        vm.selectScheduling(SchedulingFilter.Backlog)
        runCurrent()

        assertEquals(listOf("b"), loaded(vm).tasks.map { it.id.value })
        assertEquals("", search.queries.last().text)
        assertEquals(SchedulingFilter.Backlog, search.queries.last().scheduling)
    }

    @Test
    fun whitespaceOnlyTextWithoutFiltersKeepsTheHintAndRunsNoQuery() = runTest {
        val vm = newViewModel()

        typed(vm, "   ")

        assertEquals(SearchResultsState.Hint, vm.uiState.results)
        assertTrue(search.queries.isEmpty())
    }

    @Test
    fun theBadgeCountsGroupsNotValuesAndANeutralStatusIsNotCounted() = runTest {
        val vm = newViewModel()

        vm.toggleCategory(TestCategories.FITNESS.id)
        vm.toggleCategory(TestCategories.EVENTS.id)
        assertEquals(1, vm.uiState.filters.activeCount)
        vm.setRangeStart(LocalDate.parse("2026-12-08"))
        vm.toggleUndated()
        assertEquals(2, vm.uiState.filters.activeCount, "a range and Undated are one group")
        vm.selectScheduling(SchedulingFilter.Week(thisWeek))
        assertEquals(3, vm.uiState.filters.activeCount)
        vm.selectStatus(CompletionFilter.INCOMPLETE)
        assertEquals(4, vm.uiState.filters.activeCount)
        assertEquals("Filters, 4 active", PlannerText.filtersLabel(vm.uiState.filters.activeCount))
        assertEquals("Filters", PlannerText.filtersLabel(0))
    }

    @Test
    fun clearAllResetsEveryGroupButKeepsTheText() = runTest {
        val vm = newViewModel()
        typed(vm, "milk")
        vm.toggleCategory(TestCategories.FITNESS.id)
        vm.selectStatus(CompletionFilter.COMPLETED)
        vm.toggleUndated()
        runCurrent()

        vm.clearFilters()
        runCurrent()

        assertEquals(SearchFilters(), vm.uiState.filters)
        assertEquals("milk", vm.uiState.text)
        assertEquals(CompletionFilter.ALL, search.queries.last().status)
        assertTrue(search.queries.last().categories.isEmpty())
    }

    @Test
    fun clearingTheTextKeepsTheFiltersAndSearchesWithThem() = runTest {
        tasks.seed(testTask("a", category = TestCategories.FITNESS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(TestCategories.FITNESS.id)
        typed(vm, "zzz")
        assertTrue(loaded(vm).tasks.isEmpty())

        vm.clearText()
        runCurrent()

        assertEquals("", vm.uiState.text)
        assertEquals(setOf(TestCategories.FITNESS.id), vm.uiState.filters.categories)
        assertEquals(listOf("a"), loaded(vm).tasks.map { it.id.value }, "blank text is searched at once, without the debounce")
    }

    @Test
    fun theRangeIsInclusiveAndAnInvalidOneIsShownButNotApplied() = runTest {
        val vm = newViewModel()
        vm.setRangeStart(LocalDate.parse("2026-12-08"))
        vm.setRangeEnd(LocalDate.parse("2026-12-10"))
        runCurrent()
        assertEquals(LocalDate.parse("2026-12-08")..LocalDate.parse("2026-12-10"), search.queries.last().plannedDay.range)
        assertEquals(1, vm.uiState.filters.activeCount)

        vm.setRangeEnd(LocalDate.parse("2026-12-01"))
        runCurrent()

        assertTrue(vm.uiState.filters.isRangeInvalid)
        assertNull(vm.uiState.filters.range)
        assertEquals(0, vm.uiState.filters.activeCount, "an invalid range filters nothing")
        assertEquals(SearchResultsState.Hint, vm.uiState.results)

        vm.setRangeEnd(LocalDate.parse("2026-12-09"))
        runCurrent()
        assertFalse(vm.uiState.filters.isRangeInvalid)
        assertEquals(LocalDate.parse("2026-12-08")..LocalDate.parse("2026-12-09"), search.queries.last().plannedDay.range)
    }

    @Test
    fun undatedAloneAndWithARangeAreOneGroupWithTheRightQuery() = runTest {
        val vm = newViewModel()

        vm.toggleUndated()
        runCurrent()
        assertTrue(search.queries.last().plannedDay.undated)
        assertNull(search.queries.last().plannedDay.range)

        vm.setRangeStart(LocalDate.parse("2026-12-08"))
        vm.setRangeEnd(LocalDate.parse("2026-12-08"))
        runCurrent()
        assertTrue(search.queries.last().plannedDay.undated)
        assertEquals(LocalDate.parse("2026-12-08")..LocalDate.parse("2026-12-08"), search.queries.last().plannedDay.range)
        assertEquals(1, vm.uiState.filters.activeCount)

        vm.toggleUndated()
        vm.setRangeStart(null)
        vm.setRangeEnd(null)
        runCurrent()
        assertEquals(0, vm.uiState.filters.activeCount)
    }

    @Test
    fun aDeletedCategoryLeavesTheSelectionAndTheSearchRunsAgainWithoutIt() = runTest {
        tasks.seed(testTask("a", category = TestCategories.FITNESS, weekStart = thisWeek), testTask("b", category = TestCategories.RANDOM, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(TestCategories.FITNESS.id)
        vm.toggleCategory(TestCategories.RANDOM.id)
        runCurrent()
        assertEquals(setOf("a", "b"), loaded(vm).tasks.map { it.id.value }.toSet())

        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        assertEquals(setOf(TestCategories.FITNESS.id), vm.uiState.filters.categories)
        assertEquals(setOf(TestCategories.FITNESS.id), search.queries.last().categories)
        assertEquals(1, vm.uiState.filters.activeCount)
        assertEquals(5, vm.uiState.categories.size)
    }

    @Test
    fun deletingTheOnlySelectedCategoryReturnsToTheHintWhenNothingElseNarrows() = runTest {
        val vm = newViewModel()
        vm.toggleCategory(TestCategories.RANDOM.id)
        runCurrent()
        assertIs<SearchResultsState.Loaded>(vm.uiState.results)

        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        assertEquals(0, vm.uiState.filters.activeCount)
        assertEquals(SearchResultsState.Hint, vm.uiState.results)
    }

    @Test
    fun aRenamedCategoryKeepsItsSelectionAndShowsItsNewName() = runTest {
        val vm = newViewModel()
        vm.toggleCategory(TestCategories.FITNESS.id)
        runCurrent()

        categories.renameCategory(TestCategories.FITNESS.id, "Gym")
        runCurrent()

        assertEquals(setOf(TestCategories.FITNESS.id), vm.uiState.filters.categories)
        assertEquals("Gym", vm.uiState.categories.single { it.id == TestCategories.FITNESS.id }.name)
    }

    @Test
    fun rapidTypingSearchesOnlyTheLastText() = runTest {
        val vm = newViewModel()

        vm.updateText("m")
        advanceTimeBy(100)
        vm.updateText("mi")
        advanceTimeBy(100)
        vm.updateText("mil")
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()

        assertEquals(listOf("mil"), search.queries.map { it.text })
    }

    @Test
    fun aFilterChangeDoesNotWaitForTheDebounce() = runTest {
        val vm = newViewModel()

        vm.togglePriority(TaskPriority.LOW)
        runCurrent()

        assertEquals(1, search.queries.size)
    }

    @Test
    fun theLiveListFollowsATaskChange() = runTest {
        tasks.seed(testTask("a", title = "Milk", weekStart = thisWeek))
        val vm = newViewModel()
        typed(vm, "milk")
        assertEquals(1, loaded(vm).tasks.size)

        tasks.seed(testTask("b", title = "Oat milk", weekStart = null))
        runCurrent()

        assertEquals(2, loaded(vm).tasks.size)
    }

    @Test
    fun moreThanThreeHundredMatchesGiveThreeHundredAndTheTruncatedFooter() = runTest {
        tasks.seed(*Array(TASK_SEARCH_LIMIT + 1) { testTask("t${it.toString().padStart(3, '0')}", title = "bulk $it", weekStart = thisWeek) })
        val vm = newViewModel()

        typed(vm, "bulk")

        val result = loaded(vm)
        assertEquals(TASK_SEARCH_LIMIT, result.tasks.size)
        assertTrue(result.truncated)
        assertEquals("Showing the first 300 matches. Refine your search.", PlannerText.SEARCH_TRUNCATED)
    }

    @Test
    fun exactlyThreeHundredMatchesHaveNoFooter() = runTest {
        tasks.seed(*Array(TASK_SEARCH_LIMIT) { testTask("t${it.toString().padStart(3, '0')}", title = "bulk $it", weekStart = thisWeek) })
        val vm = newViewModel()

        typed(vm, "bulk")

        assertFalse(loaded(vm).truncated)
        assertEquals(TASK_SEARCH_LIMIT, loaded(vm).tasks.size)
    }

    @Test
    fun anEmptyResultIsLoadedAndNotTheHint() = runTest {
        val vm = newViewModel()

        typed(vm, "nothing matches")

        assertEquals(SearchResultsState.Loaded(emptyList(), truncated = false), vm.uiState.results)
        assertEquals(CategoryId("work_tasks"), TestCategories.WORK_TASKS.id)
    }

    // Repair round 1: M2 (filter sheet state) and Minor 7 (last loaded results while a newer query loads).

    @Test
    fun theFilterSheetOpenStateLivesInTheViewModelAndResetClosesIt() = runTest {
        val vm = newViewModel()
        assertFalse(vm.uiState.isFilterSheetOpen)

        vm.openFilterSheet()
        assertTrue(vm.uiState.isFilterSheetOpen)
        // Details and the editor draw over Search without touching the ViewModel: the state is simply still there.
        typed(vm, "anything")
        vm.togglePriority(TaskPriority.HIGH)
        runCurrent()
        assertTrue(vm.uiState.isFilterSheetOpen, "typing and filtering do not close it")

        vm.closeFilterSheet()
        assertFalse(vm.uiState.isFilterSheetOpen)

        vm.openFilterSheet()
        vm.reset()
        assertFalse(vm.uiState.isFilterSheetOpen, "leaving Search for its tab closes the sheet")
        assertEquals("", vm.uiState.text)
        assertEquals(SearchFilters(), vm.uiState.filters)
    }

    @Test
    fun whileANewerQueryLoadsTheLastLoadedResultsStayShownAndPushed() = runTest {
        tasks.seed(testTask("a", title = "Alpha", weekStart = thisWeek), testTask("b", title = "Beta", weekStart = thisWeek))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var gated = false
        val slow = object : app.dayflow.data.TaskSearchOperations {
            override fun observeSearch(query: app.dayflow.task.TaskSearchQuery) = kotlinx.coroutines.flow.flow<app.dayflow.task.TaskSearchResult> {
                if (gated) gate.await()
                emitAll(search.observeSearch(query))
            }
        }
        val vm = TaskSearchViewModel(slow, categories, preferences, backgroundScope).also { runCurrent() }
        typed(vm, "alpha")
        assertEquals(listOf("a"), loaded(vm).tasks.map { it.id.value })
        assertEquals(listOf("a"), vm.uiState.loadedTasks?.map { it.id.value })

        gated = true
        typed(vm, "beta")
        advanceTimeBy(SEARCH_LOADING_DELAY.inWholeMilliseconds + 1)
        runCurrent()

        assertEquals(SearchResultsState.Loading, vm.uiState.results)
        assertEquals(listOf("a"), vm.uiState.loadedTasks?.map { it.id.value }, "the planner keeps the last loaded results")
        assertEquals(listOf("a"), vm.uiState.shownResults?.tasks?.map { it.id.value })

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("b"), vm.uiState.loadedTasks?.map { it.id.value })
    }

    @Test
    fun aBlankQueryAndAFailureStopPushingTheOldResults() = runTest {
        tasks.seed(testTask("a", title = "Alpha", weekStart = thisWeek))
        val vm = newViewModel()
        typed(vm, "alpha")
        assertEquals(listOf("a"), vm.uiState.loadedTasks?.map { it.id.value })

        typed(vm, "")

        assertNull(vm.uiState.loadedTasks, "the hint has no list, so nothing is pushed")
        search.failObserve = IllegalStateException("db")
        typed(vm, "alpha")
        assertIs<SearchResultsState.Failed>(vm.uiState.results)
        assertNull(vm.uiState.loadedTasks)
    }
}
