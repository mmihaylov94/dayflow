package app.dayflow.data

import app.dayflow.lists.ChecklistTemplate
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemResult
import app.dayflow.task.ConversionSource
import app.dayflow.task.ConvertSubtaskResult
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeleteChecklistItemResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditContext
import app.dayflow.task.EditTaskResult
import app.dayflow.task.MoveTasksResult
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskCompletedOrder
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import app.dayflow.task.TaskPlanOrder
import app.dayflow.task.taskReviewOrder
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.WeekStart
import app.dayflow.task.draftReminderFitsTemplate
import app.dayflow.task.takesReminderTemplateFromDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/**
 * The task operations the planner UI uses. [TaskRepository] is the production implementation.
 *
 * Every implementation, test fakes included, honours this contract:
 * - Every `observe` call emits on collection and after every committed change that alters its list, and delivers
 *   storage errors through the Flow.
 * - [createTask] creates exactly one task per call.
 * - Storage failures are thrown, never returned as an outcome.
 * - A change that matches the stored task returns [TaskUnchanged] (D-17); [moveTasks] writes nothing for a task already
 *   in the target week.
 * - Preconditions throw [IllegalArgumentException] before any write:
 *   - a draft with a repeat but no week (a repeat's due date is optional);
 *   - a draft without a repeat whose repeat end is not [app.dayflow.task.RepeatEnd.Never];
 *   - a draft with a planned time but no planned day (its due date);
 *   - [ChangeScope.THIS_OCCURRENCE] with a changed repeat, or a repeat end other than its
 *     [app.dayflow.task.Occurrence.end], on a task that [Task.isRecurring];
 *   - an edit or [moveTasks] that would leave a task linked to a series ([Task.occurrence] != null) with no week;
 *   - a save that takes the series reminder template from the draft ([takesReminderTemplateFromDraft]) with a reminder
 *     outside the ±6-day template window. A create, an added repeat or a restart measures it from the draft's deadline
 *     ([draftReminderFitsTemplate]) or, for an undated repeat, from the edited row's occurrence date. A "This and
 *     following" split ([app.dayflow.task.splitsRecurringSeries]) measures only the placed reminder
 *     ([app.dayflow.task.splitReminder]) from [app.dayflow.task.SplitPlacement.reminderBase], the deadline moved k weeks
 *     or, undated, the row's new occurrence date, never from the draft's unmoved deadline (F002 G1).
 * - No implementation reads a time zone; "today" is always passed in.
 * - A null week means the Inbox (the Backlog). A task linked to a series always has a week.
 * - V2 categories: a draft's category must exist in the catalog when the save writes; otherwise the save returns
 *   [app.dayflow.task.TaskInputRejected] with [app.dayflow.task.TaskInputError.CategoryUnknown] and writes nothing
 *   (AC-CS14). A stored task whose category is not in the catalog is still listed, never dropped.
 * - V2 repeat ends: a create or edit refuses an "After N" count outside 1..999
 *   ([app.dayflow.task.TaskInputError.RepeatCountOutOfRange]) and an end date before the first slot of the piece it
 *   starts ([app.dayflow.task.TaskInputError.RepeatEndBeforeFirst]), writing nothing. Every occurrence carries its
 *   chain's end ([app.dayflow.task.Occurrence.end], a count as the slots left from it, and
 *   [app.dayflow.task.Occurrence.endDate]).
 */
interface TaskOperations {
    /**
     * The week's tasks in [taskDisplayOrder] with the catalog's category positions (unknown categories last), read
     * together with the rows; a category reorder re-emits.
     */
    fun observeWeek(weekStart: WeekStart): Flow<List<Task>>

    /** Unfinished tasks with dueDate (planned day) <= [date], any assigned week or the Inbox, in [TaskPlanOrder]. */
    fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>>

    /** Tasks with no week (the Inbox), finished or not, in [TaskInboxOrder]. */
    fun observeInbox(): Flow<List<Task>>

