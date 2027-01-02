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
 * The groups of the icon picker, in picker order (V2.1, D-189): each [CategoryIcon] belongs to one. Display only, never
 * persisted; the headings live in `planner/CategoryText.kt`.
 */
enum class CategoryIconGroup {
    WORK,
    HOME,
    HEALTH,
    FOOD,
    TRAVEL,
    FINANCE,
    EDUCATION,
    ENTERTAINMENT,
    PEOPLE,
    NATURE,
    TECHNOLOGY,
    GENERAL,
}

/**
 * The fixed icon vocabulary a category can show, persisted by [key] (the Material icon name): 96 icons in 12 [group]s
 * (V2.1, D-189), declared in picker order. The seven original icons (`work`, `eco`, `fitness_center`, `event`,
 * `shopping_cart`, `auto_awesome`, `label`) keep their keys; the six seeded categories keep their v1 icons; a category the
 * user creates gets [DEFAULT]. Never persist the enum name or ordinal: the declaration order is display order only.
 */
enum class CategoryIcon(val key: String, val group: CategoryIconGroup) {
    // Work and productivity
    WORK("work", CategoryIconGroup.WORK),
    EVENT("event", CategoryIconGroup.WORK),
    GROUPS("groups", CategoryIconGroup.WORK),
    ASSIGNMENT("assignment", CategoryIconGroup.WORK),
    TASK_ALT("task_alt", CategoryIconGroup.WORK),
    LIGHTBULB("lightbulb", CategoryIconGroup.WORK),
    FOLDER("folder", CategoryIconGroup.WORK),
    SCHEDULE("schedule", CategoryIconGroup.WORK),
    CALL("call", CategoryIconGroup.WORK),

    // Home and household
    HOME("home", CategoryIconGroup.HOME),
    CLEANING_SERVICES("cleaning_services", CategoryIconGroup.HOME),
    LOCAL_LAUNDRY_SERVICE("local_laundry_service", CategoryIconGroup.HOME),
    HANDYMAN("handyman", CategoryIconGroup.HOME),
    YARD("yard", CategoryIconGroup.HOME),
    KITCHEN("kitchen", CategoryIconGroup.HOME),
    BED("bed", CategoryIconGroup.HOME),

    // Health and fitness
    FITNESS("fitness_center", CategoryIconGroup.HEALTH),
    DIRECTIONS_RUN("directions_run", CategoryIconGroup.HEALTH),
    DIRECTIONS_BIKE("directions_bike", CategoryIconGroup.HEALTH),
    POOL("pool", CategoryIconGroup.HEALTH),
    SELF_IMPROVEMENT("self_improvement", CategoryIconGroup.HEALTH),
    LOCAL_HOSPITAL("local_hospital", CategoryIconGroup.HEALTH),
    MEDICATION("medication", CategoryIconGroup.HEALTH),
    SPA("spa", CategoryIconGroup.HEALTH),
    BEDTIME("bedtime", CategoryIconGroup.HEALTH),

    // Food and shopping
    SHOPPING("shopping_cart", CategoryIconGroup.FOOD),
    SHOPPING_BAG("shopping_bag", CategoryIconGroup.FOOD),
    STOREFRONT("storefront", CategoryIconGroup.FOOD),
    RESTAURANT("restaurant", CategoryIconGroup.FOOD),
    LOCAL_CAFE("local_cafe", CategoryIconGroup.FOOD),
    SOUP_KITCHEN("soup_kitchen", CategoryIconGroup.FOOD),
    OUTDOOR_GRILL("outdoor_grill", CategoryIconGroup.FOOD),
    LOCAL_BAR("local_bar", CategoryIconGroup.FOOD),

    // Travel and transport
    FLIGHT("flight", CategoryIconGroup.TRAVEL),
    DIRECTIONS_CAR("directions_car", CategoryIconGroup.TRAVEL),
    TRAIN("train", CategoryIconGroup.TRAVEL),
    DIRECTIONS_BUS("directions_bus", CategoryIconGroup.TRAVEL),
    LOCAL_GAS_STATION("local_gas_station", CategoryIconGroup.TRAVEL),
    CAR_REPAIR("car_repair", CategoryIconGroup.TRAVEL),
    HOTEL("hotel", CategoryIconGroup.TRAVEL),
    BEACH_ACCESS("beach_access", CategoryIconGroup.TRAVEL),

