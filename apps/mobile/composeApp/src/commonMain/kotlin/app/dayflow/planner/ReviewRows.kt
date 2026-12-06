package app.dayflow.planner

import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart

/** One row of the review of unfinished tasks from earlier weeks. The screen renders [reviewRows] in order. */
sealed interface ReviewRow {
    /** A stable list key, unique within the review's rows. */
    val key: String

    /** The heading of [week]'s group, with its number of tasks. */
    data class WeekHeader(val week: WeekStart, val count: Int) : ReviewRow {
        override val key: String get() = "review-week-$week"
    }

    /** An unfinished task; [isSelected] drives its selection checkbox (never completion). */
    data class Item(val task: Task, val isSelected: Boolean) : ReviewRow {
        override val key: String get() = "review-${task.id.value}"
    }
}

/**
 * The review's rows: [tasks] grouped by week, oldest week first, each group led by its heading and keeping the given
 * order within the week (AC-39). Tasks with no week are not part of the review and are left out. Each row is selected
 * when its ID is in [selection]; nothing is preselected.
 */
fun reviewRows(tasks: List<Task>, selection: Set<TaskId>): List<ReviewRow> = buildList {
    tasks.filter { it.weekStart != null }
        .groupBy { checkNotNull(it.weekStart) }
        .entries
        .sortedBy { it.key }
        .forEach { (week, inWeek) ->
            add(ReviewRow.WeekHeader(week, inWeek.size))
            inWeek.forEach { add(ReviewRow.Item(it, it.id in selection)) }
        }
}

/** The label under an occurrence of a repeating task in the review, or null for a one-off task. */
fun Task.reviewRepeatLabel(): String? = occurrence?.rule?.let(PlannerText::repeatsLabel)
