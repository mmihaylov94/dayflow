package app.dayflow.theme

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dayflow.planner.PlannerIcons
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon

/** One category color's tint in the light and the dark theme. */
internal data class CategoryTint(val light: Color, val dark: Color) {
    fun of(dark: Boolean): Color = if (dark) this.dark else light
}

/**
 * The single source of the category icon tints (post-v2 smoke fixes, AC3.9), matching the prototype's `categoryColors`
 * (D-59). Only the icon is tinted; row backgrounds and text stay neutral. Every value reaches at least 4.8:1 against
 * the surfaces a category icon sits on in its theme ([CategorySurfaces]), above the 3:1 non-text minimum, and the
 * swatch check ([swatchCheckColor]) reads on every swatch.
 */
internal val CategoryPalette: Map<CategoryColor, CategoryTint> = mapOf(
    CategoryColor.PLUM to CategoryTint(light = Color(0xFF673952), dark = Color(0xFFEEB7D3)),
    CategoryColor.BLUE to CategoryTint(light = Color(0xFF2F5EA8), dark = Color(0xFFA9C7FF)),
    CategoryColor.TEAL to CategoryTint(light = Color(0xFF00696B), dark = Color(0xFF7DD5D2)),
    CategoryColor.GREEN to CategoryTint(light = Color(0xFF2E6B30), dark = Color(0xFF9CD69A)),
    CategoryColor.AMBER to CategoryTint(light = Color(0xFF8A5300), dark = Color(0xFFF6BD62)),
    CategoryColor.CORAL to CategoryTint(light = Color(0xFFB23F27), dark = Color(0xFFFFB59F)),
    CategoryColor.VIOLET to CategoryTint(light = Color(0xFF6446B5), dark = Color(0xFFCDBDFF)),
    CategoryColor.SLATE to CategoryTint(light = Color(0xFF4F6170), dark = Color(0xFFB6C8D8)),
)

/**
 * The backgrounds a tinted category icon is drawn on, per theme: the surface of list rows, task rows, the weekly group
 * header, the bottom sheet, dialogs, the editor menu and the details page (all `surface`), and the neutral
 * `surfaceVariant` of a lifted or selected row ([dayflowColorScheme]). The contrast test checks every tint against
 * every surface of its theme.
 */
internal object CategorySurfaces {
    val light: List<Color> = listOf(LightDayflowColors.surface, dayflowColorScheme(LightDayflowColors).surfaceVariant)
    val dark: List<Color> = listOf(DarkDayflowColors.surface, dayflowColorScheme(DarkDayflowColors).surfaceVariant)
}

/** [color]'s tint in the light ([dark] false) or the dark theme. */
internal fun categoryTint(color: CategoryColor, dark: Boolean): Color = CategoryPalette.getValue(color).of(dark)

/**
 * Whether the current Dayflow theme is dark, decided from the surface [DayflowTheme] provides through
 * [LocalDayflowColors], as [dayflowColorScheme] decides it.
 */
@Composable
@ReadOnlyComposable
internal fun isDayflowDark(): Boolean = LocalDayflowColors.current.surface.luminance() < 0.5f

/** [color]'s tint in the current Dayflow theme. */
@Composable
@ReadOnlyComposable
internal fun categoryTint(color: CategoryColor): Color = categoryTint(color, isDayflowDark())

/** The check mark on a selected swatch: white on the light tints, the dark surface on the dark ones. */
internal fun swatchCheckColor(dark: Boolean): Color = if (dark) DarkDayflowColors.surface else Color.White

/**
 * A category icon in its color, wherever a category icon is drawn (AC3.4): the same glyph as
 * [PlannerIcons.forCategory], tinted by [categoryTint]. Decorative by default ([contentDescription] null), because the
 * category name is always shown or spoken beside it.
 */
@Composable
internal fun CategoryGlyph(
    icon: CategoryIcon,
    color: CategoryColor,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    contentDescription: String? = null,
) {
    Icon(
        imageVector = PlannerIcons.forCategory(icon),
        contentDescription = contentDescription,
        tint = categoryTint(color),
        modifier = modifier.size(size),
    )
}
