package app.dayflow.sync.pull

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncSession
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply

internal sealed interface StageOutcome {
    /** [moreWaiting]: the server already has changes newer than the staged ones. */
    data class Complete(val moreWaiting: Boolean) : StageOutcome

    /** What was staged before [reply] stays, and the next call goes on from there. */
    data class Failed(val reply: SyncReply<Nothing>) : StageOutcome

    /** The answer belongs to another account than the bound one; nothing of it was staged. */
    data object WrongAccount : StageOutcome
}

/** Downloads every page of a pull into the staging tables and resumes after an interruption. The planner sees none of it. */
internal interface PullStager {
    suspend fun stage(session: SyncSession): StageOutcome
}

/** The target number of changes in a page. The server never splits a revision, so a page can hold more. */
internal const val PULL_PAGE_CHANGES = 500

/** The code of the answer after which only a new snapshot helps. */
internal const val RESET_REQUIRED = "resetRequired"

/** [SyncApi.changes] into Room. Each page commits on its own, with the data epoch the caller's coroutine carries. */
internal class RoomPullStager(
    database: DayflowDatabase,
    epoch: DataEpochCounter,
    private val api: SyncApi,
    private val pageChanges: Int = PULL_PAGE_CHANGES,
) : PullStager {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.stageDao()
    private val stateDao = database.syncStateDao()
    private val bindingDao = database.syncDao()

    override suspend fun stage(session: SyncSession): StageOutcome {
        val account = checkNotNull(bindingDao.findBinding()?.accountId) { "Only a bound installation pulls" }
        val position = checkNotNull(stateDao.findPosition())
        val generation = checkNotNull(position.dataGeneration) { "The first snapshot comes before a pull" }
        val applied = checkNotNull(position.cursor) { "The first snapshot comes before a pull" }

        val meta = dao.findStageMeta()
        val staged = meta?.let(StagedPull::from)?.takeIf { it.dataGeneration == generation && it.nextCursor in applied..it.upTo }
        // An unfinished snapshot, or what is left of another generation: only a snapshot leads out of either.
        if (meta != null && staged == null) return reset(meta.dataGeneration ?: generation, account)

        var cursor = staged?.nextCursor ?: applied
        var upTo = staged?.upTo
        // Since the interruption, this device may have pushed changes of rows it had already staged. Applying only the staged
        // state would undo them until the next pull, so a resumed run goes on once, to what is the newest revision now.
        var extend = staged != null
        while (true) {
            val page = when (val reply = api.changes(session.token, generation, cursor, upTo, pageChanges)) {
                is SyncReply.Ok -> reply.value
                is SyncReply.Problem ->
                    return if (reply.accountId == null || reply.accountId == account) StageOutcome.Failed(reply) else StageOutcome.WrongAccount
                SyncReply.NoAnswer -> return StageOutcome.Failed(SyncReply.NoAnswer)
                SyncReply.Unreadable -> return StageOutcome.Failed(SyncReply.Unreadable)
            }
            if (page.accountId != account) return StageOutcome.WrongAccount
            if (page.dataGeneration != generation) return reset(page.dataGeneration, account)
            if (!page.continues(cursor, upTo)) return StageOutcome.Failed(SyncReply.Unreadable)

            val pull = StagedPull(generation, page.upTo, page.nextCursor, page.lastRevision.takeIf { !page.hasMore })
            writer.write(WriteOrigin.REMOTE) {
                dao.putRows(page.changes)
                dao.deleteStageMeta()
                dao.insertStageMeta(pull.toMeta())
            }
            cursor = pull.nextCursor
            upTo = pull.upTo
            if (!pull.isComplete) continue
            if (!extend || !pull.moreWaiting) return StageOutcome.Complete(pull.moreWaiting)
            extend = false
            upTo = null
        }
    }

    /** The answer the server gives in the same situation. */
    private fun reset(dataGeneration: Long, account: String) =
        StageOutcome.Failed(SyncReply.Problem(409, RESET_REQUIRED, dataGeneration = dataGeneration, accountId = account))

    /** Whether the page is the next one of the run: every page but the last moves the cursor, and the last one ends at `upTo`. */
    private fun ChangesPage.continues(cursor: Long, fixedUpTo: Long?): Boolean {
        if (fixedUpTo != null && upTo != fixedUpTo) return false
        if (hasMore) return nextCursor > cursor && nextCursor < upTo
        return nextCursor == upTo && upTo >= cursor && lastRevision != null && lastRevision >= upTo
    }
}
