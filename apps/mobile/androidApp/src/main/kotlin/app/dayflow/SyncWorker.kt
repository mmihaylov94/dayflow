package app.dayflow

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import app.dayflow.reminder.reconcileSafely
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncScheduler
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.WorkResult
import app.dayflow.sync.plannedRetry
import app.dayflow.sync.workResult
import app.dayflow.task.ReconcileReason
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TRIGGER = "trigger"

/**
 * Waits for a run of the application's engine. Stopping or replacing this worker ends the waiting, not the run. A session that
 * the server refused ends here too, without an open app: then the reminders pause, and one notification says so.
 */
internal class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val application = applicationContext as DayflowApplication
        val sync = application.sync ?: return Result.success()
        val name = inputData.getString(TRIGGER)
        val trigger = SyncTrigger.entries.firstOrNull { it.name == name } ?: SyncTrigger.PERIODIC
        val outcome = sync.engine.run(trigger)
        if (outcome == RunOutcome.BLOCKED) {
            // The accounts belong to the main thread.
            withContext(Dispatchers.Main) { application.accounts?.confirmSession() }
            application.reminderReconciler.reconcileSafely(ReconcileReason.DataChanged)
        }
        return when (outcome.workResult()) {
            WorkResult.SUCCESS -> Result.success()
            WorkResult.RETRY -> Result.retry()
        }
    }
}

/**
 * [SyncScheduler] on WorkManager. Every work needs a network and has a unique name, so there is at most one of each kind: a
 * new edit restarts the wait after the last one, and a later retry takes the place of an earlier one.
 */
internal class WorkManagerSyncScheduler(context: Context) : SyncScheduler {
    private val appContext = context.applicationContext
    private val works: WorkManager get() = WorkManager.getInstance(appContext)
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override val hasNetwork: Boolean
        get() = appContext.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    override fun start() {
        val hourly = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(online)
            .setInputData(workDataOf(TRIGGER to SyncTrigger.PERIODIC.name))
            .addTag(TAG)
            .build()
        works.enqueueUniquePeriodicWork("dayflow-sync-hourly", ExistingPeriodicWorkPolicy.KEEP, hourly)
    }

    override fun afterEdit() = enqueue("dayflow-sync-edit", SyncTrigger.EDIT, EDIT_DELAY_MILLIS)

    override fun retryAt(at: Instant) {
        val retry = plannedRetry(at, Clock.System.now(), hasNetwork)
        enqueue("dayflow-sync-retry", retry.trigger, retry.delay.inWholeMilliseconds)
    }

    override fun syncNow() = enqueue("dayflow-sync-now", SyncTrigger.MANUAL, delayMillis = 0)

    override suspend fun cancelAll() {
        works.cancelAllWorkByTag(TAG).await()
    }

    private fun enqueue(name: String, trigger: SyncTrigger, delayMillis: Long) {
        val once = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(online)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(TRIGGER to trigger.name))
            .addTag(TAG)
            .build()
        works.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, once)
    }

    private companion object {
        const val TAG = "dayflow-sync"
        const val EDIT_DELAY_MILLIS = 10_000L
    }
}
