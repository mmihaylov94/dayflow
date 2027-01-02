package app.dayflow.account

import android.content.Context
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.data.DayflowStorage
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.reminder.reconcileSafely
import app.dayflow.sync.SyncScheduler
import app.dayflow.task.ReconcileReason
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where a signed-in restore keeps its copy of the backup. It never leaves the device. */
internal fun restoreFiles(context: Context) = File(context.noBackupFilesDir, "restore")

/** Where a migration keeps the automatic backup and what it uploads. */
internal fun migrationFiles(context: Context) = File(context.filesDir, "sync")

/** What [AndroidAccountWipe] has just finished. Tests stop it there. */
internal enum class WipeStep { DATABASE, REMINDERS, CREDENTIALS, WORK, FILES }

/**
 * The [AccountWipe] of this app. A [LogoutMarker] outlives the process, so the next start goes on. [wipe] always removes
 * everything again, which does no harm, because nothing new can be written before the marker is gone. A process that ends
 * between the removal in [clear] and the note of it finds an empty planner, which is within whatever was agreed to.
 *
 * It stays away from everything it does not name: the installation ID, WorkManager's own database, the note that this app
 * has asked for the notification permission, and every document the user exported.
 */
class AndroidAccountWipe internal constructor(
    context: Context,
    private val planner: PlannerWipe,
    private val reminders: ReminderReconciler,
    private val credentials: AndroidCredentialStore,
    private val scheduler: SyncScheduler,
    private val io: CoroutineContext = Dispatchers.IO,
    private val reached: suspend (WipeStep) -> Unit = {},
) : AccountWipe {
    private val marker = LogoutMarker(context)

    /** Private copies of planner data outside the database. */
    private val copies = listOf(restoreFiles(context), migrationFiles(context))

    override suspend fun pending(): PendingWipe? = withContext(io) { marker.read() }

    override suspend fun begin(agreed: WaitingChanges) = withContext(io) { marker.confirm(agreed) }

    override suspend fun cancel() = withContext(io) {
        marker.clear()
        // An alarm that fired meanwhile did nothing. This check shows what was missed.
        reminders.reconcileSafely(ReconcileReason.TimeChanged)
    }

    override suspend fun clear(agreed: WaitingChanges): Boolean = withContext(io) {
        // Before the reminders are held, because a write that ends may check them.
        planner.awaitWrites()
        var isCleared = false
        try {
            reminders.clearAll {
                isCleared = planner.clear(agreed)
                if (isCleared) {
                    reached(WipeStep.DATABASE)
                    // Not before: until the data is gone, the next start has to look again at what waits.
                    marker.begin()
                }
                isCleared
            }
        } catch (e: Exception) {
            // Also for a cancellation: the planner is gone, and what is left is done again by [wipe].
            if (!isCleared) throw e
        }
        isCleared
    }

    /** One transaction takes all the data, so there is nothing to go on with after a crash. The start of the app removes left copies. */
    override suspend fun clearForeign(): Boolean = withContext(io) {
        planner.awaitWrites()
        var isCleared = false
        try {
            reminders.clearAll { planner.clear().also { isCleared = it } }
        } catch (e: Exception) {
            if (!isCleared) throw e
        }
        if (isCleared) copies.forEach { it.deleteRecursively() }
        isCleared
    }

    override suspend fun wipe() = withContext(io) {
        marker.begin()
        // Together, so that no check or local restore comes in between.
        reminders.clearAll {
            planner.clear().also { reached(WipeStep.DATABASE) }
        }
        reached(WipeStep.REMINDERS)
        credentials.wipe()
        reached(WipeStep.CREDENTIALS)
        scheduler.cancelAll()
        reached(WipeStep.WORK)
        copies.forEach { check(it.deleteRecursively()) { "A private copy could not be deleted" } }
        reached(WipeStep.FILES)
        marker.clear()
    }
}

/**
 * The [AccountWipe] over the app's one [storage], [reminders], [credentials] and [restores], for a build with accounts. [reminders] and [credentials] must pause while a [LogoutMarker] is set.
 */
fun createAccountWipe(
    context: Context,
    storage: DayflowStorage,
    reminders: ReminderReconciler,
    credentials: AndroidCredentialStore,
    scheduler: SyncScheduler,
    restores: RestoreCoordinator,
): AccountWipe = AndroidAccountWipe(context, PlannerWipe(storage.database, storage.dataEpoch, restores = restores), reminders, credentials, scheduler)
