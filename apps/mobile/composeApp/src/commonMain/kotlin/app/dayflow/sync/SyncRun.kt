package app.dayflow.sync

import app.dayflow.data.SyncStateDao
import app.dayflow.sync.bootstrap.BootstrapOutcome
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.bootstrap.Bootstrapper
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.pull.PullApplier
import app.dayflow.sync.pull.PullStager
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.push.BatchBuilder
import app.dayflow.sync.push.BatchLimits
import app.dayflow.sync.push.FreezeMode
import app.dayflow.sync.push.FreezeOutcome
import app.dayflow.sync.push.FrozenBatch
import app.dayflow.sync.push.ReleaseReason
import app.dayflow.sync.push.ResultApplier
import app.dayflow.sync.push.UNSYNCABLE
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply

/** The parts a run is made of, all on one database. */
internal class SyncParts(
    val api: SyncApi,
    val batches: BatchBuilder,
    val results: ResultApplier,
    val stager: PullStager,
    val applier: PullApplier,
    val bootstrapper: Bootstrapper,
    val conflicts: ConflictStore,
    val runtime: SyncRuntimeStore,
    val state: SyncStateDao,
)

/** Why a run cannot simply go on. */
internal sealed interface Halt {
    /** The planner's data must be replaced first. */
    data class Bootstrap(val reason: BootstrapReason) : Halt

    data class Refused(val verdict: Verdict) : Halt

    /** An answer was for another account than [SyncSession.accountId]. Nothing of it was used. */
    data object WrongAccount : Halt
}

/**
 * The steps of one run for [session], whose account is the bound one. The engine calls them one at a time, under its lock
 * and with the current data epoch, and decides what follows a [Halt]; null means that the step is done.
 */
