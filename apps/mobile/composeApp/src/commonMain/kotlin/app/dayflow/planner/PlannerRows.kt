package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import kotlinx.datetime.LocalDateTime

/** One row of the weekly list. The screen renders [plannerRows] in order, so a row's list index is its position. */
sealed interface PlannerRow {
    /** A stable list key, unique within one week's rows. */
    val key: String

    /** The single "Nothing planned…" line of a week without tasks (A-09). */
    data object EmptyWeek : PlannerRow {
        override val key: String get() = "empty-week"
    }

    /** A category header, shown for all six categories. Counts come from the latest repository emission. */
    data class Header(val category: Category, val completedCount: Int, val totalCount: Int, val isExpanded: Boolean) :
        PlannerRow {
        override val key: String get() = "header-${category.id}"
    }

    /** A task inside an expanded category. */
    data class TaskItem(val task: Task) : PlannerRow {
        override val key: String get() = "task-${task.id.value}"
    }

    /** The "Due today" section heading of the current week's due overview, with the number of tasks due today. */
    data class DueTodayHeader(val count: Int) : PlannerRow {
        override val key: String get() = "due-today-header"
    }

    /**
     * A task in the due overview. The same task may also be listed under its category, so the key is prefixed by
     * [section]; overview rows have a checkbox and open the editor, but no swipe actions.
     */
    data class DueItem(val task: Task, val section: DueSection) : PlannerRow {
        override val key: String
            get() = when (section) {
                DueSection.TODAY -> "due-${task.id.value}"
                DueSection.OVERDUE -> "overdue-${task.id.value}"
            }
    }

    /**
     * The "Due today" toggle below its tasks, shown only when more than [DUE_TODAY_PREVIEW] are due today: "Show all N"
     * while collapsed and "Show fewer" while [isExpanded]. One key in both states, so focus stays on it when it flips.
     */
    data class DueTodayToggle(val count: Int, val isExpanded: Boolean) : PlannerRow {
        override val key: String get() = "due-toggle"
    }

    /** The "Overdue (N)" toggle; the section starts collapsed. */
    data class OverdueHeader(val count: Int, val isExpanded: Boolean) : PlannerRow {
        override val key: String get() = "overdue-header"
    }

    /** "Couldn't load due tasks" with Try again. */
    data object DueFailed : PlannerRow {
        override val key: String get() = "due-failed"
    }
}

/** The due-overview section a [PlannerRow.DueItem] belongs to. */
enum class DueSection { TODAY, OVERDUE }

/** "Due today" lists at most this many tasks until "Show all" is used. */
const val DUE_TODAY_PREVIEW: Int = 3

/**
 * Whether this row's task shows its due label: category rows and Overdue rows do, while rows under the "Due today"
 * heading do not, because the heading already says it.
 */
fun PlannerRow.showsDueLabel(): Boolean = when (this) {
    is PlannerRow.TaskItem -> true
    is PlannerRow.DueItem -> section == DueSection.OVERDUE
    else -> false
}

/**
 * The current week's due overview rows (O1): "Due today" only when tasks are due today, listing at most
 * [DUE_TODAY_PREVIEW] of them unless [isDueTodayExpanded], then the toggle when more than [DUE_TODAY_PREVIEW] are due;
 * then "Overdue (N)" when tasks are overdue, with its tasks only while [isOverdueExpanded]. Empty sections are hidden;
 * a failed load shows one row.
 */
fun dueOverviewRows(
    overview: DueOverviewState,
    isDueTodayExpanded: Boolean,
    isOverdueExpanded: Boolean,
): List<PlannerRow> = when (overview) {
    DueOverviewState.Hidden -> emptyList()
    DueOverviewState.Failed -> listOf(PlannerRow.DueFailed)
    is DueOverviewState.Loaded -> buildList {
        val today = overview.dueToday
        if (today.isNotEmpty()) {
            add(PlannerRow.DueTodayHeader(today.size))
            val shown = if (isDueTodayExpanded) today else today.take(DUE_TODAY_PREVIEW)
            shown.forEach { add(PlannerRow.DueItem(it, DueSection.TODAY)) }
            if (today.size > DUE_TODAY_PREVIEW) add(PlannerRow.DueTodayToggle(today.size, isDueTodayExpanded))
        }
        val overdue = overview.overdue
        if (overdue.isNotEmpty()) {
            add(PlannerRow.OverdueHeader(overdue.size, isOverdueExpanded))
            if (isOverdueExpanded) overdue.forEach { add(PlannerRow.DueItem(it, DueSection.OVERDUE)) }
        }
    }
}

