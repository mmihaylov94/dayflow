package app.dayflow.planner

import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.checklistStructure
import app.dayflow.task.seriesStart
import app.dayflow.task.splitPlacement
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/** Which scopes a recurring edit or delete offers before it is saved (F-10). */
enum class ScopeChoice {
    /** Ask nothing; save or delete with "This occurrence". */
    NONE,

    /** Offer "This occurrence" and "This and following". */
    BOTH,

    /** Offer only "This and following". */
    FOLLOWING_ONLY,
}

/** Repeat shown in the editor for [task]: its rule while it repeats after this occurrence, else null (F-5). */
fun initialRepeat(task: Task): RepeatRule? = task.occurrence?.takeIf { it.repeatsAfter }?.rule

/** The "Choose days" weekdays shown in the editor for [task]: its series' days while it repeats after it, else none. */
fun initialWeekdays(task: Task): Set<DayOfWeek> = task.occurrence?.takeIf { it.repeatsAfter }?.weekdays.orEmpty()

/**
 * The repeat end shown in the editor for [task] (V2 B13): its occurrence's end as seen from it ([Occurrence.end]) while
 * it repeats after this occurrence, else Never (the last slot of a limited series opens with Repeat None, B16).
 */
fun initialRepeatEnd(task: Task): RepeatEnd = task.occurrence?.takeIf { it.repeatsAfter }?.end ?: RepeatEnd.Never

/** The editor's end kind of [this] end. */
val RepeatEnd.kind: RepeatEndKind
    get() = when (this) {
        RepeatEnd.Never -> RepeatEndKind.NEVER
        is RepeatEnd.OnDate -> RepeatEndKind.UNTIL
        is RepeatEnd.AfterCount -> RepeatEndKind.COUNT
    }

/**
 * NONE: no occurrence, or !repeatsAfter (F-5) without the case below, or only week changed / nothing changed.
 * FOLLOWING_ONLY: the repeat schedule (rule, and the weekdays of "Choose days") or the repeat end (V2 B12) differs from
 * the initial one, or a repeat is added to an occurrence that no longer repeats while
 * another active piece of its chain covers it ([Occurrence.chainActiveAfter]): saving replaces that piece's later
 * unfinished occurrences, so the editor confirms first (agent UX default pending owner review, K-4).
 * BOTH: title, category, priority, the stored content (the Notes/Checklist mode, the notes in Notes mode, the checklist
 * structure in Checklist mode), the planned day, its time or the reminder differ (priority and time are part of the
 * series template, V2 B5; a reminder is shared by the series through its template, so a changed reminder asks like the
 * other series fields). Ticks are not part of the structure and never ask (section 8).
 *
 * [replacesRepeat] ([TaskEditorState.replacesStoredRepeat]) offers only "This and following" where both would be offered:
 * the save replaces the stored repeat although the editor's own repeat did not change.
 *
 * A repeat or end change wins over other changes, because "This occurrence" cannot change either. Title and notes are
 * compared as they would be saved (C-6): the title trimmed, blank notes as absent, so whitespace-only edits ask nothing.
 */
fun saveScopeChoice(
    occurrence: Occurrence?,
    initial: EditorFields,
    edited: EditorFields,
    replacesRepeat: Boolean = false,
): ScopeChoice = when {
    occurrence == null -> ScopeChoice.NONE
    !occurrence.repeatsAfter ->
        if (occurrence.chainActiveAfter && edited.repeat != null) ScopeChoice.FOLLOWING_ONLY else ScopeChoice.NONE
    edited.comparable().schedule != initial.comparable().schedule || edited.repeat != initial.repeat ||
        edited.repeatEnd != initial.repeatEnd -> ScopeChoice.FOLLOWING_ONLY
    edited.title.trim() != initial.title.trim() ||
        edited.category != initial.category ||
        edited.priority != initial.priority ||
        storedContent(edited) != storedContent(initial) ||
        edited.dueDate != initial.dueDate ||
        edited.comparable().plannedTime != initial.comparable().plannedTime ||
        edited.reminderAt != initial.reminderAt -> if (replacesRepeat) ScopeChoice.FOLLOWING_ONLY else ScopeChoice.BOTH
    else -> ScopeChoice.NONE
}

/**
 * The date whose weekday the Repeat rule text describes (R-4): the occurrence date of a task that repeats after this
 * occurrence while the due date is unchanged in this edit (a "This and following" save then anchors there, even when
 * this occurrence's own due date was moved), otherwise the edited due date. Null without a due date.
 */
fun repeatRuleDate(occurrence: Occurrence?, initial: EditorFields, edited: EditorFields): LocalDate? =
    if (occurrence != null && occurrence.repeatsAfter && edited.dueDate == initial.dueDate) {
        occurrence.occurrenceDate
    } else {
        edited.dueDate
    }

/**
 * Where the repeat end's calendar opens (coordinator decision 3): the chosen end date, else the first slot of the series
 * the save would start (U2: with an end, the series starts at this task's own slot). That slot is the split slot for an
 * occurrence that repeats after itself ([splitPlacement]), or the start slot for a new or restarted day-based series
 * ([seriesStart]); for Once per week the planned day or the week's Monday. Without a week (or days to repeat on) it is
 * the planned day, else [today]. An estimate for the calendar only; storage decides the slot and refuses an end before
 * it ([app.dayflow.task.TaskInputError.RepeatEndBeforeFirst]).
 */
fun repeatEndPickerStart(editor: TaskEditorState, today: LocalDate): LocalDate {
    val fields = editor.fields
    fields.repeatUntil?.let { return it }
    val week = fields.week
    val schedule = fields.schedule
    if (week == null || schedule == null) return fields.dueDate ?: week?.date ?: today
    val occurrence = editor.occurrence?.takeIf { it.repeatsAfter }
    val stored = editor.task
    return when {
        occurrence != null && stored != null -> splitPlacement(
            occurrenceDate = occurrence.occurrenceDate,
            storedSchedule = occurrence.schedule,
            storedWeek = stored.weekStart,
            storedDeadline = stored.dueDate,
            schedule = schedule,
            week = week,
            deadline = fields.dueDate,
        ).slot
        schedule.rule == RepeatRule.WEEKLY -> fields.dueDate ?: week.date
        else -> seriesStart(schedule, week, today, fields.dueDate, position = null).slot
    }
}

/** BOTH if [task] repeats after this occurrence, else NONE. */
fun deleteScopeChoice(task: Task): ScopeChoice = if (task.isRecurring) ScopeChoice.BOTH else ScopeChoice.NONE

/**
 * What Save stores in the Notes slot, compared as saved: the mode, then the notes (blank as absent) in Notes mode or
 * the checklist structure (trimmed titles in order) in Checklist mode.
 */
private fun storedContent(fields: EditorFields): Pair<TaskContentMode, Any?> = when (fields.contentMode) {
    TaskContentMode.NOTES -> fields.contentMode to fields.notes.takeUnless { it.isBlank() }
    TaskContentMode.CHECKLIST -> fields.contentMode to checklistStructure(fields.savedSubtasks)
}
