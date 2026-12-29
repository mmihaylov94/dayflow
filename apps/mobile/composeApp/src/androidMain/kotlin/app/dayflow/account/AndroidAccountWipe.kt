package app.dayflow.account

import android.content.Context
import app.dayflow.data.DayflowStorage
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.reminder.reconcileSafely
import app.dayflow.sync.SyncScheduler
import app.dayflow.task.ReconcileReason
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What [AndroidAccountWipe] has just finished. Tests stop it there. */
internal enum class WipeStep { DATABASE, REMINDERS, CREDENTIALS, WORK, FILES }

/**
 * The [AccountWipe] of this app. A [LogoutMarker] outlives the process, so the next start goes on; it removes everything
 * again, which does no harm, because nothing new can be written before the marker is gone.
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

    /**
     * Private copies of planner data outside the database: the payload of a signed-in restore and the upload snapshot. The
     * automatic backup before a migration must be added here with the code that writes it.
     */
    private val copies = listOf(File(context.noBackupFilesDir, "restore"), File(context.filesDir, "sync"))

    override suspend fun pending(): PendingWipe? = withContext(io) { marker.read() }

    override suspend fun begin(agreed: WaitingChanges) = withContext(io) { marker.confirm(agreed) }

    override suspend fun cancel() = withContext(io) {
        marker.clear()
        // An alarm that fired meanwhile did nothing. This check shows what was missed.
        reminders.reconcileSafely(ReconcileReason.TimeChanged)
    }

    override suspend fun wipe() = withContext(io) {
        marker.begin()
        // Together, so that no check or local restore comes in between.
        reminders.clearAll {
            planner.clear()
            reached(WipeStep.DATABASE)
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
 * The [AccountWipe] over the app's one [storage], [reminders] and [credentials], for the dev channel only; everyday calls
 * nothing of it. [reminders] and [credentials] must pause while a [LogoutMarker] is set.
 */
fun createAccountWipe(
    context: Context,
    storage: DayflowStorage,
    reminders: ReminderReconciler,
    credentials: AndroidCredentialStore,
    scheduler: SyncScheduler,
): AccountWipe = AndroidAccountWipe(context, PlannerWipe(storage.database, storage.dataEpoch), reminders, credentials, scheduler)
