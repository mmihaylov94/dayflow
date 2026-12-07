package app.dayflow.testing

import app.dayflow.planner.WeekRangeFormat
import app.dayflow.planner.rangeForDisplay
import app.dayflow.task.WeekStart
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.number

/**
 * A test double of the platform week range formatter, shaped like its en-GB output (plan revision 003 section F: no
 * English fallback in production). Same month "7–13 Dec 2026" (no spaces around the dash, owner decision Q3), across a
 * month "28 Sep – 4 Oct 2026", across a year "28 Dec 2026 – 3 Jan 2027"; spoken "7 to 13 December 2026"; month title
 * "December 2026". [formatForDisplay] uses no-break spaces everywhere except after the dash, like the platform one.
 * Shared by commonTest and androidHostTest; the Android formatter itself is tested in `AndroidWeekRangeFormatTest`.
 */
object EnglishWeekRangeFormat : WeekRangeFormat {
    override fun format(week: WeekStart): String = range(week, short = true, sameMonthDash = "–", dash = " – ")

    override fun formatForDisplay(week: WeekStart): String = rangeForDisplay(format(week))

    override fun describe(week: WeekStart): String = range(week, short = false, sameMonthDash = " to ", dash = " to ")

    override fun monthTitle(year: Int, month: Month): String = "${MonthNames.ENGLISH_FULL.names[month.number - 1]} $year"

    override fun toString(): String = "EnglishWeekRangeFormat"

    private fun range(week: WeekStart, short: Boolean, sameMonthDash: String, dash: String): String {
        val start = week.date
        val end = week.endDate
        return when {
            start.year != end.year -> "${dayMonthYear(start, short)}$dash${dayMonthYear(end, short)}"
            start.month != end.month -> "${dayMonth(start, short)}$dash${dayMonthYear(end, short)}"
            else -> "${day(start)}$sameMonthDash${dayMonthYear(end, short)}"
        }
    }

    private fun day(date: LocalDate): String = LocalDate.Format { day(Padding.NONE) }.format(date)

    private fun dayMonth(date: LocalDate, short: Boolean): String =
        "${day(date)} ${(if (short) MonthNames.ENGLISH_ABBREVIATED else MonthNames.ENGLISH_FULL).names[date.month.number - 1]}"

    private fun dayMonthYear(date: LocalDate, short: Boolean): String = "${dayMonth(date, short)} ${date.year}"
}
