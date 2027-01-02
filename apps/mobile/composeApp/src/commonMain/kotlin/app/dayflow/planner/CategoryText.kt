package app.dayflow.planner

import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryIconGroup
import app.dayflow.task.CategoryPaint
import kotlin.math.roundToInt

/**
 * The category Create/Edit strings (post-v2 smoke fixes; the full-screen editor since V2.1, D-187), kept apart from
 * [PlannerText] so that file keeps one owner: the "Edit" menu item and action, the editor titles, headings and delete
 * action, and the spoken name of every icon, icon group and color choice. The copy follows the prototype (D-59) where it
 * has one.
 */
object CategoryText {
    /** The row menu item and the accessibility action that open the Edit category editor (formerly "Rename"). */
    const val EDIT = "Edit"

    /** The editor title for an existing category (formerly "Rename category"). */
    const val EDIT_CATEGORY = "Edit category"

    /** The editor title for a new category (formerly the dialog's "New category"). */
    const val CREATE_CATEGORY = "Create category"

    /** The spoken name of the Edit category editor's top-bar delete action. */
    const val DELETE_CATEGORY = "Delete category"

    /** The editor's icon row. */
    const val ICON = "Icon"

    /** The editor's color row. */
    const val COLOR = "Color"

    /** Takes the icon or color picked in a dialog over into the editor. */
    const val APPLY = "Apply"

    /** The color dialog's title. */
    const val CHOOSE_COLOR = "Choose a color"
    const val SELECTED_COLOR = "Selected color"

    /** The heading over the color area and the hue bar. */
    const val MIX_COLOR = "Or mix your own"

    /** The spoken names of the color dialog's sliders. "Strength" is the saturation. */
    const val COLOR_STRENGTH = "Color strength"
    const val BRIGHTNESS = "Brightness"
    const val HUE = "Hue"
    const val COLOR_CODE = "Color code (optional)"
    const val COLOR_CODE_ERROR = "Use 6 letters or digits, like #2F5EA8."

    /** The icon dialog's title. */
    const val CHOOSE_ICON = "Choose an icon"
    const val SELECTED_ICON = "Selected icon"
    const val SEARCH_ICONS = "Search icons"
    const val NO_ICONS = "No icons found"
    const val NO_ICONS_HELP = "Try another word, like home, money or travel."

    /** The preview's text while the name is blank. */
    const val PREVIEW_PLACEHOLDER = "Category name"

    /** The name of a category's color, or what a stored key that is neither a name nor a custom color (null) looks like (AC3.10). */
    fun shownColorName(paint: CategoryPaint?): String = paint?.let(::colorName) ?: "Shown as ${colorName(CategoryPaint.DEFAULT)}"

    /** The name of a category's icon, or what an unknown stored key (null) looks like. */
    fun shownIconName(icon: CategoryIcon?): String = icon?.let(::iconName) ?: "Shown as ${iconName(CategoryIcon.DEFAULT)}"

    /** Where the hue slider stands, in words and in [degrees]. */
    fun hue(degrees: Double): String {
        val name = when (degrees) {
            in 15.0..<45.0 -> "Orange"
            in 45.0..<70.0 -> "Yellow"
            in 70.0..<160.0 -> "Green"
            in 160.0..<200.0 -> "Turquoise"
            in 200.0..<255.0 -> "Blue"
            in 255.0..<290.0 -> "Purple"
            in 290.0..<345.0 -> "Pink"
            else -> "Red"
        }
        return "$name, ${degrees.roundToInt()} degrees"
    }

    /** The spoken number of icons a search found. */
    fun iconCount(count: Int): String = when (count) {
        0 -> NO_ICONS
        1 -> "1 icon"
        else -> "$count icons"
    }

    /** The spoken and shown name of [paint]: the color's name, or "Custom #FFD400". */
    fun colorName(paint: CategoryPaint): String = when (paint) {
        is CategoryPaint.Named -> colorName(paint.color)
        is CategoryPaint.Custom -> "Custom ${paint.key}"
    }

