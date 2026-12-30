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

    @Query("SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_NOTICES'")
    fun observeNotices(): Flow<String?>

    @Query("DELETE FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_NOTICES'")
    suspend fun deleteNotices(): Int
}

data class MigrationRow(
    @ColumnInfo(name = "binding_state") val bindingState: String,
    @ColumnInfo(name = "account_id") val accountId: String?,
    @ColumnInfo(name = "upload_mode") val uploadMode: String?,
    @ColumnInfo(name = "upload_id") val uploadId: String?,
    val record: String?,
)
