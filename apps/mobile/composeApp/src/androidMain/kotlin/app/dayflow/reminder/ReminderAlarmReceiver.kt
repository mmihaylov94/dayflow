package app.dayflow.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId
import kotlinx.datetime.LocalDateTime

/**
 * Not exported. Receives the reminder alarms ([ACTION_REMINDER], data `dayflow-reminder://task/{id}`, extra
 * [EXTRA_REMINDER_AT]) and the daily wake ([ACTION_DAILY_RECONCILE]) and hands them to the [ReminderReconciler].
 */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runWithReconciler(context) { reconciler -> handleAlarm(reconciler, intent) }
    }

    companion object {
        const val ACTION_REMINDER = "app.dayflow.action.REMINDER"
        const val ACTION_DAILY_RECONCILE = "app.dayflow.action.DAILY_RECONCILE"
        const val EXTRA_REMINDER_AT = "app.dayflow.extra.REMINDER_AT"
    }
}

/**
 * What [ReminderAlarmReceiver] does with [intent]. A reminder alarm with an unreadable task or value runs a plain
 * check instead, so nothing is posted from it. Unknown actions are ignored.
 */
internal suspend fun handleAlarm(reconciler: ReminderReconciler, intent: Intent) {
    when (intent.action) {
        ReminderAlarmReceiver.ACTION_DAILY_RECONCILE -> reconciler.reconcile(ReconcileReason.DailyWake)
        ReminderAlarmReceiver.ACTION_REMINDER -> {
            val data = intent.data
            val taskId = data?.takeIf { it.scheme == ReminderAlarms.REMINDER_SCHEME && it.host == "task" }
                ?.lastPathSegment?.takeIf { it.isNotBlank() }?.let(::TaskId)
            val reminderAt = intent.getStringExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT)
                ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
            if (taskId != null && reminderAt != null) {
                reconciler.deliverFromAlarm(taskId, reminderAt)
            } else {
                reconciler.reconcile(ReconcileReason.AlarmFired)
            }
        }
    }
}
