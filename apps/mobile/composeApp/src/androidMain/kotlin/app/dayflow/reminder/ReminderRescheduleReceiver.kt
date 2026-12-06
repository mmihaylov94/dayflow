package app.dayflow.reminder

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.dayflow.task.ReconcileReason

/**
 * Exported only for system broadcasts: boot, app update, time-zone change, time change and a change to the exact-alarm
 * permission. All it does is start the matching check, which is safe to repeat; any other action is ignored.
 */
class ReminderRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = reconcileReasonFor(intent.action) ?: return
        runWithReconciler(context) { reconciler -> reconciler.reconcile(reason) }
    }
}

/** The check a system broadcast [action] starts, or null for any other action. */
internal fun reconcileReasonFor(action: String?): ReconcileReason? = when (action) {
    Intent.ACTION_BOOT_COMPLETED -> ReconcileReason.Boot
    Intent.ACTION_MY_PACKAGE_REPLACED -> ReconcileReason.PackageReplaced
    Intent.ACTION_TIMEZONE_CHANGED -> ReconcileReason.TimeZoneChanged
    Intent.ACTION_TIME_CHANGED -> ReconcileReason.TimeChanged
    AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> ReconcileReason.ExactPermissionChanged
    else -> null
}
