package app.dayflow.planner

import app.dayflow.task.WeekStart
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char

private const val NO_BREAK_SPACE = '\u00A0'

/** The visible week range, for example "7 – 13 Dec 2026", "28 Sep – 4 Oct 2026" or "28 Dec 2026 – 3 Jan 2027". */
fun formatWeekRange(week: WeekStart): String = formatRange(week, MonthNames.ENGLISH_ABBREVIATED, " – ", ' ')

/**
 * [formatWeekRange] for on-screen text that may wrap: each date and the dash stay together with no-break spaces, so the
 * only line break allowed is the one after the dash, for example "28\u00A0Dec\u00A02026\u00A0– 3\u00A0Jan\u00A02027"
 * ("28 Dec 2026 –" and "3 Jan 2027" never split).
 */
fun formatWeekRangeForDisplay(week: WeekStart): String =
    formatRange(week, MonthNames.ENGLISH_ABBREVIATED, "$NO_BREAK_SPACE– ", NO_BREAK_SPACE)

/** The screen-reader form of [formatWeekRange], for example "7 to 13 December 2026". */
fun describeWeekRange(week: WeekStart): String = formatRange(week, MonthNames.ENGLISH_FULL, " to ", ' ')

/**
 * The spoken week heading: [describeWeekRange] followed by the [relativeWeekLabel] when there is one, for example
 * "14 to 20 December 2026, Next week", so the visible relative label need not be spoken separately.
 */
fun describeWeekHeading(selected: WeekStart, current: WeekStart): String {
    val range = describeWeekRange(selected)
    return relativeWeekLabel(selected, current)?.let { "$range, $it" } ?: range
}

/** "Current week", "Next week" or "Last week" relative to [current]; null for weeks further away. */
fun relativeWeekLabel(selected: WeekStart, current: WeekStart): String? = when (selected) {
    current -> PlannerText.CURRENT_WEEK
    current.next() -> PlannerText.NEXT_WEEK
    current.previous() -> PlannerText.LAST_WEEK
    else -> null
}

/**
 * Repeats the month and year on the start date only when they differ from the end date's. [space] separates the
 * parts of each date.
 */
private fun formatRange(week: WeekStart, months: MonthNames, separator: String, space: Char): String {
    val start = week.date
    val end = week.endDate
    val startFormat = when {
        start.year != end.year -> dayMonthYear(months, space)
        start.month != end.month -> dayMonth(months, space)
        else -> DAY
    }
    return startFormat.format(start) + separator + dayMonthYear(months, space).format(end)
}

private val DAY = LocalDate.Format { day(Padding.NONE) }

private fun dayMonth(months: MonthNames, space: Char) = LocalDate.Format {
    day(Padding.NONE)
    char(space)
    monthName(months)
}

private fun dayMonthYear(months: MonthNames, space: Char) = LocalDate.Format {
    day(Padding.NONE)
    char(space)
    monthName(months)
    char(space)
    year()
}
