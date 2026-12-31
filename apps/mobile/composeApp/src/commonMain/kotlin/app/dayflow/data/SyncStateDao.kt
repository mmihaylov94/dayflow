package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Statements on the position in `sync_state` and on what the engine shows and remembers. The binding is [BindingDao]'s. */
@Dao
interface SyncStateDao {

    @Query("SELECT cursor, data_generation, last_synced_at FROM sync_state WHERE id = 1")
    suspend fun findPosition(): SyncPositionRow?

    /** Display only: nothing is ever decided by it. */
    @Query("UPDATE sync_state SET last_synced_at = :at WHERE id = 1")
    suspend fun recordSync(at: Long): Int

    /**
     * Whether the caller runs inside a [PlannerWriter] transaction while capture is on. The context row exists only in
     * there, and nobody else sees it before it is removed again.
     */
    @Query("SELECT EXISTS (SELECT 1 FROM sync_tx_context)")
    suspend fun isInWrite(): Boolean

    /** Everything the status is made of, read together. Pending rows come from the outbox, which has several entries per row. */
    @Query(
        """
        SELECT binding_state, account_id, last_synced_at,
            (SELECT COUNT(*) FROM (SELECT DISTINCT entity, entity_id FROM sync_outbox)) AS pending,
            (SELECT COUNT(*) FROM sync_conflicts) AS conflicts,
            (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_RUNTIME') AS runtime
        FROM sync_state WHERE id = 1
        """,
    )
    fun observeOverview(): Flow<SyncOverviewRow?>

    /** What is only on this device, conflicts aside. Read it in one transaction with [findOpenConflictIds]. */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM (SELECT DISTINCT entity, entity_id FROM sync_outbox)) AS pending,
            (SELECT IFNULL(MAX(seq), 0) FROM sync_outbox) AS newest,
            (SELECT updated_at FROM editor_draft WHERE id = $EDITOR_DRAFT_ID) AS draft,
            (SELECT restore_id FROM sync_replace_journal LIMIT 1) AS restore_id
        """,
    )
    suspend fun countWaiting(): SyncWaitingRow

    /** The conflicts that wait for a decision. A notice only informs. */
    @Query("SELECT id FROM sync_conflicts WHERE kind != 'notice'")
    suspend fun findOpenConflictIds(): List<String>

    /** Grows with every captured change and never otherwise; null when nothing waits. */
    @Query("SELECT MAX(seq) FROM sync_outbox")
    fun observeNewestEntry(): Flow<Long?>
}

/** The `app_preferences` key of the engine's runtime value. Not in [BACKED_UP_PREFERENCE_KEYS], so no backup has it. */
internal const val PREFERENCE_SYNC_RUNTIME = "sync_runtime"

/** The position columns of `sync_state`; [cursor] and [dataGeneration] are null until the first bootstrap. */
data class SyncPositionRow(
    val cursor: Long?,
    @ColumnInfo(name = "data_generation") val dataGeneration: Long?,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long?,
)

/**
 * [pending] counts changed rows, [newest] is the last change, 0 without one, [draft] when the editor's draft was written and
 * [restoreId] the restore that has not finished.
 */
data class SyncWaitingRow(val pending: Int, val newest: Long, val draft: Long?, @ColumnInfo(name = "restore_id") val restoreId: String?)

/** [pending] counts changed rows and [conflicts] open entries; [runtime] is the stored text of the runtime value. */
data class SyncOverviewRow(
    @ColumnInfo(name = "binding_state") val bindingState: String,
    @ColumnInfo(name = "account_id") val accountId: String?,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long?,
    val pending: Int,
    val conflicts: Int,
    val runtime: String?,
)
