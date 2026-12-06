package app.dayflow.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import app.dayflow.task.PlannedReminder
import app.dayflow.task.TaskId
import kotlin.time.Instant

/**
 * Sets and cancels the reminder alarms through the platform [AlarmManager]. One alarm per task: its PendingIntent is
 * identified by the data URI `dayflow-reminder://task/{id}`, so setting it again replaces it. The daily wake alarm
 * (C-1) uses `dayflow-reminder://daily`. Every PendingIntent is immutable and targets the not-exported
 * [ReminderAlarmReceiver].
 */
class ReminderAlarms(private val context: Context) {
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)

    /** Whether alarms can fire at the exact minute: always below Android 12, otherwise while the user allows it. */
    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    /**
     * Sets [reminder]'s alarm, exact when allowed ([canScheduleExact]) and otherwise inexact (it may arrive up to about
     * an hour late). Both kinds fire in Doze.
     */
    fun set(reminder: PlannedReminder) {
        val operation =
            checkNotNull(reminderIntent(reminder.taskId, reminder.reminderAt.toString(), PendingIntent.FLAG_UPDATE_CURRENT))
        setAt(reminder.at, operation, exact = canScheduleExact())
    }

    /** Cancels [taskId]'s alarm, if one is set. */
    fun cancel(taskId: TaskId) {
        reminderIntent(taskId, reminderAt = null, PendingIntent.FLAG_NO_CREATE)?.let { operation ->
            alarmManager.cancel(operation)
            operation.cancel()
        }
    }

    /** Sets the daily wake alarm at [at]: one inexact alarm, replaced each time. */
    fun setDailyWake(at: Instant) {
        val operation = checkNotNull(dailyIntent(PendingIntent.FLAG_UPDATE_CURRENT))
        setAt(at, operation, exact = false)
    }

    fun cancelDailyWake() {
        dailyIntent(PendingIntent.FLAG_NO_CREATE)?.let { operation ->
            alarmManager.cancel(operation)
            operation.cancel()
        }
    }

    private fun setAt(at: Instant, operation: PendingIntent, exact: Boolean) {
        val trigger = at.toEpochMilliseconds()
        if (exact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
                return
            } catch (_: SecurityException) {
                // Exact access was revoked between the check and the call: fall back to an inexact alarm.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
    }

    private fun reminderIntent(taskId: TaskId, reminderAt: String?, flag: Int): PendingIntent? {
        val intent = Intent(context, ReminderAlarmReceiver::class.java)
            .setAction(ReminderAlarmReceiver.ACTION_REMINDER)
            .setData(reminderUri(taskId))
        if (reminderAt != null) intent.putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT, reminderAt)
        return PendingIntent.getBroadcast(context, 0, intent, flag or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun dailyIntent(flag: Int): PendingIntent? {
        val intent = Intent(context, ReminderAlarmReceiver::class.java)
            .setAction(ReminderAlarmReceiver.ACTION_DAILY_RECONCILE)
            .setData(Uri.parse(DAILY_URI))
        return PendingIntent.getBroadcast(context, 0, intent, flag or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        internal const val REMINDER_SCHEME = "dayflow-reminder"
        internal const val DAILY_URI = "$REMINDER_SCHEME://daily"

        /** The alarm data URI of [taskId]'s reminder. */
        fun reminderUri(taskId: TaskId): Uri = Uri.parse("$REMINDER_SCHEME://task/${Uri.encode(taskId.value)}")
    }
}
