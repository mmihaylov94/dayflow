package app.dayflow.planner

import android.icu.text.DateFormat
import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.TimeZone as IcuTimeZone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import app.dayflow.task.WeekStart
import java.text.FieldPosition
import java.util.Locale
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn

/** The configuration's primary locale's week range formatter; recreated when the locale changes. */
@Composable
internal actual fun rememberWeekRangeFormat(): WeekRangeFormat {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { AndroidWeekRangeFormat(locale) }
}

/**
 * Week ranges in [locale] through the platform's ICU interval formatter (API 24+, plan revision 001 section 5 and
 * revision 003 section F):
 * - visible: skeleton "yMMMd", for example en-US "Dec 7–13, 2026", en-GB "7–13 Dec 2026";
 * - spoken: skeleton "yMMMMd" with " to " for the separator, for example en-GB "7 to 13 December 2026";
 * - month title: skeleton "yMMMM", for example "December 2026".
 *
 * For a week inside one month the spaces around the dash are removed (owner decision Q3); ranges across a month or year
 * keep the platform spacing (regular spaces on older ICU, thin spaces on API 34+). Every formatter runs in GMT on
 * UTC-midnight instants, so no time zone can shift a calendar date. ICU formatters are not thread-safe, so each use is
 * synchronized.
 */
class AndroidWeekRangeFormat(private val locale: Locale) : WeekRangeFormat {
    private val visible = intervalFormat("yMMMd")
    private val spoken = intervalFormat("yMMMMd")
    private val month: DateFormat = DateFormat.getInstanceForSkeleton("yMMMM", locale).apply {
        timeZone = IcuTimeZone.GMT_ZONE
    }

    override fun format(week: WeekStart): String {
        val text = formatInterval(visible, week)
        return if (isSameMonth(week)) joinRangeDash(text) else text
    }

    override fun formatForDisplay(week: WeekStart): String = rangeForDisplay(format(week))

    override fun describe(week: WeekStart): String = speakRangeDash(formatInterval(spoken, week))

    override fun monthTitle(year: Int, month: Month): String {
        val millis = utcMillis(LocalDate(year, month, 1))
        return synchronized(this.month) { this.month.format(java.util.Date(millis)) }
    }

    override fun toString(): String = "AndroidWeekRangeFormat($locale)"

    private fun intervalFormat(skeleton: String): DateIntervalFormat =
        DateIntervalFormat.getInstance(skeleton, locale).apply { timeZone = IcuTimeZone.GMT_ZONE }

    private fun formatInterval(format: DateIntervalFormat, week: WeekStart): String {
        val interval = DateInterval(utcMillis(week.date), utcMillis(week.endDate))
        return synchronized(format) { format.format(interval, StringBuffer(), FieldPosition(0)).toString() }
    }

    private fun isSameMonth(week: WeekStart): Boolean =
        week.date.year == week.endDate.year && week.date.month == week.endDate.month

    private fun utcMillis(date: LocalDate): Long = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
}
