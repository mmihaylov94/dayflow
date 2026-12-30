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

    /** Makes an update that waits begin and end at [value]. */
    @Query("UPDATE sync_outbox SET from_value = :value, to_value = :value WHERE seq = :seq AND kind = 'update'")
    suspend fun storeUpdateValue(seq: Long, value: String?): Int

    /** Changes one value of the image of a create or delete. */
    @Query("UPDATE sync_row_images SET value = :value WHERE seq = :seq AND column_name = :column")
    suspend fun storeImageValue(seq: Long, column: String, value: String?): Int

    /** The creates in no batch of subtasks that Undo put back while the delete of the old one had no answer. */
    @Query(
        """
        SELECT * FROM sync_outbox WHERE entity = 'task_checklist_item' AND kind = 'create' AND batch_id IS NULL
            AND instr(intent, '"restores"') > 0 ORDER BY seq
        """,
    )
    suspend fun findRestoringCreates(): List<SyncOutboxEntity>

    /** Gives every entry about subtask [id] to subtask [newId]. */
    @Query("UPDATE sync_outbox SET entity_id = :newId WHERE entity = 'task_checklist_item' AND entity_id = :id")
    suspend fun moveItemEntries(id: String, newId: String): Int

    /** As [moveItemEntries], in what the user asked for with a group. A subtask's ID stands for nothing else. */
    @Query("UPDATE sync_outbox SET intent = REPLACE(intent, :id, :newId) WHERE instr(intent, :id) > 0")
    suspend fun moveItemIntents(id: String, newId: String): Int

    /** Makes a delete that waits one of a row last seen at [revision], or without one of a row with the values [base]. */
    @Query("UPDATE sync_outbox SET base_revision = :revision, from_value = :base WHERE seq = :seq AND kind = 'delete' AND batch_id IS NULL")
    suspend fun storeDeleteBase(seq: Long, revision: Long?, base: String?): Int

    /** The intent of the group of [seq], or for a change without one a note that only this device reads. */
    @Query("UPDATE sync_outbox SET intent = :intent WHERE seq = :seq")
    suspend fun storeNote(seq: Long, intent: String): Int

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
