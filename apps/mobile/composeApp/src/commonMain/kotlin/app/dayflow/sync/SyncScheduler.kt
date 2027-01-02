package app.dayflow.sync

import app.dayflow.backup.DraftFlush
import app.dayflow.backup.UnsavedWork
import app.dayflow.sync.migration.MigrationActions
import app.dayflow.sync.migration.RoomMigrations
import app.dayflow.sync.migration.SyncNotices
import app.dayflow.sync.restore.AccountRestoreActions
import app.dayflow.sync.restore.RoomAccountRestores
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException

/** Asks the platform to run [SyncEngine] later, also when the app is not open. */
interface SyncScheduler {
    /** The device is connected to some network, which says nothing about whether the server can be reached. */
    val hasNetwork: Boolean

    fun start()

    /** After a local change; several edits close together make one run. */
    fun afterEdit()

    /** After a failed run: another one at [at], or once the network is back ([plannedRetry]). */
    fun retryAt(at: Instant)

    fun syncNow()

    /** Returns once no scheduled run is left. */
    suspend fun cancelAll()
}

/** The run after a failed one: [delay] from now, and not before there is a network. */
data class PlannedRetry(val trigger: SyncTrigger, val delay: Duration)

/**
 * The run that [SyncScheduler.retryAt] plans. Without a network the failure says nothing about the server, so the next run does not
 * sit out the engine's wait until [at] but comes as soon as the network is back (AS2). The short delay only keeps a connection
 * that comes and goes from starting one run after another.
 */
fun plannedRetry(at: Instant, now: Instant, hasNetwork: Boolean): PlannedRetry =
    if (hasNetwork) PlannedRetry(SyncTrigger.RETRY, (at - now).coerceAtLeast(Duration.ZERO)) else PlannedRetry(SyncTrigger.RECONNECT, RECONNECT_DELAY)

private val RECONNECT_DELAY = 10.seconds

/** What a platform job reports when the run it waited for has ended. */
enum class WorkResult { SUCCESS, RETRY }

/**
 * The engine has already planned its own retry after a failure, also of an installation that is not bound yet, with its own
 * waiting time. One that is blocked or waits for the user is not helped by another try. Only a run that did not take place is the platform's to repeat.
 */
fun RunOutcome.workResult(): WorkResult = when (this) {
    RunOutcome.COMPLETED, RunOutcome.NOT_BOUND, RunOutcome.OFFLINE, RunOutcome.BLOCKED -> WorkResult.SUCCESS
    RunOutcome.CANCELLED -> WorkResult.RETRY
}

/**
 * What a channel with synchronization gives the app. A logout shuts [engine] down and then cancels [scheduler]'s work.
 * [migration] is what the user does about bringing this device's data into an account, [restore] about replacing the account's
 * data with a backup, and [notices] is what they hear about both.
 */
class SyncConnection internal constructor(
    val engine: SyncEngine,
    val scheduler: SyncScheduler,
    internal val migrations: RoomMigrations,
    internal val restores: RoomAccountRestores,
    val notices: SyncNotices,
    private val unsaved: UnsavedWork,
) {
    val migration: MigrationActions get() = migrations
    val restore: AccountRestoreActions get() = restores

    /** Keeps what is typed in the planner, which nobody may open any more. Only when that is stored may the planner go. */
    suspend fun settleForGate(): DraftFlush = unsaved.settleForGate()

    /** The start of the app: first the files that nothing needs any more, then a run. */
    suspend fun start() {
        for (sweep in listOf(migrations::sweep, restores::sweep)) try {
            sweep()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The next start, or the next migration or restore, removes them.
        }
        engine.run(SyncTrigger.START)
    }
}
