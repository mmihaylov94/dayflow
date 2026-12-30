package app.dayflow

import android.content.Context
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
import app.dayflow.sync.SyncScheduler
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.WorkResult
import app.dayflow.sync.workResult
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Instant

private const val TRIGGER = "trigger"

/** Waits for a run of the application's engine. Stopping or replacing this worker ends the waiting, not the run. */
internal class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as DayflowApplication).sync ?: return Result.success()
        val name = inputData.getString(TRIGGER)
        val trigger = SyncTrigger.entries.firstOrNull { it.name == name } ?: SyncTrigger.PERIODIC
        return when (sync.engine.run(trigger).workResult()) {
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

    override fun start() {
        val hourly = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(online)
            .setInputData(workDataOf(TRIGGER to SyncTrigger.PERIODIC.name))
            .addTag(TAG)
            .build()
        works.enqueueUniquePeriodicWork("dayflow-sync-hourly", ExistingPeriodicWorkPolicy.KEEP, hourly)
    }

    override fun afterEdit() = enqueue("dayflow-sync-edit", SyncTrigger.EDIT, EDIT_DELAY_MILLIS)

    override fun retryAt(at: Instant) =
        enqueue("dayflow-sync-retry", SyncTrigger.RETRY, (at - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0))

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
