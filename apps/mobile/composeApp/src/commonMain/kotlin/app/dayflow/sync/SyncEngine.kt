package app.dayflow.sync

import app.dayflow.backup.UnsavedWork
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DataSupersededException
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.bootstrap.Bootstrapper
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.migration.Initialization
import app.dayflow.sync.migration.MigrationOutcome
import app.dayflow.sync.migration.MigrationRunner
import app.dayflow.sync.restore.RestoreProgress
import app.dayflow.sync.restore.RestoreRunner
import app.dayflow.sync.pull.RoomPullApplier
import app.dayflow.sync.pull.RoomPullStager
import app.dayflow.sync.push.RoomBatchBuilder
import app.dayflow.sync.push.RoomResultApplier
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why a run was asked for. [RECONNECT]: the network is back after a run that failed without one. */
enum class SyncTrigger { START, FOREGROUND, EDIT, PERIODIC, MANUAL, RETRY, RECONNECT, PROBE, APP_UPDATE }

/**
 * [NOT_BOUND]: there is no session, nobody has said whose this device's data is, or its migration waits for the user. [OFFLINE]:
 * the run failed or has to wait, and a retry is planned. [BLOCKED]: retrying alone will not help, also where the data is
 * another account's. [CANCELLED]: [SyncEngine.shutDown] refused or ended it.
 */
enum class RunOutcome { COMPLETED, NOT_BOUND, OFFLINE, BLOCKED, CANCELLED }

/** Runs synchronization, one run at a time. It never blocks the planner's own reads and writes. */
interface SyncEngine {
    val overview: StateFlow<SyncOverview>

    /**
     * Runs once, or joins a run that already does what [trigger] asks for. The run belongs to the application: a caller that
     * is cancelled only stops waiting. It never throws for a failure. Call it after every change of the stored session too,
     * because [overview] learns of one only from a run.
     */
    suspend fun run(trigger: SyncTrigger): RunOutcome

    /** Refuses new runs, cancels the active one, then runs [block] under the mutex. Runs are accepted again afterwards. */
    suspend fun <R> shutDown(block: suspend () -> R): R
}

/** What must not happen during a run, but needs no end of it: [exclusively] waits for the active run and holds the next one back. */
internal interface SyncLock {
    suspend fun <R> exclusively(block: suspend () -> R): R
}

/** The app around the engine. */
internal class SyncSurroundings(
    /** Runs, the status and the watch for edits live in it, so it must outlive every screen and job. */
    val scope: CoroutineScope,
    val scheduler: SyncScheduler,
    /** Identifies the installed build and is not 0. Another value than the last time is an app update. */
    val appVersion: Long,
    /** Checks the reminders after a commit that changed some. It handles its own failures. */
    val reconcileReminders: suspend () -> Unit,
    /** Hears of an unexpected failure by its type only, because a message could hold planner content. */
    val onFailure: (type: String) -> Unit = {},
)

/**
 * The [SyncEngine] on Room. What follows an answer is decided by [verdictOf] and the functions beside it; what must survive
 * the process is in [SyncParts.runtime]. [bind] says whether the stored state allows a run, first in every one.
 */
