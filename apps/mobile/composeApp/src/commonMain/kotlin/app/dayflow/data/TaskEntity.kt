package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v2 row of the `tasks` table. Primitives only; [toTask] maps it to the domain [app.dayflow.task.Task].
 *
 * - [categoryId] is the catalog `Category.id`, never the enum name or ordinal.
 * - [weekStart] is the ISO-8601 Monday (`yyyy-MM-dd`) of the assigned week.
 * - Instants are epoch milliseconds UTC; [completedAt] is null while the task is incomplete.
 * - [dueDate] is the optional ISO-8601 local deadline, independent of [weekStart].
 * - [seriesId] links an occurrence to its `task_series` row; [occurrenceDate] is the row's ISO-8601 key within that
 *   series. It changes only when the row moves to a new series. Both are null for tasks that never repeated, and the
 *   unique index on (`series_id`, `occurrence_date`) allows any number of those (SQLite treats NULLs as distinct).
 *   There is no foreign key: the repository keeps the link, and series rows are never deleted.
 */
@Entity(
    tableName = "tasks",
    indices = [
        Index("week_start"),
        Index("due_date"),
        Index(value = ["series_id", "occurrence_date"], unique = true),
    ],
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val notes: String?,
    @ColumnInfo(name = "week_start") val weekStart: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    @ColumnInfo(name = "series_id") val seriesId: String? = null,
    @ColumnInfo(name = "occurrence_date") val occurrenceDate: String? = null,
)
