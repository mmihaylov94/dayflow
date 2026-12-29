package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query

/**
 * Statements that apply push results to the outbox. [ServerRowDao] removes acknowledged entries together with their
 * images. A list of `seq` has at most [MAX_BOUND_IDS].
 */
@Dao
interface PushResultDao {

    /**
     * Makes [revision], returned for this device's own change, the base of a delete of the row that still waits, unless
     * the row was at a [previous] revision that the delete had not seen: someone else's change lies in between then.
     * [previous] is null when this device's batch created the row. A frozen delete keeps the base it was sent with.
     */
    @Query(
        """
        UPDATE sync_outbox SET base_revision = :revision
        WHERE entity = :entity AND entity_id = :id AND kind = 'delete' AND batch_id IS NULL
            AND (:previous IS NULL OR base_revision >= :previous)
        """,
    )
    suspend fun advanceDeleteBase(entity: String, id: String, revision: Long, previous: Long? = null): Int

    /**
     * Takes entries out of their batch, as [OutboxDao.releaseBatch] does with all of them after the server confirmed that
     * it did not apply them. A create keeps its base.
     */
    @Query(
        """
        UPDATE sync_outbox SET batch_id = NULL, op_id = NULL,
            to_value = CASE kind WHEN 'create' THEN NULL ELSE to_value END,
            from_value = CASE kind WHEN 'delete' THEN NULL ELSE from_value END
        WHERE seq IN (:seqs)
        """,
    )
    suspend fun releaseEntries(seqs: List<Long>): Int

    /** The intent of every group that is in no batch. All entries of a group have the same one. */
    @Query(
        """
        SELECT group_id, intent FROM sync_outbox WHERE intent IS NOT NULL
            AND seq IN (SELECT MIN(seq) FROM sync_outbox WHERE batch_id IS NULL AND group_id IS NOT NULL GROUP BY group_id)
        """,
    )
    suspend fun findWaitingIntents(): List<SyncGroupIntent>
}

/** A group of the outbox and what the user asked for with it. */
data class SyncGroupIntent(@ColumnInfo(name = "group_id") val groupId: String, val intent: String)
