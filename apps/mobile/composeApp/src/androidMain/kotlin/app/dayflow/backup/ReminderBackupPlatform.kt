package app.dayflow.backup

import android.util.Log
import app.dayflow.data.toReminderStorage
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.task.TaskId
import kotlinx.datetime.LocalDateTime

/**
 * The Android [BackupPlatform] on the app's [ReminderReconciler] (one per process, so its mutex covers alarm delivery):
 * delivered marks are read under the reconciler's lock, a restore commits through [ReminderReconciler.replaceData],
 * and the notifications decision uses [ReminderReconciler.expectsReminders]. [appVersion] comes from the app module's
 * build configuration.
 */
class ReminderBackupPlatform(
    private val reconciler: ReminderReconciler,
    override val appVersion: BackupAppVersion,
) : BackupPlatform {
    override suspend fun deliveredMarks(): List<DeliveredMark> =
        reconciler.deliveredSnapshot()
            .map { (id, value) -> DeliveredMark(id.value, value.toReminderStorage()) }
            .sortedBy { it.taskId }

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
        return reconciler.replaceData(restoreId, marks, commit)
    }

    override suspend fun remindersExpected(): Boolean = reconciler.expectsReminders()

    override fun log(message: String, error: Throwable?) {
        Log.w(BACKUP_LOG_TAG, message, error)
    }

    private companion object {
        const val BACKUP_LOG_TAG = "DayflowBackup"
    }
}
