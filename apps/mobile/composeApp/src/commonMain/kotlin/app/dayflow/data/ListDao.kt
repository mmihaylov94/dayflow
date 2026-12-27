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
 * Focused statements on `lists` and `list_items`. Updates that can be no-ops write only when something changes
 * (`IS NOT` is null-safe and case-sensitive) and return the rows changed. `id`, `created_at`, `lists.kind` and
 * `list_items.list_id` are never updated. The retained trip tables (`checklist_trips`, `checklist_trip_items`) are
 * never read or written (C-2).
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
        SELECT lists.*, (SELECT COUNT(*) FROM list_items WHERE list_items.list_id = lists.id) AS item_count
        FROM lists
        ORDER BY lists.created_at, lists.id
        """,
    )
    fun observeSummaries(): Flow<List<ListSummaryRow>>

    /** Every list, oldest first (createdAt, then id). */
    @Query("SELECT * FROM lists ORDER BY created_at, id")
    suspend fun findLists(): List<ListEntity>

    @Query("UPDATE lists SET name = :name, updated_at = :updatedAt WHERE id = :id AND name IS NOT :name")
    suspend fun updateListName(id: String, name: String, updatedAt: Long): Int

    @Query("DELETE FROM lists WHERE id = :id")
    suspend fun deleteList(id: String): Int

    /** Never replaces: a duplicate id or linked task throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<ListItemEntity>)

    @Query("$ITEM_WITH_TASK WHERE list_items.id = :id")
    suspend fun findItem(id: String): ListItemRow?

    @Query("$ITEM_WITH_TASK WHERE list_items.list_id = :listId ORDER BY list_items.sort_key, list_items.id")
    suspend fun findItems(listId: String): List<ListItemRow>

    /** The visible position of item [id]: how many items of its list sort before it. */
    @Query(
        """
        SELECT COUNT(*) FROM list_items AS own JOIN list_items AS other ON other.list_id = own.list_id
            AND (other.sort_key < own.sort_key OR (other.sort_key = own.sort_key AND other.id < own.id))
        WHERE own.id = :id
        """,
    )
    suspend fun itemRank(id: String): Int

    /** The largest sort key in [listId], after which a new item is added; null when the list is empty. */
    @Query("SELECT MAX(sort_key) FROM list_items WHERE list_id = :listId")
    suspend fun lastItemKey(listId: String): String?

    @Query("SELECT title FROM list_items WHERE list_id = :listId")
    suspend fun findItemTitles(listId: String): List<String>

    @Query("UPDATE list_items SET title = :title, updated_at = :updatedAt WHERE id = :id AND title IS NOT :title")
    suspend fun updateItemTitle(id: String, title: String, updatedAt: Long): Int

    /** Sets the item's own check-off and drops any link (used only when the link is absent or stale). */
    @Query("UPDATE list_items SET checked_at = :checkedAt, linked_task_id = NULL, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateItemChecked(id: String, checkedAt: Long?, updatedAt: Long): Int

    @Query("UPDATE list_items SET linked_task_id = :taskId, checked_at = NULL, updated_at = :updatedAt WHERE id = :id")
    suspend fun linkItem(id: String, taskId: String, updatedAt: Long): Int

    @Query("UPDATE list_items SET sort_key = :sortKey, updated_at = :updatedAt WHERE id = :id AND sort_key IS NOT :sortKey")
    suspend fun updateItemSortKey(id: String, sortKey: String, updatedAt: Long): Int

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
}