internal class RoomSyncEngine(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val parts: SyncParts,
    private val sessions: SessionSource,
    private val bind: suspend (SyncSession?) -> BindingStep,
    private val app: SyncSurroundings,
    private val clock: Clock,
    private val random: () -> Double = Random::nextDouble,
    /** Null where no device data can be migrated. A migration in progress then only waits. */
    private val migration: MigrationRunner? = null,
    /** Begins such a migration, as [app.dayflow.sync.migration.Initializer.begin] does. Null as for [migration]. */
    private val initialize: (suspend (SyncSession) -> Initialization)? = null,
    /** Null where nothing can be restored into the account. A restore in progress then only waits. */
    private val restore: RestoreRunner? = null,
) : SyncEngine, SyncLock {
    private val writer = PlannerWriter(database, epoch)

    /** Held by the one run, or by the block of [shutDown]. */
    private val lock = Mutex()

    /** Guards [runs] and [closing]; held for moments only. */
    private val gate = Mutex()
    private val runs = ArrayList<ActiveRun>()
    private var closing = 0

    private val isRunning = MutableStateFlow(false)
    private val seenSession = MutableStateFlow<SeenSession?>(null)

    // Used under [lock] only.
    private var refusedToken: String? = null
    private var isScheduled = false

    override val overview: StateFlow<SyncOverview> =
        combine(parts.state.observeOverview().observedAgain(), isRunning, seenSession, ::overviewOf)
            .stateIn(app.scope, SharingStarted.Eagerly, SyncOverview(SyncStatus.NotSignedIn, null, 0, 0))

    init {
        app.scope.launch {
            var newest: Long? = null
            // The first value is what waited before; the run at the start takes care of it.
            parts.state.observeNewestEntry().distinctUntilChanged().observedAgain().collect { seq ->
                val before = newest
                newest = maxOf(seq ?: 0, before ?: 0)
                if (before != null && seq != null && seq > before) app.scheduler.afterEdit()
            }
        }
    }

    /** One storage error does not end an observation for the rest of the process. */
    private fun <T> Flow<T>.observedAgain(): Flow<T> = retryWhen { cause, _ ->
        if (cause is CancellationException) return@retryWhen false
        delay(OBSERVE_AGAIN_MILLIS)
        true
    }

    /** [hasStarted] once it was allowed to send. */
    private class ActiveRun(val trigger: SyncTrigger, val hasStarted: StateFlow<Boolean>, val job: Deferred<RunOutcome>) {
        /** Whether waiting for this run is as good as a run by [other]. */
        fun covers(other: SyncTrigger): Boolean =
            reach(trigger) >= reach(other) || hasStarted.value && reach(other) <= reach(SyncTrigger.FOREGROUND)

        /** The higher, the more a run may try that others must leave ([SyncRuntime.refusal], [SyncRuntime.retriesParked]). */
        private fun reach(trigger: SyncTrigger): Int = when (trigger) {
            SyncTrigger.EDIT, SyncTrigger.PERIODIC, SyncTrigger.RETRY -> 0
            SyncTrigger.RECONNECT -> 1
            SyncTrigger.START, SyncTrigger.FOREGROUND -> 2
            SyncTrigger.PROBE -> 3
            SyncTrigger.APP_UPDATE -> 4
            SyncTrigger.MANUAL -> 5
        }
    }

    override suspend fun run(trigger: SyncTrigger): RunOutcome {
        val run = gate.withLock {
            if (closing > 0) return RunOutcome.CANCELLED
            runs.removeAll { !it.job.isActive }
            runs.firstOrNull { it.covers(trigger) } ?: start(trigger).also { runs += it }
        }
        return try {
            run.job.await()
        } catch (_: CancellationException) {
            // The caller's own cancellation ends it here; otherwise the run was cancelled.
            currentCoroutineContext().ensureActive()
            RunOutcome.CANCELLED
        }
    }

    private fun start(trigger: SyncTrigger): ActiveRun {
        val hasStarted = MutableStateFlow(false)
        return ActiveRun(trigger, hasStarted, app.scope.async { lock.withLock { runLocked(trigger, hasStarted) } })
    }

    override suspend fun <R> shutDown(block: suspend () -> R): R {
        val active = gate.withLock {
            closing++
            runs.toList()
        }
        try {
            active.forEach { it.job.cancelAndJoin() }
            return lock.withLock {
                // Whoever signs in next starts anew.
                refusedToken = null
                isScheduled = false
                block()
            }
        } finally {
            withContext(NonCancellable) { gate.withLock { closing-- } }
        }
    }

    override suspend fun <R> exclusively(block: suspend () -> R): R = lock.withLock { block() }

    private suspend fun runLocked(trigger: SyncTrigger, hasStarted: MutableStateFlow<Boolean>): RunOutcome = try {
        synchronize(trigger, hasStarted)
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        failUnexpectedly(e)
    } catch (e: Exception) {
        failUnexpectedly(e)
    } finally {
        isRunning.value = false
    }

    private suspend fun synchronize(trigger: SyncTrigger, hasStarted: MutableStateFlow<Boolean>): RunOutcome {
        val session = sessions.current()
        val step = bind(session)
        seenSession.value = SeenSession(session?.accountId)
        // Before anything is scheduled, looked up or sent: whose the data is.
        if (session == null || step == BindingStep.NOT_SIGNED_IN || step == BindingStep.QUESTION) return RunOutcome.NOT_BOUND
        if (step == BindingStep.FOREIGN) return RunOutcome.BLOCKED
        val isOwn = step == BindingStep.INITIALIZE || step == BindingStep.MIGRATE
        if (isOwn && migration == null || step == BindingStep.INITIALIZE && initialize == null) return RunOutcome.NOT_BOUND
        // Nothing is sent for an account that this database does not belong to.
        if (step != BindingStep.INITIALIZE && database.syncDao().findBinding()?.accountId != session.accountId) return RunOutcome.BLOCKED

        // Also before a refusal: a blocked protocol is looked at again by the periodic run. And before the first look at the
        // account, so that a device whose data is not there yet tries again without an open app.
        if (!isScheduled) {
            app.scheduler.start()
            isScheduled = true
        }
        val stored = parts.runtime.read()
        stored.refusal(trigger, session.token == refusedToken, app.appVersion, now())?.let { refused ->
            // The clock may have been a little behind the platform's timer, or the network is back before the server's Retry-After
            // is over. The planned retry is used up, so plan it again.
            if (refused == RunOutcome.OFFLINE && (trigger == SyncTrigger.RETRY || trigger == SyncTrigger.RECONNECT)) planRetry(stored)
            return refused
        }
        // Nothing is sent or fetched while one is in progress: the restore decides what of it still counts.
        val isRestoring = database.replaceJournalDao().exists()
        if (isRestoring && restore == null) return RunOutcome.NOT_BOUND
        isRunning.value = true
        hasStarted.value = true
        if (isRestoring) restore(checkNotNull(restore), session)?.let { return it }
        if (step == BindingStep.INITIALIZE) begin(checkNotNull(initialize), session)?.let { return it }
        if (isOwn) migrate(checkNotNull(migration), session)?.let { return it }
        val first = when {
            step == BindingStep.BOOTSTRAP -> BootstrapReason.FIRST
            // A restore has brought the whole account.
            (if (isRestoring) parts.runtime.read() else stored).reset -> BootstrapReason.RESET
            else -> null
        }
        return exchange(session, first, stored.retriesParked(trigger, app.appVersion, now()))
    }

    /** Works on the restore in progress. Null when it has ended and the run goes on. */
    private suspend fun restore(restore: RestoreRunner, session: SyncSession): RunOutcome? =
        when (val outcome = restore.run(session)) {
            RestoreProgress.Ended -> null
            // The user has to look at the last result first.
            RestoreProgress.Waiting, RestoreProgress.Unsaved -> retry(Verdict.Retry(SyncFailure.LOCAL))
            RestoreProgress.WrongAccount -> stop(SyncBlock.ACCOUNT, session)
            is RestoreProgress.Failed -> onRefused(outcome.reply, session)
        }

    /** After an answer that ended an upload or a download of the whole planner before it was done. */
    private suspend fun onRefused(reply: SyncReply<Nothing>, session: SyncSession): RunOutcome = when (val verdict = verdictOf(reply, isPush = false)) {
        is Verdict.Retry -> retry(verdict)
        // Whoever sent the upload has decided already what its refusal means. Anything else of that kind is a fault that passes.
        is Verdict.Stop -> if (verdict.block == SyncBlock.INVALID) retry(Verdict.Retry(SyncFailure.SERVER)) else stop(verdict.block, session, verdict.isNewer)
        Verdict.Reset, is Verdict.Smaller -> retry(Verdict.Retry(SyncFailure.SERVER))
    }

    /** Prepares this device's data for its account. Null when the run goes on with the migration. */
    private suspend fun begin(initialize: suspend (SyncSession) -> Initialization, session: SyncSession): RunOutcome? = when (val outcome = initialize(session)) {
        Initialization.Begun -> null
        Initialization.Stopped -> RunOutcome.BLOCKED
        Initialization.LocalFailure -> retry(Verdict.Retry(SyncFailure.LOCAL))
        is Initialization.Refused -> onRefused(outcome.reply, session)
    }

    /** Works on the migration of this device's data. Null when the device belongs to the account now and the run goes on. */
    private suspend fun migrate(migration: MigrationRunner, session: SyncSession): RunOutcome? {
        var restarts = 0
        while (true) {
            val outcome = try {
                withContext(DataEpoch(epoch.value.value)) { migration.run(session) }
            } catch (e: DataSupersededException) {
                if (++restarts > MAX_REPEATS) throw e
                continue
            }
            return when (outcome) {
                is MigrationOutcome.Bound -> null.also { if (outcome.remindersChanged) app.reconcileReminders() }
                MigrationOutcome.Waiting -> RunOutcome.NOT_BOUND
                MigrationOutcome.Unsaved, MigrationOutcome.GivenUp -> retry(Verdict.Retry(SyncFailure.LOCAL))
                MigrationOutcome.WrongAccount -> stop(SyncBlock.ACCOUNT, session)
                is MigrationOutcome.Failed -> onRefused(outcome.reply, session)
            }
        }
    }

    /** Alternates between bootstraps, of which [first] is one that is due, and cycles until a cycle ends well. */
    private suspend fun exchange(session: SyncSession, first: BootstrapReason?, retriesParked: Boolean): RunOutcome {
        val run = SyncRun(parts, session, retriesParked, app.reconcileReminders)
        var due = first
        var bootstraps = 0
        var restarts = 0
        while (true) {
            val reason = due
            val halt = try {
                withContext(DataEpoch(epoch.value.value)) { if (reason != null) run.bootstrap(reason) else run.cycle() }
            } catch (e: DataSupersededException) {
                // The data was replaced under the step, which wrote nothing. It starts again on the new data.
                if (++restarts > MAX_REPEATS) throw e
                continue
            }
            // Outside the epoch of the step: a bootstrap has advanced it.
            run.finishReminders()
            val verdict = (halt as? Halt.Refused)?.verdict
            when {
                halt == null && reason == null -> return complete(retriesParked)
                halt == null -> {
                    if (parts.runtime.read().reset) parts.runtime.update { it.copy(reset = false) }
                    due = null
                }
                halt == Halt.WrongAccount -> return stop(SyncBlock.ACCOUNT, session)
                verdict is Verdict.Stop -> return stop(verdict.block, session, verdict.isNewer)
                verdict is Verdict.Retry -> return retry(verdict)
                else -> {
                    val asked = (halt as? Halt.Bootstrap)?.reason ?: BootstrapReason.RESET
                    // Kept until it is done, also across a restart; the count of timeouts belonged to the released batch.
                    if (asked == BootstrapReason.RESET) parts.runtime.update { it.copy(reset = true, timeouts = 0) }
                    // Requests that do not end are a fault somewhere, and must not become a loop.
                    if (++bootstraps > MAX_REPEATS) return retry(Verdict.Retry(SyncFailure.SERVER))
                    due = if (reason == BootstrapReason.FIRST) reason else asked
                }
            }
        }
    }

    private suspend fun complete(retriedParked: Boolean): RunOutcome {
        val hasParked = parts.conflicts.parkedTxSeqs().isNotEmpty()
        val now = now()
        writer.write(WriteOrigin.REMOTE) {
            parts.state.recordSync(now)
            parts.runtime.update { it.afterRun(now, app.appVersion, hasParked, retriedParked) }
        }
        return RunOutcome.COMPLETED
    }

    private suspend fun stop(block: SyncBlock, session: SyncSession, isNewer: Boolean = false): RunOutcome {
        if (block == SyncBlock.AUTH || block == SyncBlock.DELETED) refusedToken = session.token
        parts.runtime.update { it.afterStop(block, now(), app.appVersion, isNewer) }
        return RunOutcome.BLOCKED
    }

    private suspend fun retry(verdict: Verdict.Retry): RunOutcome {
        val isOffline = verdict.failure == SyncFailure.NO_ANSWER && !app.scheduler.hasNetwork
        parts.runtime.update { it.afterFailure(verdict, now(), random(), isOffline) }
        planRetry(parts.runtime.read())
        return RunOutcome.OFFLINE
    }

    private fun planRetry(runtime: SyncRuntime) = app.scheduler.retryAt(Instant.fromEpochMilliseconds(runtime.notBefore))

    /** A fault of this device. Every transaction was rolled back or is complete, so the next run can go on from there, bound or not. */
    private suspend fun failUnexpectedly(cause: Exception): RunOutcome {
        app.onFailure(cause::class.simpleName.orEmpty())
        return try {
            retry(Verdict.Retry(SyncFailure.LOCAL))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not even this can be stored. The hourly run tries again.
            app.onFailure(e::class.simpleName.orEmpty())
            RunOutcome.OFFLINE
        }
    }

    private fun now(): Long = clock.now().toEpochMilliseconds()

    private companion object {
        const val OBSERVE_AGAIN_MILLIS = 5_000L

        /** Bootstraps after the one that was due, and steps repeated on replaced data, in one run. */
        const val MAX_REPEATS = 3
    }
}

/** The production parts on [database]. Tests replace [bootstrapper] or [api], and have no [unsaved] work where they have no screens. */
internal fun syncParts(
    database: DayflowDatabase,
    epoch: DataEpochCounter,
    clock: Clock,
    api: SyncApi,
    bootstrapper: Bootstrapper? = null,
    unsaved: UnsavedWork? = null,
): SyncParts {
    val writer = PlannerWriter(database, epoch)
    val conflicts = RoomConflictStore(database)
    val rows = RoomServerRowWriter(database, conflicts, clock)
    val runtime = RoomSyncRuntimeStore(database, epoch)
    return SyncParts(
        api = api,
        batches = RoomBatchBuilder(database, writer, conflicts, clock),
        results = RoomResultApplier(database, writer, rows, conflicts, runtime, clock),
        stager = RoomPullStager(database, epoch, api),
        applier = RoomPullApplier(database, epoch, rows, runtime, clock),
        bootstrapper = bootstrapper ?: RoomBootstrapper(database, epoch, api, rows, conflicts, runtime, clock, unsaved = unsaved),
        conflicts = conflicts,
        runtime = runtime,
        state = database.syncStateDao(),
    )
}
