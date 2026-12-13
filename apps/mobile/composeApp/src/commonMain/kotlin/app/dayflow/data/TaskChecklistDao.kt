package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Focused statements on `task_checklist_items` and `series_checklist_items`. Inserts never replace: a reused id aborts
 * the caller's transaction, so nothing of it is written. Updates write only when something changes and return the
 * rows changed.
 */
@Dao
interface TaskChecklistDao {

    /** Never replaces: a duplicate id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<TaskChecklistItemEntity>)

    @Query("SELECT * FROM task_checklist_items WHERE id = :id")
    suspend fun findItem(id: String): TaskChecklistItemEntity?

    /** The items of [taskId] in position order. */
    @Query("SELECT * FROM task_checklist_items WHERE task_id = :taskId ORDER BY position, id")
    suspend fun findItems(taskId: String): List<TaskChecklistItemEntity>

    /**
     * A save's change to an existing item: only its title (with its search key [titleKey]) and position, never its tick
     * or completion flag.
     */
    @Query(
        """
        UPDATE task_checklist_items SET title = :title, title_key = :titleKey, position = :position, updated_at = :updatedAt
        WHERE id = :id AND (title IS NOT :title OR position IS NOT :position)
        """,
    )
    suspend fun updateStructure(id: String, title: String, titleKey: String, position: Int, updatedAt: Long): Int

    /** Ticks or unticks one item; a request that matches the stored tick writes nothing. */
    @Query(
        """
        UPDATE task_checklist_items
        SET checked_at = :checkedAt, checked_by_completion = :checkedByCompletion, updated_at = :updatedAt
        WHERE id = :id AND (checked_at IS NOT :checkedAt OR checked_by_completion IS NOT :checkedByCompletion)
        """,
    )
    suspend fun updateChecked(id: String, checkedAt: Long?, checkedByCompletion: Boolean, updatedAt: Long): Int

    @Query("DELETE FROM task_checklist_items WHERE id IN (:ids)")
    suspend fun deleteItems(ids: List<String>): Int

    @Query("DELETE FROM task_checklist_items WHERE task_id = :taskId")
    suspend fun deleteItemsOfTask(taskId: String): Int

    /**
     * The orphan sweep: deletes the items of tasks that no longer exist. Every transaction that deletes task rows runs
     * it after its deletes (there are no foreign keys, P-17).
     */
    @Query("DELETE FROM task_checklist_items WHERE task_id NOT IN (SELECT id FROM tasks)")
    suspend fun deleteOrphans(): Int

    /** Never replaces: a duplicate id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSeriesItems(items: List<SeriesChecklistItemEntity>)

    /** The template items of [seriesId] in position order. */
    @Query("SELECT * FROM series_checklist_items WHERE series_id = :seriesId ORDER BY position, id")
    suspend fun findSeriesItems(seriesId: String): List<SeriesChecklistItemEntity>
}