/**
 * The rows of a loaded week: the empty-week line when the week has no tasks, then each category's header in catalog
 * order followed by its tasks (D-15 order) only while it is expanded. [choices] are the week's recorded expansion
 * choices; a category without one is expanded when it has tasks (U-06).
 */
fun plannerRows(content: WeekContent.Loaded, choices: Map<Category, Boolean>): List<PlannerRow> = buildList {
    if (content.isEmpty) add(PlannerRow.EmptyWeek)
    content.groups.forEach { group ->
        val expanded = choices[group.category] ?: group.tasks.isNotEmpty()
        add(PlannerRow.Header(group.category, group.completedCount, group.totalCount, expanded))
        if (expanded) group.tasks.forEach { add(PlannerRow.TaskItem(it)) }
    }
}

/**
 * The rows of the selected week, led by the due overview on the current week only; empty while the week is loading
 * or failed.
 */
fun WeeklyPlannerUiState.plannerRows(): List<PlannerRow> {
    val loaded = content as? WeekContent.Loaded ?: return emptyList()
    val overview = if (selectedWeek == currentWeek) {
        dueOverviewRows(dueOverview, isDueTodayExpanded, isOverdueExpanded)
    } else {
        emptyList()
    }
    return overview + plannerRows(loaded, expansionChoices[selectedWeek].orEmpty())
}

/**
 * The list index of [taskId]'s row under its category; null while it is not shown (not loaded yet, or its category is
 * collapsed). Overview rows are never matched.
 */
fun List<PlannerRow>.rowIndexOf(taskId: TaskId): Int? =
    indexOfFirst { it is PlannerRow.TaskItem && it.task.id == taskId }.takeIf { it >= 0 }

/**
 * One entry of the shortcut row at the top of the weekly list, above the due overview, on every week (S-05, a design
 * default for owner review).
 */
sealed interface PlannerShortcut {
    /** A stable key, unique within the row. */
    val key: String

    /** Opens the Inbox. [count] is the number of unfinished Inbox tasks, or null until the Inbox has loaded. */
    data class Inbox(val count: Int?) : PlannerShortcut {
        override val key: String get() = "shortcut-inbox"
    }

    /** Opens the review of unfinished tasks from earlier weeks; listed only while [count] > 0. */
    data class Review(val count: Int) : PlannerShortcut {
        override val key: String get() = "shortcut-review"
    }

    /** Opens the completion history. */
    data object History : PlannerShortcut {
        override val key: String get() = "shortcut-history"
    }

    /** Opens Lists (AC-57); always listed, after History. */
    data object Lists : PlannerShortcut {
        override val key: String get() = "shortcut-lists"
    }
}

/**
 * The shortcut row: "Inbox N" ([inbox]'s unfinished tasks, no count while it is not loaded), "Review N" only when
 * [review] has loaded with at least one task (AC-39), "History" and "Lists" (AC-57).
 */
fun plannerShortcuts(inbox: TaskListState, review: TaskListState): List<PlannerShortcut> = buildList {
    val inboxCount = (inbox as? TaskListState.Loaded)?.tasks?.count { !it.isCompleted }
    add(PlannerShortcut.Inbox(inboxCount))
    val reviewCount = (review as? TaskListState.Loaded)?.tasks?.size ?: 0
    if (reviewCount > 0) add(PlannerShortcut.Review(reviewCount))
    add(PlannerShortcut.History)
    add(PlannerShortcut.Lists)
}

/** The shortcut row for this state; see [plannerShortcuts]. */
fun WeeklyPlannerUiState.shortcuts(): List<PlannerShortcut> = plannerShortcuts(inbox, review)

/** Whether a row shows the small bell: the task is unfinished and its reminder is after [now] (local wall-clock). */
fun Task.hasUpcomingReminder(now: LocalDateTime): Boolean {
    val reminder = reminderAt ?: return false
    return !isCompleted && reminder > now
}
