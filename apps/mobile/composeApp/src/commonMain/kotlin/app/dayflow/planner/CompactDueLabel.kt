package app.dayflow.planner

import app.dayflow.task.ChecklistProgress
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.contains
import kotlinx.datetime.LocalDate

/**
 * How a compact task row shows its planned day at the trailing edge of the title line (plan 003 section 9, AC-102).
 * History rows are not compact; they keep [formatDueLabel].
 */
enum class RowDateStyle {
    /** Weekly category rows and Review rows: the short weekday ("Mon"), or "7 Dec" for a planned day outside the week. */
    WEEKDAY,

    /** Backlog and Past planned day overview rows: weekday, day and month ("Mon 7 Dec"), with the year when it differs. */
    DATE,

    /** Planned today overview rows: no date, because the heading says it; only the time when set. */
    NONE,
}

/** The planned-day text at the trailing edge of a compact row's title line, and its spoken form. */
data class CompactDueLabel(val text: String, val spoken: String)

/**
 * [task]'s compact planned-day label in [style], or null without a planned day or for [RowDateStyle.NONE] without a
 * time. Weekdays come from
 * [names] and dates from [dates], both in the device locale (F001 FU3); the year is added when it differs from
 * [today]'s. Examples are en-GB (en-US in brackets).
 *
 * - [RowDateStyle.WEEKDAY]: the short weekday, spoken "Planned Friday 11 December" ("Planned Friday, December 11"). A
 *   grandfathered planned day outside the task's week (C-1) never shows a bare weekday: "7 Dec" ("Dec 7"), spoken
 *   "Planned Monday 7 December, outside this week". A task without a week falls back to [RowDateStyle.DATE].
 * - [RowDateStyle.DATE]: "Mon 7 Dec" ("Mon, Dec 7"), spoken "Planned Monday 7 December".
 *
 * The planned time (V2), when set, follows the date after a space ("Fri 09:00"), on the 12-hour clock unless [is24Hour];
 * [RowDateStyle.NONE] (Planned today) then shows the time alone.
 */
fun compactDueLabel(
    task: Task,
    style: RowDateStyle,
    today: LocalDate,
    names: WeekdayNames,
    dates: TaskDateFormat,
    is24Hour: Boolean = true,
): CompactDueLabel? {
    val due = task.dueDate ?: return null
    val withYear = due.year != today.year
    val spokenDate = dates.spokenDate(due, withYear)
    val week = task.weekStart
    val date = when {
        style == RowDateStyle.NONE -> null
        style == RowDateStyle.WEEKDAY && week != null && !week.contains(due) ->
            CompactDueLabel(dates.dayMonth(due, withYear), PlannerText.dueOutsideWeekLabel(spokenDate))
        style == RowDateStyle.WEEKDAY && week != null ->
            CompactDueLabel(names.short(due.dayOfWeek), PlannerText.dueOn(spokenDate))
        else -> CompactDueLabel(dates.weekdayDayMonth(due, withYear), PlannerText.dueOn(spokenDate))
    }
    val time = task.plannedTime?.let { dates.time(it, is24Hour) } ?: return date
    return if (date == null) CompactDueLabel(time, time) else CompactDueLabel("${date.text} $time", "${date.spoken}, $time")
}

/**
 * The second line of a compact row: [isOverdue] ("Past planned day", in the error colour, for an unfinished task
 * whose planned day is before today, by date only, V2 B6), [scheduled] ("Scheduled Mon" for an undated Daily or Choose-days occurrence, AC-TF28; spoken
 * [scheduledSpoken], "Scheduled Monday") and [content], "Notes" or "Checklist · 1/3" ([contentSpoken] is the spoken
 * form). Null when none applies.
 */
data class CompactDetail(
    val isOverdue: Boolean,
    val content: String?,
    val contentSpoken: String?,
    val scheduled: String? = null,
    val scheduledSpoken: String? = null,
)

/** [task]'s compact second line on [today], weekdays in [names]; see [CompactDetail]. */
fun compactDetail(task: Task, today: LocalDate, names: WeekdayNames): CompactDetail? {
    val due = task.dueDate
    val isOverdue = !task.isCompleted && due != null && due < today
    val progress = task.checklistProgress ?: ChecklistProgress(0, 0)
    val (content, spoken) = when {
        task.contentMode == TaskContentMode.CHECKLIST ->
            PlannerText.checklistProgress(progress.done, progress.total) to
                PlannerText.checklistProgressLabel(progress.done, progress.total)
        task.notes != null -> PlannerText.NOTES_INDICATOR to PlannerText.NOTES_INDICATOR
        else -> null to null
    }
    // Once per week has no weekday slot (prototype line 260), and a dated row already shows its weekday.
    val day = task.occurrence?.takeIf { due == null && it.rule != RepeatRule.WEEKLY }?.occurrenceDate?.dayOfWeek
    val scheduled = day?.let { PlannerText.scheduledOn(names.short(it)) }
    val scheduledSpoken = day?.let { PlannerText.scheduledOn(names.full(it)) }
    if (!isOverdue && content == null && scheduled == null) return null
    return CompactDetail(isOverdue, content, spoken, scheduled, scheduledSpoken)
}
