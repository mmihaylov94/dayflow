package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskDisplayOrder

/**
 * One group per catalog category, in catalog order, empty groups included (P-02). Each group is sorted with
 * [TaskDisplayOrder], so the result does not depend on the input order.
 */
fun groupByCategory(tasks: List<Task>): List<CategoryGroup> =
    Category.entries.map { category ->
        CategoryGroup(category, tasks.filter { it.category == category }.sortedWith(TaskDisplayOrder))
    }
