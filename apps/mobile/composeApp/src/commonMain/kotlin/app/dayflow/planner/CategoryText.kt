package app.dayflow.planner

import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon

/**
 * The category Create/Edit strings (post-v2 smoke fixes), kept apart from [PlannerText] so that file keeps one owner:
 * the "Edit" menu item and action, the dialog titles and headings, and the spoken name of every icon and color choice.
 * The copy follows the prototype (D-59).
 */
object CategoryText {
    /** The row menu item and the accessibility action that open the Edit dialog (formerly "Rename"). */
    const val EDIT = "Edit"

    /** The dialog title for an existing category (formerly "Rename category"). */
    const val EDIT_CATEGORY = "Edit category"

    /** The dialog title for a new category. */
    const val NEW_CATEGORY = "New category"

    /** The heading of the icon choices. */
    const val ICON = "Icon"

    /** The heading of the color swatches. */
    const val COLOR = "Color"

    /** Beside the Color heading when the stored color key is not one of the eight and no swatch is picked (AC3.10). */
    const val NO_COLOR_SELECTED = "None selected"

    /** Under the swatches in that case. */
    const val UNKNOWN_COLOR_HELP = "The saved color isn’t one of these, so it shows as Plum. Choose a color to replace it."

    /** The preview's text while the name is blank. */
    const val PREVIEW_PLACEHOLDER = "Category name"

    /** The spoken and shown name of [color]'s swatch. */
    fun colorName(color: CategoryColor): String = when (color) {
        CategoryColor.PLUM -> "Plum"
        CategoryColor.BLUE -> "Blue"
        CategoryColor.TEAL -> "Teal"
        CategoryColor.GREEN -> "Green"
        CategoryColor.AMBER -> "Amber"
        CategoryColor.CORAL -> "Coral"
        CategoryColor.VIOLET -> "Violet"
        CategoryColor.SLATE -> "Slate"
    }

    /** The spoken name of [icon]'s choice: it names the picture, not a category. */
    fun iconName(icon: CategoryIcon): String = when (icon) {
        CategoryIcon.WORK -> "Briefcase"
        CategoryIcon.ECO -> "Leaf"
        CategoryIcon.FITNESS -> "Dumbbell"
        CategoryIcon.EVENT -> "Calendar"
        CategoryIcon.SHOPPING -> "Shopping cart"
        CategoryIcon.SPARKLE -> "Sparkles"
        CategoryIcon.LABEL -> "Label"
    }

    /** The polite announcement after a saved edit. */
    fun categorySaved(name: String): String = "Saved $name"
}
