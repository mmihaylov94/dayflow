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
 * [base] with the Unicode keywords `fw=mon` (first day of week: Monday) and `rg=gbzzzz` (region override for week
 * data: Great Britain), replacing any existing values of those two keywords and keeping its language, script, region,
 * variant and other extensions. Used for the date picker's locale only.
 *
 * Material's calendar model takes the grid's first column from `WeekFields.of(locale)`. API 36 honours `fw`.
 * API 26–32 read the week data by region and ignore `fw`, but honour `rg`; measured on API 26 and API 32 (task
 * audit evidence/p003/014 and 016). `rg` is set on every API level, so API 33–35, where `fw` support was not
 * measured, do not depend on it. `rg` changes only the week data: date patterns, month and weekday names, the
 * headline, digits and the calendar system were measured unchanged across 8 locales on API 26, 32 and 36.
 *
 * Returns [base] unchanged if it cannot be rebuilt as a well-formed BCP 47 locale.
 */
internal fun mondayFirstLocale(base: Locale): Locale = try {
    Locale.Builder()
        .setLocale(base)
        .setUnicodeLocaleKeyword("fw", "mon")
        .setUnicodeLocaleKeyword("rg", "gbzzzz")
        .build()
} catch (e: IllformedLocaleException) {
    base
}
