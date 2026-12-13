package app.dayflow.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.data.CategoryOperations
import app.dayflow.data.PlannerPreferences
import app.dayflow.data.TaskSearchOperations
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.Task
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskSearchQuery
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** Text input waits this long after the last keystroke before it searches (AC-CS26); filters apply at once. */
val SEARCH_DEBOUNCE = 250.milliseconds

/** A search that has not answered within this time shows its loading state; a faster one never flickers (plan §10). */
val SEARCH_LOADING_DELAY = 300.milliseconds

/** The earliest and latest planned days a one-sided range reaches (a single bound is allowed, decisions/003). */
private val EarliestDay = LocalDate(1, 1, 1)
private val LatestDay = LocalDate(9999, 12, 31)

/**
 * Search's filter groups (AC-CS28). [status] is the explicit status choice, or null while it follows the Show completed
 * preference (AC-CS39). [from] and [to] are the planned-day range bounds as chosen; an end before the start is shown
 * as an error and not applied (AC-CS30).
 */
data class SearchFilters(
    val categories: Set<CategoryId> = emptySet(),
    val priorities: Set<TaskPriority> = emptySet(),
    val status: CompletionFilter? = null,
    val scheduling: SchedulingFilter = SchedulingFilter.All,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val undated: Boolean = false,
) {
    /** "End date must be on or after the start date." shows while true. */
    val isRangeInvalid: Boolean get() = from != null && to != null && to < from

    /** The applied range: both bounds inclusive, a missing bound open; null when unset or invalid. */
    val range: ClosedRange<LocalDate>?
        get() = if (isRangeInvalid || (from == null && to == null)) null else (from ?: EarliestDay)..(to ?: LatestDay)

    /** The number of active groups for the badge ("Filters, 3 active"); status counts only when explicit (AC-CS29). */
    val activeCount: Int
        get() = listOf(
            categories.isNotEmpty(),
            priorities.isNotEmpty(),
            status != null,
            scheduling != SchedulingFilter.All,
            range != null || undated,
        ).count { it }
}

/** What Search's list shows. */
sealed interface SearchResultsState {
    /** Blank text and no filter: "Search titles, notes and subtasks, or use filters." and nothing listed (AC-CS25). */
    data object Hint : SearchResultsState

    /** A search has not answered for [SEARCH_LOADING_DELAY]. */
    data object Loading : SearchResultsState

    /** The matching tasks in the search order; [truncated] adds the 300-match footer (AC-CS26). */
    data class Loaded(val tasks: List<Task>, val truncated: Boolean) : SearchResultsState

    /** The search failed; "Try again" retries it. */
    data object Failed : SearchResultsState
}

/**
 * Everything Search shows (V2 section 3). [text] is the field as typed; [filters] apply at once and [text] after
 * [SEARCH_DEBOUNCE]. [requestsFieldFocus] asks the screen to focus the field (and open the keyboard) once, when Search
 * opens; returning from details does not ask again. [lastLoaded] is the last loaded result, kept while a newer query is
 * Loading so the list and the planner's view of it do not drop out (repair round 1, M2 and Minor 7). [isFilterSheetOpen]
 * lives here so the open sheet survives details and the editor drawn over Search.
 */
data class TaskSearchUiState(
    val text: String = "",
    val filters: SearchFilters = SearchFilters(),
    val showCompleted: Boolean = true,
    val categories: List<Category> = emptyList(),
    val results: SearchResultsState = SearchResultsState.Hint,
    val requestsFieldFocus: Boolean = true,
    val lastLoaded: SearchResultsState.Loaded? = null,
    val isFilterSheetOpen: Boolean = false,
) {
    /** The status searched: the explicit choice, else All while Show completed is on and Incomplete while it is off. */
    val effectiveStatus: CompletionFilter
        get() = filters.status ?: if (showCompleted) CompletionFilter.ALL else CompletionFilter.INCOMPLETE

    /** The results the list shows: the loaded ones, or while a newer query is Loading the last loaded ones. */
    val shownResults: SearchResultsState.Loaded?
        get() = results as? SearchResultsState.Loaded ?: lastLoaded.takeIf { results == SearchResultsState.Loading }

    /** The tasks the list shows, or null while it shows none (pushed to the planner, M2). */
    val loadedTasks: List<Task>? get() = shownResults?.tasks
}

/**
 * Search's state holder (V2 section 3, plan section 8): the text and filters, the debounced query and its live
 * results from [search] (all weeks and the Backlog, stored rows only), the catalog from [categories] (a deleted
 * category leaves the selection, AC-CS33) and the Show completed preference from [preferences] (the default status,
 * AC-CS39; never written here). [reset] clears everything when Search is left for its tab. Row actions belong to the
 * planner ViewModel, which sees the results through `showSearchResults`.
 */
