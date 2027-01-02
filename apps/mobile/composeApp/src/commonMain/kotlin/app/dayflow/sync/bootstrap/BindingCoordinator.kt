package app.dayflow.sync.bootstrap

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.account.AccountSync
import app.dayflow.account.AccountSyncState
import app.dayflow.account.BindingState
import app.dayflow.account.FirstSyncStep
import app.dayflow.account.LeaveOutcome
import app.dayflow.account.PlannerAccess
import app.dayflow.account.SetupExit
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WRITES_LIMIT
import app.dayflow.account.WaitingChanges
import app.dayflow.account.attempt
import app.dayflow.account.restoredByOperatingSystem
import app.dayflow.account.waitingChanges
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
import app.dayflow.sync.migration.CancelCause
import app.dayflow.sync.migration.MigrationMode
import app.dayflow.sync.migration.MigrationStore
import app.dayflow.sync.migration.OwnerAnswer
import app.dayflow.sync.migration.RoomMigrations
import app.dayflow.sync.migration.RoomSyncNotices
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.migration.SetupRecord
import app.dayflow.sync.migration.SetupStore
import app.dayflow.sync.migration.StoredMigration
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.RoomAccountRestores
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

/**
 * What a run has to do for the session. [FOREIGN]: this device belongs to another account, or its data does. [QUESTION]: nobody
 * has said whose the data is, so nothing of it is sent or replaced. [INITIALIZE]: the data is this account's and has to be
 * brought there, or the user wants only the account's. [BOOTSTRAP]: a device without data takes the account's over. [MIGRATE]:
 * this device's data is on its way. [READY]: bound.
 */
internal enum class BindingStep { NOT_SIGNED_IN, FOREIGN, QUESTION, INITIALIZE, BOOTSTRAP, MIGRATE, READY }

/**
 * What is stored about this device for one session ([RoomBindingCoordinator.standing]). [setup] is the account's own, with nothing
 * in it without a session. [opensForOwner]: a session of [dataOwner] would open the planner.
 */
internal class Standing(
    val step: BindingStep,
    val access: PlannerAccess,
    val isBound: Boolean,
    val hasUnclaimedData: Boolean,
    val dataOwner: String?,
    val opensForOwner: Boolean,
    val setup: SetupRecord?,
)

/** Binds the database to the signed-in account. */
internal interface BindingCoordinator {
    /**
     * Decides from the stored state only, so it is safe to repeat: at app start, after a sign-in is stored and first in
     * every engine run.
     */
    suspend fun ensure(session: SyncSession?, email: String?): BindingStep
}

/**
 * What the app shows in place of the planner; only [OPEN] shows the planner itself. [LOADING]: nobody knows yet who may see it.
 * [PREPARING]: the account's planner is on its way here. [QUESTION]: whose the tasks on this device are. [FOREIGN]: they are
 * another account's.
 */
enum class PlannerGate { LOADING, OPEN, SIGN_IN, PREPARING, QUESTION, FOREIGN }

/**
 * [BindingCoordinator] on Room. Every decision is made again inside the transaction that acts on it, so two callers at once,
 * or a write just before, cannot make it wrong. [installationId] is this installation's own, kept outside every backup.
 */
