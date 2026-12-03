package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v1 row of the `tasks` table. Primitives only; [toTask] maps it to the domain [app.dayflow.task.Task].
 *
 * - [categoryId] is the catalog `Category.id`, never the enum name or ordinal.
 * - [weekStart] is the ISO-8601 Monday (`yyyy-MM-dd`) of the assigned week.
 * - Instants are epoch milliseconds UTC; [completedAt] is null while the task is incomplete.
 */
@Entity(tableName = "tasks", indices = [Index("week_start")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val notes: String?,
    @ColumnInfo(name = "week_start") val weekStart: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
)
