package app.dayflow.data

import androidx.room.Dao
import androidx.room.Query

/** Statements that only the removal of an account needs; the other tables are emptied by the DAOs of their areas. */
@Dao
interface WipeDao {

    @Query("DELETE FROM sync_conflicts")
    suspend fun deleteAllConflicts(): Int

    /** Without the row, change capture counts as off. [insertNewState] must follow in the same transaction. */
    @Query("DELETE FROM sync_state")
    suspend fun deleteState(): Int

    /** The row of a new file: nothing bound and capture off, by the defaults of the columns ([SyncSchema.install]). */
    @Query("INSERT INTO sync_state (id) VALUES ($SYNC_SINGLE_ROW_ID)")
    suspend fun insertNewState()
}
