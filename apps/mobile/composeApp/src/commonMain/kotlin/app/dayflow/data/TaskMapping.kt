package app.dayflow.data

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/**
 * Maps a stored row to the domain model. A category ID outside the catalog can only come from an out-of-band
 * database edit; it fails loudly instead of silently re-categorizing or dropping the task.
 */
internal fun TaskEntity.toTask(): Task = Task(
    id = TaskId(id),
    title = title,
    category = Category.fromId(categoryId)
        ?: throw IllegalStateException("Task $id has unknown category id '$categoryId'"),
    notes = notes,
    weekStart = WeekStart.containing(LocalDate.parse(weekStart)),
    createdAt = Instant.fromEpochMilliseconds(createdAt),
    updatedAt = Instant.fromEpochMilliseconds(updatedAt),
    completedAt = completedAt?.let(Instant::fromEpochMilliseconds),
)

/** ISO-8601 Monday, as stored in `week_start`. */
internal fun WeekStart.toStorage(): String = toString()

/** Epoch milliseconds UTC, as stored in the instant columns. */
internal fun Instant.toStorage(): Long = toEpochMilliseconds()

/**
 * The current instant truncated to whole milliseconds, the precision that is stored. Using it for every write
 * means a returned [Task] equals the same task read back later.
 */
internal fun Clock.nowForStorage(): Instant = Instant.fromEpochMilliseconds(now().toEpochMilliseconds())
