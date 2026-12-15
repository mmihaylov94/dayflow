package app.dayflow.task

import kotlin.jvm.JvmInline
import kotlin.uuid.Uuid

/**
 * Stable category identifier (V2 section 3). The six seeded categories keep their v1 ids (`work_tasks`,
 * `personal_development`, `fitness`, `events`, `shopping`, `random`); a category the user creates gets a canonical
 * lowercase UUID string, generated once by the caller ([random]) so a retried create is recognised. Persist [value]
 * only; never a display name, position or enum ordinal.
 */
@JvmInline
value class CategoryId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): CategoryId = CategoryId(Uuid.random().toString())
    }
}

/**
 * The fixed icon vocabulary a category can show, persisted by [key] (the Material icon name). The six seeded categories
 * keep their v1 icons; a category the user creates gets [DEFAULT]. Never persist the enum name or ordinal.
 */
enum class CategoryIcon(val key: String) {
    WORK("work"),
    ECO("eco"),
    FITNESS("fitness_center"),
    EVENT("event"),
    SHOPPING("shopping_cart"),
    SPARKLE("auto_awesome"),
    LABEL("label"),
    ;

    companion object {
        /** The icon of a category the user creates, and of a row whose category is unknown. */
        val DEFAULT: CategoryIcon = LABEL

        /** Exact, case-sensitive match on [key]; an unknown key reads as [DEFAULT]. */
        fun fromKey(key: String): CategoryIcon = knownOrNull(key) ?: DEFAULT

        /** The icon whose [key] is exactly [key], or null when the key is not one of the seven. */
        fun knownOrNull(key: String): CategoryIcon? = entries.firstOrNull { it.key == key }
    }
}

/**
 * The fixed color vocabulary of a category's icon tint (post-v2 smoke fixes, schema v14), persisted by [key]. Every
 * category the user creates, every category of an upgraded install and every category restored from a format 1 or 2
 * backup gets [DEFAULT]. Never persist the enum name or ordinal. The rendered tints live in `theme/CategoryPalette.kt`.
 */
enum class CategoryColor(val key: String) {
    PLUM("plum"),
    BLUE("blue"),
    TEAL("teal"),
    GREEN("green"),
    AMBER("amber"),
    CORAL("coral"),
    VIOLET("violet"),
    SLATE("slate"),
    ;

    companion object {
        /** The color of a new, upgraded or legacy-restored category, and of a row whose category is unknown. */
        val DEFAULT: CategoryColor = PLUM

        /** Exact, case-sensitive match on [key]; an unknown key reads as [DEFAULT] (AC3.10). */
        fun fromKey(key: String): CategoryColor = knownOrNull(key) ?: DEFAULT

        /** The color whose [key] is exactly [key], or null when the key is not one of the eight. */
        fun knownOrNull(key: String): CategoryColor? = entries.firstOrNull { it.key == key }
    }
}

/**
 * One user-managed category, as the single catalog ([app.dayflow.data.CategoryOperations.observeCategories]) lists it:
 * [name] is trimmed, [position] is its 0-based place in the catalog order (display, grouping and sort order).
 * [colorKey] is the stored color key as is: a restored file may carry a key that is not one of the eight, which renders
 * as [CategoryColor.DEFAULT] ([color]) and is kept until the user picks a color (AC3.10). [iconKey] is the stored icon
 * key as is, under the same rule (repair R1 M1): [icon] is what renders ([CategoryIcon.fromKey] of [iconKey], so an
 * unknown key renders as [CategoryIcon.DEFAULT]), and the key is kept until the user picks an icon. Construct it with a
 * known [icon] and leave [iconKey] to its default, or keep the two consistent.
 *
 * Tasks refer to a category by [id] only, so a rename or reorder never touches a task. A task whose id is not in the
 * catalog renders with [UNKNOWN_CATEGORY_NAME], [CategoryIcon.DEFAULT] and [CategoryColor.DEFAULT] and is never dropped
 * (AC-CS14).
 */
