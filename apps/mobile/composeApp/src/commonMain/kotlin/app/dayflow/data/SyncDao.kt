package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query

/**
 * Focused statements on the schema 16 tables. [SyncWriteContext] runs the context statements in every write
 * transaction while capture is on; nothing here turns capture on. All these tables are device-local.
 */
@Dao
interface SyncDao {

    /** Null (no row, which no version writes) reads as off, as the triggers read it. */
    @Query("SELECT capture_enabled FROM sync_state WHERE id = 1")
    suspend fun captureEnabled(): Boolean?

    @Query("UPDATE sync_state SET last_tx_seq = last_tx_seq + 1 WHERE id = 1")
    suspend fun advanceTxSeq(): Int

    /** A plain INSERT on a one-row table: a leftover context fails the write instead of mislabeling it. */
    @Query("INSERT INTO sync_tx_context (id, origin, tx_seq) SELECT 1, :origin, last_tx_seq FROM sync_state WHERE id = 1")
    suspend fun openContext(origin: String)

    @Query("UPDATE sync_tx_context SET origin = :origin WHERE id = 1")
    suspend fun setContextOrigin(origin: String): Int

    @Query("UPDATE sync_tx_context SET group_id = :groupId, intent = :intent WHERE id = 1")
    suspend fun setContextGroup(groupId: String, intent: String): Int

    @Query("DELETE FROM sync_tx_context")
    suspend fun closeContext(): Int

    /** Whether the running transaction has captured anything yet. */
    @Query("SELECT EXISTS (SELECT 1 FROM sync_outbox WHERE tx_seq = (SELECT tx_seq FROM sync_tx_context WHERE id = 1))")
    suspend fun hasCapturedEntries(): Boolean

    /**
     * Whether generation must skip occurrence [id] of [seriesId] on [date] (P-77): the row exists, another row holds the
     * slot, the server deleted that occurrence, or its delete is still waiting to be sent.
     */
    @Query(
        """
        SELECT EXISTS (SELECT 1 FROM tasks WHERE id = :id)
            OR EXISTS (SELECT 1 FROM tasks WHERE series_id = :seriesId AND occurrence_date = :date)
            OR EXISTS (SELECT 1 FROM sync_tombstones WHERE entity = 'task' AND id = :id AND reason = 'deleted')
            OR EXISTS (SELECT 1 FROM sync_outbox WHERE entity = 'task' AND entity_id = :id AND kind = 'delete')
        """,
    )
    suspend fun isOccurrenceTaken(id: String, seriesId: String, date: String): Boolean

    /** The [ids] that generation must not give a subtask, for the same reasons. At most 300: SQLite 3.18 binds 999 values. */
    @Query(
        """
        SELECT id FROM task_checklist_items WHERE id IN (:ids)
        UNION SELECT id FROM sync_tombstones WHERE entity = 'task_checklist_item' AND reason = 'deleted' AND id IN (:ids)
        UNION SELECT entity_id FROM sync_outbox WHERE entity = 'task_checklist_item' AND kind = 'delete' AND entity_id IN (:ids)
        """,
    )
    suspend fun findTakenItemIds(ids: List<String>): List<String>

    @Query("SELECT field_values FROM editor_draft_baseline WHERE id = 1")
    suspend fun findBaselineFields(): String?

    @Query("UPDATE editor_draft_baseline SET field_values = :fieldValues WHERE id = 1")
    suspend fun updateBaselineFields(fieldValues: String): Int

    /** The account binding; the row exists since schema 16 was created. */
    @Query("SELECT binding_state, account_id, email, installation_id FROM sync_state WHERE id = 1")
    suspend fun findBinding(): SyncBindingRow?

    /** Only while nothing is bound: a bound database keeps the ID that detects an operating-system restore. */
    @Query("UPDATE sync_state SET installation_id = :installationId WHERE id = 1 AND binding_state = 'none'")
    suspend fun recordInstallation(installationId: String): Int
}

/** The account columns of `sync_state`. */
data class SyncBindingRow(
    @ColumnInfo(name = "binding_state") val bindingState: String,
    @ColumnInfo(name = "account_id") val accountId: String?,
    val email: String?,
    @ColumnInfo(name = "installation_id") val installationId: String?,
)
