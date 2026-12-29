package app.dayflow.sync.bootstrap

import app.dayflow.account.BindingState
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.SyncSession
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.pull.PULL_PAGE_CHANGES
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.pull.putRows
import app.dayflow.sync.pull.readRows
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlin.time.Clock

/**
 * [FIRST]: a new installation takes over the account's data. [RESET]: the server asked for it. [REPAIR]: this device
 * asked for it, which requires that no batch is frozen.
 */
internal enum class BootstrapReason { FIRST, RESET, REPAIR }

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
        return when (val staged = stager.stage(session)) {
            is StageOutcome.Complete -> BootstrapOutcome.Done(commit(session, reason, staged.moreWaiting))
            is StageOutcome.Failed -> BootstrapOutcome.Failed(staged.reply)
            StageOutcome.WrongAccount -> BootstrapOutcome.WrongAccount
        }
    }

    private suspend fun commit(
        session: SyncSession,
        reason: BootstrapReason,
        moreWaiting: Boolean,
    ): ApplyReport = writer.replace(keepsViews = reason != BootstrapReason.FIRST) {
        check(isBoundTo(session)) { "The binding changed since the snapshot was staged" }
        requireNoBatch(reason)
        val stage = checkNotNull(stageDao.findStageMeta()?.let(StagedSnapshot::from)?.takeIf { it.isComplete }) { "No snapshot is completely staged" }
        val generation = database.syncStateDao().findPosition()?.dataGeneration
        val replayed = replay.apply(
            this,
            AccountSnapshot(
                stageDao.readRows(),
                moreWaiting,
                isFirst = reason == BootstrapReason.FIRST,
                isReplaced = generation != null && generation != stage.dataGeneration,
            ),
        )
        dao.deleteAllStagedRows()
        stageDao.putRows(replayed.held)
        stageDao.deleteStageMeta()
        dao.setPosition(stage.nextCursor, stage.dataGeneration)
        if (reason == BootstrapReason.FIRST) check(dao.markBound() == 1) { "No first bootstrap is in progress" }
        // References that are still missing cannot be brought by another snapshot, so they do not ask for one again.
        runtime.update { it.copy(reset = false, resync = false, resyncTried = replayed.isIncomplete) }
        ApplyReport(replayed.remindersChanged, replayed.newEntries, resyncRequested = false)
    }

    private suspend fun isBoundTo(session: SyncSession): Boolean {
        val binding = database.syncDao().findBinding()
        check(binding != null && binding.bindingState != BindingState.NONE.id) { "Nothing is bound" }
        return binding.accountId == session.accountId
    }

    private suspend fun requireNoBatch(reason: BootstrapReason) =
        check(reason != BootstrapReason.REPAIR || !stageDao.hasFrozenBatch()) { "A frozen batch gets its answer before a repair" }
}
