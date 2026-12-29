package app.dayflow.sync

import kotlin.time.Instant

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

/** What a channel with synchronization gives the app. A logout shuts [engine] down and then cancels [scheduler]'s work. */
class SyncConnection(val engine: SyncEngine, val scheduler: SyncScheduler)
