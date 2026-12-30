package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

/**
 * Statements that write server rows to the eight synchronized tables, and their `sync_row_state` and `sync_tombstones`
 * rows, with the outbox entries that decide what may be written. Only plain INSERT, UPDATE and DELETE. A list of IDs has
 * at most [MAX_BOUND_IDS]: SQLite 3.18 binds 999 values.
 */
@Dao
interface ServerRowDao {

    // The rows themselves, by ID.

    @Query("SELECT * FROM categories WHERE id IN (:ids)")
    suspend fun findCategoryRows(ids: List<String>): List<CategoryEntity>

    @Query("SELECT * FROM goals WHERE id IN (:ids)")
    suspend fun findGoalRows(ids: List<String>): List<GoalEntity>

    @Query("SELECT * FROM lists WHERE id IN (:ids)")
    suspend fun findListRows(ids: List<String>): List<ListEntity>

    @Query("SELECT * FROM task_series WHERE id IN (:ids)")
    suspend fun findSeriesRows(ids: List<String>): List<TaskSeriesEntity>

    @Query("SELECT * FROM series_checklist_items WHERE id IN (:ids)")
    suspend fun findSeriesItemRows(ids: List<String>): List<SeriesChecklistItemEntity>

    @Query("SELECT * FROM tasks WHERE id IN (:ids)")
    suspend fun findTaskRows(ids: List<String>): List<TaskEntity>

    @Query("SELECT * FROM task_checklist_items WHERE id IN (:ids)")
    suspend fun findTaskItemRows(ids: List<String>): List<TaskChecklistItemEntity>

    @Query("SELECT * FROM list_items WHERE id IN (:ids)")
    suspend fun findListItemRows(ids: List<String>): List<ListItemEntity>

    // The rows that refer to one row.

    @Query("SELECT * FROM task_checklist_items WHERE task_id = :taskId ORDER BY id")
    suspend fun findItemsOfTask(taskId: String): List<TaskChecklistItemEntity>

    @Query("SELECT * FROM series_checklist_items WHERE series_id = :seriesId ORDER BY id")
    suspend fun findItemsOfSeries(seriesId: String): List<SeriesChecklistItemEntity>

    @Query("SELECT * FROM list_items WHERE list_id = :listId ORDER BY id")
    suspend fun findItemsOfList(listId: String): List<ListItemEntity>

    @Query("SELECT * FROM list_items WHERE linked_task_id = :taskId")
    suspend fun findItemsLinkedTo(taskId: String): List<ListItemEntity>

