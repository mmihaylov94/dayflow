package app.dayflow.planner

import androidx.compose.runtime.Composable
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber

/**
 * The weekday names a compact row shows (AC-102): [short] ("Mon") on the title line and [full] ("Monday") in the spoken
 * label, each indexed Monday first. On Android they come from the device locale ([rememberWeekdayNames]); [English] is
 * the fixed fallback the pure label functions are tested with.
 */
data class WeekdayNames(val short: List<String>, val full: List<String>) {
    init {
        require(short.size == 7 && full.size == 7) { "Seven weekday names are needed, Monday first." }
    }

    fun short(day: DayOfWeek): String = short[day.isoDayNumber - 1]

    fun full(day: DayOfWeek): String = full[day.isoDayNumber - 1]

    companion object {
        val English = WeekdayNames(
            short = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
            full = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"),
        )
    }
}

/** The device locale's weekday names, recomputed when the locale changes. */
@Composable
internal expect fun rememberWeekdayNames(): WeekdayNames
