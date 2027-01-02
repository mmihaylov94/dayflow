package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

// As the other keys of synchronization, neither is in [BACKED_UP_PREFERENCE_KEYS].

/** The `app_preferences` key of the account that the data of an unbound device belongs to. */
internal const val PREFERENCE_DATA_OWNER = "account.data_owner"

/** The `app_preferences` key of what is known about bringing this device's data into an account. */
internal const val PREFERENCE_ACCOUNT_SETUP = "account.setup"

/** What a local restore keeps of `app_preferences`, because it changes the data and not whose it is. */
internal val KEPT_ACCOUNT_KEYS: List<String> = listOf(PREFERENCE_DATA_OWNER, PREFERENCE_ACCOUNT_SETUP)

/** Statements that bind the database to an account and release it. [beginBinding] is the only one that turns capture on. */
@Dao
interface BindingDao {

    /**
     * Whether any table but `categories` holds something the user made: the synchronized ones, the editor draft, the shopping
     * trips of before version 6, and conflict entries, which can keep the only copy of a value. This is one half of "this
     * device has user data"; [hasUserData] adds the other, the categories. Settings do not count, and no bootstrap changes them.
     */
    @Query(
        """
        SELECT EXISTS (SELECT 1 FROM tasks)
            OR EXISTS (SELECT 1 FROM task_series)
            OR EXISTS (SELECT 1 FROM task_checklist_items)
            OR EXISTS (SELECT 1 FROM series_checklist_items)
            OR EXISTS (SELECT 1 FROM lists)
            OR EXISTS (SELECT 1 FROM list_items)
            OR EXISTS (SELECT 1 FROM goals)
            OR EXISTS (SELECT 1 FROM editor_draft)
            OR EXISTS (SELECT 1 FROM editor_draft_items)
            OR EXISTS (SELECT 1 FROM editor_draft_removed_items)
            OR EXISTS (SELECT 1 FROM checklist_trips)
            OR EXISTS (SELECT 1 FROM checklist_trip_items)
            OR EXISTS (SELECT 1 FROM sync_conflicts)
        """,
    )
    suspend fun hasRowsBesidesCategories(): Boolean

    /** Starts to bind an unbound database: from here on, every change is captured. Returns 0 when it is not unbound. */
    @Query(
        """
        UPDATE sync_state SET binding_state = 'migrating', account_id = :accountId, email = :email,
            installation_id = :installationId, capture_enabled = 1
        WHERE id = 1 AND binding_state = 'none'
        """,
    )
    suspend fun beginBinding(accountId: String, email: String?, installationId: String): Int

    @Query("UPDATE sync_state SET email = :email WHERE id = 1 AND account_id = :accountId")
    suspend fun updateEmail(accountId: String, email: String): Int

    // Back to an unbound database. `last_tx_seq` keeps growing, because conflict entries, which stay, can name a number.

    @Query(
        """
        UPDATE sync_state SET binding_state = 'none', account_id = NULL, email = NULL, installation_id = NULL,
            capture_enabled = 0, cursor = NULL, data_generation = NULL, upload_id = NULL, upload_mode = NULL, last_synced_at = NULL
        WHERE id = 1
        """,
    )
    suspend fun clearBinding(): Int

    @Query("DELETE FROM sync_row_images")
    suspend fun deleteAllImages(): Int

    @Query("DELETE FROM sync_outbox")
    suspend fun deleteAllEntries(): Int

    @Query("DELETE FROM sync_row_state")
    suspend fun deleteAllRowStates(): Int

    @Query("DELETE FROM sync_replace_journal")
    suspend fun deleteReplaceJournal(): Int

    @Query("DELETE FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_RUNTIME'")
    suspend fun deleteRuntime(): Int

    /** The binding, the rows downloaded so far, the engine's runtime value and what says whose the data is, read together. */
    @Query(
        """
        SELECT binding_state, (SELECT COUNT(*) FROM sync_stage_rows) AS staged,
            (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_RUNTIME') AS runtime,
            (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_DATA_OWNER') AS owner,
            (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_ACCOUNT_SETUP') AS setup,
            (SELECT value FROM app_preferences WHERE `key` = '$PREFERENCE_SYNC_MIGRATION') AS migration
        FROM sync_state WHERE id = 1
        """,
    )
    fun observeProgress(): Flow<SyncProgressRow?>
}

/** [staged] counts the rows of a bootstrap or pull in progress; the texts are the stored values. */
data class SyncProgressRow(
    @ColumnInfo(name = "binding_state") val bindingState: String,
    val staged: Int,
    val runtime: String?,
    val owner: String?,
    val setup: String?,
    val migration: String?,
)
