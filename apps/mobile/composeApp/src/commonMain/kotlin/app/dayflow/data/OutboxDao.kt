package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Statements that read `sync_outbox` and its images and freeze and release batches. The triggers write the entries. An
 * image is always removed with its entry. A list of `seq` has at most [MAX_BOUND_IDS].
 *
 * Nothing here reads a planner table, so nothing that is sent can come from one, with one exception that gives IDs and
 * revisions only: [findSeenChainPieces].
 */
@Dao
interface OutboxDao {

    // Reading

    /** The entries of the frozen batch in capture order; empty when none is frozen. At most one batch is. */
    @Query("SELECT * FROM sync_outbox WHERE batch_id IS NOT NULL ORDER BY seq")
    suspend fun findFrozenEntries(): List<SyncOutboxEntity>

    @Query("SELECT EXISTS (SELECT 1 FROM sync_outbox)")
    suspend fun hasEntries(): Boolean

    /** The next [limit] entries after [afterSeq] that are in no batch, in capture order. */
    @Query("SELECT * FROM sync_outbox WHERE batch_id IS NULL AND seq > :afterSeq ORDER BY seq LIMIT :limit")
    suspend fun findWaitingEntries(afterSeq: Long, limit: Int): List<SyncOutboxEntity>

    @Query("SELECT * FROM sync_row_images WHERE seq BETWEEN :first AND :last")
    suspend fun findImages(first: Long, last: Long): List<SyncRowImageEntity>

    @Query("SELECT * FROM sync_row_state WHERE entity = :entity AND id IN (:ids)")
    suspend fun findRevisions(entity: String, ids: List<String>): List<SyncRowStateEntity>

    /** What every request names besides its changes. */
    @Query("SELECT cursor, data_generation, installation_id FROM sync_state WHERE id = 1")
    suspend fun findSender(): SyncSenderRow?

    /** The rows whose change waits for the user's answer to an Ended entry. */
    @Query("SELECT entity, entity_id FROM sync_conflicts WHERE kind = 'ended'")
    suspend fun findEndedRows(): List<SyncRowName>

    /** The pieces of a series chain that came from the server. The only read of a planner table, and only of its IDs. */
    @Query(
        """
        SELECT s.id FROM task_series s JOIN sync_row_state r ON r.entity = 'task_series' AND r.id = s.id
        WHERE s.chain_id = :chainId AND r.known_revision IS NOT NULL
        """,
    )
    suspend fun findSeenChainPieces(chainId: String): List<String>

    /** The pulled series that are not applied yet, those a missing reference holds back included. */
    @Query("SELECT * FROM sync_stage_rows WHERE entity = 'task_series'")
    suspend fun findStagedSeries(): List<SyncStageRowEntity>

    /** How many rows have a change that the server has not confirmed. */
    @Query("SELECT COUNT(*) FROM (SELECT DISTINCT entity, entity_id FROM sync_outbox)")
    fun observePendingRows(): Flow<Int>

    // Freezing

    /** Puts entries into a batch as one operation. */
    @Query("UPDATE sync_outbox SET batch_id = :batchId, op_id = :opId WHERE seq IN (:seqs)")
    suspend fun assignOperation(seqs: List<Long>, batchId: String, opId: String): Int

    /** The values a frozen create is sent with. */
    @Query("UPDATE sync_outbox SET to_value = :values WHERE seq = :seq AND kind = 'create'")
    suspend fun storeCreateValues(seq: Long, values: String): Int

    /** The values a create or a delete without a revision is compared with. */
    @Query("UPDATE sync_outbox SET from_value = :base WHERE seq = :seq AND kind IN ('create', 'delete')")
    suspend fun storeBase(seq: Long, base: String): Int

    @Query("UPDATE sync_outbox SET intent = :intent WHERE group_id = :groupId")
    suspend fun storeIntent(groupId: String, intent: String): Int

    // Releasing and cancelling

    /**
     * Takes every entry out of the frozen batch and removes what the freeze wrote, except a create's base: the server may
     * hold that create, or gets the same base again.
     */
    @Query(
        """
        UPDATE sync_outbox SET batch_id = NULL, op_id = NULL,
            to_value = CASE kind WHEN 'create' THEN NULL ELSE to_value END,
            from_value = CASE kind WHEN 'delete' THEN NULL ELSE from_value END
        WHERE batch_id IS NOT NULL
        """,
    )
    suspend fun releaseBatch(): Int

    @Query("DELETE FROM sync_outbox WHERE seq IN (:seqs)")
    suspend fun deleteCancelledEntries(seqs: List<Long>): Int

    @Query("DELETE FROM sync_row_images WHERE seq IN (:seqs)")
    suspend fun deleteCancelledImages(seqs: List<Long>): Int
}

/** The columns of `sync_state` that a push names; all null until an account is bound. */
data class SyncSenderRow(
    val cursor: Long?,
    @ColumnInfo(name = "data_generation") val dataGeneration: Long?,
    @ColumnInfo(name = "installation_id") val installationId: String?,
)

/** A synchronized row by its wire entity and ID. */
data class SyncRowName(val entity: String, @ColumnInfo(name = "entity_id") val entityId: String)
