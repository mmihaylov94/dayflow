package app.dayflow.planner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * Locale-aware text for task dates and reminder times (F001 FU3), beside [WeekRangeFormat]. The Android implementation
 * uses the platform's best patterns for the configured locale; shared code receives an instance and never reads a
 * locale or time zone itself. Only dates and times follow the locale: the app's own words ("Planned", "Reminder",
 * "Today") stay English. Dates are calendar dates, so no time zone can shift them.
 *
 * Examples are for Thu 31 Dec 2026 and a reminder on Wed 30 Dec 2026 at 09:00, in en-US / en-GB / bg-BG.
 */
interface TaskDateFormat {
    /**
     * Weekday, day and abbreviated month, with the year when [withYear]: "Thu, Dec 31" / "Thu 31 Dec" / "чт, 31.12".
     * Planned labels in rows, details, the Backlog, Review, the overview and History, and History date headings.
     */
    fun weekdayDayMonth(date: LocalDate, withYear: Boolean): String

    /**
     * Day and abbreviated month, with the year when [withYear]: "Dec 31" / "31 Dec" / "31.12". The past planned day label and a
     * planned day outside its row's week.
     */
    fun dayMonth(date: LocalDate, withYear: Boolean): String

    /**
     * The spoken date, long weekday and month, with the year when [withYear]: "Thursday, December 31" /
     * "Thursday 31 December" / "четвъртък, 31 декември". Spoken due labels.
     */
    fun spokenDate(date: LocalDate, withYear: Boolean): String

    /**
     * The locale's full date: "Thursday, December 31, 2026" / "Thursday 31 December 2026" /
     * "четвъртък, 31 декември 2026 г.". The editor's Due date value.
     */
    fun fullDate(date: LocalDate): String

    /**
     * A reminder: the locale's numeric date with a four-digit year, then the time without seconds, on the 12-hour clock
     * unless [is24Hour]: "12/30/2026, 9:00 AM" / "30/12/2026, 09:00" / "30.12.2026 г., 09:00" (24-hour).
     */
    fun reminder(value: LocalDateTime, is24Hour: Boolean): String

    /**
     * The day of the month in the locale's digits: "31" / "31" / "31" (Arabic "٣١"). The date calendar's day buttons
     * (AC-TF61). The default is Latin digits; the Android implementation uses the locale's.
     */
    fun dayOfMonth(date: LocalDate): String = date.day.toString()

    /**
     * A planned time (V2) without seconds, on the 12-hour clock unless [is24Hour]: "9:00 AM" / "09:00" / "09:00". Rows,
     * the details page, the editor and the notification. The default is a fixed English shape for shared tests; the
     * Android implementation uses the locale's pattern.
     */
    fun time(value: LocalTime, is24Hour: Boolean): String {
        val minute = value.minute.toString().padStart(2, '0')
        if (is24Hour) return "${value.hour.toString().padStart(2, '0')}:$minute"
        val hour = (value.hour + 11) % 12 + 1
        return "$hour:$minute ${if (value.hour < 12) "am" else "pm"}"
    }
}

/**
 * The [TaskDateFormat] every composable reads task dates from. The shared root (`App`) provides the platform's locale
 * formatter ([rememberTaskDateFormat]); there is deliberately no fallback, so a screen composed without it fails loudly
 * instead of showing fixed-language dates.
 */
val LocalTaskDateFormat: ProvidableCompositionLocal<TaskDateFormat> =
    staticCompositionLocalOf { error("TaskDateFormat not provided") }

/** The platform's task date formatter for the current locale, recreated when the locale changes. */
@Composable
internal expect fun rememberTaskDateFormat(): TaskDateFormat
