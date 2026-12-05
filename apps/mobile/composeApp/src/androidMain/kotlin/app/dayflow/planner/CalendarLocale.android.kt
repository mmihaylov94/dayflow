package app.dayflow.planner

import androidx.compose.material3.CalendarLocale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import java.util.IllformedLocaleException
import java.util.Locale

/** The configuration's primary locale, made Monday-first by [mondayFirstLocale]; recomputed when the locale changes. */
@Composable
internal actual fun rememberMondayFirstCalendarLocale(): CalendarLocale {
    val base = LocalConfiguration.current.locales[0]
    return remember(base) { mondayFirstLocale(base) }
}

/**
 * [base] with the Unicode `fw=mon` keyword (first day of week: Monday), keeping its language, script, region, variant
 * and other extensions. Material's calendar model takes the grid's first column from `WeekFields.of(locale)`, which
 * honours the keyword; date patterns and names do not depend on it. Returns [base] unchanged if it cannot be rebuilt as
 * a well-formed BCP 47 locale.
 */
internal fun mondayFirstLocale(base: Locale): Locale = try {
    Locale.Builder().setLocale(base).setUnicodeLocaleKeyword("fw", "mon").build()
} catch (e: IllformedLocaleException) {
    base
}