    /** The spoken and shown name of [color]'s swatch. */
    fun colorName(color: CategoryColor): String = when (color) {
        CategoryColor.RED -> "Red"
        CategoryColor.CORAL -> "Coral"
        CategoryColor.ORANGE -> "Orange"
        CategoryColor.AMBER -> "Amber"
        CategoryColor.GOLD -> "Gold"
        CategoryColor.OLIVE -> "Olive"
        CategoryColor.LIME -> "Lime"
        CategoryColor.MOSS -> "Moss"
        CategoryColor.GREEN -> "Green"
        CategoryColor.EMERALD -> "Emerald"
        CategoryColor.SAGE -> "Sage"
        CategoryColor.TEAL -> "Teal"
        CategoryColor.CYAN -> "Cyan"
        CategoryColor.SKY -> "Sky"
        CategoryColor.BLUE -> "Blue"
        CategoryColor.NAVY -> "Navy"
        CategoryColor.INDIGO -> "Indigo"
        CategoryColor.VIOLET -> "Violet"
        CategoryColor.LAVENDER -> "Lavender"
        CategoryColor.PURPLE -> "Purple"
        CategoryColor.ORCHID -> "Orchid"
        CategoryColor.PLUM -> "Plum"
        CategoryColor.MAUVE -> "Mauve"
        CategoryColor.PINK -> "Pink"
        CategoryColor.ROSE -> "Rose"
        CategoryColor.TERRACOTTA -> "Terracotta"
        CategoryColor.BROWN -> "Brown"
        CategoryColor.MOCHA -> "Mocha"
        CategoryColor.KHAKI -> "Khaki"
        CategoryColor.STONE -> "Stone"
        CategoryColor.GRAPHITE -> "Graphite"
        CategoryColor.SLATE -> "Slate"
    }

