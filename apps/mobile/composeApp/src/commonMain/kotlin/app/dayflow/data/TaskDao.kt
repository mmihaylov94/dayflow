package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Focused statements on `tasks`. Each update writes only its own columns and only when something actually
 * changes (`IS NOT` is null-safe and case-sensitive), returning the number of rows changed (0 or 1).
 * `id` and `created_at` are never updated. Ordering is applied in Kotlin by `TaskDisplayOrder`.
 */
@Dao
interface TaskDao {

    /** Never replaces: a duplicate primary key throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(task: TaskEntity)

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun findById(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE week_start = :weekStart")
    fun observeByWeek(weekStart: String): Flow<List<TaskEntity>>

    @Query(
        """
        UPDATE tasks
        SET title = :title, category_id = :categoryId, notes = :notes, week_start = :weekStart, updated_at = :updatedAt
        WHERE id = :id AND (
            title IS NOT :title OR category_id IS NOT :categoryId OR notes IS NOT :notes OR week_start IS NOT :weekStart
        )
        """,
    )
    suspend fun updateDetails(
        id: String,
        title: String,
        categoryId: String,
        notes: String?,
        weekStart: String,
        updatedAt: Long,
    ): Int

    @Query("UPDATE tasks SET week_start = :weekStart, updated_at = :updatedAt WHERE id = :id AND week_start IS NOT :weekStart")
    suspend fun updateWeek(id: String, weekStart: String, updatedAt: Long): Int

    @Query(
        "UPDATE tasks SET completed_at = :completedAt, updated_at = :completedAt WHERE id = :id AND completed_at IS NULL",
    )
    suspend fun markCompleted(id: String, completedAt: Long): Int

    @Query(
        "UPDATE tasks SET completed_at = NULL, updated_at = :updatedAt WHERE id = :id AND completed_at IS NOT NULL",
    )
    suspend fun markIncomplete(id: String, updatedAt: Long): Int

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteById(id: String): Int
}
