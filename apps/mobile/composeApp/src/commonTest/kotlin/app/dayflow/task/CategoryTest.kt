package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CategoryTest {

    @Test
    fun catalogContainsExactlySixCategoriesInSpecifiedOrder() {
        assertEquals(
            listOf(
                "work_tasks" to "Work Tasks",
                "personal_development" to "Personal Development",
                "events" to "Events",
                "shopping" to "Shopping",
                "random" to "Random",
                "fitness" to "Fitness",
            ),
            Category.entries.map { it.id to it.displayName },
        )
    }

    @Test
    fun fromIdResolvesEveryCatalogId() {
        assertEquals(Category.WORK_TASKS, Category.fromId("work_tasks"))
        assertEquals(Category.PERSONAL_DEVELOPMENT, Category.fromId("personal_development"))
        assertEquals(Category.EVENTS, Category.fromId("events"))
        assertEquals(Category.SHOPPING, Category.fromId("shopping"))
        assertEquals(Category.RANDOM, Category.fromId("random"))
        assertEquals(Category.FITNESS, Category.fromId("fitness"))
    }

    @Test
    fun fromIdRejectsUnknownIds() {
        listOf("", "Work Tasks", "WORK_TASKS", " work_tasks", "work_tasks ", "Work_tasks", "groceries", "0")
            .forEach { id -> assertNull(Category.fromId(id), "id=\"$id\"") }
    }
}
