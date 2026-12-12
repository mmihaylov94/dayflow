package app.dayflow.planner

import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.format.char

// Week ranges come from a WeekRangeFormat (LocalWeekRangeFormat in composables) and task dates from a TaskDateFormat
// (LocalTaskDateFormat), both in the device locale (F001 FU3). Only History's completion time keeps a fixed format,
// the 24-hour clock (prototype hour12:false).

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
 * A task's planned-day label (AC-21, C-4; V2 wording), dates in [dates]: "Planned today"; "Planned Fri 11 Dec" (en-GB;
 * en-US "Planned Fri, Dec 11") for any other date; "Past planned day · 4 Dec" for an unfinished task past its day. A
 * [completed] task never shows "Past planned day": a past date gets the plain label. The year is added only when it
 * differs from [today]'s. History rows use it.
 */
fun formatDueLabel(due: LocalDate, today: LocalDate, completed: Boolean, dates: TaskDateFormat): String {
    val withYear = due.year != today.year
    return when {
        due == today -> PlannerText.DUE_TODAY
        due < today && !completed -> PlannerText.overdueSince(dates.dayMonth(due, withYear))
        else -> PlannerText.dueOn(dates.weekdayDayMonth(due, withYear))
    }
}

/**
 * [formatDueLabel] with the planned [time] when set, on the 12-hour clock unless [is24Hour] (B18, the reminder
 * notification's text): "Planned today · 09:00", "Planned Fri 11 Dec", "Past planned day · 4 Dec · 9:00 am". A time
 * passing today never changes the date part: a task stays "Planned today" until midnight (B6).
 */
fun formatPlannedLabel(
    day: LocalDate,
    time: LocalTime?,
    today: LocalDate,
    completed: Boolean,
    dates: TaskDateFormat,
    is24Hour: Boolean,
): String = PlannerText.withTime(formatDueLabel(day, today, completed, dates), time?.let { dates.time(it, is24Hour) })

/**
 * The details page's end suffix date of [task]'s repeat (V2, "· ends Mon 21 Dec"): the chain's last occurrence date
 * from [app.dayflow.task.Occurrence.endDate], or null for a repeat that never ends and a task outside a series.
 */
fun repeatEndDate(task: Task, today: LocalDate, dates: TaskDateFormat): String? {
    val end = task.occurrence?.endDate ?: return null
    return dates.weekdayDayMonth(end, withYear = end.year != today.year)
}

/** The editor's planned-day value: the locale's full date, for example en-GB "Friday 11 December 2026". */
fun formatEditorDate(date: LocalDate, dates: TaskDateFormat): String = dates.fullDate(date)

/** A 24-hour clock time with two-digit hours and minutes, for example "09:00" or "14:32": History's completion time. */
fun formatClockTime(time: LocalTime): String = HOUR_MINUTE.format(time)

/**
 * The editor's and details page's reminder value: the locale's numeric date and the time, on the 12-hour clock unless
 * [is24Hour] (the system setting, C-11), for example en-GB "11/12/2026, 09:00".
 */
fun formatReminder(value: LocalDateTime, dates: TaskDateFormat, is24Hour: Boolean): String = dates.reminder(value, is24Hour)

/**
 * A history date heading: "Today", "Yesterday" relative to [today], otherwise the weekday, day and month in [dates]
 * (prototype), with the year only when it differs from [today]'s: en-GB "Fri 4 Dec", en-US "Fri, Dec 4".
 */
fun formatHistoryDate(date: LocalDate, today: LocalDate, dates: TaskDateFormat): String = when (date) {
    today -> PlannerText.TODAY
    today.minus(1, DateTimeUnit.DAY) -> PlannerText.YESTERDAY
    else -> dates.weekdayDayMonth(date, withYear = date.year != today.year)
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

private val HOUR_MINUTE = LocalTime.Format {
    hour()
    char(':')
    minute()
}
