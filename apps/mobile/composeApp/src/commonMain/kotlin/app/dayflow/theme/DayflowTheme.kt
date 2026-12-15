package app.dayflow.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The Dayflow palette (DESIGN.md "Color, type and dimensions", D-31): the I2 Damson header and primary with the
 * original Iris content surface. Header roles have no Material 3 equivalent, so screens read them from
 * [LocalDayflowColors]; everything else reaches components through [dayflowColorScheme].
 */
internal data class DayflowColors(
    val header: Color,
    val onHeader: Color,
    val headerSecondary: Color,
    val primary: Color,
    val onPrimary: Color,
    val surface: Color,
    val onSurface: Color,
    val secondaryText: Color,
    val controlOutline: Color,
    val divider: Color,
    val error: Color,
    /** The High priority glyph (post-v2 smoke fixes): dark amber, 3:1 or more on the row surfaces. */
    val priorityHigh: Color,
    /** The Low priority glyph: cool blue, 3:1 or more on the row surfaces. */
    val priorityLow: Color,
    /** The header's trailing trash (task editor, Edit goal): light red on the plum header. */
    val headerDelete: Color,
)

internal val LightDayflowColors = DayflowColors(
    header = Color(0xFF553249),
    onHeader = Color(0xFFFFFFFF),
    headerSecondary = Color(0xFFF2DEE9),
    primary = Color(0xFF673952),
    onPrimary = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF231E22),
    secondaryText = Color(0xFF60545C),
    controlOutline = Color(0xFF857781),
    divider = Color(0xFFE5DFE3),
    error = Color(0xFFBA1A1A),
    priorityHigh = Color(0xFF8F4E00),
    priorityLow = Color(0xFF2D5FA6),
    headerDelete = Color(0xFFFFB4AB),
)

internal val DarkDayflowColors = DayflowColors(
    header = Color(0xFF412838),
    onHeader = Color(0xFFF8EEF3),
    headerSecondary = Color(0xFFD3C3CD),
    primary = Color(0xFFEEB7D3),
    onPrimary = Color(0xFF401B31),
    surface = Color(0xFF201C20),
    onSurface = Color(0xFFF8EEF3),
    secondaryText = Color(0xFFD3C3CD),
    controlOutline = Color(0xFFA698A1),
    divider = Color(0xFF443A41),
    error = Color(0xFFFFB4AB),
    priorityHigh = Color(0xFFFFB95C),
    priorityLow = Color(0xFF9FC5FF),
    headerDelete = Color(0xFFFFB4AB),
)

/**
 * Maps the palette onto Material 3 roles. Containers (dialogs, sheet, menus) use the surface itself. The snackbar's
 * inverse roles, the failure banner's error container and the neutral swipe reveal (`surfaceVariant`) are set
 * explicitly so no baseline Material colour shows; the dark variant is chosen from the surface's luminance.
 */
internal fun dayflowColorScheme(c: DayflowColors): ColorScheme {
    val dark = c.surface.luminance() < 0.5f
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.primary,
        onPrimary = c.onPrimary,
        background = c.surface,
        onBackground = c.onSurface,
        surface = c.surface,
        onSurface = c.onSurface,
        onSurfaceVariant = c.secondaryText,
        surfaceVariant = if (dark) Color(0xFF362F34) else Color(0xFFF0E9ED),
        surfaceContainerLowest = c.surface,
        surfaceContainerLow = c.surface,
        surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface,
        surfaceContainerHighest = c.surface,
        surfaceTint = c.primary,
        inverseSurface = c.onSurface,
        inverseOnSurface = c.surface,
        inversePrimary = if (dark) LightDayflowColors.primary else DarkDayflowColors.primary,
        outline = c.controlOutline,
        outlineVariant = c.divider,
        error = c.error,
        errorContainer = if (dark) Color(0xFF93000A) else Color(0xFFFFDAD6),
        onErrorContainer = if (dark) Color(0xFFFFDAD6) else Color(0xFF410002),
    )
}

internal val LocalDayflowColors: ProvidableCompositionLocal<DayflowColors> =
    staticCompositionLocalOf { LightDayflowColors }

/** Dayflow type styles with no Material 3 role of their own (font size / line height in sp, DESIGN.md). */
internal object DayflowTextStyles {
    /** 18/24 semibold: category names. */
    val categoryName = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)

    /** 14/20 medium with tabular numerals: completed/total counts. */
    val count = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
}

/** Only the title role changes: 20/28 medium for the week range and the editor title. */
private val DayflowTypography: Typography = Typography().let {
    it.copy(titleLarge = it.titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium))
}

/** The app theme: light or dark Dayflow colours following the system setting. */
@Composable
fun DayflowTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkDayflowColors else LightDayflowColors
    CompositionLocalProvider(LocalDayflowColors provides colors) {
        MaterialTheme(colorScheme = dayflowColorScheme(colors), typography = DayflowTypography, content = content)
    }
}
