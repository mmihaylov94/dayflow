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
 * The single source of the category icon tints (post-v2 smoke fixes, AC3.9; 32 colors since V2.1, D-188), in picker
 * order. The eight original tints (plum, blue, teal, green, amber, coral, violet, slate) match the prototype's
 * `categoryColors` (D-59) and are unchanged; the 24 added in V2.1 are new. Only the icon is tinted; row backgrounds and
 * text stay neutral. Every value reaches at least 4.8:1 against the surfaces a category icon sits on in its theme
 * ([CategorySurfaces]), and every V2.1 value at least 5.1:1 (light) and 5.8:1 (dark), above the 3:1 non-text minimum;
 * the swatch check ([swatchCheckColor]) reads on every swatch.
 */
internal val CategoryPalette: Map<CategoryColor, CategoryTint> = mapOf(
    CategoryColor.RED to CategoryTint(light = Color(0xFFC0192C), dark = Color(0xFFFF8C8F)),
    CategoryColor.CORAL to CategoryTint(light = Color(0xFFB23F27), dark = Color(0xFFFFB59F)),
    CategoryColor.ORANGE to CategoryTint(light = Color(0xFFA14400), dark = Color(0xFFFFA260)),
    CategoryColor.AMBER to CategoryTint(light = Color(0xFF8A5300), dark = Color(0xFFF6BD62)),
    CategoryColor.GOLD to CategoryTint(light = Color(0xFF765C00), dark = Color(0xFFE8D24E)),
    CategoryColor.OLIVE to CategoryTint(light = Color(0xFF5C6300), dark = Color(0xFFC8CF7A)),
    CategoryColor.LIME to CategoryTint(light = Color(0xFF476A00), dark = Color(0xFFADD96A)),
    CategoryColor.MOSS to CategoryTint(light = Color(0xFF55613F), dark = Color(0xFFBDC9A3)),
    CategoryColor.GREEN to CategoryTint(light = Color(0xFF2E6B30), dark = Color(0xFF9CD69A)),
    CategoryColor.EMERALD to CategoryTint(light = Color(0xFF006C47), dark = Color(0xFF6FDBA8)),
    CategoryColor.SAGE to CategoryTint(light = Color(0xFF4D6553), dark = Color(0xFFB4CDB9)),
    CategoryColor.TEAL to CategoryTint(light = Color(0xFF00696B), dark = Color(0xFF7DD5D2)),
    CategoryColor.CYAN to CategoryTint(light = Color(0xFF00677F), dark = Color(0xFF4FD8EB)),
    CategoryColor.SKY to CategoryTint(light = Color(0xFF00639B), dark = Color(0xFF8DD0FF)),
    CategoryColor.BLUE to CategoryTint(light = Color(0xFF2F5EA8), dark = Color(0xFFA9C7FF)),
    CategoryColor.NAVY to CategoryTint(light = Color(0xFF2B4578), dark = Color(0xFFB0BEEA)),
    CategoryColor.INDIGO to CategoryTint(light = Color(0xFF4352A6), dark = Color(0xFFBAC3FF)),
    CategoryColor.VIOLET to CategoryTint(light = Color(0xFF6446B5), dark = Color(0xFFCDBDFF)),
    CategoryColor.LAVENDER to CategoryTint(light = Color(0xFF655A86), dark = Color(0xFFD1C2EE)),
    CategoryColor.PURPLE to CategoryTint(light = Color(0xFF7B2F95), dark = Color(0xFFE8B2FF)),
    CategoryColor.ORCHID to CategoryTint(light = Color(0xFF8E2F8A), dark = Color(0xFFFFADF5)),
    CategoryColor.PLUM to CategoryTint(light = Color(0xFF673952), dark = Color(0xFFEEB7D3)),
    CategoryColor.MAUVE to CategoryTint(light = Color(0xFF7A5865), dark = Color(0xFFD9BFC8)),
    CategoryColor.PINK to CategoryTint(light = Color(0xFF9C2A7A), dark = Color(0xFFFFAEE4)),
    CategoryColor.ROSE to CategoryTint(light = Color(0xFFA4285A), dark = Color(0xFFFFB1C8)),
    CategoryColor.TERRACOTTA to CategoryTint(light = Color(0xFF8F4A36), dark = Color(0xFFE2B9A8)),
    CategoryColor.BROWN to CategoryTint(light = Color(0xFF6D4C33), dark = Color(0xFFDDC0A6)),
    CategoryColor.MOCHA to CategoryTint(light = Color(0xFF5D4A44), dark = Color(0xFFD2BFB9)),
    CategoryColor.KHAKI to CategoryTint(light = Color(0xFF65603C), dark = Color(0xFFD6CCA0)),
    CategoryColor.STONE to CategoryTint(light = Color(0xFF5E5B57), dark = Color(0xFFCCC6BF)),
    CategoryColor.GRAPHITE to CategoryTint(light = Color(0xFF4A4C50), dark = Color(0xFFC4C6CA)),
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