@OptIn(FlowPreview::class)
class TaskSearchViewModel(
    private val search: TaskSearchOperations,
    private val categories: CategoryOperations,
    private val preferences: PlannerPreferences,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(coroutineScope) {

    var uiState: TaskSearchUiState by mutableStateOf(TaskSearchUiState())
        private set

    private val text = MutableStateFlow("")
    private val filters = MutableStateFlow(SearchFilters())
    private val showCompleted = MutableStateFlow(true)

    /** Incremented by [retry] and [reset], so an equal query is searched again. */
    private val attempt = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            try {
                categories.observeCategories().collect { catalog ->
                    uiState = uiState.copy(categories = catalog)
                    val known = catalog.map { it.id }.toSet()
                    val selected = filters.value.categories
                    if (catalog.isNotEmpty() && !known.containsAll(selected)) {
                        updateFilters { it.copy(categories = selected intersect known) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: the last catalog stays.
            }
        }
        viewModelScope.launch {
            try {
                preferences.observeShowCompleted().collect { show ->
                    showCompleted.value = show
                    uiState = uiState.copy(showCompleted = show)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: Show completed reads as on.
            }
        }
        viewModelScope.launch {
            val debouncedText = text.debounce { if (it.isBlank()) 0.milliseconds else SEARCH_DEBOUNCE }
            combine(debouncedText, filters, showCompleted, attempt) { t, f, show, n -> Request(queryFor(t, f, show), n) }
                .collectLatest { request -> run(request.query) }
        }
    }

    private data class Request(val query: TaskSearchQuery?, val attempt: Int)

    /** The query for [text] and [filters], or null while the text is blank and no filter is active (the hint). */
    private fun queryFor(text: String, filters: SearchFilters, showCompleted: Boolean): TaskSearchQuery? {
        if (text.isBlank() && filters.activeCount == 0) return null
        val status = filters.status ?: if (showCompleted) CompletionFilter.ALL else CompletionFilter.INCOMPLETE
        return TaskSearchQuery(
            text = text,
            categories = filters.categories,
            priorities = filters.priorities,
            status = status,
            scheduling = filters.scheduling,
            plannedDay = PlannedDayFilter(filters.range, filters.undated),
        )
    }

    private suspend fun run(query: TaskSearchQuery?) {
        if (query == null) {
            uiState = uiState.copy(results = SearchResultsState.Hint, lastLoaded = null)
            return
        }
        coroutineScope {
            val loading = launch {
                delay(SEARCH_LOADING_DELAY)
                uiState = uiState.copy(results = SearchResultsState.Loading)
            }
            try {
                search.observeSearch(query).collect { result ->
                    loading.cancel()
                    val loaded = SearchResultsState.Loaded(result.tasks, result.truncated)
                    uiState = uiState.copy(results = loaded, lastLoaded = loaded)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading.cancel()
                uiState = uiState.copy(results = SearchResultsState.Failed, lastLoaded = null)
            }
        }
    }

    /** The field changed: searched after [SEARCH_DEBOUNCE]. */
    fun updateText(value: String) {
        uiState = uiState.copy(text = value)
        text.value = value
    }

    /** The field's clear (×): empties the text only; the filters stay (AC-CS29). */
    fun clearText() = updateText("")

    /** Clears the one-shot field focus request once the screen has focused the field. */
    fun acknowledgeFieldFocus() {
        if (uiState.requestsFieldFocus) uiState = uiState.copy(requestsFieldFocus = false)
    }

    fun toggleCategory(id: CategoryId) = updateFilters {
        it.copy(categories = if (id in it.categories) it.categories - id else it.categories + id)
    }

    fun togglePriority(priority: TaskPriority) = updateFilters {
        it.copy(priorities = if (priority in it.priorities) it.priorities - priority else it.priorities + priority)
    }

    /** An explicit status overrides Show completed for this search only; the preference is never written (AC-CS39). */
    fun selectStatus(status: CompletionFilter) = updateFilters { it.copy(status = status) }

    fun selectScheduling(scheduling: SchedulingFilter) = updateFilters { it.copy(scheduling = scheduling) }

    fun setRangeStart(date: LocalDate?) = updateFilters { it.copy(from = date) }

    fun setRangeEnd(date: LocalDate?) = updateFilters { it.copy(to = date) }

    fun toggleUndated() = updateFilters { it.copy(undated = !it.undated) }

    /** "Clear all" (and the empty state's "Clear filters"): every group resets, status follows Show completed again. */
    fun clearFilters() = updateFilters { SearchFilters() }

    fun openFilterSheet() {
        uiState = uiState.copy(isFilterSheetOpen = true)
    }

    fun closeFilterSheet() {
        uiState = uiState.copy(isFilterSheetOpen = false)
    }

    /** "Try again" after a failure. */
    fun retry() {
        attempt.value += 1
    }

    /** Leaving Search for its tab: the text, filters and results reset, and the next opening focuses the field. */
    fun reset() {
        uiState = uiState.copy(
            text = "",
            filters = SearchFilters(),
            requestsFieldFocus = true,
            results = SearchResultsState.Hint,
            lastLoaded = null,
            isFilterSheetOpen = false,
        )
        text.value = ""
        filters.value = SearchFilters()
        attempt.value += 1
    }

    private inline fun updateFilters(change: (SearchFilters) -> SearchFilters) {
        val updated = change(filters.value)
        filters.value = updated
        uiState = uiState.copy(filters = updated)
    }
}
