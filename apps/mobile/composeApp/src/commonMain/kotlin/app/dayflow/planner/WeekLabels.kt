package app.dayflow.planner

import app.dayflow.task.WeekStart
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char

/** The visible week range, for example "7 – 13 Dec 2026", "28 Sep – 4 Oct 2026" or "28 Dec 2026 – 3 Jan 2027". */
fun formatWeekRange(week: WeekStart): String = formatRange(week, MonthNames.ENGLISH_ABBREVIATED, " – ")

/** The screen-reader form of [formatWeekRange], for example "7 to 13 December 2026". */
fun describeWeekRange(week: WeekStart): String = formatRange(week, MonthNames.ENGLISH_FULL, " to ")

/** "Current week", "Next week" or "Last week" relative to [current]; null for weeks further away. */
fun relativeWeekLabel(selected: WeekStart, current: WeekStart): String? = when (selected) {
    current -> PlannerText.CURRENT_WEEK
    current.next() -> PlannerText.NEXT_WEEK
    current.previous() -> PlannerText.LAST_WEEK
    else -> null
}

/** Repeats the month and year on the start date only when they differ from the end date's. */
private fun formatRange(week: WeekStart, months: MonthNames, separator: String): String {
    val start = week.date
    val end = week.endDate
    val startFormat = when {
        start.year != end.year -> dayMonthYear(months)
        start.month != end.month -> dayMonth(months)
        else -> DAY
    }
    return startFormat.format(start) + separator + dayMonthYear(months).format(end)
}

private val DAY = LocalDate.Format { day(Padding.NONE) }

private fun dayMonth(months: MonthNames) = LocalDate.Format {
    day(Padding.NONE)
    char(' ')
    monthName(months)
}

private fun dayMonthYear(months: MonthNames) = LocalDate.Format {
    day(Padding.NONE)
    char(' ')
    monthName(months)
    char(' ')
    year()
}
