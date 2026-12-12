package app.dayflow.task

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/** Whether [date] falls in this Monday–Sunday week. */
fun WeekStart.contains(date: LocalDate): Boolean = date in this.date..endDate

/**
 * The week-bounded deadline rule: a task with a week has its due date inside that week. A task in the Inbox (null
 * [week]) or without a due date always fits.
 */
fun deadlineFitsWeek(week: WeekStart?, due: LocalDate?): Boolean = week == null || due == null || week.contains(due)

/**
 * The draft checks beyond [validateTaskInput], used at the write boundary by every
 * [app.dayflow.data.TaskOperations] implementation. Pure; ordered CHECKLIST, WEEK, DUE_DATE, then REPEAT_END.
 *
 * - In [TaskContentMode.CHECKLIST], each item title follows the task title rule: trimmed, nonblank and at most
 *   [TASK_TITLE_MAX_CODE_POINTS] code points ([TaskInputError.ChecklistItemBlank],
 *   [TaskInputError.ChecklistItemTooLong]). Notes-mode drafts store no checklist, so their items are not checked.
 * - A repeat needs a week ([TaskInputError.RepeatNeedsWeek]). The write boundary also refuses such a draft as a
 *   precondition before validating, so this error is what the editor reports before saving.
 * - The due date must fit the week ([deadlineFitsWeek]), else [TaskInputError.DueOutsideWeek]. Grandfathering (C-1):
 *   an edit of [stored] that changes neither the week nor the due date keeps an existing mismatch.
 * - A repeat's "After N" count must be [MIN_REPEAT_COUNT]..[MAX_REPEAT_COUNT] ([TaskInputError.RepeatCountOutOfRange]).
 *   An end date before the first slot ([TaskInputError.RepeatEndBeforeFirst]) depends on where the series starts, so
 *   only the write boundary reports it.
 */
fun validateTaskDraft(draft: TaskDraft, stored: Task?): List<TaskInputError> = buildList {
    if (draft.contentMode == TaskContentMode.CHECKLIST) {
        draft.checklist.forEachIndexed { index, item ->
            val trimmed = item.title.trim()
            val codePoints = countCodePoints(trimmed)
            when {
                trimmed.isEmpty() -> add(TaskInputError.ChecklistItemBlank(index))
                codePoints > TASK_TITLE_MAX_CODE_POINTS ->
                    add(TaskInputError.ChecklistItemTooLong(index, codePoints, TASK_TITLE_MAX_CODE_POINTS))
            }
        }
    }
    if (draft.repeat != null && draft.weekStart == null) add(TaskInputError.RepeatNeedsWeek)
    val grandfathered = stored != null && stored.weekStart == draft.weekStart && stored.dueDate == draft.dueDate
    val week = draft.weekStart
    val due = draft.dueDate
    if (!grandfathered && week != null && due != null && !week.contains(due)) {
        add(TaskInputError.DueOutsideWeek(week, due))
    }
    val end = draft.repeatEnd
    if (draft.repeat != null && end is RepeatEnd.AfterCount && end.count !in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT) {
        add(TaskInputError.RepeatCountOutOfRange(end.count))
    }
}

/** How a move resolves a task whose deadline falls outside the destination week. */
sealed interface DeadlineChoice {
    /** Removes the deadline. Not offered for a task in a series. */
    data object Clear : DeadlineChoice

    /** Sets the deadline to [date], which must fall in the destination week. */
    data class SetTo(val date: LocalDate) : DeadlineChoice
}

/**
 * The reminder after a move changes the deadline from [oldDue] to [newDue]: shifted by the same number of days, at the
 * same time of day (C-4). Without a reminder it stays null; when either due date is null it is unchanged.
 */
fun shiftedReminder(reminderAt: LocalDateTime?, oldDue: LocalDate?, newDue: LocalDate?): LocalDateTime? {
    if (reminderAt == null || oldDue == null || newDue == null) return reminderAt
    val days = oldDue.daysUntil(newDue)
    return LocalDateTime(reminderAt.date.plus(days, DateTimeUnit.DAY), reminderAt.time)
}