    @Query("SELECT * FROM tasks WHERE series_id = :seriesId ORDER BY id")
    suspend fun findTasksOfSeries(seriesId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE series_id = :seriesId AND occurrence_date = :date")
    suspend fun findTaskOn(seriesId: String, date: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE category_id = :categoryId ORDER BY id")
    suspend fun findTasksInCategory(categoryId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE goal_id = :goalId ORDER BY id")
    suspend fun findTasksOfGoal(goalId: String): List<TaskEntity>

    @Query("SELECT * FROM task_series WHERE category_id = :categoryId ORDER BY id")
    suspend fun findSeriesInCategory(categoryId: String): List<TaskSeriesEntity>

    @Query("SELECT * FROM task_series WHERE chain_id = :chainId ORDER BY id")
    suspend fun findChainPieces(chainId: String): List<TaskSeriesEntity>

    @Query("SELECT * FROM categories ORDER BY id")
    suspend fun findAllCategories(): List<CategoryEntity>

    // Writes. An insert of an existing ID fails instead of replacing it.

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCategoryRow(row: CategoryEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateCategoryRow(row: CategoryEntity): Int

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun deleteCategoryRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGoalRow(row: GoalEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateGoalRow(row: GoalEntity): Int

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteGoalRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertListRow(row: ListEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateListRow(row: ListEntity): Int

    @Query("DELETE FROM lists WHERE id = :id")
    suspend fun deleteListRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSeriesRow(row: TaskSeriesEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateSeriesRow(row: TaskSeriesEntity): Int

    @Query("DELETE FROM task_series WHERE id = :id")
    suspend fun deleteSeriesRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSeriesItemRow(row: SeriesChecklistItemEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateSeriesItemRow(row: SeriesChecklistItemEntity): Int

    @Query("DELETE FROM series_checklist_items WHERE id = :id")
    suspend fun deleteSeriesItemRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTaskRow(row: TaskEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateTaskRow(row: TaskEntity): Int

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTaskRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTaskItemRow(row: TaskChecklistItemEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateTaskItemRow(row: TaskChecklistItemEntity): Int

    @Query("DELETE FROM task_checklist_items WHERE id = :id")
    suspend fun deleteTaskItemRow(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertListItemRow(row: ListItemEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateListItemRow(row: ListItemEntity): Int

    @Query("DELETE FROM list_items WHERE id = :id")
    suspend fun deleteListItemRow(id: String): Int

    // Two rows of one set can exchange a unique value, so the old holder gives it up first.

    @Query("UPDATE categories SET name_key = :placeholder WHERE id = :id")
    suspend fun parkCategoryName(id: String, placeholder: String): Int

    @Query("UPDATE tasks SET series_id = NULL, occurrence_date = NULL WHERE id = :id")
    suspend fun clearOccurrence(id: String): Int

    @Query("UPDATE list_items SET linked_task_id = NULL WHERE id = :id")
    suspend fun clearItemLink(id: String): Int

    @Query("DELETE FROM collapsed_categories WHERE category_id = :categoryId")
    suspend fun deleteCollapsedCategory(categoryId: String): Int

    // `sync_row_state`

    /** The newest revision whose full content this device has seen; null when it has seen none. */
    @Query("SELECT known_revision FROM sync_row_state WHERE entity = :entity AND id = :id")
    suspend fun findKnownRevision(entity: String, id: String): Long?

    @Query("SELECT * FROM sync_row_state WHERE entity = :entity AND id IN (:ids)")
    suspend fun findRowStates(entity: String, ids: List<String>): List<SyncRowStateEntity>

    @Query("UPDATE sync_row_state SET known_revision = :revision WHERE entity = :entity AND id = :id")
    suspend fun updateKnownRevision(entity: String, id: String, revision: Long): Int

    @Query("UPDATE sync_row_state SET generated_untouched = 0 WHERE entity = :entity AND id = :id")
    suspend fun markTouched(entity: String, id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRowState(state: SyncRowStateEntity)

    @Query("DELETE FROM sync_row_state WHERE entity = :entity AND id = :id")
    suspend fun deleteRowState(entity: String, id: String): Int

    // `sync_tombstones`

    @Query("SELECT * FROM sync_tombstones WHERE entity = :entity AND id IN (:ids)")
    suspend fun findTombstones(entity: String, ids: List<String>): List<SyncTombstoneEntity>

    @Query("SELECT * FROM sync_tombstones WHERE entity = 'category'")
    suspend fun findCategoryTombstones(): List<SyncTombstoneEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTombstone(tombstone: SyncTombstoneEntity)

    @Query("DELETE FROM sync_tombstones WHERE entity = :entity AND id = :id")
    suspend fun deleteTombstone(entity: String, id: String): Int

    /**
     * Forgets the tombstones stored before [storedBefore], in milliseconds. None while a change or a held row waits, which may
     * refer to any of them; and never one that an open conflict entry or notice names, or that another tombstone names as its
     * replacement. That one goes with a later pull.
     */
    @Query(
        """
        DELETE FROM sync_tombstones WHERE stored_at < :storedBefore
            AND NOT EXISTS (SELECT 1 FROM sync_outbox)
            AND NOT EXISTS (SELECT 1 FROM sync_stage_rows)
            AND NOT EXISTS (SELECT 1 FROM sync_tombstones AS other WHERE other.replaced_by = sync_tombstones.id)
            AND NOT EXISTS (
                SELECT 1 FROM sync_conflicts AS entry WHERE entry.entity_id = sync_tombstones.id
                    OR instr(entry.local_value, sync_tombstones.id) > 0 OR instr(entry.server_value, sync_tombstones.id) > 0
                    OR instr(entry.snapshot, sync_tombstones.id) > 0 OR instr(entry.intent, sync_tombstones.id) > 0
            )
        """,
    )
    suspend fun deleteAgedTombstones(storedBefore: Long): Int

    // `sync_outbox` and its images. An image is always removed with its entry.

    @Query("SELECT * FROM sync_outbox WHERE entity = :entity AND entity_id IN (:ids) ORDER BY seq")
    suspend fun findPendingEntries(entity: String, ids: List<String>): List<SyncOutboxEntity>

    @Query("SELECT EXISTS (SELECT 1 FROM sync_outbox)")
    suspend fun hasPendingEntries(): Boolean

    @Query("SELECT * FROM sync_outbox WHERE group_id = :groupId ORDER BY seq")
    suspend fun findGroupEntries(groupId: String): List<SyncOutboxEntity>

    @Query("SELECT DISTINCT tx_seq FROM sync_outbox WHERE tx_seq IN (:txSeqs)")
    suspend fun findPendingTransactions(txSeqs: List<Long>): List<Long>

    @Query("SELECT * FROM sync_row_images WHERE seq = :seq")
    suspend fun findRowImage(seq: Long): List<SyncRowImageEntity>

    @Query("UPDATE sync_outbox SET from_value = :fromValue WHERE seq = :seq")
    suspend fun updateFromValue(seq: Long, fromValue: String?): Int

    @Query("DELETE FROM sync_outbox WHERE seq IN (:seqs)")
    suspend fun deletePendingEntries(seqs: List<Long>): Int

    @Query("DELETE FROM sync_row_images WHERE seq IN (:seqs)")
    suspend fun deleteRowImages(seqs: List<Long>): Int
}

/** How many IDs one statement of [ServerRowDao] takes. */
internal const val MAX_BOUND_IDS = 300
