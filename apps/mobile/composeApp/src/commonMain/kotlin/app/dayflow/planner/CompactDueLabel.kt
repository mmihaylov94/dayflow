package app.dayflow.planner

import app.dayflow.task.ChecklistProgress
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.contains
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.number

/**
 * How a compact task row shows its deadline at the trailing edge of the title line (plan 003 section 9, AC-102).
 * History rows are not compact; they keep [formatDueLabel].
 */
enum class RowDateStyle {
    /** Weekly category rows and Review rows: the short weekday ("Mon"), or "7 Dec" for a deadline outside the week. */
    WEEKDAY,

    /** Inbox and Overdue overview rows: weekday, day and month ("Mon 7 Dec"), with the year when it differs. */
    DATE,

    /** Due today overview rows: no date, because the heading says it. */
    NONE,
}

/** The deadline text at the trailing edge of a compact row's title line, and its spoken form. */
data class CompactDueLabel(val text: String, val spoken: String)

/**
 * [task]'s compact deadline label in [style], or null without a deadline or for [RowDateStyle.NONE]. The year is
 * added when it differs from [today]'s.
 *
 * - [RowDateStyle.WEEKDAY]: the short weekday, spoken "Due Friday 11 December". A grandfathered deadline outside the
 *   task's week (C-1) never shows a bare weekday: "7 Dec", spoken "Due Monday 7 December, outside this week". A task
 *   without a week falls back to [RowDateStyle.DATE].
 * - [RowDateStyle.DATE]: "Mon 7 Dec", spoken "Due Monday 7 December".
 */
fun compactDueLabel(task: Task, style: RowDateStyle, today: LocalDate, names: WeekdayNames): CompactDueLabel? {
    val due = task.dueDate ?: return null
    val spokenDate = "${names.full(due.dayOfWeek)} ${spokenDayMonth(due, today)}"
    val week = task.weekStart
    return when {
        style == RowDateStyle.NONE -> null
        style == RowDateStyle.WEEKDAY && week != null && !week.contains(due) ->
            CompactDueLabel(dayMonth(due, today), PlannerText.dueOutsideWeekLabel(spokenDate))
        style == RowDateStyle.WEEKDAY && week != null ->
            CompactDueLabel(names.short(due.dayOfWeek), PlannerText.dueOn(spokenDate))
        else -> CompactDueLabel("${names.short(due.dayOfWeek)} ${dayMonth(due, today)}", PlannerText.dueOn(spokenDate))
    }
}

/**
 * The second line of a compact row: [isOverdue] ("Overdue", in the error colour, for an unfinished task past its
 * deadline), [scheduled] ("Scheduled Mon" for an undated Daily or Choose-days occurrence, AC-TF28; spoken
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

/** "7 Dec", or "7 Dec 2027" when the year differs from [today]'s. */
private fun dayMonth(date: LocalDate, today: LocalDate): String {
    val base = "${date.day} ${MonthNames.ENGLISH_ABBREVIATED.names[date.month.number - 1]}"
    return if (date.year != today.year) "$base ${date.year}" else base
}

/** "7 December", or "7 December 2027" when the year differs from [today]'s. */
private fun spokenDayMonth(date: LocalDate, today: LocalDate): String {
    val base = "${date.day} ${MonthNames.ENGLISH_FULL.names[date.month.number - 1]}"
    return if (date.year != today.year) "$base ${date.year}" else base
}