    /**
     * Unfinished tasks assigned to a week before [week] (never the Inbox), in [taskReviewOrder] with the catalog's
     * category positions. Never generates.
     */
    fun observeUnfinishedBefore(week: WeekStart): Flow<List<Task>>

    /** Every completed task, any week or the Inbox, in [TaskCompletedOrder] (completedAt descending, then id). */
    fun observeCompleted(): Flow<List<Task>>

    /** The stored task, or null when no task has [id]. Reads only. */
    suspend fun getTask(id: TaskId): Task?

    /** Idempotent; writes nothing when no series needs generation. Throws on storage failure. */
    suspend fun prepareOccurrences(today: LocalDate, through: LocalDate)

    /**
     * Writes the task (and its series when draft.repeat != null) only; no further generation. The new task gets [id],
     * which the caller generated (the editor does so once when it opens, so a retried save reuses it). An [id] that
     * already belongs to a task fails as a storage error and writes nothing. [today] is the caller's local date, used by
     * the series-start rule (plan revision 003 section A; implementations may ignore it until that rule lands).
     */
    suspend fun createTask(draft: TaskDraft, today: LocalDate, id: TaskId): CreateTaskResult

    /**
     * [scope] applies only when the stored task [Task.isRecurring]; otherwise it is ignored. [today] is the caller's
     * local date, used by the series-start rule when the edit adds or restarts a repeat (plan revision 003 section A;
     * implementations may ignore it until that rule lands).
     *
     * [edit] is what the editor opened with, and the answers given so far. The draft is then merged with the task as
     * stored now, in the same transaction as the write: only the units the user changed are saved, each whole
     * ([app.dayflow.task.mergeTaskEdit]), and [app.dayflow.task.TaskEditConflicts] asks about the rest with nothing written. Without
     * it the draft replaces the stored values.
     */
    suspend fun editTask(
        id: TaskId,
        draft: TaskDraft,
        scope: ChangeScope = ChangeScope.THIS_OCCURRENCE,
        today: LocalDate,
        edit: EditContext<TaskBaseline>? = null,
    ): EditTaskResult

    /**
     * Assigns every task in [ids] to [week], or to the Inbox when null, in one transaction for up to 400 tasks; above
     * that, in several of at most 400, after checking every task first, and a task that no longer fits by its turn
     * stays where it is. Only `weekStart` and `updatedAt` change, and only for tasks not already there; series and occurrence date stay. IDs with no task are
     * skipped and reported. With [week] null, a task linked to a series fails the precondition before anything is
     * written.
     *
     * [deadlines] resolves the tasks whose due date would fall outside [week] ([app.dayflow.task.deadlineFitsWeek]): a
     * task whose week changes and whose deadline does not fit needs a valid choice, otherwise the call returns
     * [app.dayflow.task.DeadlineConflicts] and writes nothing. A move to the Inbox never conflicts.
     */
    suspend fun moveTasks(
        ids: Set<TaskId>,
        week: WeekStart?,
        deadlines: Map<TaskId, DeadlineChoice> = emptyMap(),
    ): MoveTasksResult

    /**
     * A manual completion (D-91, AC-TA42): a missing task is [app.dayflow.task.TaskNotFound] and a completed one
     * [TaskUnchanged]. With [choice] null and at least one open checklist item nothing is written and the result is
     * [app.dayflow.task.TaskNeedsSubtaskChoice], so the caller asks; otherwise the task completes and its open items
     * follow [choice] (null, with no open items, behaves as [OpenSubtaskChoice.COMPLETE_ALL], which then changes
     * nothing).
     */
    suspend fun completeTask(id: TaskId, choice: OpenSubtaskChoice? = null): TaskChangeResult

    suspend fun reopenTask(id: TaskId): TaskChangeResult

    /** [scope] applies only when the stored task [Task.isRecurring]; otherwise it is ignored. */
    suspend fun deleteTask(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): DeleteTaskResult

