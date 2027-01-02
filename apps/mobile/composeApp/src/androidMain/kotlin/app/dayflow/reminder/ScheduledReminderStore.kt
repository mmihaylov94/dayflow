package app.dayflow.reminder

import android.content.Context
import android.content.SharedPreferences
import app.dayflow.task.TaskId
import kotlinx.datetime.LocalDateTime

/**
 * The reminder check's own small record, kept in app-private SharedPreferences (not in the task database):
 * - **scheduled**: per task, the reminder value whose alarm the last check set or kept (a passed value stays here
 *   until it is delivered, cancelled or more than 24 hours late, so a later boot or time change can still deliver it);
 * - **delivered**: per task, the reminder value last posted, so one value never fires twice (for example after a
 *   westward time-zone change);
 * - **sign-in**: whether the notification that reminders are paused was posted in this pause, so it comes only once.
 *
 * Values are the stored reminder text, `yyyy-MM-ddTHH:mm`. Writes use `commit()`: callers are off the main thread, and
 * a delivered mark must survive the process ending right after the post. Only [ReminderReconciler] uses it, under its
 * mutex.
 */
class ScheduledReminderStore(context: Context) {
    private val scheduledPrefs = context.getSharedPreferences(SCHEDULED_FILE, Context.MODE_PRIVATE)
    private val deliveredPrefs = context.getSharedPreferences(DELIVERED_FILE, Context.MODE_PRIVATE)
    private val signInPrefs = context.getSharedPreferences(SIGN_IN_FILE, Context.MODE_PRIVATE)

    var isSignInPosted: Boolean
        get() = signInPrefs.getBoolean(POSTED, false)
        set(value) {
            signInPrefs.edit().putBoolean(POSTED, value).commit()
        }

    fun scheduled(): Map<TaskId, LocalDateTime> = scheduledPrefs.readAll()

    fun delivered(): Map<TaskId, LocalDateTime> = deliveredPrefs.readAll()

    /** Replaces the whole scheduled record with [entries]. */
    fun replaceScheduled(entries: Map<TaskId, LocalDateTime>) = scheduledPrefs.replaceAll(entries)

    /** Replaces the whole delivered record with [entries]. */
    fun replaceDelivered(entries: Map<TaskId, LocalDateTime>) = deliveredPrefs.replaceAll(entries)

    fun markDelivered(taskId: TaskId, reminderAt: LocalDateTime) {
        deliveredPrefs.edit().putString(taskId.value, reminderAt.toRecord()).commit()
    }

    fun removeScheduled(taskId: TaskId) {
        scheduledPrefs.edit().remove(taskId.value).commit()
    }

    /** Forgets every record. Throws when that could not be stored. */
    fun clear() = listOf(scheduledPrefs, deliveredPrefs, signInPrefs).forEach { prefs ->
        check(prefs.edit().clear().commit()) { "The reminder record could not be cleared" }
    }

    private fun SharedPreferences.readAll(): Map<TaskId, LocalDateTime> =
        all.mapNotNull { (key, value) ->
            // An unreadable entry can only come from an out-of-band edit; it is skipped and replaced on the next write.
            val parsed = (value as? String)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
            parsed?.let { TaskId(key) to it }
        }.toMap()

    private fun SharedPreferences.replaceAll(entries: Map<TaskId, LocalDateTime>) {
        val editor = edit().clear()
        entries.forEach { (id, value) -> editor.putString(id.value, value.toRecord()) }
        editor.commit()
    }

    private fun LocalDateTime.toRecord(): String =
        "${date}T${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

    private companion object {
        const val SCHEDULED_FILE = "app.dayflow.reminders.scheduled"
        const val DELIVERED_FILE = "app.dayflow.reminders.delivered"
        const val SIGN_IN_FILE = "app.dayflow.reminders.sign-in"
        const val POSTED = "posted"
    }
}
