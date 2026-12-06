package app.dayflow.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.util.Log
import app.dayflow.task.ReconcileReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Implemented by the app's `Application` (`DayflowApplication`): the process-wide [ReminderReconciler] that the
 * receivers use. The app module builds it, because the notification icon, strings and the open-task activity live
 * there.
 */
interface ReminderHost {
    val reminderReconciler: ReminderReconciler
}

internal const val REMINDER_LOG_TAG = "DayflowReminders"

/**
 * Runs [block] with the app's reconciler off the main thread while the broadcast stays alive ([BroadcastReceiver.goAsync]).
 * A failure is logged and dropped: the next check (data change, resume, boot, time change or alarm) retries.
 */
internal fun BroadcastReceiver.runWithReconciler(context: Context, block: suspend (ReminderReconciler) -> Unit) {
    val host = context.applicationContext as? ReminderHost ?: return
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
        try {
            block(host.reminderReconciler)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(REMINDER_LOG_TAG, "Reminder check failed", e)
        } finally {
            pending?.finish()
        }
    }
}

/** Runs [reason]'s check; failures are logged and dropped, as in [runWithReconciler]. */
suspend fun ReminderReconciler.reconcileSafely(reason: ReconcileReason) {
    try {
        reconcile(reason)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(REMINDER_LOG_TAG, "Reminder check ($reason) failed", e)
    }
}
