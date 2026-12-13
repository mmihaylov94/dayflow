package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals

class CategoryTest {

    @Test
    fun defaultCatalogKeepsTheV1IdsNamesAndOrder() {
        assertEquals(
            listOf(
                "work_tasks" to "Work Tasks",
                "personal_development" to "Personal Development",
                "fitness" to "Fitness",
                "events" to "Events",
                "shopping" to "Shopping",
                "random" to "Random",
            ),
            TestCategories.all.map { it.id.value to it.name },
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5), TestCategories.all.map { it.position })
    }

    @Test
    fun iconKeysRoundTrip() {
        CategoryIcon.entries.forEach { assertEquals(it, CategoryIcon.fromKey(it.key)) }
    }

    @Test
    fun unknownIconKeysFallBackToTheDefaultIcon() {
        listOf("", "WORK", "work ", "gym").forEach { assertEquals(CategoryIcon.DEFAULT, CategoryIcon.fromKey(it), "key=\"$it\"") }
    }

    @Test
    fun catalogLookupsFallBackForAnUnknownId() {
        val unknown = CategoryId("deleted")

        assertEquals("Fitness", TestCategories.all.categoryName(TestCategories.FITNESS.id))
        assertEquals(UNKNOWN_CATEGORY_NAME, TestCategories.all.categoryName(unknown))
        assertEquals(CategoryIcon.DEFAULT, TestCategories.all.categoryIcon(unknown))
        assertEquals(Int.MAX_VALUE, TestCategories.all.categoryPositions()(unknown))
        assertEquals(2, TestCategories.all.categoryPositions()(TestCategories.FITNESS.id))
    }
}
