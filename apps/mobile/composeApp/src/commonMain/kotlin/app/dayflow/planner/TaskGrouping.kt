package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.Task
import app.dayflow.task.UNKNOWN_CATEGORY_NAME
import app.dayflow.task.categoryPositions
import app.dayflow.task.taskDisplayOrder

/**
 * The stand-in category of Weekly's trailing group of tasks whose category id is not in the catalog (AC-CS14): named
 * [UNKNOWN_CATEGORY_NAME] with the default icon. Its empty id is never stored and never a catalog id, so it cannot
 * collide with a real category.
 */
val UnknownCategoryGroup: Category = Category(CategoryId(""), UNKNOWN_CATEGORY_NAME, CategoryIcon.DEFAULT, Int.MAX_VALUE)

/**
 * One group per catalog category, in catalog order, empty groups included (D-28, was P-02), then a trailing
 * [UnknownCategoryGroup] holding the tasks whose category is not in [categories], only when there is one (AC-CS14; such
 * a task is never dropped and never counted under a real category). Each group is sorted with [taskDisplayOrder], so
 * the result does not depend on the input order.
 */
fun groupByCategory(tasks: List<Task>, categories: List<Category>): List<CategoryGroup> {
    val order = taskDisplayOrder(categories.categoryPositions())
    val known = categories.mapTo(mutableSetOf()) { it.id }
    val groups = categories.sortedBy { it.position }.map { category ->
        CategoryGroup(category, tasks.filter { it.categoryId == category.id }.sortedWith(order))
    }
    val unknown = tasks.filter { it.categoryId !in known }
    return if (unknown.isEmpty()) groups else groups + CategoryGroup(UnknownCategoryGroup, unknown.sortedWith(order))
}

/** Completed tasks in the group, as last loaded from storage. */
val CategoryGroup.completedCount: Int get() = tasks.count { it.isCompleted }

/** All tasks in the group, as last loaded from storage. */
val CategoryGroup.totalCount: Int get() = tasks.size