    // Finance
    ACCOUNT_BALANCE("account_balance", CategoryIconGroup.FINANCE),
    ACCOUNT_BALANCE_WALLET("account_balance_wallet", CategoryIconGroup.FINANCE),
    CREDIT_CARD("credit_card", CategoryIconGroup.FINANCE),
    PAYMENTS("payments", CategoryIconGroup.FINANCE),
    SAVINGS("savings", CategoryIconGroup.FINANCE),
    RECEIPT_LONG("receipt_long", CategoryIconGroup.FINANCE),
    TRENDING_UP("trending_up", CategoryIconGroup.FINANCE),

    // Education and development
    SCHOOL("school", CategoryIconGroup.EDUCATION),
    MENU_BOOK("menu_book", CategoryIconGroup.EDUCATION),
    LOCAL_LIBRARY("local_library", CategoryIconGroup.EDUCATION),
    SCIENCE("science", CategoryIconGroup.EDUCATION),
    CALCULATE("calculate", CategoryIconGroup.EDUCATION),
    TRANSLATE("translate", CategoryIconGroup.EDUCATION),
    PSYCHOLOGY("psychology", CategoryIconGroup.EDUCATION),

    // Entertainment and hobbies
    MUSIC_NOTE("music_note", CategoryIconGroup.ENTERTAINMENT),
    HEADPHONES("headphones", CategoryIconGroup.ENTERTAINMENT),
    SPORTS_ESPORTS("sports_esports", CategoryIconGroup.ENTERTAINMENT),
    PHOTO_CAMERA("photo_camera", CategoryIconGroup.ENTERTAINMENT),
    MOVIE("movie", CategoryIconGroup.ENTERTAINMENT),
    PALETTE("palette", CategoryIconGroup.ENTERTAINMENT),
    THEATER_COMEDY("theater_comedy", CategoryIconGroup.ENTERTAINMENT),
    PIANO("piano", CategoryIconGroup.ENTERTAINMENT),
    HIKING("hiking", CategoryIconGroup.ENTERTAINMENT),

    // People and relationships
    PERSON("person", CategoryIconGroup.PEOPLE),
    FAMILY_RESTROOM("family_restroom", CategoryIconGroup.PEOPLE),
    CHILD_CARE("child_care", CategoryIconGroup.PEOPLE),
    ELDERLY("elderly", CategoryIconGroup.PEOPLE),
    FAVORITE("favorite", CategoryIconGroup.PEOPLE),
    CELEBRATION("celebration", CategoryIconGroup.PEOPLE),
    CAKE("cake", CategoryIconGroup.PEOPLE),
    CARD_GIFTCARD("card_giftcard", CategoryIconGroup.PEOPLE),

    // Pets and nature
    ECO("eco", CategoryIconGroup.NATURE),
    PETS("pets", CategoryIconGroup.NATURE),
    PARK("park", CategoryIconGroup.NATURE),
    NATURE("nature", CategoryIconGroup.NATURE),
    LOCAL_FLORIST("local_florist", CategoryIconGroup.NATURE),
    WB_SUNNY("wb_sunny", CategoryIconGroup.NATURE),
    TERRAIN("terrain", CategoryIconGroup.NATURE),

    // Technology
    COMPUTER("computer", CategoryIconGroup.TECHNOLOGY),
    SMARTPHONE("smartphone", CategoryIconGroup.TECHNOLOGY),
    CODE("code", CategoryIconGroup.TECHNOLOGY),
    WIFI("wifi", CategoryIconGroup.TECHNOLOGY),
    PRINT("print", CategoryIconGroup.TECHNOLOGY),
    WATCH("watch", CategoryIconGroup.TECHNOLOGY),

    // General
    SPARKLE("auto_awesome", CategoryIconGroup.GENERAL),
    LABEL("label", CategoryIconGroup.GENERAL),
    STAR("star", CategoryIconGroup.GENERAL),
    BOOKMARK("bookmark", CategoryIconGroup.GENERAL),
    PUSH_PIN("push_pin", CategoryIconGroup.GENERAL),
    EMOJI_EVENTS("emoji_events", CategoryIconGroup.GENERAL),
    FLAG("flag", CategoryIconGroup.GENERAL),
    BOLT("bolt", CategoryIconGroup.GENERAL),
    TRACK_CHANGES("track_changes", CategoryIconGroup.GENERAL),
    ALARM("alarm", CategoryIconGroup.GENERAL),
    PUBLIC("public", CategoryIconGroup.GENERAL),
    ;

    companion object {
        /** The icon of a category the user creates, and of a row whose category is unknown. */
        val DEFAULT: CategoryIcon = LABEL

        /** Exact, case-sensitive match on [key]; an unknown key reads as [DEFAULT]. */
        fun fromKey(key: String): CategoryIcon = knownOrNull(key) ?: DEFAULT

        /** The icon whose [key] is exactly [key], or null when the key is not in the vocabulary. */
        fun knownOrNull(key: String): CategoryIcon? = entries.firstOrNull { it.key == key }
    }
}

