package app.dayflow.data

import app.dayflow.task.ChangeScope
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.WeekStart
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/**
 * The task operations the planner UI uses. [TaskRepository] is the production implementation.
 *
 * Every implementation, test fakes included, honours this contract:
 * - [observeWeek] and [observeUnfinishedDueThrough] emit on collection and after every committed change, and deliver
 *   storage errors through the Flow.
 * - [createTask] creates exactly one task per call.
 * - Storage failures are thrown, never returned as an outcome.
 * - A change that matches the stored task returns [TaskUnchanged].
 * - Preconditions throw [IllegalArgumentException] before any write: a draft with a repeat but no due date, and
 *   [ChangeScope.THIS_OCCURRENCE] with a changed repeat on a task that [Task.isRecurring].
 * - No implementation reads a time zone; "today" is always passed in.
 */
interface TaskOperations {
    /** The week's tasks in [TaskDisplayOrder]. */
    fun observeWeek(weekStart: WeekStart): Flow<List<Task>>

    /** Unfinished tasks with dueDate <= [date], any assigned week; ordered dueDate, createdAt, id. */
    fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>>

    /** Idempotent; writes nothing when no series needs generation. Throws on storage failure. */
    suspend fun prepareOccurrences(today: LocalDate, through: LocalDate)

    /** Writes the task (and its series when draft.repeat != null) only; no further generation. */
    suspend fun createTask(draft: TaskDraft): CreateTaskResult

    /** [scope] applies only when the stored task [Task.isRecurring]; otherwise it is ignored. */
    suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): EditTaskResult

    suspend fun completeTask(id: TaskId): TaskChangeResult

    suspend fun reopenTask(id: TaskId): TaskChangeResult

    /** [scope] applies only when the stored task [Task.isRecurring]; otherwise it is ignored. */
    suspend fun deleteTask(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): DeleteTaskResult
}
