package app.dayflow.sync.bootstrap

import app.dayflow.account.BindingState
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteScope
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.SyncSession
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.pull.PULL_PAGE_CHANGES
import app.dayflow.sync.pull.RESET_REQUIRED
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.pull.putRows
import app.dayflow.sync.pull.readRows
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlin.time.Clock

/**
 * [FIRST]: an installation takes over the account's data, and nothing it had stays. [RESET]: the server asked for it.
 * [REPAIR]: this device asked for it, which requires that no batch is frozen. [MIGRATION]: the end of an upload that added
 * this device's data to the account, so the user goes on with it. [RESTORE]: this device has replaced the account's data
 * with a backup, and only what the user did after confirming that is replayed.
 */
internal enum class BootstrapReason {
    FIRST, RESET, REPAIR, MIGRATION, RESTORE;

    /** Whether the device belongs to the account only once this has committed. */
    val binds: Boolean get() = this == FIRST || this == MIGRATION
}

internal sealed interface BootstrapOutcome {
    data class Done(val report: ApplyReport) : BootstrapOutcome

    /** What is staged stays for the next run, except after `resetRequired`, when the next run starts a new snapshot. */
    data class Failed(val reply: SyncReply<Nothing>) : BootstrapOutcome

    /** The answer belongs to another account than the bound one; nothing changed. */
    data object WrongAccount : BootstrapOutcome
}

/** Replaces the planner data with the account's snapshot and replays the pending changes on it, in one transaction. */
internal interface Bootstrapper {
    suspend fun run(session: SyncSession, reason: BootstrapReason): BootstrapOutcome
}

/**
 * [SnapshotStager] downloads, [OutboxReplay] writes the rows. Until the one transaction of [commit], the planner and the
 * outbox are as they were, a frozen batch included. The writes have the data epoch the caller's coroutine carries, and the
 * commit advances it. After a first download the screens start again; after a reset or repair the user goes on.
 */
internal class RoomBootstrapper(
    private val database: DayflowDatabase,
    epoch: DataEpochCounter,
    api: SyncApi,
    rowWriter: ServerRowWriter,
    conflicts: ConflictStore,
    private val runtime: SyncRuntimeStore,
    clock: Clock,
    pageRows: Int = PULL_PAGE_CHANGES,
) : Bootstrapper {
    private val writer = PlannerWriter(database, epoch)
    private val stager = SnapshotStager(database, epoch, api, pageRows)
    private val replay = OutboxReplay(database, rowWriter, conflicts, clock)
    private val stageDao = database.stageDao()
    private val dao = database.bootstrapDao()

    override suspend fun run(session: SyncSession, reason: BootstrapReason): BootstrapOutcome {
        if (!isBoundTo(session)) return BootstrapOutcome.WrongAccount
        requireNoBatch(reason)
        requireNoRestore(reason)
        return when (val staged = stage(session)) {
            is StageOutcome.Complete -> BootstrapOutcome.Done(commit(session, reason, staged.moreWaiting))
            is StageOutcome.Failed -> BootstrapOutcome.Failed(staged.reply)
            StageOutcome.WrongAccount -> BootstrapOutcome.WrongAccount
        }
    }

    /** The download alone. It goes on where an earlier one for the same account stopped. */
    suspend fun stage(session: SyncSession): StageOutcome = stager.stage(session)

    /** As [stage]. An account that was replaced or cut off meanwhile is downloaded from the start again, a few times. */
    suspend fun stageAnew(session: SyncSession): StageOutcome {
        var tries = 0
        while (true) {
            val outcome = stage(session)
            val reply = (outcome as? StageOutcome.Failed)?.reply as? SyncReply.Problem
            if (reply?.status != 409 || reply.code != RESET_REQUIRED || ++tries > MAX_REPEATS) return outcome
        }
    }

    /**
     * The transaction alone, once [stage] is complete. [around] gets the step that replaces the rows, runs it once, and may
     * write before and after it; it returns how many entries it added. [cutoff] is a restore's ([AccountSnapshot.cutoff]).
     * [last] runs when everything is written, as the last step before the commit; what it throws rolls all back.
     */
    suspend fun commit(
        session: SyncSession,
        reason: BootstrapReason,
        moreWaiting: Boolean,
        cutoff: Long? = null,
        last: suspend () -> Unit = {},
        around: suspend WriteScope.(replace: suspend () -> Unit) -> Int = { replace -> replace(); 0 },
    ): ApplyReport {
        // A restore brings other data, as the first download does.
        if (reason == BootstrapReason.RESTORE) return writer.replace { replaceData(session, reason, moreWaiting, cutoff, last, around) }
        return writer.replace(keepsViews = reason != BootstrapReason.FIRST) { replaceData(session, reason, moreWaiting, cutoff, last, around) }
    }

    private suspend fun WriteScope.replaceData(
        session: SyncSession,
        reason: BootstrapReason,
        moreWaiting: Boolean,
        cutoff: Long?,
        last: suspend () -> Unit,
        around: suspend WriteScope.(replace: suspend () -> Unit) -> Int,
    ): ApplyReport {
        check(isBoundTo(session)) { "The binding changed since the snapshot was staged" }
        requireNoRestore(reason)
        require((cutoff != null) == (reason == BootstrapReason.RESTORE)) { "Only a restore gives changes up" }
        requireNoBatch(reason)
        val stage = checkNotNull(stageDao.findStageMeta()?.let(StagedSnapshot::from)?.takeIf { it.isComplete }) { "No snapshot is completely staged" }
        val generation = database.syncStateDao().findPosition()?.dataGeneration
        val snapshot = AccountSnapshot(
            stageDao.readRows(),
            moreWaiting,
            isFirst = reason == BootstrapReason.FIRST,
            isReplaced = reason == BootstrapReason.RESTORE || generation != null && generation != stage.dataGeneration,
            cutoff = cutoff,
        )
        var report: ReplayReport? = null
        val added = around { report = replay.apply(this@replaceData, snapshot) }
        val replayed = checkNotNull(report) { "The rows were not replaced" }
        dao.deleteAllStagedRows()
        stageDao.putRows(replayed.held)
        stageDao.deleteStageMeta()
        dao.setPosition(stage.nextCursor, stage.dataGeneration)
        if (reason.binds) check(dao.markBound() == 1) { "No first bootstrap is in progress" }
        // References that are still missing cannot be brought by another snapshot, so they do not ask for one again.
        runtime.update { it.copy(reset = false, resync = false, resyncTried = replayed.isIncomplete) }
        last()
        return ApplyReport(replayed.remindersChanged, replayed.newEntries + added, resyncRequested = false)
    }

    private suspend fun isBoundTo(session: SyncSession): Boolean {
        val binding = database.syncDao().findBinding()
        check(binding != null && binding.bindingState != BindingState.NONE.id) { "Nothing is bound" }
        return binding.accountId == session.accountId
    }

    /** Any other replay would send the changes that the user gave up with the restore. */
    private suspend fun requireNoRestore(reason: BootstrapReason) =
        check(database.replaceJournalDao().exists() == (reason == BootstrapReason.RESTORE)) { "A restore in progress ends before a $reason" }

    private suspend fun requireNoBatch(reason: BootstrapReason) =
        check(reason != BootstrapReason.REPAIR || !stageDao.hasFrozenBatch()) { "A frozen batch gets its answer before a repair" }

    private companion object {
        /** New downloads in one run. */
        const val MAX_REPEATS = 3
    }
}
