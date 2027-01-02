package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
        assertEquals(CategoryPaint.DEFAULT, TestCategories.all.categoryPaint(unknown))
    }

    /** V2.1 (D-188): exactly 32 unique color keys in picker order; the eight original keys are unchanged; Plum is the default. */
    @Test
    fun theThirtyTwoColorKeysAreStableAndPlumIsTheDefault() {
        assertEquals(
            listOf(
                "red", "coral", "orange", "amber", "gold", "olive", "lime", "moss",
                "green", "emerald", "sage", "teal", "cyan", "sky", "blue", "navy",
                "indigo", "violet", "lavender", "purple", "orchid", "plum", "mauve", "pink",
                "rose", "terracotta", "brown", "mocha", "khaki", "stone", "graphite", "slate",
            ),
            CategoryColor.entries.map { it.key },
        )
        assertEquals(32, CategoryColor.entries.map { it.key }.toSet().size)
        val original = mapOf(
            CategoryColor.PLUM to "plum", CategoryColor.BLUE to "blue", CategoryColor.TEAL to "teal",
            CategoryColor.GREEN to "green", CategoryColor.AMBER to "amber", CategoryColor.CORAL to "coral",
            CategoryColor.VIOLET to "violet", CategoryColor.SLATE to "slate",
        )
        original.forEach { (color, key) -> assertEquals(key, color.key) }
        assertEquals(CategoryColor.PLUM, CategoryColor.DEFAULT)
        CategoryColor.entries.forEach {
            assertEquals(it, CategoryColor.fromKey(it.key))
            assertEquals(it, CategoryColor.knownOrNull(it.key))
        }
        assertEquals(CategoryColor.PLUM.key, Category(CategoryId("x"), "X", CategoryIcon.LABEL, 0).colorKey, "a new category is Plum")
    }

    /** V2.1 (D-189): exactly 96 unique icon keys in picker order; the seven original keys are unchanged; Label is the default. */
    @Test
    fun theNinetySixIconKeysAreStableAndLabelIsTheDefault() {
        assertEquals(
            listOf(
                "work", "event", "groups", "assignment", "task_alt", "lightbulb",
                "folder", "schedule", "call", "home", "cleaning_services", "local_laundry_service",
                "handyman", "yard", "kitchen", "bed", "fitness_center", "directions_run",
                "directions_bike", "pool", "self_improvement", "local_hospital", "medication", "spa",
                "bedtime", "shopping_cart", "shopping_bag", "storefront", "restaurant", "local_cafe",
                "soup_kitchen", "outdoor_grill", "local_bar", "flight", "directions_car", "train",
                "directions_bus", "local_gas_station", "car_repair", "hotel", "beach_access", "account_balance",
                "account_balance_wallet", "credit_card", "payments", "savings", "receipt_long", "trending_up",
                "school", "menu_book", "local_library", "science", "calculate", "translate",
                "psychology", "music_note", "headphones", "sports_esports", "photo_camera", "movie",
                "palette", "theater_comedy", "piano", "hiking", "person", "family_restroom",
                "child_care", "elderly", "favorite", "celebration", "cake", "card_giftcard",
                "eco", "pets", "park", "nature", "local_florist", "wb_sunny",
                "terrain", "computer", "smartphone", "code", "wifi", "print",
                "watch", "auto_awesome", "label", "star", "bookmark", "push_pin",
                "emoji_events", "flag", "bolt", "track_changes", "alarm", "public",
            ),
            CategoryIcon.entries.map { it.key },
        )
        assertEquals(96, CategoryIcon.entries.map { it.key }.toSet().size)
        val original = mapOf(
            CategoryIcon.WORK to "work", CategoryIcon.ECO to "eco", CategoryIcon.FITNESS to "fitness_center",
            CategoryIcon.EVENT to "event", CategoryIcon.SHOPPING to "shopping_cart", CategoryIcon.SPARKLE to "auto_awesome",
            CategoryIcon.LABEL to "label",
        )
        original.forEach { (icon, key) -> assertEquals(key, icon.key) }
        assertEquals(CategoryIcon.LABEL, CategoryIcon.DEFAULT)
        CategoryIcon.entries.forEach { assertEquals(it, CategoryIcon.knownOrNull(it.key)) }
    }

    /** Keys tests elsewhere use as unknown stay outside the vocabulary. */
    @Test
    fun theTestOnlyUnknownKeysStayUnknown() {
        listOf("magenta", "ultraviolet").forEach { assertNull(CategoryColor.knownOrNull(it), it) }
        assertNull(CategoryIcon.knownOrNull("sparkles"))
        assertEquals(CategoryIcon.LABEL, CategoryIcon.fromKey("sparkles"))
    }

    /** AC3.10: a stored key that is neither a name (exact, case-sensitive) nor a custom color renders as Plum and is kept as is. */
    @Test
    fun unknownColorKeysRenderAsPlumAndAreKept() {
        listOf("", "PLUM", "Blue", "teal ", "magenta", "#3ab", "#3a7bd5", "3A7BD5", "#3A7BD5FF").forEach { key ->
            assertEquals(CategoryColor.DEFAULT, CategoryColor.fromKey(key), "key=\"$key\"")
            assertEquals(null, CategoryColor.knownOrNull(key), "key=\"$key\"")
            val category = Category(CategoryId("x"), "X", CategoryIcon.LABEL, 0, colorKey = key)
            assertEquals(CategoryColor.PLUM.paint, category.paint)
            assertEquals(key, category.colorKey)
        }
        val coral = TestCategories.FITNESS.copy(colorKey = "coral")
        assertEquals(CategoryColor.CORAL.paint, listOf(coral).categoryPaint(coral.id))
        val custom = coral.copy(colorKey = "#3A7BD5")
        assertEquals(CategoryPaint.Custom(0x3A7BD5), listOf(custom).categoryPaint(custom.id))
    }
}
