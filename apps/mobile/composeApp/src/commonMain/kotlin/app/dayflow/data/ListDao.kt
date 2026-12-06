package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Columns every item read selects: the row plus its linked task's id, week and completion, if that task exists. */
private const val ITEM_WITH_TASK =
    """
    SELECT list_items.*, tasks.id AS task_id, tasks.week_start AS task_week_start,
        tasks.completed_at AS task_completed_at
    FROM list_items LEFT JOIN tasks ON tasks.id = list_items.linked_task_id
    """

/**
 * Focused statements on `lists`, `list_items`, `checklist_trips` and `checklist_trip_items`. Updates that can be
 * no-ops write only when something changes (`IS NOT` is null-safe and case-sensitive) and return the rows changed.
 * `id`, `created_at`, `lists.kind` and `list_items.list_id` are never updated.
 */
@Dao
interface ListDao {

    /** Never replaces: a duplicate id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertList(list: ListEntity)

    @Query("SELECT * FROM lists WHERE id = :id")
    suspend fun findList(id: String): ListEntity?

    @Query(
        """
        SELECT lists.*, (SELECT COUNT(*) FROM list_items WHERE list_items.list_id = lists.id) AS item_count,
            checklist_trips.phase AS trip_phase
        FROM lists LEFT JOIN checklist_trips ON checklist_trips.list_id = lists.id
        ORDER BY lists.created_at, lists.id
        """,
    )
    fun observeSummaries(): Flow<List<ListSummaryRow>>

    @Query("UPDATE lists SET name = :name, updated_at = :updatedAt WHERE id = :id AND name IS NOT :name")
    suspend fun updateListName(id: String, name: String, updatedAt: Long): Int

    @Query("DELETE FROM lists WHERE id = :id")
    suspend fun deleteList(id: String): Int

    /** Never replaces: a duplicate id or linked task throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<ListItemEntity>)

    @Query("$ITEM_WITH_TASK WHERE list_items.id = :id")
    suspend fun findItem(id: String): ListItemRow?

    @Query("$ITEM_WITH_TASK WHERE list_items.list_id = :listId ORDER BY list_items.position, list_items.id")
    suspend fun findItems(listId: String): List<ListItemRow>

    @Query("SELECT COUNT(*) FROM list_items WHERE list_id = :listId")
    suspend fun countItems(listId: String): Int

    @Query("SELECT title FROM list_items WHERE list_id = :listId")
    suspend fun findItemTitles(listId: String): List<String>

    @Query("UPDATE list_items SET title = :title, updated_at = :updatedAt WHERE id = :id AND title IS NOT :title")
    suspend fun updateItemTitle(id: String, title: String, updatedAt: Long): Int

    /** Sets the item's own check-off and drops any link (used only when the link is absent or stale). */
    @Query("UPDATE list_items SET checked_at = :checkedAt, linked_task_id = NULL, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateItemChecked(id: String, checkedAt: Long?, updatedAt: Long): Int

    @Query("UPDATE list_items SET linked_task_id = :taskId, checked_at = NULL, updated_at = :updatedAt WHERE id = :id")
    suspend fun linkItem(id: String, taskId: String, updatedAt: Long): Int

    @Query("UPDATE list_items SET position = :position, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateItemPosition(id: String, position: Int, updatedAt: Long): Int

    /** Adds [delta] to the position of every item of [listId] whose position is in [from]..[to]. */
    @Query(
        """
        UPDATE list_items SET position = position + :delta, updated_at = :updatedAt
        WHERE list_id = :listId AND position BETWEEN :from AND :to
        """,
    )
    suspend fun shiftItems(listId: String, from: Int, to: Int, delta: Int, updatedAt: Long): Int

    @Query("DELETE FROM list_items WHERE id = :id")
    suspend fun deleteItem(id: String): Int

    @Query("DELETE FROM list_items WHERE list_id = :listId")
    suspend fun deleteItemsOfList(listId: String): Int

    /**
     * Unlinks every item linked to [taskId], leaving it showing [checkedAt] (the task's completion): run by
     * `TaskRepository.deleteTask` in its transaction before the task row is deleted.
     */
    @Query(
        """
        UPDATE list_items SET linked_task_id = NULL, checked_at = :checkedAt, updated_at = :updatedAt
        WHERE linked_task_id = :taskId
        """,
    )
    suspend fun detachTask(taskId: String, checkedAt: Long?, updatedAt: Long): Int

    /** Never replaces: a duplicate id or a second trip for the list throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrip(trip: ChecklistTripEntity)

    @Query("SELECT * FROM checklist_trips WHERE id = :id")
    suspend fun findTrip(id: String): ChecklistTripEntity?

    @Query("SELECT * FROM checklist_trips WHERE list_id = :listId")
    suspend fun findTripOfList(listId: String): ChecklistTripEntity?

    @Query("UPDATE checklist_trips SET phase = :phase, updated_at = :updatedAt WHERE id = :id AND phase IS NOT :phase")
    suspend fun updateTripPhase(id: String, phase: String, updatedAt: Long): Int

    @Query("UPDATE checklist_trips SET updated_at = :updatedAt WHERE id = :id")
    suspend fun touchTrip(id: String, updatedAt: Long): Int

    @Query("DELETE FROM checklist_trips WHERE id = :id")
    suspend fun deleteTrip(id: String): Int

    @Query("DELETE FROM checklist_trips WHERE list_id = :listId")
    suspend fun deleteTripsOfList(listId: String): Int

    /** Never replaces: a duplicate id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTripItems(items: List<ChecklistTripItemEntity>)

    @Query("SELECT * FROM checklist_trip_items WHERE id = :id")
    suspend fun findTripItem(id: String): ChecklistTripItemEntity?

    @Query("SELECT * FROM checklist_trip_items WHERE trip_id = :tripId ORDER BY position, id")
    suspend fun findTripItems(tripId: String): List<ChecklistTripItemEntity>

    @Query("SELECT COUNT(*) FROM checklist_trip_items WHERE trip_id = :tripId")
    suspend fun countTripItems(tripId: String): Int

    @Query("UPDATE checklist_trip_items SET skipped = :skipped, bought_at = :boughtAt WHERE id = :id")
    suspend fun updateTripItemState(id: String, skipped: Boolean, boughtAt: Long?): Int

    /** Moves every row of [tripId] after [position] up one place, closing the gap a removed row leaves. */
    @Query("UPDATE checklist_trip_items SET position = position - 1 WHERE trip_id = :tripId AND position > :position")
    suspend fun closeTripItemGap(tripId: String, position: Int): Int

    @Query("DELETE FROM checklist_trip_items WHERE id = :id")
    suspend fun deleteTripItem(id: String): Int

    @Query("DELETE FROM checklist_trip_items WHERE trip_id = :tripId")
    suspend fun deleteTripItems(tripId: String): Int

    @Query(
        "DELETE FROM checklist_trip_items WHERE trip_id IN (SELECT id FROM checklist_trips WHERE list_id = :listId)",
    )
    suspend fun deleteTripItemsOfList(listId: String): Int
}
