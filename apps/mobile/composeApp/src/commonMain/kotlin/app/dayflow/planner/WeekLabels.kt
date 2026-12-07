package app.dayflow.planner

import app.dayflow.task.RepeatRule
import app.dayflow.task.WeekStart
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.format.DayOfWeekNames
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

/** Where a week lies relative to the current one, for the header's label under the range (AC-83). */
enum class RelativeWeek { CURRENT, NEXT, PREVIOUS }

/**
 * [selected] relative to [current]: the same week, the one after or the one before; null for two or more weeks away.
 * Works on Mondays, so a year boundary needs no special case.
 */
fun relativeWeek(selected: WeekStart, current: WeekStart): RelativeWeek? = when (selected) {
    current -> RelativeWeek.CURRENT
    current.next() -> RelativeWeek.NEXT
    current.previous() -> RelativeWeek.PREVIOUS
    else -> null
}

/**
 * The compact header range's accessible name (AC-83): the spoken range, then the relative label when there is one, then
 * the return action away from the current week, for example "7 to 13 December 2026, Current week" or
 * "14 to 20 December 2026, Next week, Return to current week".
 */
fun describeWeekHeader(selected: WeekStart, current: WeekStart): String = buildList {
    add(describeWeekRange(selected))
    relativeWeek(selected, current)?.let { add(PlannerText.relativeWeekLabel(it)) }
    if (selected != current) add(PlannerText.RETURN_TO_CURRENT_WEEK)
}.joinToString(", ")

/**
 * A task row's due label (AC-21, C-4): "Due today"; "Due Fri 11 Dec" for any other date; "Overdue · 4 Dec" for an
 * unfinished task past its date. A [completed] task never shows "Overdue": a past date gets the plain due label.
 * The year is appended (" 2027") only when it differs from [today]'s.
 */
fun formatDueLabel(due: LocalDate, today: LocalDate, completed: Boolean): String {
    val withYear = due.year != today.year
    return when {
        due == today -> PlannerText.DUE_TODAY
        due < today && !completed -> PlannerText.overdueSince((if (withYear) DAY_MONTH_YEAR else DAY_MONTH).format(due))
        else -> PlannerText.dueOn((if (withYear) WEEKDAY_DAY_MONTH_YEAR else WEEKDAY_DAY_MONTH).format(due))
    }
}

/** A date without the year, for example "Fri 11 Dec": the deadline in conflict notices. */
fun formatShortDate(date: LocalDate): String = WEEKDAY_DAY_MONTH.format(date)

/** The editor's due-date value, always with the year, for example "Fri 11 Dec 2026". */
fun formatEditorDate(date: LocalDate): String = WEEKDAY_DAY_MONTH_YEAR.format(date)

/** A 24-hour clock time with two-digit hours and minutes, for example "09:00" or "14:32". */
fun formatClockTime(time: LocalTime): String = HOUR_MINUTE.format(time)

/** The editor's reminder value, for example "Fri 11 Dec 2026, 09:00". */
fun formatReminder(value: LocalDateTime): String = "${formatEditorDate(value.date)}, ${formatClockTime(value.time)}"

/** A history date heading: "Today", "Yesterday" relative to [today], otherwise "Fri 4 Dec 2026". */
fun formatHistoryDate(date: LocalDate, today: LocalDate): String = when (date) {
    today -> PlannerText.TODAY
    today.minus(1, DateTimeUnit.DAY) -> PlannerText.YESTERDAY
    else -> formatEditorDate(date)
}

/** The plain-language rule shown under Repeat, for example "Repeats every Saturday" for a weekly rule due on Saturday. */
fun describeRepeatRule(rule: RepeatRule, dueDate: LocalDate): String =
    PlannerText.repeatRuleText(rule, FULL_WEEKDAY.format(dueDate))

/** The date picker's selection for [date]: UTC midnight in epoch milliseconds, as Material's date picker expects. */
fun datePickerMillis(date: LocalDate): Long = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

/** The local date a date-picker selection stands for; the picker reports UTC midnight, so no time zone shifts it. */
fun dateFromPickerMillis(millis: Long): LocalDate =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date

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

private val DAY_MONTH = dayMonth(MonthNames.ENGLISH_ABBREVIATED, ' ')

private val DAY_MONTH_YEAR = dayMonthYear(MonthNames.ENGLISH_ABBREVIATED, ' ')

private val WEEKDAY_DAY_MONTH = LocalDate.Format {
    dayOfWeek(DayOfWeekNames.ENGLISH_ABBREVIATED)
    char(' ')
    date(DAY_MONTH)
}

private val HOUR_MINUTE = LocalTime.Format {
    hour()
    char(':')
    minute()
}

private val FULL_WEEKDAY = LocalDate.Format { dayOfWeek(DayOfWeekNames.ENGLISH_FULL) }

private val WEEKDAY_DAY_MONTH_YEAR = LocalDate.Format {
    date(WEEKDAY_DAY_MONTH)
    char(' ')
    year()
}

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
