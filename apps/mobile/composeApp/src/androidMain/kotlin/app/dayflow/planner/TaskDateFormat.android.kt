package app.dayflow.planner

import android.icu.text.DateFormat
import android.icu.text.DateTimePatternGenerator
import android.icu.text.NumberFormat
import android.icu.text.SimpleDateFormat
import android.icu.util.TimeZone as IcuTimeZone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Date
import java.util.Locale
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant

/** The configuration's primary locale's task date formatter; recreated when the locale changes. */
@Composable
internal actual fun rememberTaskDateFormat(): TaskDateFormat {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { AndroidTaskDateFormat(locale) }
}

/**
 * Task dates in [locale] through the platform's ICU best patterns for date skeletons (F001 FU3):
 * - [weekdayDayMonth]: "MMMEd" (with the year "yMMMEd"), for example en-US "Thu, Dec 31", en-GB "Thu 31 Dec";
 * - [dayMonth]: "MMMd" ("yMMMd"), en-US "Dec 31", en-GB "31 Dec";
 * - [spokenDate]: "MMMMEEEEd" ("yMMMMEEEEd"), en-US "Thursday, December 31";
 * - [fullDate]: the locale's full date style, en-US "Thursday, December 31, 2026";
 * - [dayOfMonth]: the day of the month as a bare number in the locale's digits (an ICU integer format, so no "日" or
 *   "." suffix a date pattern may add), en-US "31", Arabic "٣١";
 * - [reminder]: "yMdHHmm" on the 24-hour clock or "yMdhmm" on the 12-hour clock (the locale adds the day period), with
 *   the skeleton's hour width kept, so a 24-hour time always has two digits: en-US "12/30/2026, 9:00 AM", en-GB
 *   "30/12/2026, 09:00", bg-BG "30.12.2026 г., 09:00". No seconds (the prototype's `toLocaleString` shows them).
 * - [time]: "HHmm" or "hmm" the same way, en-US "9:00 AM", en-GB "09:00" (V2 planned time).
 *
 * Every formatter runs in GMT on UTC instants of the calendar values, so no time zone can shift a date or time. ICU
 * formatters are not thread-safe, so each use is synchronized.
 */
class AndroidTaskDateFormat(private val locale: Locale) : TaskDateFormat {
    private val weekdayDayMonth = skeleton("MMMEd")
    private val weekdayDayMonthYear = skeleton("yMMMEd")
    private val dayMonth = skeleton("MMMd")
    private val dayMonthYear = skeleton("yMMMd")
    private val spoken = skeleton("MMMMEEEEd")
    private val spokenYear = skeleton("yMMMMEEEEd")
    private val full: DateFormat = DateFormat.getDateInstance(DateFormat.FULL, locale).inGmt()
    private val dayNumber: NumberFormat = NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = false }
    private val reminder24 = matchedHourWidth("yMdHHmm")
    private val reminder12 = matchedHourWidth("yMdhmm")
    private val time24 = matchedHourWidth("HHmm")
    private val time12 = matchedHourWidth("hmm")

    override fun weekdayDayMonth(date: LocalDate, withYear: Boolean): String =
        (if (withYear) weekdayDayMonthYear else weekdayDayMonth).formatDate(date)

    override fun dayMonth(date: LocalDate, withYear: Boolean): String =
        (if (withYear) dayMonthYear else dayMonth).formatDate(date)

    override fun spokenDate(date: LocalDate, withYear: Boolean): String =
        (if (withYear) spokenYear else spoken).formatDate(date)

    override fun fullDate(date: LocalDate): String = full.formatDate(date)

    override fun dayOfMonth(date: LocalDate): String = synchronized(dayNumber) { dayNumber.format(date.day.toLong()) }

    override fun reminder(value: LocalDateTime, is24Hour: Boolean): String {
        val format = if (is24Hour) reminder24 else reminder12
        val millis = value.toInstant(TimeZone.UTC).toEpochMilliseconds()
        return synchronized(format) { format.format(Date(millis)) }
    }

    override fun time(value: LocalTime, is24Hour: Boolean): String {
        val format = if (is24Hour) time24 else time12
        val millis = value.toMillisecondOfDay().toLong()
        return synchronized(format) { format.format(Date(millis)) }
    }

    override fun toString(): String = "AndroidTaskDateFormat($locale)"

    private fun skeleton(skeleton: String): DateFormat = DateFormat.getInstanceForSkeleton(skeleton, locale).inGmt()

    private fun matchedHourWidth(skeleton: String): DateFormat {
        val pattern = DateTimePatternGenerator.getInstance(locale)
            .getBestPattern(skeleton, DateTimePatternGenerator.MATCH_HOUR_FIELD_LENGTH)
        return SimpleDateFormat(pattern, locale).inGmt()
    }

    private fun DateFormat.inGmt(): DateFormat = apply { timeZone = IcuTimeZone.GMT_ZONE }

    private fun DateFormat.formatDate(date: LocalDate): String {
        val millis = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        return synchronized(this) { format(Date(millis)) }
    }
}
