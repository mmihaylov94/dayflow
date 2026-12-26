package app.dayflow.theme

import androidx.compose.ui.graphics.Color
import app.dayflow.planner.CategoryText
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The category tints (post-v2 smoke fixes, AC3.9): one light and one dark value per color, typed here from the
 * prototype's `categoryColors` (D-59) rather than copied from the implementation, each at least 3:1 (non-text) against
 * every surface a category icon sits on in its theme, and every swatch and icon choice with a spoken name.
 */
class CategoryPaletteTest {

    private val expected = mapOf(
        CategoryColor.PLUM to (0xFF673952 to 0xFFEEB7D3),
        CategoryColor.BLUE to (0xFF2F5EA8 to 0xFFA9C7FF),
        CategoryColor.TEAL to (0xFF00696B to 0xFF7DD5D2),
        CategoryColor.GREEN to (0xFF2E6B30 to 0xFF9CD69A),
        CategoryColor.AMBER to (0xFF8A5300 to 0xFFF6BD62),
        CategoryColor.CORAL to (0xFFB23F27 to 0xFFFFB59F),
        CategoryColor.VIOLET to (0xFF6446B5 to 0xFFCDBDFF),
        CategoryColor.SLATE to (0xFF4F6170 to 0xFFB6C8D8),
    )

    /** The 24 tints added in V2.1 (D-188), typed from the plan's table. */
    private val added = mapOf(
        CategoryColor.RED to (0xFFC0192C to 0xFFFF8C8F),
        CategoryColor.ORANGE to (0xFFA14400 to 0xFFFFA260),
        CategoryColor.GOLD to (0xFF765C00 to 0xFFE8D24E),
        CategoryColor.OLIVE to (0xFF5C6300 to 0xFFC8CF7A),
        CategoryColor.LIME to (0xFF476A00 to 0xFFADD96A),
        CategoryColor.MOSS to (0xFF55613F to 0xFFBDC9A3),
        CategoryColor.EMERALD to (0xFF006C47 to 0xFF6FDBA8),
        CategoryColor.SAGE to (0xFF4D6553 to 0xFFB4CDB9),
        CategoryColor.CYAN to (0xFF00677F to 0xFF4FD8EB),
        CategoryColor.SKY to (0xFF00639B to 0xFF8DD0FF),
        CategoryColor.NAVY to (0xFF2B4578 to 0xFFB0BEEA),
        CategoryColor.INDIGO to (0xFF4352A6 to 0xFFBAC3FF),
        CategoryColor.LAVENDER to (0xFF655A86 to 0xFFD1C2EE),
        CategoryColor.PURPLE to (0xFF7B2F95 to 0xFFE8B2FF),
        CategoryColor.ORCHID to (0xFF8E2F8A to 0xFFFFADF5),
        CategoryColor.MAUVE to (0xFF7A5865 to 0xFFD9BFC8),
        CategoryColor.PINK to (0xFF9C2A7A to 0xFFFFAEE4),
        CategoryColor.ROSE to (0xFFA4285A to 0xFFFFB1C8),
        CategoryColor.TERRACOTTA to (0xFF8F4A36 to 0xFFE2B9A8),
        CategoryColor.BROWN to (0xFF6D4C33 to 0xFFDDC0A6),
        CategoryColor.MOCHA to (0xFF5D4A44 to 0xFFD2BFB9),
        CategoryColor.KHAKI to (0xFF65603C to 0xFFD6CCA0),
        CategoryColor.STONE to (0xFF5E5B57 to 0xFFCCC6BF),
        CategoryColor.GRAPHITE to (0xFF4A4C50 to 0xFFC4C6CA),
    )

    @Test
    fun everyColorHasTheDesignedLightAndDarkTint() {
        assertEquals(CategoryColor.entries.toSet(), CategoryPalette.keys)
        assertEquals(CategoryColor.entries.toSet(), (expected + added).keys)
        (expected + added).forEach { (color, values) ->
            assertEquals(Color(values.first), categoryTint(color, dark = false), "$color light")
            assertEquals(Color(values.second), categoryTint(color, dark = true), "$color dark")
        }
    }

    @Test
    fun everyTintReachesThreeToOneOnEverySurfaceOfItsTheme() {
        assertEquals(listOf(Color(0xFFFFFFFF), Color(0xFFF0E9ED)), CategorySurfaces.light)
        assertEquals(listOf(Color(0xFF201C20), Color(0xFF362F34)), CategorySurfaces.dark)
        CategoryColor.entries.forEach { color ->
            CategorySurfaces.light.forEach { atLeast(3.0, categoryTint(color, false), it, "$color light on $it") }
            CategorySurfaces.dark.forEach { atLeast(3.0, categoryTint(color, true), it, "$color dark on $it") }
        }
    }

    @Test
    fun theSwatchCheckReadsOnEverySwatch() {
        CategoryColor.entries.forEach { color ->
            atLeast(3.0, swatchCheckColor(false), categoryTint(color, false), "check on $color light")
            atLeast(3.0, swatchCheckColor(true), categoryTint(color, true), "check on $color dark")
        }
    }

    /** V2.1 (D-188): every added tint reaches 4.5:1 on every surface of its theme (the original eight keep the 3:1 floor). */
    @Test
    fun everyAddedTintReachesFourPointFiveToOneOnEverySurfaceOfItsTheme() {
        added.keys.forEach { color ->
            CategorySurfaces.light.forEach { atLeast(4.5, categoryTint(color, false), it, "$color light on $it") }
            CategorySurfaces.dark.forEach { atLeast(4.5, categoryTint(color, true), it, "$color dark on $it") }
        }
    }

    @Test
    fun everySwatchAndIconChoiceHasADistinctSpokenName() {
        val original = mapOf(
            CategoryColor.PLUM to "Plum", CategoryColor.BLUE to "Blue", CategoryColor.TEAL to "Teal",
            CategoryColor.GREEN to "Green", CategoryColor.AMBER to "Amber", CategoryColor.CORAL to "Coral",
            CategoryColor.VIOLET to "Violet", CategoryColor.SLATE to "Slate",
        )
        original.forEach { (color, name) -> assertEquals(name, CategoryText.colorName(color)) }
        val colors = CategoryColor.entries.map(CategoryText::colorName)
        assertEquals(32, colors.toSet().size)
        assertTrue(colors.all { it.isNotBlank() })
        val originalIcons = mapOf(
            CategoryIcon.WORK to "Briefcase", CategoryIcon.ECO to "Leaf", CategoryIcon.FITNESS to "Dumbbell",
            CategoryIcon.EVENT to "Calendar", CategoryIcon.SHOPPING to "Shopping cart", CategoryIcon.SPARKLE to "Sparkles",
            CategoryIcon.LABEL to "Label",
        )
        originalIcons.forEach { (icon, name) -> assertEquals(name, CategoryText.iconName(icon)) }
        val icons = CategoryIcon.entries.map(CategoryText::iconName)
        assertEquals(icons.size, icons.toSet().size)
    }

    private fun atLeast(minimum: Double, foreground: Color, background: Color, what: String) {
        val ratio = contrast(foreground, background)
        assertTrue(ratio >= minimum, "$what contrast is $ratio, below $minimum:1")
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val s = c.toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }
}
