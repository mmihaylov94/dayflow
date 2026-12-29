package app.dayflow.sync.bootstrap

import app.dayflow.account.AccountSync
import app.dayflow.account.AccountSyncState
import app.dayflow.account.BindingState
import app.dayflow.account.FirstSyncStep
import app.dayflow.account.WaitingChanges
import app.dayflow.account.attempt
import app.dayflow.account.restoredByOperatingSystem
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncBindingRow
import app.dayflow.data.WriteOrigin
import app.dayflow.data.hasUserData
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncEngine
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncScheduler
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.RoomConflictStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update

/** What the binding allows next. [NOT_FRESH]: this device has data of its own, so nothing was bound or changed. */
internal enum class BindingStep { NOT_SIGNED_IN, NOT_FRESH, BOOTSTRAP, READY }

/** Binds the database to the signed-in account. */
internal interface BindingCoordinator {
    /**
     * Decides from the stored state only, so it is safe to repeat: at app start, after a sign-in is stored and first in
     * every engine run.
     */
    suspend fun ensure(session: SyncSession?, email: String?): BindingStep
}

/** What the app shows in place of the planner; only [OPEN] shows the planner itself. */
enum class PlannerGate { LOADING, OPEN, SIGN_IN, PREPARING }

/**
 * [BindingCoordinator] on Room. Every decision is made again inside the transaction that acts on it, so two callers at once,
 * or a write just before, cannot make it wrong. [installationId] is this installation's own, kept outside every backup.
 */
internal class RoomBindingCoordinator(
    private val database: DayflowDatabase,
    epoch: DataEpochCounter,
    private val installationId: suspend () -> String,
) : BindingCoordinator {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.bindingDao()

    override suspend fun ensure(session: SyncSession?, email: String?): BindingStep {
        if (isRestored(binding())) resetRestored(installationId())
        if (session == null) return BindingStep.NOT_SIGNED_IN
        val binding = binding()
        if (binding.state == BindingState.NONE) return begin(session, email)
        if (email != null && email != binding.email && session.accountId == binding.accountId) {
            writer.write(WriteOrigin.REMOTE) { dao.updateEmail(session.accountId, email) }
        }
        return stepOf(binding.state)
    }

    /** Whether the planner may show: this device has data of its own, or the account's has arrived. */
    suspend fun isPlannerReady(): Boolean {
        if (database.hasUserData()) return true
        val binding = binding()
        return binding.state == BindingState.BOUND && !isRestored(binding)
    }

    /**
     * Gives up a first bootstrap, so that any account may sign in. Nothing of an account is on the device yet. A device with
     * user data, or a bound one, stays as it is.
     */
    suspend fun abandon() {
        if (binding().state != BindingState.MIGRATING) return
        writer.write(WriteOrigin.REMOTE) {
            if (binding().state == BindingState.MIGRATING && !database.hasUserData()) clearMetadata()
        }
    }

    private suspend fun begin(session: SyncSession, email: String?): BindingStep = writer.write(WriteOrigin.REMOTE) {
        val state = binding().state
        when {
            state != BindingState.NONE -> stepOf(state)
            database.hasUserData() -> BindingStep.NOT_FRESH
            else -> {
                check(dao.beginBinding(session.accountId, email, session.installationId) == 1) { "The binding was not started" }
                BindingStep.BOOTSTRAP
            }
        }
    }

    /** The operating system put this database onto installation [ownId] (P-90). The planner's data stays. */
    private suspend fun resetRestored(ownId: String) = writer.replace {
        if (restoredByOperatingSystem(binding().state, binding().installationId, ownId)) clearMetadata()
    }

    /** Conflict entries stay: they can hold the only copy of what the user wrote. */
    private suspend fun clearMetadata() {
        dao.deleteAllImages()
        dao.deleteAllEntries()
        dao.deleteAllRowStates()
        database.bootstrapDao().deleteAllTombstones()
        database.bootstrapDao().deleteAllStagedRows()
        database.stageDao().deleteStageMeta()
        dao.deleteReplaceJournal()
        dao.deleteRuntime()
        dao.clearBinding()
    }

    private suspend fun isRestored(binding: SyncBindingRow): Boolean =
        binding.state != BindingState.NONE && restoredByOperatingSystem(binding.state, binding.installationId, installationId())

    private suspend fun binding(): SyncBindingRow =
        database.syncDao().findBinding() ?: SyncBindingRow(BindingState.NONE.id, accountId = null, email = null, installationId = null)

    private val SyncBindingRow.state: BindingState get() = BindingState.of(bindingState)

    private fun stepOf(state: BindingState): BindingStep = if (state == BindingState.BOUND) BindingStep.READY else BindingStep.BOOTSTRAP
}

