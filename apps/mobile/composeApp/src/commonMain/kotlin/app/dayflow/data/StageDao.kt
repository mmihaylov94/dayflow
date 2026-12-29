package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Statements on the staging tables `sync_stage_rows` and `sync_stage_meta`, which the planner never reads, and the step
 * from a staged pull to an applied one. A list of IDs has at most [MAX_BOUND_IDS].
 */
@Dao
interface StageDao {

    /** Where the pull or snapshot in progress resumes; null when none is. */
    @Query("SELECT * FROM sync_stage_meta WHERE id = 1")
    suspend fun findStageMeta(): SyncStageMetaEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStageMeta(meta: SyncStageMetaEntity)

    @Query("DELETE FROM sync_stage_meta")
    suspend fun deleteStageMeta(): Int

    /** The rows of the pull in progress and those that earlier ones had to hold back. */
    @Query("SELECT * FROM sync_stage_rows")
    suspend fun findStagedRows(): List<SyncStageRowEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStagedRows(rows: List<SyncStageRowEntity>)

    @Query("DELETE FROM sync_stage_rows WHERE entity = :entity AND id IN (:ids)")
    suspend fun deleteStagedRows(entity: String, ids: List<String>): Int

    @Query("SELECT EXISTS (SELECT 1 FROM sync_outbox WHERE batch_id IS NOT NULL)")
    suspend fun hasFrozenBatch(): Boolean

    /** Returns 0, and moves nothing, for another data generation or a cursor that would go back. */
    @Query("UPDATE sync_state SET cursor = :cursor WHERE id = 1 AND data_generation = :dataGeneration AND cursor <= :cursor")
    suspend fun moveCursor(dataGeneration: Long, cursor: Long): Int
}
