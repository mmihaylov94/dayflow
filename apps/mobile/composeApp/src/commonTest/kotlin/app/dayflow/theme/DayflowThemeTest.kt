package app.dayflow.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The expected colours below are typed from DESIGN.md "Color, type and dimensions" (and plan 002 T1 for the derived
 * Material roles), not copied from the implementation.
 */
class DayflowThemeTest {

    private val light = dayflowColorScheme(LightDayflowColors)
    private val dark = dayflowColorScheme(DarkDayflowColors)

    // Palette values (DESIGN.md)

    @Test
    fun lightPaletteMatchesDesignTable() {
        val c = LightDayflowColors
        assertEquals(Color(0xFF553249), c.header)
        assertEquals(Color(0xFFFFFFFF), c.onHeader)
        assertEquals(Color(0xFFF2DEE9), c.headerSecondary)
        assertEquals(Color(0xFF673952), c.primary)
        assertEquals(Color(0xFFFFFFFF), c.onPrimary)
        assertEquals(Color(0xFFFFFFFF), c.surface)
        assertEquals(Color(0xFF231E22), c.onSurface)
        assertEquals(Color(0xFF60545C), c.secondaryText)
        assertEquals(Color(0xFF857781), c.controlOutline)
        assertEquals(Color(0xFFE5DFE3), c.divider)
        assertEquals(Color(0xFFBA1A1A), c.error)
    }

    @Test
    fun darkPaletteMatchesDesignTable() {
        val c = DarkDayflowColors
        assertEquals(Color(0xFF412838), c.header)
        assertEquals(Color(0xFFF8EEF3), c.onHeader)
        assertEquals(Color(0xFFD3C3CD), c.headerSecondary)
        assertEquals(Color(0xFFEEB7D3), c.primary)
        assertEquals(Color(0xFF401B31), c.onPrimary)
        assertEquals(Color(0xFF201C20), c.surface)
        assertEquals(Color(0xFFF8EEF3), c.onSurface)
        assertEquals(Color(0xFFD3C3CD), c.secondaryText)
        assertEquals(Color(0xFFA698A1), c.controlOutline)
        assertEquals(Color(0xFF443A41), c.divider)
        assertEquals(Color(0xFFFFB4AB), c.error)
    }

    // ColorScheme mapping

    @Test
    fun lightSchemeMapsPaletteOntoMaterialRoles() {
        assertMapped(light, Color(0xFF673952), Color(0xFFFFFFFF), Color(0xFFFFFFFF), Color(0xFF231E22))
        assertEquals(Color(0xFF60545C), light.onSurfaceVariant)
        assertEquals(Color(0xFF857781), light.outline)
        assertEquals(Color(0xFFE5DFE3), light.outlineVariant)
        assertEquals(Color(0xFFBA1A1A), light.error)
    }

    @Test
    fun darkSchemeMapsPaletteOntoMaterialRoles() {
        assertMapped(dark, Color(0xFFEEB7D3), Color(0xFF401B31), Color(0xFF201C20), Color(0xFFF8EEF3))
        assertEquals(Color(0xFFD3C3CD), dark.onSurfaceVariant)
        assertEquals(Color(0xFFA698A1), dark.outline)
        assertEquals(Color(0xFF443A41), dark.outlineVariant)
        assertEquals(Color(0xFFFFB4AB), dark.error)
    }

    private fun assertMapped(s: ColorScheme, primary: Color, onPrimary: Color, surface: Color, onSurface: Color) {
        assertEquals(primary, s.primary)
        assertEquals(onPrimary, s.onPrimary)
        assertEquals(surface, s.surface)
        assertEquals(surface, s.background)
        assertEquals(onSurface, s.onSurface)
        assertEquals(onSurface, s.onBackground)
        // Containers (dialog, sheet, menus) use the surface itself, so no baseline tint shows.
        assertEquals(surface, s.surfaceContainerLowest)
        assertEquals(surface, s.surfaceContainerLow)
        assertEquals(surface, s.surfaceContainer)
        assertEquals(surface, s.surfaceContainerHigh)
        assertEquals(surface, s.surfaceContainerHighest)
    }

    @Test
    fun lightInverseAndErrorContainerRolesAreExplicit() {
        assertEquals(Color(0xFF231E22), light.inverseSurface)
        assertEquals(Color(0xFFFFFFFF), light.inverseOnSurface)
        assertEquals(Color(0xFFEEB7D3), light.inversePrimary)
        assertEquals(Color(0xFFFFDAD6), light.errorContainer)
        assertEquals(Color(0xFF410002), light.onErrorContainer)
        assertEquals(Color(0xFFF0E9ED), light.surfaceVariant)
    }

    @Test
    fun darkInverseAndErrorContainerRolesAreExplicit() {
        assertEquals(Color(0xFFF8EEF3), dark.inverseSurface)
        assertEquals(Color(0xFF201C20), dark.inverseOnSurface)
        assertEquals(Color(0xFF673952), dark.inversePrimary)
        assertEquals(Color(0xFF93000A), dark.errorContainer)
        assertEquals(Color(0xFFFFDAD6), dark.onErrorContainer)
        assertEquals(Color(0xFF362F34), dark.surfaceVariant)
    }

