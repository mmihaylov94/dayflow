package app.dayflow.reminder

import androidx.compose.runtime.Composable

/** Whether the app may post notifications. [NotRequested]: never asked yet (Android 13+ only). */
enum class NotificationAccess { Allowed, Denied, NotRequested }

/**
 * What shared code knows about the platform's reminder access, and the platform actions it can start. The platform
 * host builds it (Android: `MainActivity`); shared code decides when to call the actions and which notices to show.
 *
 * - [exactTiming]: alarms fire at the exact minute; without it a reminder may arrive up to about an hour late.
 * - [requestNotifications] asks the system once; the system decides whether to show the request.
 * - [openNotificationSettings] and [openExactAlarmSettings] open the matching system settings.
 *
 * The 24-hour clock setting is not here (C-11); the planner's time format reads it.
 */
class ReminderAccessController(
    val notifications: NotificationAccess,
    val exactTiming: Boolean,
    val requestNotifications: () -> Unit,
    val openNotificationSettings: () -> Unit,
    val openExactAlarmSettings: () -> Unit,
)

/** Supplies the current [ReminderAccessController] to shared code; recomposes when the platform state changes. */
typealias PlatformReminderAccess = @Composable () -> ReminderAccessController

/**
 * For hosts without platform reminder support (tests, the acceptance harness): reports access allowed and exact, so no
 * notice shows, and every action does nothing.
 */
val NoReminderAccess: ReminderAccessController = ReminderAccessController(
    notifications = NotificationAccess.Allowed,
    exactTiming = true,
    requestNotifications = {},
    openNotificationSettings = {},
    openExactAlarmSettings = {},
)