    /** The task's checklist with its items in position order; null when no task has [id]. */
    fun observeTaskChecklist(id: TaskId): Flow<TaskChecklist?>

    /**
     * The first ID of the subtask that Undo restored as [id], if synchronization gave it that one back; null otherwise, and
     * always while changes are not captured. It counts only where the checklist has that ID and no longer [id].
     */
    fun findMovedSubtask(id: ChecklistItemId): ChecklistItemId? = null

    /** Every Checklist-kind list as a template for the task editor, oldest first, items in position order. */
    fun observeChecklistTemplates(): Flow<List<ChecklistTemplate>>

    /**
     * Ticks or unticks one checklist item immediately, without a scope (U-1, I1, I2): a tick that leaves a non-empty
     * checklist fully checked completes an unfinished task; an untick on a completed task reopens it.
     */
    suspend fun setChecklistItemChecked(id: ChecklistItemId, checked: Boolean): ChecklistItemResult

    /**
     * The details page's subtask Clone (AC-TA15): inserts an unchecked, unflagged copy of item [id] titled as it, with
     * [newId] and no template source, right after it (later positions move down), in one write. Returns
     * [app.dayflow.task.ChecklistItemUpdated] with the copy, [app.dayflow.task.ChecklistItemNotFound] when [id] is gone,
     * or [app.dayflow.task.ChecklistItemUnchanged] with the existing item when [newId] already exists (a retry). Never
     * changes the task's completion (AC-TA19) and writes only `task_checklist_items` (AC-TA20).
     */
    suspend fun cloneChecklistItem(id: ChecklistItemId, newId: ChecklistItemId): ChecklistItemResult

    /**
     * The details page's subtask Delete (AC-TA16): deletes item [id] (later positions move up) in one write;
     * returns [app.dayflow.task.ChecklistItemDeleted] with the Undo record, or
     * [app.dayflow.task.ChecklistItemNotFound]. Never completes the task, even when every remaining item is checked
     * (AC-TA18), and writes only `task_checklist_items` (AC-TA20).
     */
    suspend fun deleteChecklistItem(id: ChecklistItemId): DeleteChecklistItemResult

    /**
     * Undo of [deleteChecklistItem] (AC-TA17): puts [deleted]'s item back in its task with the same title, tick and
     * template source, under [DeletedSubtask.restoredId] (a new id while changes are captured), at its old position (at most the current count), in one write. Its completion
     * flag comes back only while the task's `completed_at` is non-null and equals [DeletedSubtask.parentCompletedAt]
     * (M3). Returns [app.dayflow.task.ChecklistItemUpdated]; [app.dayflow.task.ChecklistItemNotFound] when the task is
     * gone; [app.dayflow.task.ChecklistItemUnchanged] when the item is here already, under that id or, because the account
     * did not delete it, under its old one. Until the account has answered the delete the new id is provisional: the old one
     * can return in its place, and every operation here still takes the new one then. Never changes the task's completion
     * (AC-TA19).
     */
    suspend fun restoreChecklistItem(deleted: DeletedSubtask): ChecklistItemResult

    /**
     * Saves a task converted from a subtask (AC-TA23 to AC-TA27): creates [draft] as [createTask] does, with [id], and in
     * the same write transaction deletes [source]'s item when it still belongs to [ConversionSource.parentTaskId],
     * moving the parent's later items up. Everything rolls back together. A task [id] that already exists returns
     * [app.dayflow.task.ConversionAlreadySaved] and writes nothing; invalid input returns
     * [app.dayflow.task.TaskInputRejected]. A source item that is gone or moved leaves everything else untouched
     * ([app.dayflow.task.SubtaskConverted] with `sourceRemoved` false). Never changes the parent's completion.
     */
    suspend fun convertSubtaskToTask(
        source: ConversionSource,
        draft: TaskDraft,
        today: LocalDate,
        id: TaskId,
    ): ConvertSubtaskResult
}
