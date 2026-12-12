package app.dayflow.planner

import app.dayflow.task.ChecklistItemId
import kotlinx.datetime.LocalDate

/** Test tags of the planner's gesture surfaces and the controls the shortcuts add (AC-TF45 to AC-TF61). */
object PlannerTestTags {
    /** The Weekly date header (range button and chevrons included), a week swipe surface. */
    const val WEEK_HEADER = "weekHeader"

    /** The Weekly panel under the header (lists, empty, loading and failure bodies), a week swipe surface. */
    const val PLANNER_PANEL = "plannerPanel"

    /** The week picker's month area (selected week, month arrows, headings and grid), a month swipe surface. */
    const val PICKER_MONTH_AREA = "pickerMonthArea"

    /** The compact week chooser's week row, a week swipe surface. */
    const val CHOOSER_WEEK_AREA = "chooserWeekArea"

    /** The date calendar's month area, a month swipe surface. */
    const val DATE_CALENDAR = "dateCalendar"

    /** The polite announcement node of the editor and the details page (removed, restored, ticked). */
    const val ANNOUNCEMENT = "politeAnnouncement"

    /** The editor's "Subtask removed" bar. */
    const val SUBTASK_UNDO = "subtaskUndo"

    /** The editor's "After" number of occurrences (V2 repeat end). */
    const val REPEAT_END_COUNT = "repeatEndCount"

    /** The details page's priority line (F001 F3): one merged node, spoken as its text. */
    const val DETAIL_PRIORITY = "detailPriority"

    /** The task long-press menu (V2 section 2, AC-TA1). */
    const val TASK_MENU = "taskMenu"

    /** The details-page subtask long-press menu (AC-TA14). */
    const val SUBTASK_MENU = "subtaskMenu"

    /** The details page's "Subtask deleted" bar with Undo (AC-TA16). */
    const val SUBTASK_DELETED_UNDO = "subtaskDeletedUndo"

    /** The "Complete open subtasks too?" dialog (AC-TA37). */
    const val OPEN_SUBTASKS_DIALOG = "openSubtasksDialog"

    /** The overview's "Planned today" header toggle (AC-TA54). */
    const val DUE_TODAY_HEADER = "dueTodayHeader"

    /** A task row's body (tap opens details, long-press opens the task menu). */
    fun taskRowBody(id: app.dayflow.task.TaskId) = "taskRowBody:${id.value}"

    /** A details-page subtask row's toggle (tap or long-press). */
    fun subtaskToggle(id: ChecklistItemId) = "subtaskToggle:${id.value}"

    /** An editor subtask row's reorder handle (AC-TA30). */
    fun subtaskHandle(id: ChecklistItemId) = "subtaskHandle:${id.value}"

    /** A details-page subtask row, a subtask swipe surface. */
    fun subtaskSwipe(id: ChecklistItemId) = "subtaskSwipe:${id.value}"

    /** An editor subtask row's trash button. */
    fun subtaskRemove(id: ChecklistItemId) = "subtaskRemove:${id.value}"

    /** A date calendar day button. */
    fun dateDay(date: LocalDate) = "dateDay:$date"
}
