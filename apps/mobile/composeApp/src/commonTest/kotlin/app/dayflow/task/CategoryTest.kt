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
        assertEquals(CategoryColor.DEFAULT, TestCategories.all.categoryColor(unknown))
    }

    @Test
    fun theEightColorKeysAreStableAndPlumIsTheDefault() {
        assertEquals(
            listOf("plum", "blue", "teal", "green", "amber", "coral", "violet", "slate"),
            CategoryColor.entries.map { it.key },
        )
        assertEquals(CategoryColor.PLUM, CategoryColor.DEFAULT)
        CategoryColor.entries.forEach {
            assertEquals(it, CategoryColor.fromKey(it.key))
            assertEquals(it, CategoryColor.knownOrNull(it.key))
        }
        assertEquals(CategoryColor.PLUM.key, Category(CategoryId("x"), "X", CategoryIcon.LABEL, 0).colorKey, "a new category is Plum")
    }

    /** AC3.10: a stored key that is not one of the eight (exact, case-sensitive) renders as Plum and is kept as is. */
    @Test
    fun unknownColorKeysRenderAsPlumAndAreKept() {
        listOf("", "PLUM", "Blue", "teal ", "magenta").forEach { key ->
            assertEquals(CategoryColor.DEFAULT, CategoryColor.fromKey(key), "key=\"$key\"")
            assertEquals(null, CategoryColor.knownOrNull(key), "key=\"$key\"")
            val category = Category(CategoryId("x"), "X", CategoryIcon.LABEL, 0, colorKey = key)
            assertEquals(CategoryColor.PLUM, category.color)
            assertEquals(key, category.colorKey)
        }
        val coral = TestCategories.FITNESS.copy(colorKey = "coral")
        assertEquals(CategoryColor.CORAL, listOf(coral).categoryColor(coral.id))
    }
}
