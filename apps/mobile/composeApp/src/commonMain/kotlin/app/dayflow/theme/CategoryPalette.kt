package app.dayflow.theme

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dayflow.planner.PlannerIcons
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryPaint
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** One category color's tint in the light and the dark theme. */
internal data class CategoryTint(val light: Color, val dark: Color) {
    fun of(dark: Boolean): Color = if (dark) this.dark else light
}

/**
 * The single source of the named colors' tints (post-v2 smoke fixes, AC3.9; 32 colors since V2.1, D-188), in picker
 * order. The eight original tints (plum, blue, teal, green, amber, coral, violet, slate) match the prototype's
 * `categoryColors` (D-59) and are unchanged; the 24 added in V2.1 are new. Only the icon is tinted; row backgrounds and
 * text stay neutral. Every value reaches at least 4.8:1 against the surfaces a category icon sits on in its theme
 * ([CategorySurfaces]), and every V2.1 value at least 5.1:1 (light) and 5.8:1 (dark), above the 3:1 non-text minimum;
 * the swatch check ([swatchCheckColor]) reads on every swatch. A custom color has no entry: its tint is worked out
 * ([categoryTint]).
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

    val lightLuminances: List<Double> = light.map { luminance(it.toArgb() and 0xFFFFFF) }
    val darkLuminances: List<Double> = dark.map { luminance(it.toArgb() and 0xFFFFFF) }
}

/** The contrast every category icon has with every surface it is drawn on (D-220). */
private const val MIN_TINT_CONTRAST = 4.5

/** [color]'s tint in the light ([dark] false) or the dark theme. */
internal fun categoryTint(color: CategoryColor, dark: Boolean): Color = CategoryPalette.getValue(color).of(dark)

/**
 * The icon color of [paint] in the light ([dark] false) or the dark theme. A custom color keeps its hue and becomes darker
 * (light theme) or lighter (dark theme) only as far as [MIN_TINT_CONTRAST] on every surface of the theme needs.
 */
internal fun categoryTint(paint: CategoryPaint, dark: Boolean): Color = when (paint) {
    is CategoryPaint.Named -> categoryTint(paint.color, dark)
    is CategoryPaint.Custom -> opaque(legible(paint.rgb, dark))
}

/** The exact color of [paint], for swatches and previews: a custom color as the user mixed it. */
internal fun categorySwatch(paint: CategoryPaint, dark: Boolean): Color = when (paint) {
    is CategoryPaint.Named -> categoryTint(paint.color, dark)
    is CategoryPaint.Custom -> opaque(paint.rgb)
}

private fun opaque(rgb: Int) = Color(0xFF000000.toInt() or rgb)

private fun legible(rgb: Int, dark: Boolean): Int {
    val surfaces = if (dark) CategorySurfaces.darkLuminances else CategorySurfaces.lightLuminances
    fun reads(color: Int): Boolean = luminance(color).let { own -> surfaces.all { contrast(own, it) >= MIN_TINT_CONTRAST } }
    if (reads(rgb)) return rgb
    val shades = Shades(rgb)
    val end = if (dark) 1.0 else 0.0
    fun at(step: Int) = shades.at(shades.lightness + (end - shades.lightness) * step / LIGHTNESS_STEPS)
    // A lighter shade always has more luminance, so halving finds the first step that reads.
    var tooNear = 0
    var farEnough = LIGHTNESS_STEPS
    while (farEnough - tooNear > 1) {
        val middle = (tooNear + farEnough) / 2
        if (reads(at(middle))) farEnough = middle else tooNear = middle
    }
    return at(farEnough)
}

/** Finer than the 256 values of a channel. */
private const val LIGHTNESS_STEPS = 1024

/** The shades of one color: its hue and its HSL saturation at any lightness. */
private class Shades(rgb: Int) {
    private val channels = listOf(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF).map { it / 255.0 }
    private val range = channels.max() - channels.min()
    val lightness = (channels.max() + channels.min()) / 2
    private val saturation = if (range == 0.0) 0.0 else range / (1 - abs(2 * lightness - 1))

    /** Each channel's place between the smallest and the largest one, which is what makes the hue. */
    private val places = channels.map { if (range == 0.0) 0.5 else (it - channels.min()) / range }

    fun at(lightness: Double): Int {
        val spread = saturation * (1 - abs(2 * lightness - 1))
        return places.fold(0) { rgb, place ->
            (rgb shl 8) or ((lightness + spread * (place - 0.5)) * 255).roundToInt().coerceIn(0, 255)
        }
    }
}

/** WCAG relative luminance. */
private fun luminance(rgb: Int): Double {
    fun linear(channel: Int): Double = (channel / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    return 0.2126 * linear(rgb shr 16 and 0xFF) + 0.7152 * linear(rgb shr 8 and 0xFF) + 0.0722 * linear(rgb and 0xFF)
}

private fun contrast(one: Double, other: Double): Double = (maxOf(one, other) + 0.05) / (minOf(one, other) + 0.05)

/**
 * Whether the current Dayflow theme is dark, decided from the surface [DayflowTheme] provides through
 * [LocalDayflowColors], as [dayflowColorScheme] decides it.
 */
@Composable
@ReadOnlyComposable
internal fun isDayflowDark(): Boolean = LocalDayflowColors.current.surface.luminance() < 0.5f

/** [paint]'s icon color in the current Dayflow theme. */
@Composable
@ReadOnlyComposable
internal fun categoryTint(paint: CategoryPaint): Color = categoryTint(paint, isDayflowDark())

/** The check mark on a selected [swatch]: black or white, whichever contrasts more. */
internal fun swatchCheckColor(swatch: Color): Color {
    val own = luminance(swatch.toArgb() and 0xFFFFFF)
    return if (contrast(own, 1.0) >= contrast(own, 0.0)) Color.White else Color.Black
}

/**
 * A category icon in its color, wherever a category icon is drawn (AC3.4): the same glyph as
 * [PlannerIcons.forCategory], tinted by [categoryTint]. Decorative by default ([contentDescription] null), because the
 * category name is always shown or spoken beside it.
 */
@Composable
internal fun CategoryGlyph(
    icon: CategoryIcon,
    paint: CategoryPaint,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    contentDescription: String? = null,
) {
    Icon(
        imageVector = PlannerIcons.forCategory(icon),
        contentDescription = contentDescription,
        tint = categoryTint(paint),
        modifier = modifier.size(size),
    )
}
