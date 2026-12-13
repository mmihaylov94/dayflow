package app.dayflow.task

import kotlinx.datetime.LocalDate

/** The most results a search returns (AC-CS26); one more is read to know whether the list was cut. */
const val TASK_SEARCH_LIMIT: Int = 300

/**
 * A task search over every stored task (V2 section 3): [text] matched against titles, notes and subtask titles, and the
 * filter groups. An empty set means any value of that group; groups combine with AND, values within a group with OR.
 * [status] is already resolved by the caller (an explicit filter, else the Show completed preference).
 */
data class TaskSearchQuery(
    val text: String,
    val categories: Set<CategoryId>,
    val priorities: Set<TaskPriority>,
    val status: CompletionFilter,
    val scheduling: SchedulingFilter,
    val plannedDay: PlannedDayFilter,
) {
    /** [text] trimmed and as [searchKey]: what is matched; empty matches every task. */
    val textKey: String get() = searchKey(text.trim())

    /** Whether the text is blank and no filter narrows the search (the status counts only when not [CompletionFilter.ALL]). */
    val isUnfiltered: Boolean
        get() = text.isBlank() && categories.isEmpty() && priorities.isEmpty() && status == CompletionFilter.ALL &&
            scheduling == SchedulingFilter.All && plannedDay == PlannedDayFilter.ANY
}

/** The completion status filter: every task, unfinished only, or completed only. */
enum class CompletionFilter { ALL, INCOMPLETE, COMPLETED }

/** The scheduling filter: all weeks and the Backlog, one week, or the Backlog only. */
sealed interface SchedulingFilter {
    data object All : SchedulingFilter

    data class Week(val week: WeekStart) : SchedulingFilter

    data object Backlog : SchedulingFilter
}

/**
 * The planned-day filter: tasks planned within the inclusive [range], and/or tasks with no planned day when
 * [undated]. Neither set means any.
 */
data class PlannedDayFilter(val range: ClosedRange<LocalDate>?, val undated: Boolean) {
    companion object {
        val ANY: PlannedDayFilter = PlannedDayFilter(range = null, undated = false)
    }
}

/**
 * A search's tasks in the search order ([taskSearchOrder]), at most [TASK_SEARCH_LIMIT]; [truncated] when more tasks
 * matched and only the first [TASK_SEARCH_LIMIT] in that order are kept.
 */
data class TaskSearchResult(val tasks: List<Task>, val truncated: Boolean)

/**
 * Whether [task], whose subtask titles are [subtaskTitles], matches [query]: the same rules the repository's SQL applies
 * (the fakes use this). Text: any of the title, notes or a subtask title contains [TaskSearchQuery.textKey] after
 * [searchKey] (literal: `%`, `_`, `'` and `\` have no special meaning). Filters as [TaskSearchQuery] says.
 */
fun matchesSearch(task: Task, subtaskTitles: List<String>, query: TaskSearchQuery): Boolean {
    val key = query.textKey
    val textMatches = key.isEmpty() || searchKey(task.title).contains(key) ||
        searchKey(task.notes.orEmpty()).contains(key) || subtaskTitles.any { searchKey(it).contains(key) }
    val categoryMatches = query.categories.isEmpty() || task.categoryId in query.categories
    val priorityMatches = query.priorities.isEmpty() || task.priority in query.priorities
    val statusMatches = when (query.status) {
        CompletionFilter.ALL -> true
        CompletionFilter.INCOMPLETE -> !task.isCompleted
        CompletionFilter.COMPLETED -> task.isCompleted
    }
    val schedulingMatches = when (val scheduling = query.scheduling) {
        SchedulingFilter.All -> true
        SchedulingFilter.Backlog -> task.weekStart == null
        is SchedulingFilter.Week -> task.weekStart == scheduling.week
    }
    val planned = query.plannedDay
    val due = task.dueDate
    val plannedMatches = (planned.range == null && !planned.undated) ||
        (planned.range != null && due != null && due in planned.range) ||
        (planned.undated && due == null)
    return textMatches && categoryMatches && priorityMatches && statusMatches && schedulingMatches && plannedMatches
}

/**
 * The search order (AC-CS27), which the repository applies in SQL: the Backlog first in [TaskInboxOrder], then the
 * weeks newest first, each in [taskDisplayOrder] with [position] (unknown categories last).
 */
fun taskSearchOrder(position: (CategoryId) -> Int): Comparator<Task> {
    val display = taskDisplayOrder(position)
    return Comparator { a, b ->
        val aWeek = a.weekStart
        val bWeek = b.weekStart
        when {
            aWeek == null && bWeek == null -> TaskInboxOrder.compare(a, b)
            aWeek == null -> -1
            bWeek == null -> 1
            aWeek != bWeek -> bWeek.compareTo(aWeek)
            else -> display.compare(a, b)
        }
    }
}
