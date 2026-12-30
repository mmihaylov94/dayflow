package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Statements on the one signed-in restore in progress, and on what it changes besides the synchronized rows. */
@Dao
interface ReplaceJournalDao {

    @Query("SELECT * FROM sync_replace_journal LIMIT 1")
    suspend fun find(): SyncReplaceJournalEntity?

    @Query("SELECT * FROM sync_replace_journal LIMIT 1")
    fun observe(): Flow<SyncReplaceJournalEntity?>

    @Query("SELECT EXISTS (SELECT 1 FROM sync_replace_journal)")
    suspend fun exists(): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(journal: SyncReplaceJournalEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(journal: SyncReplaceJournalEntity): Int

    /** The number of the newest captured transaction, the caller's own included. */
    @Query("SELECT last_tx_seq FROM sync_state WHERE id = 1")
    suspend fun findLastTxSeq(): Long?

    // The changes that the user gave up with the confirmation

    @Query("SELECT DISTINCT entity, entity_id FROM sync_outbox WHERE tx_seq <= :cutoff")
    suspend fun findRowsBefore(cutoff: Long): List<SyncRowName>

    @Query("DELETE FROM sync_row_images WHERE seq IN (SELECT seq FROM sync_outbox WHERE tx_seq <= :cutoff)")
    suspend fun deleteImagesBefore(cutoff: Long): Int

    @Query("DELETE FROM sync_outbox WHERE tx_seq <= :cutoff")
    suspend fun deleteEntriesBefore(cutoff: Long): Int

    // The parts of the backup that only this device has

    @Query("DELETE FROM app_preferences WHERE `key` IN (:keys)")
    suspend fun deletePreferences(keys: Set<String>): Int

    /** A collapsed category that does not exist would make every later backup invalid. */
    @Query("DELETE FROM collapsed_categories WHERE category_id NOT IN (SELECT id FROM categories)")
    suspend fun deleteStrayCollapsedCategories(): Int
}
