package app.dayflow.planner

import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.checklistStructure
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
 * NONE: no occurrence, or !repeatsAfter (F-5) without the case below, or only week changed / nothing changed.
 * FOLLOWING_ONLY: the repeat schedule (rule, and the weekdays of "Choose days") differs from the initial one, or a repeat is added to an occurrence that no longer repeats while
 * another active piece of its chain covers it ([Occurrence.chainActiveAfter]): saving replaces that piece's later
 * unfinished occurrences, so the editor confirms first (agent UX default pending owner review, K-4).
 * BOTH: title, category, the stored content (the Notes/Checklist mode, the notes in Notes mode, the checklist structure
 * in Checklist mode), dueDate or reminder differ (a reminder is shared by the series through its template, so a changed
 * reminder asks like the other series fields). Ticks are not part of the structure and never ask (section 8).
 *
 * A repeat change wins over other changes, because "This occurrence" cannot change the repeat. Title and notes are
 * compared as they would be saved (C-6): the title trimmed, blank notes as absent, so whitespace-only edits ask nothing.
 */
fun saveScopeChoice(occurrence: Occurrence?, initial: EditorFields, edited: EditorFields): ScopeChoice = when {
    occurrence == null -> ScopeChoice.NONE
    !occurrence.repeatsAfter ->
        if (occurrence.chainActiveAfter && edited.repeat != null) ScopeChoice.FOLLOWING_ONLY else ScopeChoice.NONE
    edited.comparable().schedule != initial.comparable().schedule || edited.repeat != initial.repeat ->
        ScopeChoice.FOLLOWING_ONLY
    edited.title.trim() != initial.title.trim() ||
        edited.category != initial.category ||
        storedContent(edited) != storedContent(initial) ||
        edited.dueDate != initial.dueDate ||
        edited.reminderAt != initial.reminderAt -> ScopeChoice.BOTH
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
