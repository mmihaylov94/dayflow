package app.dayflow.planner

import app.dayflow.task.WeekStart
import kotlinx.datetime.Month

/**
 * Locale-aware week range text (plan revision 001 section 5, revision 003 section F). The Android implementation uses
 * the platform interval formatter for the configured locale; shared code receives an instance and never reads a locale
 * or time zone itself. Week starts are calendar dates, so no time zone can shift a date.
 *
 * For a same-month range the spaces around the dash are removed (owner decision Q3); cross-month and cross-year ranges
 * keep the platform spacing.
 */
interface WeekRangeFormat {
    /** The visible range of [week], Monday to Sunday: for example en-US "Dec 7–13, 2026" or en-GB "7–13 Dec 2026". */
    fun format(week: WeekStart): String

    /** [format] with no-break spaces inside each date, so a line can wrap only around the dash. */
    fun formatForDisplay(week: WeekStart): String

    /** The spoken range: the long form with " to " for the dash, for example en-GB "7 to 13 December 2026". */
    fun describe(week: WeekStart): String

    /** The week picker's month heading for [month] of [year], for example en-US "December 2026". */
    fun monthTitle(year: Int, month: Month): String
}