    /** The spoken name of [icon]'s choice: it names the picture, not a category. */
    fun iconName(icon: CategoryIcon): String = when (icon) {
        CategoryIcon.WORK -> "Briefcase"
        CategoryIcon.EVENT -> "Calendar"
        CategoryIcon.GROUPS -> "Meeting"
        CategoryIcon.ASSIGNMENT -> "Clipboard"
        CategoryIcon.TASK_ALT -> "Task done"
        CategoryIcon.LIGHTBULB -> "Idea"
        CategoryIcon.FOLDER -> "Project"
        CategoryIcon.SCHEDULE -> "Clock"
        CategoryIcon.CALL -> "Phone call"
        CategoryIcon.HOME -> "House"
        CategoryIcon.CLEANING_SERVICES -> "Cleaning"
        CategoryIcon.LOCAL_LAUNDRY_SERVICE -> "Laundry"
        CategoryIcon.HANDYMAN -> "Repairs"
        CategoryIcon.YARD -> "Garden"
        CategoryIcon.KITCHEN -> "Kitchen"
        CategoryIcon.BED -> "Bed"
        CategoryIcon.FITNESS -> "Dumbbell"
        CategoryIcon.DIRECTIONS_RUN -> "Running"
        CategoryIcon.DIRECTIONS_BIKE -> "Cycling"
        CategoryIcon.POOL -> "Swimming"
        CategoryIcon.SELF_IMPROVEMENT -> "Meditation"
        CategoryIcon.LOCAL_HOSPITAL -> "Hospital"
        CategoryIcon.MEDICATION -> "Medication"
        CategoryIcon.SPA -> "Spa"
        CategoryIcon.BEDTIME -> "Sleep"
        CategoryIcon.SHOPPING -> "Shopping cart"
        CategoryIcon.SHOPPING_BAG -> "Shopping bag"
        CategoryIcon.STOREFRONT -> "Store"
        CategoryIcon.RESTAURANT -> "Restaurant"
        CategoryIcon.LOCAL_CAFE -> "Coffee"
        CategoryIcon.SOUP_KITCHEN -> "Cooking"
        CategoryIcon.OUTDOOR_GRILL -> "Grill"
        CategoryIcon.LOCAL_BAR -> "Drinks"
        CategoryIcon.FLIGHT -> "Flight"
        CategoryIcon.DIRECTIONS_CAR -> "Car"
        CategoryIcon.TRAIN -> "Train"
        CategoryIcon.DIRECTIONS_BUS -> "Bus"
        CategoryIcon.LOCAL_GAS_STATION -> "Fuel"
        CategoryIcon.CAR_REPAIR -> "Car service"
        CategoryIcon.HOTEL -> "Hotel"
        CategoryIcon.BEACH_ACCESS -> "Beach"
        CategoryIcon.ACCOUNT_BALANCE -> "Bank"
        CategoryIcon.ACCOUNT_BALANCE_WALLET -> "Wallet"
        CategoryIcon.CREDIT_CARD -> "Credit card"
        CategoryIcon.PAYMENTS -> "Payments"
        CategoryIcon.SAVINGS -> "Savings"
        CategoryIcon.RECEIPT_LONG -> "Bills"
        CategoryIcon.TRENDING_UP -> "Investments"
        CategoryIcon.SCHOOL -> "School"
        CategoryIcon.MENU_BOOK -> "Reading"
        CategoryIcon.LOCAL_LIBRARY -> "Library"
        CategoryIcon.SCIENCE -> "Science"
        CategoryIcon.CALCULATE -> "Calculator"
        CategoryIcon.TRANSLATE -> "Languages"
        CategoryIcon.PSYCHOLOGY -> "Mind"
        CategoryIcon.MUSIC_NOTE -> "Music"
        CategoryIcon.HEADPHONES -> "Headphones"
        CategoryIcon.SPORTS_ESPORTS -> "Gaming"
        CategoryIcon.PHOTO_CAMERA -> "Photography"
        CategoryIcon.MOVIE -> "Movies"
        CategoryIcon.PALETTE -> "Art"
        CategoryIcon.THEATER_COMEDY -> "Theater"
        CategoryIcon.PIANO -> "Piano"
        CategoryIcon.HIKING -> "Hiking"
        CategoryIcon.PERSON -> "Person"
        CategoryIcon.FAMILY_RESTROOM -> "Family"
        CategoryIcon.CHILD_CARE -> "Child care"
        CategoryIcon.ELDERLY -> "Elderly care"
        CategoryIcon.FAVORITE -> "Heart"
        CategoryIcon.CELEBRATION -> "Celebration"
        CategoryIcon.CAKE -> "Birthday"
        CategoryIcon.CARD_GIFTCARD -> "Gift"
        CategoryIcon.ECO -> "Leaf"
        CategoryIcon.PETS -> "Pets"
        CategoryIcon.PARK -> "Park"
        CategoryIcon.NATURE -> "Tree"
        CategoryIcon.LOCAL_FLORIST -> "Flower"
        CategoryIcon.WB_SUNNY -> "Sun"
        CategoryIcon.TERRAIN -> "Mountains"
        CategoryIcon.COMPUTER -> "Computer"
        CategoryIcon.SMARTPHONE -> "Phone"
        CategoryIcon.CODE -> "Code"
        CategoryIcon.WIFI -> "Wi-Fi"
        CategoryIcon.PRINT -> "Printer"
        CategoryIcon.WATCH -> "Watch"
        CategoryIcon.SPARKLE -> "Sparkles"
        CategoryIcon.LABEL -> "Label"
        CategoryIcon.STAR -> "Star"
        CategoryIcon.BOOKMARK -> "Bookmark"
        CategoryIcon.PUSH_PIN -> "Pin"
        CategoryIcon.EMOJI_EVENTS -> "Trophy"
        CategoryIcon.FLAG -> "Flag"
        CategoryIcon.BOLT -> "Lightning"
        CategoryIcon.TRACK_CHANGES -> "Target"
        CategoryIcon.ALARM -> "Alarm"
        CategoryIcon.PUBLIC -> "Globe"
    }

    /** The heading of an icon [group] in the picker. */
    fun groupName(group: CategoryIconGroup): String = when (group) {
        CategoryIconGroup.WORK -> "Work and productivity"
        CategoryIconGroup.HOME -> "Home and household"
        CategoryIconGroup.HEALTH -> "Health and fitness"
        CategoryIconGroup.FOOD -> "Food and shopping"
        CategoryIconGroup.TRAVEL -> "Travel and transport"
        CategoryIconGroup.FINANCE -> "Finance"
        CategoryIconGroup.EDUCATION -> "Education and development"
        CategoryIconGroup.ENTERTAINMENT -> "Entertainment and hobbies"
        CategoryIconGroup.PEOPLE -> "People and relationships"
        CategoryIconGroup.NATURE -> "Pets and nature"
        CategoryIconGroup.TECHNOLOGY -> "Technology"
        CategoryIconGroup.GENERAL -> "General"
    }

    /** The polite announcement after a saved edit. */
    fun categorySaved(name: String): String = "Saved $name"
}
