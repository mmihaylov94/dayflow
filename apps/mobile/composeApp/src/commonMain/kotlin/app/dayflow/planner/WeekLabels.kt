package app.dayflow.planner

import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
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

// Week ranges are locale-aware and come from a WeekRangeFormat (LocalWeekRangeFormat in composables); the other dates
// in this file keep their fixed English formats (plan revision 001 section 1).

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
 * The header range button's accessible name on every week (AC-TF2): the spoken range from [ranges], then the relative
 * label when there is one, then what a tap does, for example "7 to 13 December 2026, Current week, choose week" or
 * "4 to 10 January 2027, choose week".
 */
fun describeWeekHeader(selected: WeekStart, current: WeekStart, ranges: WeekRangeFormat): String = buildList {
    add(ranges.describe(selected))
    relativeWeek(selected, current)?.let { add(PlannerText.relativeWeekLabel(it)) }
    add(PlannerText.CHOOSE_WEEK_ACTION)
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

/**
 * A repeat in plain words (AC-TF27b), with locale weekday [names]: "Every day"; "Weekly · Mon, Wed, Fri" for chosen
 * days; for Once per week, "Once per week" without a [seriesDay] or "Weekly · Fri" with one (the weekday a dated series
 * keeps). Replaces the deadline-only `describeRepeatRule`.
 */
fun describeRepeat(schedule: RepeatSchedule, seriesDay: LocalDate?, names: WeekdayNames): String = when (schedule.rule) {
    RepeatRule.DAILY -> PlannerText.EVERY_DAY
    RepeatRule.WEEKDAYS -> PlannerText.weeklyOn(schedule.weekdays.sorted().map(names::short))
    RepeatRule.WEEKLY -> seriesDay?.let { PlannerText.weeklyOn(listOf(names.short(it.dayOfWeek))) } ?: PlannerText.ONCE_PER_WEEK
}

/**
 * The details page's recurrence line for [task], or null outside a series: [describeRepeat] then "This occurrence: Mon"
 * for a Daily or Choose-days row. A dated Once per week series is named by its own weekday, the occurrence date, not by
 * this row's deadline, which a "This occurrence" edit may have moved to another day (m3). A row without a deadline reads
 * "Once per week".
 */
fun describeTaskRepeat(task: Task, names: WeekdayNames): String? {
    val occurrence = task.occurrence ?: return null
    val seriesDay = occurrence.occurrenceDate.takeIf { task.dueDate != null }
    return PlannerText.repeatLine(describeRepeat(occurrence.schedule, seriesDay, names), occurrenceDay(task, names))
}

/**
 * The help line under the editor's Repeat choices (prototype copy): Daily "One task for each day of the week."; Once per
 * week "One task in the week, on any day." without a deadline, or "Repeats every Saturday." from [ruleDate] (see
 * [repeatRuleDate]); Choose days "Repeats on Mon, Wed, Fri." or, with no day yet, "Select the days this task repeats."
 */
fun describeRepeatChoice(rule: RepeatRule, weekdays: Set<DayOfWeek>, ruleDate: LocalDate?, names: WeekdayNames): String =
    when (rule) {
        RepeatRule.DAILY -> PlannerText.DAILY_HELP
        RepeatRule.WEEKLY -> ruleDate?.let { PlannerText.repeatsEvery(names.full(it.dayOfWeek)) } ?: PlannerText.ONCE_PER_WEEK_HELP
        RepeatRule.WEEKDAYS ->
            if (weekdays.isEmpty()) PlannerText.CHOOSE_DAYS_HELP else PlannerText.repeatsOn(weekdays.sorted().map(names::short))
    }

/**
 * The details page's occurrence line suffix (prototype `detail`): the weekday a Daily or Choose-days occurrence is
 * scheduled on, for example "Mon"; null for Once per week and a task outside a series.
 */
fun occurrenceDay(task: Task, names: WeekdayNames): String? {
    val occurrence = task.occurrence ?: return null
    if (occurrence.rule == RepeatRule.WEEKLY) return null
    return names.short(occurrence.occurrenceDate.dayOfWeek)
}

/** The date picker's selection for [date]: UTC midnight in epoch milliseconds, as Material's date picker expects. */
fun datePickerMillis(date: LocalDate): Long = date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

/** The local date a date-picker selection stands for; the picker reports UTC midnight, so no time zone shifts it. */
fun dateFromPickerMillis(millis: Long): LocalDate =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date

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
