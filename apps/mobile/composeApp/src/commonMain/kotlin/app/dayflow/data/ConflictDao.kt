package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** The [intent] of entry [id]. */
data class SyncEntryIntent(val id: String, val intent: String)

/** The row that entry [id] is about. */
data class SyncEntryRow(val id: String, val entity: String, @ColumnInfo(name = "entity_id") val entityId: String)

/** Statements on `sync_conflicts`. */
@Dao
interface ConflictDao {

    /** Every open entry, oldest first. */
    @Query("SELECT * FROM sync_conflicts ORDER BY created_at, id")
    fun observeEntries(): Flow<List<SyncConflictEntity>>

    @Query("SELECT * FROM sync_conflicts WHERE id = :id")
    suspend fun findEntry(id: String): SyncConflictEntity?

    /** The open entries of [kind], oldest first. */
    @Query("SELECT * FROM sync_conflicts WHERE kind = :kind ORDER BY created_at, id")
    suspend fun findEntries(kind: String): List<SyncConflictEntity>

    /** The intents alone of the open entries of [kind], which can have large snapshots. */
    @Query("SELECT id, intent FROM sync_conflicts WHERE kind = :kind AND intent IS NOT NULL ORDER BY created_at, id")
    suspend fun findIntents(kind: String): List<SyncEntryIntent>

    /** The rows that the open entries of [kind] are about. */
    @Query("SELECT id, entity, entity_id FROM sync_conflicts WHERE kind = :kind ORDER BY created_at, id")
    suspend fun findEntryRows(kind: String): List<SyncEntryRow>

    /** The entries about one unit of a row. */
    @Query("SELECT id FROM sync_conflicts WHERE kind = 'field' AND entity = :entity AND entity_id = :id")
    suspend fun findFieldEntryIds(entity: String, id: String): List<String>

    /** Every open entry's ID, oldest first. */
    @Query("SELECT id FROM sync_conflicts ORDER BY created_at, id")
    suspend fun findEntryIds(): List<String>

    // The pending changes a Discard drops

    @Query("SELECT * FROM sync_outbox WHERE tx_seq IN (:txSeqs) ORDER BY seq")
    suspend fun findTransactionEntries(txSeqs: List<Long>): List<SyncOutboxEntity>

    /** The pending creates of rows that belong to one of [parentIds]. */
    @Query(
        """
        SELECT * FROM sync_outbox WHERE kind = 'create' AND seq IN (
            SELECT seq FROM sync_row_images WHERE column_name IN ('task_id', 'series_id', 'list_id') AND value IN (:parentIds)
        )
        ORDER BY seq
        """,
    )
    suspend fun findCreatesUnder(parentIds: List<String>): List<SyncOutboxEntity>

    /** The pending updates that put a row under one of [parentIds]. */
    @Query(
        """
        SELECT * FROM sync_outbox
        WHERE kind = 'update' AND column_name IN ('task_id', 'series_id', 'list_id') AND to_value IN (:parentIds)
        ORDER BY seq
        """,
    )
    suspend fun findMovesUnder(parentIds: List<String>): List<SyncOutboxEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEntry(entry: SyncConflictEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateEntry(entry: SyncConflictEntity): Int

    /** The notices that subtask [id] was not deleted, because another device had changed it. */
    @Query("DELETE FROM sync_conflicts WHERE kind = 'notice' AND code = 'changed' AND entity = 'task_checklist_item' AND entity_id = :id")
    suspend fun deleteSubtaskNotices(id: String): Int

    @Query("DELETE FROM sync_conflicts WHERE id = :id")
    suspend fun deleteEntry(id: String): Int
}
