package app.dayflow.account

import androidx.room.useReaderConnection
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.data.CategoryEntity
import app.dayflow.data.CategorySeed
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.task.SortKeys
import app.dayflow.task.categoryNameKey
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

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

    /** Takes [begin] back. Only before [clear] has succeeded or [wipe] has run: afterwards the only way is on. */
    suspend fun cancel()

    /**
     * Removes the planner's data if nothing else would go with it than [agreed]. Both are one step: nothing can be written
     * between the look at it and the removal, and nothing afterwards that began before. False: something else is there or
     * still being written, and nothing was removed. It also throws only when nothing was removed. [wipe] has to follow.
     */
    suspend fun clear(agreed: WaitingChanges): Boolean

    /**
     * Removes the planner's data of an account that nobody here is signed in to, whatever waits, with its reminders and private
     * copies. The session and everything about it stays. It throws only when nothing was removed.
     */
    suspend fun clearForeign(): Boolean

    /** Removes everything, whatever waits, or finishes a pending removal. When it throws, it is still pending. */
    suspend fun wipe()
}

/** How long a look at what would be lost waits for the writes that are on their way. */
internal val WRITES_LIMIT = 5.seconds

/** What only this device has. Inside the caller's transaction, so that all of it belongs together. */
internal suspend fun DayflowDatabase.waitingChanges(): WaitingChanges {
    val waiting = syncStateDao().countWaiting()
    val open = syncStateDao().findOpenConflictIds()
    return WaitingChanges(waiting.pending, open.size, waiting.newest, open.toSet(), waiting.draft, waiting.restoreId)
}

/**
 * The database part of an [AccountWipe]: every table is as in a new installation afterwards, so change capture is off,
 * nothing is bound, and the default categories are there once. Only the counter behind `sync_outbox.seq` goes on, because
 * the running app compares new changes with the newest it has seen.
 */
internal class PlannerWipe(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val clock: Clock = Clock.System,
    /** Whose result of a finished restore must not wait for the next account. Null where nothing shows one. */
    private val restores: RestoreCoordinator? = null,
) {
    private val writer = PlannerWriter(database, epoch)

    /** Lets the writes that are on their way end first, so that they count. */
    suspend fun awaitWrites() = epoch.awaitWrites(WRITES_LIMIT)

    /**
     * One transaction. It advances the data epoch, so an edit that began before it writes nothing. With [agreed] it is rolled
     * back, and the answer is false, when something else waits or a screen is still writing: that write would be refused
     * afterwards without a word.
     */
    suspend fun clear(agreed: WaitingChanges? = null): Boolean {
        try {
            writer.replace {
                // The writer is held, so what is counted here is what is removed.
                if (agreed != null && !database.waitingChanges().isWithin(agreed)) throw NotAgreedException()
                clearPlanner()
                clearSync()
                // Capture is off from here on, as for the seed of a new file.
                database.backupDao().insertCategories(defaultCategories())
                if (agreed != null && epoch.hasOpenWrites) throw NotAgreedException()
                // Before the epoch advances: whoever sees that still asks whether a restore brought the new data.
                restores?.forgetResult()
            }
        } catch (_: NotAgreedException) {
            return false
        }
        // Deleted rows can remain in the log and in unused pages of the file. This empties the log if nobody reads now; the
        // unused pages are overwritten only as the file is used again.
        attempt { database.useReaderConnection { it.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { result -> result.step() } } }
        return true
    }

    /** Rolls [clear] back. */
    private class NotAgreedException : Exception("Something else would be lost")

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
