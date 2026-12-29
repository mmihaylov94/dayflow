package app.dayflow.account

import androidx.room.useReaderConnection
import app.dayflow.data.CategoryEntity
import app.dayflow.data.CategorySeed
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.task.SortKeys
import app.dayflow.task.categoryNameKey
import kotlin.time.Clock

/**
 * A confirmed removal that an earlier process has not finished. [hasBegun]: something may be gone already, so going on is
 * the only way. Before that [agreed] is what the user agreed to lose; null: it cannot be read.
 */
class PendingWipe(val hasBegun: Boolean, val agreed: WaitingChanges?)

/**
 * Removes everything of the account from this device after a confirmed logout or deletion. Exported files stay. It needs no
 * network, and every step can run again.
 */
interface AccountWipe {
    /** The confirmed removal that has not finished, for example because the process ended; null when there is none. */
    suspend fun pending(): PendingWipe?

    /**
     * Marks the removal as confirmed for the loss of [agreed] and removes nothing yet. From here on no session is given out
     * and no reminder is shown, and the next start of the app finishes the removal if nothing else waits by then. Without
     * effect once [wipe] has begun.
     */
    suspend fun begin(agreed: WaitingChanges)

    /** Takes [begin] back. Only before [wipe] has run: afterwards the only way is on. */
    suspend fun cancel()

    /** Runs the removal, or finishes a pending one. It first marks that it has begun. When it throws, it is still pending. */
    suspend fun wipe()
}

/**
 * The database part of an [AccountWipe]: every table is as in a new installation afterwards, so change capture is off,
 * nothing is bound, and the default categories are there once. Only the counter behind `sync_outbox.seq` goes on, because
 * the running app compares new changes with the newest it has seen.
 */
internal class PlannerWipe(
    private val database: DayflowDatabase,
    epoch: DataEpochCounter,
    private val clock: Clock = Clock.System,
) {
    private val writer = PlannerWriter(database, epoch)

    /** One transaction. It advances the data epoch, so an edit that began before it writes nothing. */
    suspend fun clear() {
        writer.replace {
            clearPlanner()
            clearSync()
            // Capture is off from here on, as for the seed of a new file.
            database.backupDao().insertCategories(defaultCategories())
        }
        // Deleted rows can remain in the log and in unused pages of the file. This empties the log if nobody reads now; the
        // unused pages are overwritten only as the file is used again.
        attempt { database.useReaderConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { result -> result.step() } } }
    }

    private suspend fun clearPlanner() = with(database.backupDao()) {
        deleteTasks()
        deleteSeries()
        deleteTaskChecklistItems()
        deleteSeriesChecklistItems()
        deleteLists()
        deleteListItems()
        deleteTrips()
        deleteTripItems()
        deleteGoals()
        deleteCategories()
        deleteCollapsedCategories()
        deleteAppPreferences()
        deleteDrafts()
        deleteDraftItems()
        deleteDraftRemovedItems()
        deleteDraftBaseline()
    }

    private suspend fun clearSync() {
        database.bindingDao().deleteAllImages()
        database.bindingDao().deleteAllEntries()
        database.bindingDao().deleteAllRowStates()
        database.bindingDao().deleteReplaceJournal()
        database.bootstrapDao().deleteAllTombstones()
        database.bootstrapDao().deleteAllStagedRows()
        database.stageDao().deleteStageMeta()
        database.wipeDao().deleteAllConflicts()
        database.syncDao().closeContext()
        database.wipeDao().deleteState()
        database.wipeDao().insertNewState()
    }

    /** As [CategorySeed.insertDefaults] writes them into a new file. */
    private fun defaultCategories(): List<CategoryEntity> {
        val now = clock.now().toEpochMilliseconds()
        return CategorySeed.defaults.zip(SortKeys.initial(CategorySeed.defaults.size)) { (id, name, icon), sortKey ->
            CategoryEntity(
                id = id, name = name, nameKey = categoryNameKey(name), icon = icon.key, sortKey = sortKey,
                createdAt = now, updatedAt = now, color = CategorySeed.defaultColor.key,
            )
        }
    }
}