/**
 * The named colors of a category's icon tint (post-v2 smoke fixes, schema v14; 32 colors since V2.1, D-188), which are what
 * [CategoryPaint.Named] can hold,
 * persisted by [key] and declared in picker order (by hue, then the earth and neutral tones). The eight original keys
 * (`plum`, `blue`, `teal`, `green`, `amber`, `coral`, `violet`, `slate`) keep their keys and tints. Every category the
 * user creates, every category of an upgraded install and every category restored from a format 1 or 2 backup gets
 * [DEFAULT]. Never persist the enum name or ordinal. The rendered tints live in `theme/CategoryPalette.kt`.
 */
enum class CategoryColor(val key: String) {
    RED("red"),
    CORAL("coral"),
    ORANGE("orange"),
    AMBER("amber"),
    GOLD("gold"),
    OLIVE("olive"),
    LIME("lime"),
    MOSS("moss"),
    GREEN("green"),
    EMERALD("emerald"),
    SAGE("sage"),
    TEAL("teal"),
    CYAN("cyan"),
    SKY("sky"),
    BLUE("blue"),
    NAVY("navy"),
    INDIGO("indigo"),
    VIOLET("violet"),
    LAVENDER("lavender"),
    PURPLE("purple"),
    ORCHID("orchid"),
    PLUM("plum"),
    MAUVE("mauve"),
    PINK("pink"),
    ROSE("rose"),
    TERRACOTTA("terracotta"),
    BROWN("brown"),
    MOCHA("mocha"),
    KHAKI("khaki"),
    STONE("stone"),
    GRAPHITE("graphite"),
    SLATE("slate"),
    ;

    companion object {
        /** The color of a new, upgraded or legacy-restored category, and of a row whose category is unknown. */
        val DEFAULT: CategoryColor = PLUM

        /** Exact, case-sensitive match on [key]; an unknown key reads as [DEFAULT] (AC3.10). */
        fun fromKey(key: String): CategoryColor = knownOrNull(key) ?: DEFAULT

        /** The color whose [key] is exactly [key], or null when the key is not in the vocabulary. */
        fun knownOrNull(key: String): CategoryColor? = entries.firstOrNull { it.key == key }
    }
}

/**
 * One user-managed category, as the single catalog ([app.dayflow.data.CategoryOperations.observeCategories]) lists it:
 * [name] is trimmed, [position] is its 0-based place in the catalog order (display, grouping and sort order).
 * [colorKey] is the stored color key as is: a restored file may carry a key that is neither a name nor a custom color, which
 * renders as Plum ([paint]) and is kept until the user picks a color (AC3.10). [iconKey] is the stored icon
 * key as is, under the same rule (repair R1 M1): [icon] is what renders ([CategoryIcon.fromKey] of [iconKey], so an
 * unknown key renders as [CategoryIcon.DEFAULT]), and the key is kept until the user picks an icon. Construct it with a
 * known [icon] and leave [iconKey] to its default, or keep the two consistent.
 *
 * Tasks refer to a category by [id] only, so a rename or reorder never touches a task. A task whose id is not in the
 * catalog renders with [UNKNOWN_CATEGORY_NAME], [CategoryIcon.DEFAULT] and [CategoryPaint.DEFAULT] and is never dropped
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
    /** The icon [iconKey] names when it is in the vocabulary, otherwise null (an unknown stored key). */
    val knownIcon: CategoryIcon? get() = CategoryIcon.knownOrNull(iconKey)

    /** The rendered color: what [colorKey] names, otherwise [CategoryPaint.DEFAULT]. */
    val paint: CategoryPaint get() = CategoryPaint.parse(colorKey)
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

/** The rendered color of [id]: its catalog color, or [CategoryPaint.DEFAULT] (AC-CS14, AC3.4). */
fun List<Category>.categoryPaint(id: CategoryId): CategoryPaint = categoryOf(id)?.paint ?: CategoryPaint.DEFAULT

/**
 * The sort position of each category id in this catalog, for [taskDisplayOrder] and [taskReviewOrder]: its
 * [Category.position], or [Int.MAX_VALUE] for an id not in the catalog, so unknown rows sort last.
 */
fun List<Category>.categoryPositions(): (CategoryId) -> Int {
    val positions = associate { it.id to it.position }
    return { id -> positions[id] ?: Int.MAX_VALUE }
}