internal class RoomBindingCoordinator(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val installationId: suspend () -> String,
) : BindingCoordinator {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.bindingDao()
    private val migrations = MigrationStore(database, epoch)
    private val setups = SetupStore(database, epoch)
    private val notices = RoomSyncNotices(database, epoch)

    /** The stored state that decides, read together. A binding that another installation made counts as none. */
    private inner class Facts(
        val binding: SyncBindingRow,
        val isRestored: Boolean,
        val migration: StoredMigration?,
        val hasData: Boolean,
        private val storedOwner: String?,
    ) {
        val state: BindingState = if (isRestored) BindingState.NONE else binding.state

        /** The account of the binding, otherwise the stored one. */
        val owner: String? = binding.accountId.takeIf { binding.state != BindingState.NONE } ?: storedOwner

        suspend fun stepFor(accountId: String): BindingStep {
            if (state != BindingState.NONE) return when {
                owner != accountId -> BindingStep.FOREIGN
                state == BindingState.BOUND -> BindingStep.READY
                migration == null -> BindingStep.BOOTSTRAP
                migration.isWaiting -> BindingStep.QUESTION
                else -> BindingStep.MIGRATE
            }
            if (!hasData) return BindingStep.BOOTSTRAP
            if (owner != null && owner != accountId) return BindingStep.FOREIGN
            val setup = setups.find(accountId)
            return when {
                setup.choice == OwnerAnswer.ACCOUNT_ONLY -> BindingStep.INITIALIZE
                owner == null || setup.ask -> BindingStep.QUESTION
                else -> BindingStep.INITIALIZE
            }
        }

        /** The planner was [accountId]'s, which has emptied it before anything of it went into the account. Nobody has to wait for that. */
        suspend fun isEmptiedBy(accountId: String): Boolean =
            !hasData && storedOwner == accountId && setups.find(accountId).let { !it.ask && it.choice != OwnerAnswer.ACCOUNT_ONLY }

        /** The question is open, or will be once the server has ended a cancelled upload. */
        suspend fun isAsking(): Boolean {
            if (migration != null) return migration.isWaiting || migration.record == null || migration.record.cancel == CancelCause.USER
            return owner?.let { setups.find(it).ask } == true
        }
    }

    /** Inside the caller's transaction. [ownId] as [ownId] gives it. */
    private suspend fun facts(ownId: String?): Facts {
        val binding = binding()
        val isRestored = ownId != null && restoredByOperatingSystem(binding.state, binding.installationId, ownId)
        return Facts(binding, isRestored, migrations.active(), database.hasUserData(), setups.owner())
    }

    /** This installation's ID, or null while nothing is bound: asking creates one, and then nothing depends on it. */
    private suspend fun ownId(): String? = if (binding().state == BindingState.NONE) null else installationId()

    override suspend fun ensure(session: SyncSession?, email: String?): BindingStep {
        val ownId = resetIfRestored()
        if (session == null) return BindingStep.NOT_SIGNED_IN
        val (facts, step) = read { facts(ownId).let { it to it.stepFor(session.accountId) } }
        // Only a device without data is bound here. Everything else first needs what goes into the account.
        if (facts.state == BindingState.NONE) return if (step == BindingStep.BOOTSTRAP) begin(session, email, ownId) else step
        if (email != null && email != facts.binding.email && session.accountId == facts.binding.accountId) {
            writer.write(WriteOrigin.REMOTE) { dao.updateEmail(session.accountId, email) }
        }
        return step
    }

    private suspend fun <R> read(block: suspend () -> R): R = database.useReaderConnection { it.deferredTransaction { block() } }

    /** What is stored about this device for [session]. It changes nothing, also where [ensure] would. */
    suspend fun standing(session: SyncSession?): Standing {
        val ownId = ownId()
        return read {
            val facts = facts(ownId)
            Standing(
                step = session?.let { facts.stepFor(it.accountId) } ?: BindingStep.NOT_SIGNED_IN,
                access = accessOf(facts, session?.accountId),
                isBound = facts.state == BindingState.BOUND,
                hasUnclaimedData = facts.state == BindingState.NONE && facts.hasData && facts.owner == null,
                dataOwner = facts.owner,
                opensForOwner = facts.owner?.let { accessOf(facts, it) } == PlannerAccess.READY,
                setup = session?.let { setups.find(it.accountId) },
            )
        }
    }

    /** For the account [accountId], or for the binding's own without a session. */
    private suspend fun accessOf(facts: Facts, accountId: String?): PlannerAccess {
        if (accountId == null && facts.state == BindingState.NONE) return when {
            !facts.hasData -> PlannerAccess.UNKNOWN
            facts.owner == null -> PlannerAccess.QUESTION
            else -> PlannerAccess.FOREIGN
        }
        val account = accountId ?: facts.owner ?: return PlannerAccess.UNKNOWN
        return when (facts.stepFor(account)) {
            BindingStep.READY -> PlannerAccess.READY
            BindingStep.FOREIGN -> PlannerAccess.FOREIGN
            BindingStep.QUESTION -> PlannerAccess.QUESTION
            // Also when the user deletes the last task meanwhile: the planner stays open.
            BindingStep.MIGRATE -> if (facts.migration?.mode == MigrationMode.ACCOUNT) PlannerAccess.DOWNLOADING else PlannerAccess.READY
            BindingStep.INITIALIZE -> if (setups.find(account).choice == OwnerAnswer.ACCOUNT_ONLY) PlannerAccess.DOWNLOADING else PlannerAccess.READY
            BindingStep.BOOTSTRAP -> if (facts.hasData || facts.isEmptiedBy(account)) PlannerAccess.READY else PlannerAccess.DOWNLOADING
            BindingStep.NOT_SIGNED_IN -> PlannerAccess.UNKNOWN
        }
    }

    /**
     * Binds a device with data of its own, for a migration into the account that the data belongs to. [prepare] runs in the same
     * transaction, just before every change is captured, and stores the migration's state; when it throws, nothing has changed.
     */
    suspend fun beginMigration(session: SyncSession, email: String?, prepare: suspend () -> Unit): BindingStep {
        return begin(session, email, resetIfRestored(), prepare)
    }

    /** The user has signed in to [session] after reading that this device's data joins that account. An owner or an open question stays. */
    suspend fun agree(session: SyncSession) {
        val ownId = ownId()
        writer.write(WriteOrigin.REMOTE) {
            val facts = facts(ownId)
            val isUnclaimed = facts.state == BindingState.NONE && facts.hasData && facts.owner == null
            if (isUnclaimed && !setups.find(session.accountId).let { it.ask || it.choice != null }) setups.putOwner(session.accountId)
        }
    }

    /** Stores the [answer] to the open question, in one transaction. False when there is no such question any more. */
    suspend fun answer(session: SyncSession, answer: OwnerAnswer): Boolean {
        val ownId = ownId()
        return writer.write(WriteOrigin.REMOTE) {
            val facts = facts(ownId)
            if (facts.stepFor(session.accountId) != BindingStep.QUESTION) return@write false
            val mode = when {
                answer == OwnerAnswer.ACCOUNT_ONLY -> MigrationMode.ACCOUNT
                setups.find(session.accountId).notEmpty -> MigrationMode.MERGE
                else -> MigrationMode.INITIAL
            }
            setups.settle(session.accountId, mode)
            // The files are still those of the first time, and every later change is in the outbox.
            facts.migration?.record?.let { migrations.put(it.copy(step = mode.firstStep, mode = mode, reason = null), uploadId = null) }
            true
        }
    }

    /** What has to end before this device leaves its account. */
    suspend fun unfinished(): UnfinishedWork? = when {
        database.replaceJournalDao().exists() -> UnfinishedWork.RESTORE
        migrations.active() != null -> UnfinishedWork.SETUP
        else -> null
    }

    /** What only this device has, once the writes that are on their way have ended. */
    suspend fun waiting(): WaitingChanges {
        epoch.awaitWrites(WRITES_LIMIT)
        return database.useReaderConnection { it.deferredTransaction { database.waitingChanges() } }
    }

    /**
     * Gives up a first bootstrap or a migration for a sign-out that keeps this device's data. That data stays its owner's, unless
     * the question about it is still open: then the next account may have it. A bound device stays as it is.
     */
    suspend fun abandon() {
        val ownId = ownId()
        if (binding().state == BindingState.BOUND) return
        writer.write(WriteOrigin.REMOTE) {
            val facts = facts(ownId)
            val isAsking = facts.isAsking()
            when {
                facts.binding.state == BindingState.BOUND -> return@write
                facts.binding.state == BindingState.NONE -> dao.deleteRuntime()
                // Also the start of a first download. What has been added since is the account's, as its owner.
                else -> clearMetadata()
            }
            if (isAsking) setups.deleteOwner()
            setups.delete()
        }
    }

    /** Gives up a migration alone and changes what is known about the account by [change]. This device's data stays, and nothing of it was sent or counts. */
    suspend fun abandonMigration(change: (SetupRecord) -> SetupRecord) = writer.write(WriteOrigin.REMOTE) {
        if (migrations.active() == null) return@write
        endMigration(change)
    }

    private suspend fun endMigration(change: (SetupRecord) -> SetupRecord) {
        val account = checkNotNull(binding().accountId) { "A migration without an account" }
        clearMetadata()
        setups.put(change(setups.find(account)))
    }

    /** [abandonMigration] because the account is gone, which answers no question: where nobody has said whose the data is, it is nobody's. */
    suspend fun dropMigration() {
        val ownId = ownId()
        writer.write(WriteOrigin.REMOTE) {
            val facts = facts(ownId)
            if (facts.migration == null) return@write
            val isAsking = facts.isAsking()
            endMigration { if (isAsking) it.copy(ask = true) else it }
            if (isAsking) setups.deleteOwner()
        }
    }

    private suspend fun begin(
        session: SyncSession,
        email: String?,
        ownId: String?,
        prepare: (suspend () -> Unit)? = null,
    ): BindingStep = writer.write(WriteOrigin.REMOTE) {
        val facts = facts(ownId)
        val step = facts.stepFor(session.accountId)
        when {
            facts.state != BindingState.NONE || step == BindingStep.FOREIGN -> step
            prepare == null && facts.hasData -> step
            else -> {
                if (prepare != null) {
                    prepare()
                } else {
                    // There is no data that could have an owner. Whoever has emptied the planner stays in it meanwhile.
                    if (!facts.isEmptiedBy(session.accountId)) setups.deleteOwner()
                    setups.delete()
                }
                notices.end(SyncNotice.SETUP_RESULTS)
                // The last statement: capture is on after it, and this transaction has no context for a planner row.
                check(dao.beginBinding(session.accountId, email, session.installationId) == 1) { "The binding was not started" }
                if (prepare == null) BindingStep.BOOTSTRAP else BindingStep.MIGRATE
            }
        }
    }

    /** [resetRestored] where it is needed. Returns [ownId]. */
    private suspend fun resetIfRestored(): String? {
        val ownId = ownId() ?: return null
        val binding = binding()
        if (restoredByOperatingSystem(binding.state, binding.installationId, ownId)) resetRestored(ownId)
        return ownId
    }

    /**
     * The operating system put this database onto installation [ownId] (P-90). The planner's data stays, and so does its owner.
     * What was known about the set-up is the other installation's, except that the question is still open.
     */
    private suspend fun resetRestored(ownId: String) = writer.replace {
        val facts = facts(ownId)
        if (!facts.isRestored) return@replace
        val isAsking = facts.isAsking()
        clearMetadata()
        setups.delete()
        if (isAsking) facts.owner?.let { setups.put(SetupRecord(it, ask = true)) }
    }

    /**
     * Ends the binding, whose account stays the owner of the data. Data that the user does not want in that account, or that is
     * not there, has none. What is known about the set-up stays. Conflict entries stay: they can hold the only copy of what the
     * user wrote.
     */
    private suspend fun clearMetadata() {
        val account = binding().accountId
        val isReplaced = migrations.active()?.mode == MigrationMode.ACCOUNT || account?.let { setups.find(it).choice } == OwnerAnswer.ACCOUNT_ONLY
        dao.deleteAllImages()
        dao.deleteAllEntries()
        dao.deleteAllRowStates()
        database.bootstrapDao().deleteAllTombstones()
        database.bootstrapDao().deleteAllStagedRows()
        database.stageDao().deleteStageMeta()
        dao.deleteReplaceJournal()
        dao.deleteRuntime()
        database.migrationDao().deleteRecord()
        dao.clearBinding()
        if (account == null || isReplaced || !database.hasUserData()) setups.deleteOwner() else setups.putOwner(account)
    }

    private suspend fun binding(): SyncBindingRow =
        database.syncDao().findBinding() ?: SyncBindingRow(BindingState.NONE.id, accountId = null, email = null, installationId = null)

    private val SyncBindingRow.state: BindingState get() = BindingState.of(bindingState)
}

