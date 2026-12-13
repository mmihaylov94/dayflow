package app.dayflow.testing

import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId

/**
 * The six default categories as the database seeds them (V2 section 3): the v1 ids, names and icons at positions 0 to
 * 5. Tests use these instead of a hard-coded catalog; the production catalog lives only in the `categories` table.
 */
object TestCategories {
    val WORK_TASKS = Category(CategoryId("work_tasks"), "Work Tasks", CategoryIcon.WORK, 0)
    val PERSONAL_DEVELOPMENT = Category(CategoryId("personal_development"), "Personal Development", CategoryIcon.ECO, 1)
    val FITNESS = Category(CategoryId("fitness"), "Fitness", CategoryIcon.FITNESS, 2)
    val EVENTS = Category(CategoryId("events"), "Events", CategoryIcon.EVENT, 3)
    val SHOPPING = Category(CategoryId("shopping"), "Shopping", CategoryIcon.SHOPPING, 4)
    val RANDOM = Category(CategoryId("random"), "Random", CategoryIcon.SPARKLE, 5)

    /** The defaults in catalog order. */
    val all: List<Category> = listOf(WORK_TASKS, PERSONAL_DEVELOPMENT, FITNESS, EVENTS, SHOPPING, RANDOM)
}
