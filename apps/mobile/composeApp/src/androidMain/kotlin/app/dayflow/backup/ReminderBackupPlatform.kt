package app.dayflow.backup

import android.util.Log
import app.dayflow.data.toReminderStorage
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.task.TaskId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime

/**
 * The Android [BackupPlatform] on the app's [ReminderReconciler] (one per process, so its mutex covers alarm delivery):
 * delivered marks are read under the reconciler's lock, a restore commits through [ReminderReconciler.replaceData],
 * and the notifications decision uses [ReminderReconciler.expectsReminders]. [appVersion] comes from the app module's
 * build configuration.
 *
 * The reconciler work runs on [workContext], off the main thread (review NM-2; the reconciler's contract, like
 * `ReminderHost`): the journal and scheduled-record writes, alarm and notification calls and delivered-mark reads.
 * `withContext` keeps the caller's Job, so the controller's `NonCancellable` restore stays non-cancellable.
 */
class ReminderBackupPlatform(
    private val reconciler: ReminderReconciler,
    override val appVersion: BackupAppVersion,
    private val workContext: CoroutineContext = Dispatchers.Default,
) : BackupPlatform {
    override suspend fun deliveredMarks(): List<DeliveredMark> = withContext(workContext) {
        reconciler.deliveredSnapshot()
            .map { (id, value) -> DeliveredMark(id.value, value.toReminderStorage()) }
            .sortedBy { it.taskId }
    }

    /** Marks whose value is not a readable `yyyy-MM-ddTHH:mm` are skipped, as the device's own record skips them. */
    override suspend fun replaceData(
        restoreId: Long,
        restoredDelivered: List<DeliveredMark>,
        commit: suspend () -> Unit,
    ): ReminderSync {
        val marks = restoredDelivered.mapNotNull { mark ->
            val value = try {
                LocalDateTime.parse(mark.reminderAt)
            } catch (e: IllegalArgumentException) {
                null
            }
            value?.let { TaskId(mark.taskId) to it }
        }.toMap()
        return withContext(workContext) { reconciler.replaceData(restoreId, marks, commit) }
    }

    override suspend fun remindersExpected(): Boolean = reconciler.expectsReminders()

    override fun log(message: String, error: Throwable?) {
        Log.w(BACKUP_LOG_TAG, message, error)
    }

    private companion object {
        const val BACKUP_LOG_TAG = "DayflowBackup"
    }
}
