package app.dayflow.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.dayflow.planner.AndroidTaskDateFormat
import app.dayflow.planner.formatPlannedLabel
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import java.util.Locale
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/**
 * Posts and cancels reminder notifications on the "Reminders" channel (high importance). Each notification is tagged
 * with its task ID, so posting again for a task replaces rather than adds. The app module supplies the resources and
 * the intent that opens a task ([openTaskIntent]: `MainActivity` with `dayflow://task/{id}`), and for the one notification
 * that is not about a task its [signInTitle] and the intent that only opens the app ([openAppIntent]).
 *
 * Without notification permission or with notifications turned off, the system drops the post; that is not an error.
 */
class ReminderNotifications(
    private val context: Context,
    private val smallIcon: Int,
    private val channelName: String,
    private val channelDescription: String,
    private val openTaskIntent: (TaskId) -> Intent,
    private val signInTitle: String,
    private val openAppIntent: () -> Intent,
) {
    private val notificationManager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    /** Creates or updates the channel; the user's own channel settings are kept by the system. */
    fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL_ID, channelName, NotificationManager.IMPORTANCE_HIGH)
        channel.description = channelDescription
        notificationManager.createNotificationChannel(channel)
    }

    /**
     * Posts [task]'s reminder. Title: the task title. Text: its planned label relative to [today] when it has a planned
     * day, with its planned time when set (B18: "Planned today · 09:00", "Planned Fri 11 Dec", "Past planned day · 4
     * Dec"), the date in the configuration's current locale (F001 FU3) and the time on the device's 12- or 24-hour clock;
     * otherwise [categoryName], the category's current catalog name (AC-CS51). A null [categoryName] (the category is not
     * in the catalog) posts a title-only notification with no text (agent default). [shownAt] is the reminder time shown
     * on the notification.
     */
    fun post(task: Task, categoryName: String?, today: LocalDate, shownAt: Instant) {
        ensureChannel()
        val content = PendingIntent.getActivity(
            context,
            0,
            openTaskIntent(task.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val is24Hour = android.text.format.DateFormat.is24HourFormat(context)
        val text = task.dueDate?.let {
            formatPlannedLabel(it, task.plannedTime, today, completed = false, AndroidTaskDateFormat(currentLocale()), is24Hour)
        } ?: categoryName
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(task.title)
            .apply { if (text != null) setContentText(text) }
            .setCategory(Notification.CATEGORY_REMINDER)
            .setWhen(shownAt.toEpochMilliseconds())
            .setShowWhen(true)
            .setContentIntent(content)
            .setAutoCancel(true)
            .build()
        try {
            notificationManager.notify(task.id.value, NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Notification permission missing: the reminder is simply not shown.
        }
    }

    /**
     * Says that reminders are paused until the user signs in again. It names no task and no account. Returns false when it
     * cannot show.
     */
    fun postSignIn(): Boolean {
        ensureChannel()
        val channel = notificationManager.getNotificationChannel(CHANNEL_ID)
        if (!notificationManager.areNotificationsEnabled() || channel?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val content = PendingIntent.getActivity(context, 0, openAppIntent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(signInTitle)
            .setContentIntent(content)
            .setAutoCancel(true)
            .build()
        return try {
            notificationManager.notify(SIGN_IN_TAG, SIGN_IN_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancelSignIn() = notificationManager.cancel(SIGN_IN_TAG, SIGN_IN_ID)

    /** Read at each post, so a locale change applies to the next notification. */
    private fun currentLocale(): Locale = context.resources.configuration.locales[0]

    fun cancel(taskId: TaskId) = notificationManager.cancel(taskId.value, NOTIFICATION_ID)

    /** This app shows nothing but reminders. */
    fun cancelAll() = notificationManager.cancelAll()

    /** Tasks whose reminder notification is showing. */
    fun showingTaskIds(): Set<TaskId> =
        notificationManager.activeNotifications
            .filter { it.id == NOTIFICATION_ID && it.tag != null && it.notification.channelId == CHANNEL_ID }
            .mapTo(mutableSetOf()) { TaskId(it.tag) }

    companion object {
        const val CHANNEL_ID = "reminders"

        /** Every reminder uses this ID; the tag (task ID) tells them apart. */
        const val NOTIFICATION_ID = 1

        /** Of the one notification that asks to sign in again. */
        const val SIGN_IN_TAG = "sign-in"
        const val SIGN_IN_ID = 2
    }
}
