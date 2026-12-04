package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskDisplayOrder

/**
 * One group per catalog category, in catalog order, empty groups included (D-28, was P-02). Each group is sorted with
 * [TaskDisplayOrder], so the result does not depend on the input order.
 */
fun groupByCategory(tasks: List<Task>): List<CategoryGroup> =
    Category.entries.map { category ->
        CategoryGroup(category, tasks.filter { it.category == category }.sortedWith(TaskDisplayOrder))
    }

/** Completed tasks in the group, as last loaded from storage. */
val CategoryGroup.completedCount: Int get() = tasks.count { it.isCompleted }

/** All tasks in the group, as last loaded from storage. */
val CategoryGroup.totalCount: Int get() = tasks.size
