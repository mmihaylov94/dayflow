package app.dayflow.task

/** Outcome of creating a task. */
sealed interface CreateTaskResult

/** Outcome of editing a task's title, category, notes and week together. */
sealed interface EditTaskResult

/** Outcome of a focused change: move, complete or reopen. */
sealed interface TaskChangeResult

/** Outcome of deleting a task. */
sealed interface DeleteTaskResult

data class TaskCreated(val task: Task) : CreateTaskResult

/** A real change was saved. [task] is the row as stored after the change. */
data class TaskUpdated(val task: Task) : EditTaskResult, TaskChangeResult

/** The request matched the stored task, so nothing was written. [task] is the row as stored. */
data class TaskUnchanged(val task: Task) : EditTaskResult, TaskChangeResult

/**
 * Input failed [validateTaskInput] or [validateTaskDraft]; nothing was written. [errors] is non-empty, ordered by
 * [TaskInputField] (TITLE, CATEGORY, NOTES, CHECKLIST, DUE_DATE).
 */
data class TaskInputRejected(val errors: List<TaskInputError>) : CreateTaskResult, EditTaskResult, ConvertSubtaskResult

/**
 * Another writer changed the same [units] as this edit; nothing was written. [mine] and [stored] are both sides in full,
 * to show their values, and [storedRepeats] is whether the task repeats now. [rule] is set when no unit changed twice but
 * the merged values cannot be saved together.
 */
data class TaskEditConflicts(
    val units: List<UnitConflict>,
    val mine: TaskBaseline,
    val stored: TaskBaseline,
    val storedRepeats: Boolean,
    val rule: MergeRule? = null,
) : EditTaskResult

/** No task with [id] exists. Nothing was created. */
data class TaskNotFound(val id: TaskId) : EditTaskResult, TaskChangeResult, DeleteTaskResult

data class TaskDeleted(val id: TaskId) : DeleteTaskResult

/** Outcome of moving several tasks to one week or to the Inbox together. */
sealed interface MoveTasksResult

/**
 * The move was written. [moved] holds the requested tasks now in the target week, as stored after the call, ordered by
 * [TaskId.value]; a task already there is included unchanged and was not written (D-17). [missing] holds the requested
 * IDs with no task, which were skipped. In a move of more than 400 tasks, one that stops fitting between the
 * transactions stays where it is and is in neither.
 */
data class TasksMoved(val moved: List<Task>, val missing: Set<TaskId>) : MoveTasksResult

/**
 * Nothing was written: [conflicts] are the tasks, as stored, whose deadline would fall outside the destination week
 * with no valid [DeadlineChoice] given, ordered by [TaskId.value]. [missing] holds the requested IDs with no task.
 */
data class DeadlineConflicts(val conflicts: List<Task>, val missing: Set<TaskId>) : MoveTasksResult

/** Outcome of ticking or unticking one item of a task's checklist. */
sealed interface ChecklistItemResult

/** A real change was saved. [task] (possibly completed or reopened by it) and [item] are as stored after it. */
data class ChecklistItemUpdated(val task: Task, val item: ChecklistItem) : ChecklistItemResult

/** The item was already in the requested state, so nothing was written. */
data class ChecklistItemUnchanged(val task: Task, val item: ChecklistItem) : ChecklistItemResult

/** No checklist item with [id] exists (or, for a restore, its task is gone). Nothing was written. */
data class ChecklistItemNotFound(val id: ChecklistItemId) : ChecklistItemResult, DeleteChecklistItemResult

/**
 * A manual completion was asked without a choice while [open] of [total] checklist items are open (D-91, AC-TA42):
 * nothing was written; the caller asks "Complete open subtasks too?" and completes again with the answer. [task] is
 * the row as stored.
 */
data class TaskNeedsSubtaskChoice(val task: Task, val open: Int, val total: Int) : TaskChangeResult

/** Outcome of deleting one checklist item on the details page (AC-TA16). */
sealed interface DeleteChecklistItemResult

/**
 * The item was deleted and later positions moved up; the task's completion is unchanged (AC-TA18). [task] is
 * the row as stored after it and [deleted] the Undo record.
 */
data class ChecklistItemDeleted(val task: Task, val deleted: DeletedSubtask) : DeleteChecklistItemResult

/** Outcome of saving a new task converted from a subtask (AC-TA23 to AC-TA27). */
sealed interface ConvertSubtaskResult

/**
 * The new [task] was created. [sourceRemoved] is whether the source item was deleted in the same transaction; false when
 * it no longer existed or no longer belonged to the parent, so only the task was written (AC-TA27).
 */
data class SubtaskConverted(val task: Task, val sourceRemoved: Boolean) : ConvertSubtaskResult

/** A task with the pre-generated id already exists (a repeated Save, AC-TA25); nothing was written. */
data class ConversionAlreadySaved(val task: Task) : ConvertSubtaskResult