/** [AccountSync] on [coordinator] and [engine]. [account] is the stored session, null while the app is logging out; it throws when that cannot be read. */
internal class RoomAccountSync(
    private val database: DayflowDatabase,
    private val coordinator: RoomBindingCoordinator,
    private val account: suspend () -> SetupAccount?,
    private val engine: SyncEngine,
    private val scheduler: SyncScheduler,
    private val migrations: RoomMigrations? = null,
    private val restores: RoomAccountRestores? = null,
) : AccountSync {
    private val rechecks = MutableStateFlow(0)

    override val state: Flow<AccountSyncState> = run {
        val progress = database.bindingDao().observeProgress().filterNotNull()
        var lastSeen: SyncSession? = null
        // Looked at when what decides is stored or a run ends, not at every edit: deleting the last task never closes the planner.
        val decisive = progress.map { listOf(it.bindingState, it.owner, it.setup, it.migration) }.distinctUntilChanged()
        val seen = combine(decisive, rechecks) { _, _ ->
            // One that cannot be read now is still the last one, and none before there was any (AC12).
            attempt { lastSeen = account()?.session }
            val session = lastSeen
            session?.accountId to coordinator.standing(session)
        }
        combine(progress, seen, engine.overview) { row, (accountId, standing), overview ->
            val runtime = SyncRuntime.of(row.runtime)
            val block = SyncBlock.of(runtime.blocked)
            val isOwn = standing.step == BindingStep.INITIALIZE || standing.step == BindingStep.MIGRATE
            AccountSyncState(
                accountId = accountId,
                access = standing.access,
                isBound = standing.isBound,
                hasUnclaimedData = standing.hasUnclaimedData,
                dataOwner = standing.dataOwner,
                opensForOwner = standing.opensForOwner,
                setupFailure = standing.setup?.failure.takeIf { isOwn },
                firstSync = firstSyncStep(overview.status, block, runtime),
                items = if (standing.access == PlannerAccess.DOWNLOADING) row.staged else 0,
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

    override suspend fun settle(agreedAccount: String?): Boolean {
        val current = account()
        if (current != null && current.session.accountId == agreedAccount) coordinator.agree(current.session)
        val step = coordinator.ensure(current?.session, current?.email)
        rechecks.update { it + 1 }
        return step == BindingStep.BOOTSTRAP || step == BindingStep.MIGRATE || step == BindingStep.INITIALIZE
    }

    override suspend fun removeForeignData(clear: suspend () -> Boolean): Boolean {
        val isRemoved = engine.shutDown {
            if (coordinator.standing(account()?.session).step != BindingStep.FOREIGN) return@shutDown false
            scheduler.cancelAll()
            clear().also { if (it) migrations?.clearAfterSignOut() }
        }
        // The private copy of a backup that the other account was getting.
        if (isRemoved) attempt { restores?.sweep() }
        rechecks.update { it + 1 }
        return isRemoved
    }

    override suspend fun run(trigger: SyncTrigger): Boolean {
        val outcome = engine.run(trigger)
        rechecks.update { it + 1 }
        if (outcome == RunOutcome.COMPLETED) return true
        // A question, another account's data and a fault that could not even be stored leave no reason behind.
        val runtime = SyncRuntime.of(attempt { database.syncStateDao().observeOverview().first() }?.runtime)
        return runtime.blocked != null || runtime.attempt > 0
    }

    /** The credentials go last: a step that fails before leaves an account that can be signed out of again. */
    override suspend fun leave(mayLeave: suspend () -> Boolean, forget: suspend () -> Unit): LeaveOutcome {
        val outcome = engine.shutDown {
            if (!mayLeave()) return@shutDown LeaveOutcome.BOUND
            scheduler.cancelAll()
            coordinator.abandon()
            migrations?.clearAfterSignOut()
            forget()
            LeaveOutcome.LEFT
        }
        rechecks.update { it + 1 }
        return outcome
    }

    /** A restore that nothing here can end only stays part of what the logout removes. */
    override suspend fun unfinished(): UnfinishedWork? = coordinator.unfinished().takeIf { it != UnfinishedWork.RESTORE || restores != null }

    override suspend fun endRestore(): Boolean = restores?.endForLogout() ?: false

    override suspend fun endSetup(): SetupExit = migrations?.endSetup() ?: SetupExit.NONE

    override suspend fun dropSetup() {
        if (migrations == null) return
        migrations.drop()
        rechecks.update { it + 1 }
    }

    override suspend fun waiting(): WaitingChanges = coordinator.waiting()

    override suspend fun remove(block: suspend () -> Boolean): Boolean {
        val isRemoved = engine.shutDown {
            scheduler.cancelAll()
            block()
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
