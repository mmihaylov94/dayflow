package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.CategoryId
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

    /**
     * A category header, shown for every catalog category (and for the trailing "Unknown category" group while it has
     * tasks, [isUnknown]). Counts come from the latest repository emission.
     */
    data class Header(
        val category: Category,
        val completedCount: Int,
        val totalCount: Int,
        val isExpanded: Boolean,
        val isUnknown: Boolean = false,
    ) : PlannerRow {
        override val key: String get() = if (isUnknown) "header-unknown" else "header-${category.id.value}"
    }

    /** A task inside an expanded category. */
    data class TaskItem(val task: Task) : PlannerRow {
        override val key: String get() = "task-${task.id.value}"
    }

    /**
     * The "Planned today" section heading of the current week's overview, with the number of tasks planned today. It is
     * a toggle (AC-TA54): while [isCollapsed] only this header shows. One key in both states, so focus stays on it.
     */
    data class DueTodayHeader(val count: Int, val isCollapsed: Boolean = false) : PlannerRow {
        override val key: String get() = "due-today-header"
    }

    /**
     * A task in the due overview. The same task may also be listed under its category, so the key is prefixed by
     * [section]; overview rows have a checkbox, open the details page, swipe like Weekly rows and offer the task menu
     * (AC-TA57).
     */
    data class DueItem(val task: Task, val section: DueSection) : PlannerRow {
        override val key: String
            get() = when (section) {
                DueSection.TODAY -> "due-${task.id.value}"
                DueSection.OVERDUE -> "overdue-${task.id.value}"
            }
    }

    /**
     * The "Planned today" toggle below its tasks, shown only when more than [DUE_TODAY_PREVIEW] are planned today:
     * "Show all N" while collapsed and "Show fewer" while [isExpanded]. One key in both states, so focus stays on it when it flips.
     */
    data class DueTodayToggle(val count: Int, val isExpanded: Boolean) : PlannerRow {
        override val key: String get() = "due-toggle"
    }

    /** The "Past planned day (N)" toggle; the section starts collapsed. */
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

/** "Planned today" lists at most this many tasks until "Show all" is used. */
const val DUE_TODAY_PREVIEW: Int = 3

/**
 * How this row's task shows its planned day (AC-102): category rows show the short weekday, Past planned day rows the
 * weekday, day and month, and rows under the "Planned today" heading only their time, because the heading already says
 * the day.
 */
fun PlannerRow.dateStyle(): RowDateStyle = when (this) {
    is PlannerRow.TaskItem -> RowDateStyle.WEEKDAY
    is PlannerRow.DueItem -> if (section == DueSection.OVERDUE) RowDateStyle.DATE else RowDateStyle.NONE
    else -> RowDateStyle.NONE
}

/**
 * The current week's overview rows (O1): "Planned today" only when tasks are planned today. Collapsed
 * ([isDueTodayCollapsed], AC-TA54) it is only its header; otherwise it lists at most [DUE_TODAY_PREVIEW] of them unless
 * [isDueTodayExpanded], then the toggle when more than [DUE_TODAY_PREVIEW] are planned today. Then "Past planned day
 * (N)" when unfinished tasks have a planned day before today, with its tasks only while [isOverdueExpanded]. Empty
 * sections are hidden; a failed load shows one row.
 */
fun dueOverviewRows(
    overview: DueOverviewState,
    isDueTodayExpanded: Boolean,
    isOverdueExpanded: Boolean,
    isDueTodayCollapsed: Boolean = false,
): List<PlannerRow> = when (overview) {
    DueOverviewState.Hidden -> emptyList()
    DueOverviewState.Failed -> listOf(PlannerRow.DueFailed)
    is DueOverviewState.Loaded -> buildList {
        val today = overview.dueToday
        if (today.isNotEmpty()) {
            add(PlannerRow.DueTodayHeader(today.size, isDueTodayCollapsed))
            if (!isDueTodayCollapsed) {
                val shown = if (isDueTodayExpanded) today else today.take(DUE_TODAY_PREVIEW)
                shown.forEach { add(PlannerRow.DueItem(it, DueSection.TODAY)) }
                if (today.size > DUE_TODAY_PREVIEW) add(PlannerRow.DueTodayToggle(today.size, isDueTodayExpanded))
            }
        }
        val overdue = overview.overdue
        if (overdue.isNotEmpty()) {
            add(PlannerRow.OverdueHeader(overdue.size, isOverdueExpanded))
            if (isOverdueExpanded) overdue.forEach { add(PlannerRow.DueItem(it, DueSection.OVERDUE)) }
        }
    }
}

/**
 * The rows of a loaded week: the empty-week line when the week has no stored tasks, then each category's header in
 * catalog order followed by its tasks (D-15 order) only while it is expanded. Every category is expanded unless its id
 * is in [collapsed] (V2 section 3, AC-CS40). While [showCompleted] is off, completed tasks (a completed parent with open
 * subtasks too, AC-CS53) get no row; the header counts still include them (AC-CS36).
 */
fun plannerRows(
    content: WeekContent.Loaded,
    collapsed: Set<CategoryId>,
    showCompleted: Boolean = true,
): List<PlannerRow> = buildList {
    if (content.isEmpty) add(PlannerRow.EmptyWeek)
    content.groups.forEach { group ->
        val expanded = group.category.id !in collapsed
        add(PlannerRow.Header(group.category, group.completedCount, group.totalCount, expanded, group.isUnknown))
        if (expanded) {
            group.tasks.forEach { if (showCompleted || !it.isCompleted) add(PlannerRow.TaskItem(it)) }
        }
    }
}

/**
 * The rows of the selected week, led by the due overview on the current week only; empty while the week is loading
 * or failed.
 */
fun WeeklyPlannerUiState.plannerRows(): List<PlannerRow> {
    val loaded = content as? WeekContent.Loaded ?: return emptyList()
    val overview = if (selectedWeek == currentWeek) {
        dueOverviewRows(dueOverview, isDueTodayExpanded, isOverdueExpanded, isDueTodayCollapsed)
    } else {
        emptyList()
    }
    return overview + plannerRows(loaded, collapsedCategories, showCompleted)
}

/**
 * The list index of [taskId]'s row under its category; null while it is not shown (not loaded yet, or its category is
 * collapsed). Overview rows are never matched.
 */
fun List<PlannerRow>.rowIndexOf(taskId: TaskId): Int? =
    indexOfFirst { it is PlannerRow.TaskItem && it.task.id == taskId }.takeIf { it >= 0 }

/** Whether a row shows the small bell: the task is unfinished and its reminder is after [now] (local wall-clock). */
fun Task.hasUpcomingReminder(now: LocalDateTime): Boolean {
    val reminder = reminderAt ?: return false
    return !isCompleted && reminder > now
}