internal class SyncRun(
    private val parts: SyncParts,
    private val session: SyncSession,
    private var retriesParked: Boolean,
    private val reconcileReminders: suspend () -> Unit,
) {
    private var remindersChanged = false

    /** The last pull saw changes on the server newer than its own. */
    private var moreWaiting = false

    /** The last pull said so without getting any further. */
    private var isStuck = false

    /** Sends what waits, pulls, and sends what came up meanwhile, until the server has nothing newer. */
    suspend fun cycle(): Halt? {
        push(FreezeMode.NORMAL)?.let { return it }
        if (retriesParked) {
            push(FreezeMode.RETRY_PARKED)?.let { return it }
            retriesParked = false
        }
        do {
            pull()?.let { return it }
            push(FreezeMode.NORMAL)?.let { return it }
        } while (moreWaiting)
        return null
    }

    suspend fun bootstrap(reason: BootstrapReason): Halt? = when (val outcome = parts.bootstrapper.run(session, reason)) {
        is BootstrapOutcome.Done -> null.also { note(outcome.report) }
        is BootstrapOutcome.Failed -> Halt.Refused(verdictOf(outcome.reply, isPush = false))
        BootstrapOutcome.WrongAccount -> Halt.WrongAccount
    }

    /** Brings the reminders in line with what the last steps committed. Its own changes are captured and sent like any other. */
    suspend fun finishReminders() {
        if (!remindersChanged) return
        remindersChanged = false
        reconcileReminders()
    }

    private fun note(report: ApplyReport) {
        remindersChanged = remindersChanged || report.remindersChanged
    }

    private suspend fun push(mode: FreezeMode): Halt? {
        var answered: String? = null
        var hasPulled = false
        while (true) {
            var batch = parts.batches.frozen()
            if (batch == null) {
                val runtime = parts.runtime.read()
                // Before the next batch, and never while one is frozen: its answer still has to be applied.
                if (runtime.resync) return Halt.Bootstrap(BootstrapReason.REPAIR)
                when (val next = parts.batches.freezeNext(BatchLimits(maxChanges = runtime.maxChanges), mode)) {
                    is FreezeOutcome.Frozen -> batch = next.batch
                    is FreezeOutcome.Parked -> continue
                    FreezeOutcome.Nothing -> return null
                    FreezeOutcome.NeedsPull -> {
                        // A complete pull has everything the group can wait for.
                        if (hasPulled && !moreWaiting) return UNUSABLE
                        pull()?.let { return it }
                        hasPulled = true
                        continue
                    }
                }
            }
            // Its answer was applied, so it cannot be waiting. Sending it for ever would not change that.
            if (batch.request.batchId == answered) return UNUSABLE
            send(batch)?.let { return it }
            answered = batch.request.batchId
            hasPulled = false
        }
    }

    private suspend fun send(batch: FrozenBatch): Halt? {
        val reply = parts.api.push(session.token, batch.request)
        if (reply is SyncReply.Ok) {
            if (reply.value.accountId != session.accountId) return Halt.WrongAccount
            val report = try {
                parts.results.apply(batch, reply.value)
            } catch (_: IllegalArgumentException) {
                // The answer does not fit the batch. Nothing was changed, and the batch stays as it is.
                return UNUSABLE
            }
            note(report)
            accepted()
            finishReminders()
            return null
        }
        if (reply is SyncReply.Problem && reply.accountId != null && reply.accountId != session.accountId) return Halt.WrongAccount
        val verdict = verdictOf(reply, isPush = true)
        if (verdict is Verdict.Smaller) return if (cut(batch, verdict.limit)) null else UNUSABLE
        if (verdict is Verdict.Retry && verdict.failure == SyncFailure.TIMEOUT &&
            parts.runtime.read().timeouts + 1 >= TIMEOUTS_BEFORE_CUT && cut(batch, limit = null)
        ) {
            // The next batch is another one, so the count starts again. It still waits as long as the server asked.
            return Halt.Refused(verdict.copy(failure = SyncFailure.BUSY))
        }
        return Halt.Refused(verdict)
    }

    /**
     * Takes [batch], which the server confirmed it did not commit, apart: a smaller one with a new ID follows, or a single
     * transaction is set aside. [limit] is what the server takes, or null for half. False when a smaller one is impossible.
     * The new limit is stored first, so after a crash in between the old batch is only sent once more.
     */
    private suspend fun cut(batch: FrozenBatch, limit: Int?): Boolean {
        if (batch.isSingleTransaction) {
            parts.batches.parkFrozen(UNSYNCABLE)
            parts.runtime.update { it.copy(timeouts = 0, attempt = 0) }
            return true
        }
        if (batch.changeCount < 2) return false
        val smaller = (limit ?: (batch.changeCount / 2)).coerceIn(1, batch.changeCount - 1)
        parts.runtime.update { it.copy(maxChanges = smaller, timeouts = 0, attempt = 0) }
        parts.batches.release(ReleaseReason.REBATCH)
        return true
    }

    private suspend fun pull(): Halt? {
        val before = parts.state.findPosition()?.cursor
        val staged = when (val outcome = parts.stager.stage(session)) {
            is StageOutcome.Complete -> outcome
            is StageOutcome.Failed -> return Halt.Refused(verdictOf(outcome.reply, isPush = false))
            StageOutcome.WrongAccount -> return Halt.WrongAccount
        }
        note(parts.applier.apply())
        accepted()
        finishReminders()
        moreWaiting = staged.moreWaiting
        // Once can be a change that arrived between two reads on the server; more often would repeat without end.
        val isStanding = moreWaiting && parts.state.findPosition()?.cursor == before
        if (isStanding && isStuck) return UNUSABLE
        isStuck = isStanding
        return null
    }

    private suspend fun accepted() {
        if (parts.runtime.read().let { it != it.afterAnswer() }) parts.runtime.update { it.afterAnswer() }
    }

    private companion object {
        /** An answer that cannot be used, treated as a server that fails: the same request again, later. */
        val UNUSABLE = Halt.Refused(Verdict.Retry(SyncFailure.SERVER))
    }
}
