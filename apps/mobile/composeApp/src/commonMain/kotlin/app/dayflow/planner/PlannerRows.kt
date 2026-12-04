package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId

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

/** The rows of the selected week; empty while it is loading or failed. */
fun WeeklyPlannerUiState.plannerRows(): List<PlannerRow> {
    val loaded = content as? WeekContent.Loaded ?: return emptyList()
    return plannerRows(loaded, expansionChoices[selectedWeek].orEmpty())
}

/** The list index of [taskId]'s row; null while it is not shown (not loaded yet, or its category is collapsed). */
fun List<PlannerRow>.rowIndexOf(taskId: TaskId): Int? =
    indexOfFirst { it is PlannerRow.TaskItem && it.task.id == taskId }.takeIf { it >= 0 }
