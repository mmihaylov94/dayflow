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

    @Test
    fun everyColorHasTheDesignedLightAndDarkTint() {
        assertEquals(CategoryColor.entries.toSet(), CategoryPalette.keys)
        expected.forEach { (color, values) ->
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

    @Test
    fun everySwatchAndIconChoiceHasADistinctSpokenName() {
        val colors = CategoryColor.entries.map(CategoryText::colorName)
        assertEquals(listOf("Plum", "Blue", "Teal", "Green", "Amber", "Coral", "Violet", "Slate"), colors)
        val icons = CategoryIcon.entries.map(CategoryText::iconName)
        assertEquals(listOf("Briefcase", "Leaf", "Dumbbell", "Calendar", "Shopping cart", "Sparkles", "Label"), icons)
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
