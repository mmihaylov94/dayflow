package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Statements of the bootstrap: the staging area it starts and ends with, and the transaction that replaces the
 * synchronized tables. The rows themselves are [ServerRowDao]'s.
 */
@Dao
interface BootstrapDao {

    // Staging

    /** Also the rows that an earlier pull had to hold back: the snapshot has them again. */
    @Query("DELETE FROM sync_stage_rows")
    suspend fun deleteAllStagedRows(): Int

    // What this device has

    @Query(
        """
        SELECT 'category' AS entity, id AS entity_id FROM categories
        UNION ALL SELECT 'goal', id FROM goals
        UNION ALL SELECT 'list', id FROM lists
        UNION ALL SELECT 'task_series', id FROM task_series
        UNION ALL SELECT 'series_checklist_item', id FROM series_checklist_items
        UNION ALL SELECT 'task', id FROM tasks
        UNION ALL SELECT 'task_checklist_item', id FROM task_checklist_items
        UNION ALL SELECT 'list_item', id FROM list_items
        """,
    )
    suspend fun findAllRowNames(): List<SyncRowName>

    /** Every pending change in capture order. */
    @Query("SELECT * FROM sync_outbox ORDER BY seq")
    suspend fun findAllEntries(): List<SyncOutboxEntity>

    // What the snapshot replaces besides the rows

    @Query("DELETE FROM sync_tombstones")
    suspend fun deleteAllTombstones(): Int

    /** What was known of rows that neither the account nor a pending change has any more. */
    @Query(
        """
        DELETE FROM sync_row_state WHERE
            NOT EXISTS (SELECT 1 FROM sync_outbox o WHERE o.entity = sync_row_state.entity AND o.entity_id = sync_row_state.id)
            AND NOT EXISTS (
                SELECT 1 FROM sync_stage_rows s WHERE s.entity = sync_row_state.entity AND s.id = sync_row_state.id AND s.deleted = 0
            )
        """,
    )
    suspend fun deleteStaleRowStates(): Int

    /** The cursor can go back: a reset also follows from one that the account never reached. */
    @Query("UPDATE sync_state SET cursor = :cursor, data_generation = :dataGeneration WHERE id = 1")
    suspend fun setPosition(cursor: Long, dataGeneration: Long): Int

    /** Ends a first bootstrap, in the transaction that commits its data. Returns 0 when none was in progress. */
    @Query("UPDATE sync_state SET binding_state = 'bound' WHERE id = 1 AND binding_state = 'migrating'")
    suspend fun markBound(): Int

    // The creates of the default categories, which go before every other pending change because those can name them.
    // Moving every `seq` up takes two steps, through negative values, so that no two are ever equal.

    @Query("UPDATE sync_outbox SET seq = -(seq + :by)")
    suspend fun negateEntrySeqs(by: Int): Int

    @Query("UPDATE sync_outbox SET seq = -seq WHERE seq < 0")
    suspend fun restoreEntrySeqs(): Int

    @Query("UPDATE sync_row_images SET seq = -(seq + :by)")
    suspend fun negateImageSeqs(by: Int): Int

    @Query("UPDATE sync_row_images SET seq = -seq WHERE seq < 0")
    suspend fun restoreImageSeqs(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEntries(entries: List<SyncOutboxEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertImages(images: List<SyncRowImageEntity>)
}