data class Category(
    val id: CategoryId,
    val name: String,
    val icon: CategoryIcon,
    val position: Int,
    val colorKey: String = CategoryColor.DEFAULT.key,
    val iconKey: String = icon.key,
) {
    /** The icon [iconKey] names when it is one of the seven, otherwise null (an unknown stored key). */
    val knownIcon: CategoryIcon? get() = CategoryIcon.knownOrNull(iconKey)

    /** The rendered color: [colorKey] when it is one of the eight, otherwise [CategoryColor.DEFAULT]. */
    val color: CategoryColor get() = CategoryColor.fromKey(colorKey)
}

/** Inclusive category-name limit, in Unicode code points, measured after trimming (counted like the task title). */
const val CATEGORY_NAME_MAX_CODE_POINTS: Int = 40

/** What a task whose category id is not in the catalog shows instead of a name (AC-CS14). */
const val UNKNOWN_CATEGORY_NAME: String = "Unknown category"

/**
 * The search key of [text] (V2 section 3): Unicode lowercase, so a search is case-insensitive for English and
 * Bulgarian alike. SQLite's `lower()` folds ASCII only, so every key is computed here and stored beside its source.
 */
fun searchKey(text: String): String = text.lowercase()

/** The uniqueness key of a category name: trimmed and Unicode lowercase, so "РАБОТА" and "работа" collide. */
fun categoryNameKey(name: String): String = name.trim().lowercase()

/** The result of [validateCategoryName]. */
sealed interface CategoryNameValidation {
    /** [name] is trimmed and [key] is its [categoryNameKey]. */
    data class Valid(val name: String, val key: String) : CategoryNameValidation

    data object Blank : CategoryNameValidation

    data class TooLong(val codePoints: Int, val maxCodePoints: Int) : CategoryNameValidation
}

/**
 * Validates a category name for create and rename, pure and total: trimmed, non-blank and at most
 * [CATEGORY_NAME_MAX_CODE_POINTS] code points. Uniqueness needs the catalog, so the repository (and its fakes) check it
 * against [categoryNameKey] after this passes. No Unicode normalization: visually equal names in different normal forms
 * are distinct (a documented limit).
 */
fun validateCategoryName(name: String): CategoryNameValidation {
    val trimmed = name.trim()
    val codePoints = countCodePoints(trimmed)
    return when {
        trimmed.isEmpty() -> CategoryNameValidation.Blank
        codePoints > CATEGORY_NAME_MAX_CODE_POINTS ->
            CategoryNameValidation.TooLong(codePoints, CATEGORY_NAME_MAX_CODE_POINTS)
        else -> CategoryNameValidation.Valid(trimmed, categoryNameKey(trimmed))
    }
}

/** The catalog category with [id], or null when it is not in the catalog. */
fun List<Category>.categoryOf(id: CategoryId): Category? = firstOrNull { it.id == id }

/** The display name of [id]: its catalog name, or [UNKNOWN_CATEGORY_NAME] (AC-CS14). */
fun List<Category>.categoryName(id: CategoryId): String = categoryOf(id)?.name ?: UNKNOWN_CATEGORY_NAME

/** The icon of [id]: its catalog icon, or [CategoryIcon.DEFAULT] (AC-CS14). */
fun List<Category>.categoryIcon(id: CategoryId): CategoryIcon = categoryOf(id)?.icon ?: CategoryIcon.DEFAULT

/** The rendered color of [id]: its catalog color, or [CategoryColor.DEFAULT] (AC-CS14, AC3.4). */
fun List<Category>.categoryColor(id: CategoryId): CategoryColor = categoryOf(id)?.color ?: CategoryColor.DEFAULT

/**
 * The sort position of each category id in this catalog, for [taskDisplayOrder] and [taskReviewOrder]: its
 * [Category.position], or [Int.MAX_VALUE] for an id not in the catalog, so unknown rows sort last.
 */
fun List<Category>.categoryPositions(): (CategoryId) -> Int {
    val positions = associate { it.id to it.position }
    return { id -> positions[id] ?: Int.MAX_VALUE }
}
