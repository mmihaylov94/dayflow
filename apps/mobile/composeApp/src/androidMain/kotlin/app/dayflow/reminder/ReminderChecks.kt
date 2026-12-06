package app.dayflow.reminder

import android.util.Log
import app.dayflow.task.ReconcileReason
import app.dayflow.task.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.retryWhen

/** A burst of writes within this many milliseconds runs one data-change check. */
const val REMINDER_CHECK_DEBOUNCE_MILLIS: Long = 300

/** After a storage error the candidates are observed again after this many milliseconds. */
const val REMINDER_CHECK_RETRY_MILLIS: Long = 5_000

/**
 * Runs the process's data-driven reminder checks until cancelled: the first emission of [candidates] (the repository's
 * `observeReminderCandidates()`) runs [check] with [ReconcileReason.AppStart], every later one, debounced by
 * [debounceMillis], with [ReconcileReason.DataChanged]. A failing observation is logged and observed again after
 * [retryDelayMillis], so one storage error never ends the checks for the rest of the process (R1-6); the start-up check
 * runs only once.
 */
@OptIn(FlowPreview::class)
suspend fun runReminderChecks(
    candidates: Flow<List<Task>>,
    check: suspend (ReconcileReason) -> Unit,
    debounceMillis: Long = REMINDER_CHECK_DEBOUNCE_MILLIS,
    retryDelayMillis: Long = REMINDER_CHECK_RETRY_MILLIS,
) {
    var started = false
    candidates
        .debounce(debounceMillis)
        .retryWhen { cause, _ ->
            if (cause is CancellationException) return@retryWhen false
            Log.w(REMINDER_LOG_TAG, "Reminder candidates failed; observing again", cause)
            delay(retryDelayMillis)
            true
        }
        .collect {
            val reason = if (started) ReconcileReason.DataChanged else ReconcileReason.AppStart
            started = true
            check(reason)
        }
}
