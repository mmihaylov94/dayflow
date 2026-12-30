package app.dayflow.data

import app.dayflow.goals.GoalId
import app.dayflow.lists.ListId
import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.Resolution
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import kotlin.time.Instant
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * Local storage for the one recoverable task-editor draft (plan revision 003 sections C and D, owner decision Q2): it
 * survives process death, force-stop and swipe-away. Holds at most one draft; it never writes a task.
 *
 * Every implementation serialises [save] and [clear], so a call that returns first is never overwritten by an earlier
 * one, and each call writes the draft and all its items as one unit. Storage failures are thrown.
 */
interface EditorDraftStore {
    /** The stored draft, or null when there is none. Reads only. */
    suspend fun load(): EditorDraft?

    /** Replaces the stored draft, items included, with [draft]. */
    suspend fun save(draft: EditorDraft)

    /** Removes the stored draft and its items; does nothing when there is none. */
    suspend fun clear()
}

/**
 * Where the editor returns when it closes, stored as [id] (`editor_return`, and `detail_return` for the details page's
 * own origin). Persist [id] only, never the enum name or ordinal. An unknown stored id restores as [WEEK].
 */
enum class EditorReturn(val id: String) {
    WEEK("week"),
    INBOX("inbox"),
    PROFILE("profile"),
    REVIEW("review"),
    HISTORY("history"),
    LISTS("lists"),
    LIST_DETAIL("list_detail"),

    /** The Goals screen (V2 section 4), opened from the Profile page; a restore shows its goal list. */
    GOALS("goals"),

    /** The task details page; its own origin is [EditorDraft.detailReturn]. */
    DETAIL("detail"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): EditorReturn? = entries.firstOrNull { it.id == id }
    }
}

/** The bottom-bar tab the planner showed, stored as [id] (`tab`). Persist [id] only. */
enum class EditorDraftTab(val id: String) {
    WEEK("week"),
    INBOX("inbox"),
    PROFILE("profile"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): EditorDraftTab? = entries.firstOrNull { it.id == id }
    }
}

/** The sync conflict [id] that the draft's editor was opened for, and the [hint] above its form that says what to do. */
data class DraftConflict(val id: String, val hint: String)

/**
 * A snapshot of an open task editor, as typed and not validated, with the context needed to reopen it.
 *
 * - [targetTaskId] is the edited task, or null for a new task; [newTaskId] is the ID pre-generated when a new-task editor
 *   opened (passed to [TaskOperations.createTask]), or null for an edit. Exactly one of them is set.
 * - [editorReturn] is where the editor returns; [detailReturn] is the details page's own origin when [editorReturn] is
 *   [EditorReturn.DETAIL], otherwise null. [listId] is the list whose detail was open, or null.
 * - [tab] and [viewedWeek] restore the planner behind the editor.
 * - [title], [category], [notes], [contentMode], [weekStart] (null: the Inbox), [dueDate], [reminderAt] and [items] (in row
 *   order) are the editor fields. [repeatRule] and [weekdays] are kept apart, not as a
 *   [app.dayflow.task.RepeatSchedule], because the editor may hold "Choose days" with no day selected yet.
 * - [moreExpanded] is whether the editor's More section was open.
 * - [initialCategory] and [initialWeekStart] are a new task's baseline for discard detection.
 * - [category] and [initialCategory] are stable category ids (V2 section 3), kept as stored even when no longer in the
 *   catalog: such a draft is never dropped, and the editor restores it with no category chosen (AC-CS14). A category
 *   delete reassigns both to its replacement in its own transaction.
 * - [updatedAt] is when the draft was last written.
 * - [checklistPending] means the edited task's stored checklist had not loaded (or failed to) when the draft was written
 *   (F001 FU2): the subtask rows are unknown, not empty, so [items] is empty and a restore takes the rows from the
 *   stored checklist when it loads. Only an edit ([targetTaskId] set) can be pending.
 * - [removedItems] are the subtasks removed in the editor and not yet saved, oldest first (the last is the one Undo
 *   restores next; AC-TF59). A pending draft stores none.
 * - V2 fields: [priority] (null only for a draft written before schema v10, which inherits on restore; every v10 write
 *   sets it), [plannedTime] (the time on the planned day [dueDate]), [repeatEndKind] (null only for a pre-v10 draft,
 *   which inherits the stored occurrence's end on restore; v10 writes [RepeatEndKind.NEVER] when there is no repeat),
 *   [repeatUntil] (the "Until" date) and [repeatCount] (the "After N" count as typed: null while empty, possibly out of
 *   range until Save validates it; a Long, so every count the editor accepts, up to 18 digits, survives verbatim).
 * - [conversion] (schema v11) is set only for a new-task editor opened by "Convert to task" on a subtask (AC-TA26): its
 *   Save converts that item ([TaskOperations.convertSubtaskToTask]). Null for every other draft.
 * - [goalId] (schema v13) is the goal chosen in the editor (V2 section 4), or null for none and for every draft written
 *   before v13.
 * - [baseline] (schema v16) is what the edited task held when its editor opened, so a restored editor still knows which
 *   units the user changed. Null for a new task and for a draft written before it was kept; the current task then stands
 *   in for it.
 * - [movedItems] are the rows of [items] the user moved since the editor opened, latest last ([app.dayflow.task.recordMove]), and [repeatAnswer]
 *   the confirmed answer about the repeat that every later save sends again. Both are stored with the [baseline] they
 *   refer to, so a draft without one keeps neither.
 * - [conflict] (V3-16) is the sync conflict whose change the editor was opened with, so that a restored editor's save still
 *   closes it. Null for every other draft and for one written before it was kept.
 */
data class EditorDraft(
    val targetTaskId: TaskId?,
    val newTaskId: TaskId?,
    val editorReturn: EditorReturn,
    val detailReturn: EditorReturn?,
    val listId: ListId?,
    val tab: EditorDraftTab,
    val viewedWeek: WeekStart,
    val title: String,
    val category: CategoryId,
    val notes: String,
    val contentMode: TaskContentMode,
    val weekStart: WeekStart?,
    val dueDate: LocalDate?,
    val repeatRule: RepeatRule?,
    val weekdays: Set<DayOfWeek>,
    val reminderAt: LocalDateTime?,
    val moreExpanded: Boolean,
    val initialCategory: CategoryId,
    val initialWeekStart: WeekStart?,
    val updatedAt: Instant,
    val items: List<ChecklistDraftItem>,
    val checklistPending: Boolean = false,
    val removedItems: List<RemovedSubtask> = emptyList(),
    val priority: TaskPriority? = null,
    val plannedTime: LocalTime? = null,
    val repeatEndKind: RepeatEndKind? = null,
    val repeatUntil: LocalDate? = null,
    val repeatCount: Long? = null,
    val conversion: ConversionSource? = null,
    val goalId: GoalId? = null,
    val baseline: TaskBaseline? = null,
    val movedItems: List<ChecklistItemId> = emptyList(),
    val repeatAnswer: Resolution? = null,
    val conflict: DraftConflict? = null,
) {
    init {
        require(conversion == null || newTaskId != null) { "Only a new-task draft converts a subtask" }
        require(!checklistPending || (items.isEmpty() && targetTaskId != null)) {
            "A draft with an unknown checklist is an edit and holds no items"
        }
        require(!checklistPending || removedItems.isEmpty()) {
            "A draft with an unknown checklist holds no removed items"
        }
    }
}
