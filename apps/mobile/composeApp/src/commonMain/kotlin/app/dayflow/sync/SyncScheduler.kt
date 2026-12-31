package app.dayflow.sync

import app.dayflow.sync.migration.MigrationActions
import app.dayflow.sync.migration.RoomMigrations
import app.dayflow.sync.migration.SyncNotices
import app.dayflow.sync.restore.AccountRestoreActions
import app.dayflow.sync.restore.RoomAccountRestores
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException

/** Asks the platform to run [SyncEngine] later, also when the app is not open. */
interface SyncScheduler {
    fun start()

    /** After a local change; several edits close together make one run. */
    fun afterEdit()

    fun retryAt(at: Instant)

    fun syncNow()

    /** Returns once no scheduled run is left. */
    suspend fun cancelAll()
}

/** What a platform job reports when the run it waited for has ended. */
enum class WorkResult { SUCCESS, RETRY }

/**
 * The engine has already planned its own retry after a failure, with its own waiting time, and a blocked or unbound
 * installation is not helped by another try. Only a run that did not take place is the platform's to repeat.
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
) {
    val migration: MigrationActions get() = migrations
    val restore: AccountRestoreActions get() = restores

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
