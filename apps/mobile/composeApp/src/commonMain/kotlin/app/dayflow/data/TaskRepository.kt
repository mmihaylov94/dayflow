package app.dayflow.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The only entry point to stored tasks. Screens use it through [TaskOperations] and never query database tables.
 *
 * - The API takes IDs and drafts, never [Task] snapshots, and every write is one focused SQL statement, so a
 *   stale snapshot cannot overwrite newer fields.
 * - Draft input is validated by [validateTaskInput] before any storage access.
 * - A change that matches the stored task writes nothing and returns [TaskUnchanged].
 * - Storage exceptions propagate unchanged; they are never reported as an outcome.
 */
class TaskRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    private val newTaskId: () -> TaskId = { TaskId.random() },
) : TaskOperations {
    private val dao = database.taskDao()

    /**
     * The week's tasks in [TaskDisplayOrder]: emitted on collection, then after every committed change that alters
     * the list. Collecting never writes. Storage and mapping errors are delivered through the Flow.
     */
    override fun observeWeek(weekStart: WeekStart): Flow<List<Task>> =
        dao.observeByWeek(weekStart.toStorage())
            .map { rows -> rows.map { it.toTask() }.sortedWith(TaskDisplayOrder) }
            .distinctUntilChanged()

    /** The stored task, or null when no task has [id]. */
    suspend fun getTask(id: TaskId): Task? = dao.findById(id.value)?.toTask()

    /**
     * Validates [draft] and stores it as a new incomplete task with a new ID. Every call creates a new task;
     * preventing duplicate submissions is the UI's job. Invalid input generates no ID and stores nothing.
     */
    override suspend fun createTask(draft: TaskDraft): CreateTaskResult {
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> return TaskInputRejected(result.errors)
            is TaskInputValidationResult.Valid -> result
        }
        val now = clock.nowForStorage().toStorage()
        val entity = TaskEntity(
            id = newTaskId().value,
            title = input.title,
            categoryId = input.category.id,
            notes = input.notes,
            weekStart = draft.weekStart.toStorage(),
            createdAt = now,
            updatedAt = now,
            completedAt = null,
        )
        dao.insert(entity)
        return TaskCreated(entity.toTask())
    }

    /**
     * Saves title, category, notes and week together in one statement. Keeps the ID, creation time and completion.
     * Invalid input is rejected before storage is touched, even when no task has [id].
     */
    override suspend fun editTask(id: TaskId, draft: TaskDraft): EditTaskResult {
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> return TaskInputRejected(result.errors)
            is TaskInputValidationResult.Valid -> result
        }
        val outcome = updateAndReadBack(id) {
            dao.updateDetails(
                id = id.value,
                title = input.title,
                categoryId = input.category.id,
                notes = input.notes,
                weekStart = draft.weekStart.toStorage(),
                updatedAt = clock.nowForStorage().toStorage(),
            )
        }
        return when (outcome) {
            is TaskUpdated -> outcome
            is TaskUnchanged -> outcome
            is TaskNotFound -> outcome
        }
    }

    /** Assigns the task to [weekStart], keeping every other field. The same week is a no-op. */
    suspend fun moveTask(id: TaskId, weekStart: WeekStart): TaskChangeResult =
        updateAndReadBack(id) { dao.updateWeek(id.value, weekStart.toStorage(), clock.nowForStorage().toStorage()) }

    /** Records the current instant as the completion time. An already completed task is left untouched. */
    override suspend fun completeTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { dao.markCompleted(id.value, clock.nowForStorage().toStorage()) }

    /** Clears the completion time. An incomplete task is left untouched. */
    override suspend fun reopenTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { dao.markIncomplete(id.value, clock.nowForStorage().toStorage()) }

    /** Physically removes the task. Confirmation belongs to the UI. */
    override suspend fun deleteTask(id: TaskId): DeleteTaskResult =
        if (dao.deleteById(id.value) > 0) TaskDeleted(id) else TaskNotFound(id)

    /** Closes the database. Only tests call this; the process-wide repository stays open. */
    internal fun close() = database.close()

    /**
     * Runs [update] and reads the row back inside one immediate write transaction. [update] reads the clock itself,
     * after the writer lock is held, so writes to one row commit in timestamp order.
     */
    private suspend fun updateAndReadBack(id: TaskId, update: suspend () -> Int): TaskChangeResult =
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                val changedRows = update()
                val stored = dao.findById(id.value)?.toTask()
                when {
                    stored == null -> TaskNotFound(id)
                    changedRows > 0 -> TaskUpdated(stored)
                    else -> TaskUnchanged(stored)
                }
            }
        }
}
