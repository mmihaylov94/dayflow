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

/** Input failed [validateTaskInput]; nothing was read or written. [errors] is non-empty, ordered TITLE, CATEGORY, NOTES. */
data class TaskInputRejected(val errors: List<TaskInputError>) : CreateTaskResult, EditTaskResult

/** No task with [id] exists. Nothing was created. */
data class TaskNotFound(val id: TaskId) : EditTaskResult, TaskChangeResult, DeleteTaskResult

data class TaskDeleted(val id: TaskId) : DeleteTaskResult
