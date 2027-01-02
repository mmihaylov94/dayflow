package app.dayflow

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import app.dayflow.data.DayflowStorage
import app.dayflow.data.createConflictResolver
import app.dayflow.data.createSyncConnection
import app.dayflow.reminder.reconcileSafely
import app.dayflow.sync.SyncConnection
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.task.ReconcileReason
import io.ktor.client.engine.android.Android
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val LOG_TAG = "DayflowSync"

/**
 * Dayflow's synchronization: the shared engine over the same HTTP engine as the accounts, and WorkManager for the
 * runs without an open app. It runs when the process starts and whenever the app returns to the foreground. The first run with
 * a session binds an installation without data of its own and gives it work. One that is not bound gets none and sends nothing.
 *
 * Call it once, before the first activity starts.
 */
internal fun createSync(application: DayflowApplication, storage: () -> DayflowStorage): SyncConnection? {
    val config = application.buildChannelConfig
    val backend = config.backendBaseUrl?.takeIf { config.accountsEnabled } ?: return null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val scheduler = WorkManagerSyncScheduler(application)
    val sync = createSyncConnection(
        context = application,
        storage = storage(),
        engine = Android.create(),
        baseUrl = backend,
        credentials = credentialStore(application),
        scheduler = scheduler,
        appVersion = installedAt(application),
        scope = scope,
        reconcileReminders = { application.reminderReconciler.reconcileSafely(ReconcileReason.DataChanged) },
        // The type only: a message could hold planner content.
        onFailure = { type -> Log.w(LOG_TAG, "A run failed unexpectedly: $type") },
        platform = application.backupPlatform,
        coordinator = application.restoreCoordinator,
    )
    application.registerActivityLifecycleCallbacks(
        ForegroundWatch {
            application.accounts?.retryReading()
            scope.launch { sync.engine.run(SyncTrigger.FOREGROUND) }
        },
    )
    scope.launch { sync.start() }
    return sync
}

/** Carries out the choices about sync conflicts, where the channel synchronizes. */
internal fun createConflicts(application: DayflowApplication, storage: () -> DayflowStorage): ConflictResolver? =
    if (application.sync == null) null else createConflictResolver(storage())

/** When this build was installed or updated. Unlike the version code, it differs for every dev build. */
private fun installedAt(application: Application): Long {
    @Suppress("DEPRECATION") // Its replacement needs API 33.
    return application.packageManager.getPackageInfo(application.packageName, 0).lastUpdateTime
}

/** Calls [onForeground] when the first activity starts, but not when one only takes the place of another, as on a rotation. */
private class ForegroundWatch(private val onForeground: () -> Unit) : Application.ActivityLifecycleCallbacks {
    private var started = 0
    private var isReplacing = false

    override fun onActivityStarted(activity: Activity) {
        if (started++ == 0 && !isReplacing) onForeground()
        isReplacing = false
    }

    override fun onActivityStopped(activity: Activity) {
        started--
        isReplacing = activity.isChangingConfigurations
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
