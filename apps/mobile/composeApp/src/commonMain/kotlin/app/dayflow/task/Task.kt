package app.dayflow.task

import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Stable task identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class TaskId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): TaskId = TaskId(Uuid.random().toString())
    }
}

/**
 * A stored task. [completedAt] is the only completion state: null means incomplete.
 * Instants are UTC with millisecond precision; [weekStart] is the assigned calendar week.
 */
data class Task(
    val id: TaskId,
    val title: String,
    val category: Category,
    val notes: String?,
    val weekStart: WeekStart,
    val createdAt: Instant,
    val updatedAt: Instant,
    val completedAt: Instant?,
) {
    /** The persisted catalog key of [category]. */
    val categoryId: String get() = category.id

    val isCompleted: Boolean get() = completedAt != null
}

/**
 * Raw task-editor input for create and edit. [title], [categoryId] and [notes] are validated by
 * [validateTaskInput] before anything is stored.
 */
data class TaskDraft(
    val title: String,
    val categoryId: String?,
    val notes: String?,
    val weekStart: WeekStart,
)
