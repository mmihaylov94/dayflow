package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

// Neither key is in [BACKED_UP_PREFERENCE_KEYS], so no backup has them.

/** The `app_preferences` key of the migration's record. */
internal const val PREFERENCE_SYNC_MIGRATION = "sync_migration"

/** The `app_preferences` key of what synchronization still has to tell the user. */
internal const val PREFERENCE_SYNC_NOTICES = "sync_notices"

private const val MIGRATION_ROW = """
    SELECT binding_state, account_id, upload_mode, upload_id,
        (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_MIGRATION') AS record
    FROM sync_state WHERE id = 1
    """

/**
 * Statements on the migration of this device's data into an account. Its state is in two places that always change together:
 * the upload columns of `sync_state`, and a value in `app_preferences` with everything that has no column.
 */
@Dao
interface MigrationDao {

    @Query(MIGRATION_ROW)
    suspend fun find(): MigrationRow?

    @Query(MIGRATION_ROW)
    fun observe(): Flow<MigrationRow?>

    @Query("UPDATE sync_state SET upload_mode = :mode, upload_id = :uploadId WHERE id = 1")
    suspend fun setUpload(mode: String?, uploadId: String?): Int

    @Query("DELETE FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_MIGRATION'")
    suspend fun deleteRecord(): Int

    @Query("SELECT EXISTS (SELECT 1 FROM sync_stage_rows)")
    suspend fun hasStagedRows(): Boolean

    /**
     * Series operations leave links of list items to tasks that they removed. A task that was deleted after the upload is still
     * in the account until the delete is sent, so the link to it stays.
     */
    @Query(
        """
        UPDATE list_items SET linked_task_id = NULL
        WHERE linked_task_id NOT IN (SELECT id FROM tasks)
            AND linked_task_id NOT IN (SELECT entity_id FROM sync_outbox WHERE entity = 'task' AND kind = 'delete')
        """,
    )
    suspend fun clearLinksToNothing(): Int

    /** As [clearLinksToNothing], for what the changes that wait have started from. A task of the downloaded account is there too. */
    @Query(
        """
        UPDATE sync_outbox SET from_value = NULL
        WHERE entity = 'list_item' AND column_name = 'linked_task_id' AND from_value NOT IN (SELECT id FROM tasks)
            AND from_value NOT IN (SELECT entity_id FROM sync_outbox WHERE entity = 'task' AND kind = 'delete')
            AND from_value NOT IN (SELECT id FROM sync_stage_rows WHERE entity = 'task' AND deleted = 0)
        """,
    )
    suspend fun clearSeenLinksToNothing(): Int

    /** With the conflicts that wait for a decision, read together ([SyncStateDao.findOpenConflictIds]). */
    @Query(
        """
        SELECT (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_NOTICES') AS notices,
            (SELECT COUNT(*) FROM sync_conflicts WHERE kind != 'notice') AS conflicts
        """,
    )
    fun observeNotices(): Flow<NoticesRow>

    @Query("DELETE FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_NOTICES'")
    suspend fun deleteNotices(): Int
}

data class NoticesRow(val notices: String?, val conflicts: Int)

data class MigrationRow(
    @ColumnInfo(name = "binding_state") val bindingState: String,
    @ColumnInfo(name = "account_id") val accountId: String?,
    @ColumnInfo(name = "upload_mode") val uploadMode: String?,
    @ColumnInfo(name = "upload_id") val uploadId: String?,
    val record: String?,
)