/** [AccountSync] on [coordinator] and [engine]. [ensure] is [RoomBindingCoordinator.ensure] with the stored session. */
internal class RoomAccountSync(
    private val database: DayflowDatabase,
    private val coordinator: RoomBindingCoordinator,
    private val ensure: suspend () -> BindingStep,
    private val engine: SyncEngine,
    private val scheduler: SyncScheduler,
) : AccountSync {
    private val rechecks = MutableStateFlow(0)
    private val conflicts = RoomConflictStore(database)

    override val state: Flow<AccountSyncState> = run {
        val progress = database.bindingDao().observeProgress().filterNotNull()
        // Looked at when the binding changes or a run ends, not at every edit: deleting the last task never closes the planner.
        val isReady = combine(progress.map { it.bindingState }.distinctUntilChanged(), rechecks) { _, _ -> coordinator.isPlannerReady() }
        combine(progress, isReady, engine.overview) { row, ready, overview ->
            val runtime = SyncRuntime.of(row.runtime)
            val block = SyncBlock.of(runtime.blocked)
            AccountSyncState(
                isPlannerReady = ready,
                isBound = row.bindingState == BindingState.BOUND.id,
                firstSync = firstSyncStep(overview.status, block, runtime),
                items = if (ready) 0 else row.staged,
                // A refusal clears the count of failures. One counted since then shows that another session was tried, so the
                // next refusal is news again.
                isSessionRefused = (block == SyncBlock.AUTH || block == SyncBlock.DELETED) && runtime.attempt == 0,
                overview = overview,
            )
        }.distinctUntilChanged().retryWhen { cause, _ ->
            if (cause is CancellationException) return@retryWhen false
            delay(OBSERVE_AGAIN_MILLIS)
            true
        }
    }

    override suspend fun settle(): Boolean = ensure() == BindingStep.BOOTSTRAP

    override suspend fun run(trigger: SyncTrigger): Boolean {
        val outcome = engine.run(trigger)
        rechecks.update { it + 1 }
        if (outcome == RunOutcome.COMPLETED) return true
        // A fault before anything is bound, or one that could not even be stored, leaves no reason behind.
        val runtime = SyncRuntime.of(attempt { database.syncStateDao().observeOverview().first() }?.runtime)
        return runtime.blocked != null || runtime.attempt > 0
    }

    /** The credentials go last: a step that fails before leaves an account that can be signed out of again. */
    override suspend fun leave(forget: suspend () -> Unit) {
        engine.shutDown {
            scheduler.cancelAll()
            coordinator.abandon()
            forget()
        }
        rechecks.update { it + 1 }
    }

    override suspend fun waiting(): WaitingChanges {
        // Read first, so a change that comes in between is counted and yet newer than this.
        val newest = database.syncStateDao().observeNewestEntry().first() ?: 0
        val open = conflicts.observe().first().filter { it.kind != ConflictKind.NOTICE }
        return WaitingChanges(
            pending = database.syncStateDao().observeOverview().first()?.pending ?: 0,
            conflicts = open.size,
            newestChange = newest,
            conflictIds = open.map { it.id }.toSet(),
        )
    }

    override suspend fun remove(agreed: WaitingChanges?, block: suspend () -> Unit): Boolean {
        val isRemoved = engine.shutDown {
            // Counted once nothing can change it any more.
            if (agreed != null && !waiting().isWithin(agreed)) return@shutDown false
            scheduler.cancelAll()
            block()
            true
        }
        rechecks.update { it + 1 }
        return isRemoved
    }

    private companion object {
        const val OBSERVE_AGAIN_MILLIS = 5_000L
    }
}

/** What the first synchronization shows, from the engine's [status] and what it stored about its last run. */
internal fun firstSyncStep(status: SyncStatus, block: SyncBlock?, runtime: SyncRuntime): FirstSyncStep = when {
    status == SyncStatus.Syncing || status is SyncStatus.ResetRequired && status.isRunning -> FirstSyncStep.WORKING
    block == SyncBlock.UPGRADE -> if (runtime.newer) FirstSyncStep.NEWER else FirstSyncStep.UPGRADE
    block != null -> FirstSyncStep.FAILED
    runtime.attempt == 0 -> FirstSyncStep.WORKING
    // The server answered, so the connection is not the reason.
    runtime.serverErrors > 0 || runtime.timeouts > 0 || runtime.retryAfter > 0 -> FirstSyncStep.FAILED
    else -> FirstSyncStep.OFFLINE
}
