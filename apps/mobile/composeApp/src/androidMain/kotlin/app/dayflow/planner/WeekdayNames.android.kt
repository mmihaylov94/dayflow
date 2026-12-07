package app.dayflow.planner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** The configuration's primary locale's short and full weekday names; recomputed when the locale changes. */
@Composable
internal actual fun rememberWeekdayNames(): WeekdayNames {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { weekdayNames(locale) }
}

/** [locale]'s weekday names, Monday first ("Mon"/"Monday" in English, "Mo."/"Montag" in German). */
internal fun weekdayNames(locale: Locale): WeekdayNames {
    val days = DayOfWeek.values().toList()
    return WeekdayNames(
        short = days.map { it.getDisplayName(TextStyle.SHORT, locale) },
        full = days.map { it.getDisplayName(TextStyle.FULL, locale) },
    )
}
