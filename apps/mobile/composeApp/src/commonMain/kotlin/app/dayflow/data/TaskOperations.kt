package app.dayflow.data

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

/**
 * The task operations the planner UI uses. [TaskRepository] is the production implementation.
 *
 * Every implementation, test fakes included, honours this contract:
 * - [observeWeek] emits the week's tasks in [TaskDisplayOrder] on collection and after every committed change, and
 *   delivers storage errors through the Flow.
 * - [createTask] creates exactly one task per call.
 * - Storage failures are thrown, never returned as an outcome.
 * - A change that matches the stored task returns [TaskUnchanged].
 */
interface TaskOperations {
    fun observeWeek(weekStart: WeekStart): Flow<List<Task>>
    suspend fun createTask(draft: TaskDraft): CreateTaskResult
    suspend fun editTask(id: TaskId, draft: TaskDraft): EditTaskResult
    suspend fun completeTask(id: TaskId): TaskChangeResult
    suspend fun reopenTask(id: TaskId): TaskChangeResult
    suspend fun deleteTask(id: TaskId): DeleteTaskResult
}