    @Test
    fun inversePrimaryIsTheOtherThemesPrimary() {
        assertEquals(dark.primary, light.inversePrimary)
        assertEquals(light.primary, dark.inversePrimary)
    }

    @Test
    fun snackbarAndBannerRolesDifferFromTheMaterialBaseline() {
        val lightBase = lightColorScheme()
        val darkBase = darkColorScheme()
        listOf(
            lightBase.inverseSurface to light.inverseSurface,
            lightBase.inverseOnSurface to light.inverseOnSurface,
            lightBase.inversePrimary to light.inversePrimary,
            lightBase.errorContainer to light.errorContainer,
            lightBase.onErrorContainer to light.onErrorContainer,
            lightBase.surfaceVariant to light.surfaceVariant,
            darkBase.inverseSurface to dark.inverseSurface,
            darkBase.inverseOnSurface to dark.inverseOnSurface,
            darkBase.inversePrimary to dark.inversePrimary,
            darkBase.errorContainer to dark.errorContainer,
            darkBase.onErrorContainer to dark.onErrorContainer,
            darkBase.surfaceVariant to dark.surfaceVariant,
        ).forEachIndexed { i, (baseline, actual) -> assertNotEquals(baseline, actual, "role pair #$i is the baseline") }
    }

    // Contrast (WCAG 2.x, computed here from sRGB)

    @Test
    fun lightTextPairsMeetNormalTextContrast() = assertNormalText(LightDayflowColors, light, "light")

    @Test
    fun darkTextPairsMeetNormalTextContrast() = assertNormalText(DarkDayflowColors, dark, "dark")

    @Test
    fun lightControlsMeetNonTextContrast() = assertNonText(LightDayflowColors, light, "light")

    @Test
    fun darkControlsMeetNonTextContrast() = assertNonText(DarkDayflowColors, dark, "dark")

    private fun assertNormalText(c: DayflowColors, s: ColorScheme, theme: String) {
        atLeast(4.5, c.onSurface, c.surface, "$theme onSurface/surface")
        atLeast(4.5, c.secondaryText, c.surface, "$theme secondaryText/surface")
        atLeast(4.5, c.onHeader, c.header, "$theme onHeader/header")
        atLeast(4.5, c.headerSecondary, c.header, "$theme headerSecondary/header")
        atLeast(4.5, c.onPrimary, c.primary, "$theme onPrimary/primary")
        atLeast(4.5, s.inverseOnSurface, s.inverseSurface, "$theme inverseOnSurface/inverseSurface")
        atLeast(4.5, s.onErrorContainer, s.errorContainer, "$theme onErrorContainer/errorContainer")
        atLeast(4.5, s.onSurfaceVariant, s.surfaceVariant, "$theme onSurfaceVariant/surfaceVariant")
        // Used as text or text-like foregrounds (error messages, text buttons, the snackbar action), so normal-text contrast.
        atLeast(4.5, c.primary, c.surface, "$theme primary/surface")
        atLeast(4.5, c.error, c.surface, "$theme error/surface")
        atLeast(4.5, s.inversePrimary, s.inverseSurface, "$theme inversePrimary/inverseSurface")
    }

    private fun assertNonText(c: DayflowColors, s: ColorScheme, theme: String) {
        atLeast(3.0, c.controlOutline, c.surface, "$theme controlOutline/surface")
        // primary/surface, error/surface and inversePrimary/inverseSurface are asserted at 4.5:1 in assertNormalText.
        atLeast(3.0, s.error, s.surfaceVariant, "$theme error/surfaceVariant")
        atLeast(3.0, s.primary, s.surfaceVariant, "$theme primary/surfaceVariant")
    }

    private fun atLeast(minimum: Double, foreground: Color, background: Color, what: String) {
        val ratio = contrast(foreground, background)
        assertTrue(ratio >= minimum, "$what contrast is $ratio, below $minimum:1")
    }

    @Test
    fun contrastHelperMatchesKnownWcagValues() {
        // Guards the helper itself: black on white is 21:1, identical colours are 1:1.
        assertEquals(21.0, contrast(Color.Black, Color.White), absoluteTolerance = 1e-9)
        assertEquals(1.0, contrast(Color(0xFF857781), Color(0xFF857781)), absoluteTolerance = 1e-9)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double {
            val s = v.toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    // Text styles with no Material role

    @Test
    fun weekActionIs24Over32SemiBold() {
        val s = DayflowTextStyles.weekAction
        assertEquals(24.sp, s.fontSize)
        assertEquals(32.sp, s.lineHeight)
        assertEquals(FontWeight.SemiBold, s.fontWeight)
    }

    @Test
    fun categoryNameIs18Over24SemiBold() {
        val s = DayflowTextStyles.categoryName
        assertEquals(18.sp, s.fontSize)
        assertEquals(24.sp, s.lineHeight)
        assertEquals(FontWeight.SemiBold, s.fontWeight)
    }

    @Test
    fun countIs14Over20MediumWithTabularNumerals() {
        val s = DayflowTextStyles.count
        assertEquals(14.sp, s.fontSize)
        assertEquals(20.sp, s.lineHeight)
        assertEquals(FontWeight.Medium, s.fontWeight)
        assertEquals("tnum", s.fontFeatureSettings)
    }
}
