package app.dayflow.sync.bootstrap

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncStageMetaEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncSession
import app.dayflow.sync.conflict.entityOf
import app.dayflow.sync.pull.PULL_PAGE_CHANGES
import app.dayflow.sync.pull.RESET_REQUIRED
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.pull.putRows
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply

private const val SNAPSHOT = "snapshot"

/**
 * A snapshot in progress, as `sync_stage_meta` keeps it. While its pages are read, [nextKey] is where the next one starts.
 * Then the pull that catches up runs from [startRevision]: [nextCursor] is where its next page starts and [upTo] its end,
 * null before its first page.
 */
internal data class StagedSnapshot(
    val dataGeneration: Long,
    val startRevision: Long,
    val nextKey: String?,
    val nextCursor: Long = startRevision,
    val upTo: Long? = null,
) {
    /** Every row of the account up to [upTo] is staged. */
    val isComplete: Boolean get() = nextKey == null && upTo == nextCursor

    fun toMeta() = SyncStageMetaEntity(
        kind = SNAPSHOT,
        dataGeneration = dataGeneration,
        startRevision = startRevision,
        upTo = upTo,
        nextCursor = nextCursor,
        nextKey = nextKey,
    )

    companion object {
        /** Null when [meta] is not a snapshot's, but a pull's. */
        fun from(meta: SyncStageMetaEntity): StagedSnapshot? {
            if (meta.kind != SNAPSHOT) return null
            val start = meta.startRevision ?: return null
            return StagedSnapshot(meta.dataGeneration ?: return null, start, meta.nextKey, meta.nextCursor ?: start, meta.upTo)
        }
    }
}

/**
 * Downloads the account into the staging tables: the snapshot page by page, then a pull of what changed meanwhile. Each page
 * commits on its own with the position after it, so an interrupted download goes on from there. The planner sees none of it.
 */
internal class SnapshotStager(
    database: DayflowDatabase,
    epoch: DataEpochCounter,
    private val api: SyncApi,
    private val pageRows: Int,
) {
    private val writer = PlannerWriter(database, epoch)
    private val stageDao = database.stageDao()
    private val dao = database.bootstrapDao()

    /**
     * Stages for the account of [session]. When the server asks for a reset meanwhile, because the data generation changed or
     * its history no longer reaches back to the start, what is staged is worthless: it is removed and the answer returned,
     * and the next call starts again.
     */
    suspend fun stage(session: SyncSession): StageOutcome {
        var position = stageDao.findStageMeta()?.let(StagedSnapshot::from)
        while (position == null || position.nextKey != null) {
            val before = position
            val page = when (val reply = api.snapshot(session.token, before?.dataGeneration, before?.nextKey, pageRows)) {
                is SyncReply.Ok -> reply.value
                else -> return failed(reply, session)
            }
            if (page.accountId != session.accountId) return StageOutcome.WrongAccount
            if (before != null && page.dataGeneration != before.dataGeneration) return changedGeneration(page.dataGeneration, session)
            val next = page.positionAfter(before) ?: return StageOutcome.Failed(SyncReply.Unreadable)
            store(page.rows, next, isFirst = before == null)
            position = next
        }
        return catchUp(session, position)
    }

    /**
     * Ends with nothing newer on the server, unless other devices write without a pause. A download that was complete before
     * an interruption asks again too, so it never misses what this device sent in between.
     */
    private suspend fun catchUp(session: SyncSession, start: StagedSnapshot): StageOutcome {
        var position = start
        var pulls = 0
        while (true) {
            val upTo = position.upTo.takeIf { !position.isComplete }
            val page = when (val reply = api.changes(session.token, position.dataGeneration, position.nextCursor, upTo, PULL_PAGE_CHANGES)) {
                is SyncReply.Ok -> reply.value
                else -> return failed(reply, session)
            }
            if (page.accountId != session.accountId) return StageOutcome.WrongAccount
            if (page.dataGeneration != position.dataGeneration) return changedGeneration(page.dataGeneration, session)
            if (!page.continues(position.nextCursor, upTo)) return StageOutcome.Failed(SyncReply.Unreadable)
            position = position.copy(nextCursor = page.nextCursor, upTo = page.upTo)
            store(page.changes, position, isFirst = false)
            if (page.hasMore) continue
            val moreWaiting = checkNotNull(page.lastRevision) > page.upTo
            if (!moreWaiting || ++pulls >= MAX_PULLS) return StageOutcome.Complete(moreWaiting)
        }
    }

    private suspend fun store(rows: List<ServerRow>, position: StagedSnapshot, isFirst: Boolean) = writer.write(WriteOrigin.REMOTE) {
        // What an old pull, its held rows or an unusable position left behind.
        if (isFirst) dao.deleteAllStagedRows()
        stageDao.putRows(rows)
        stageDao.deleteStageMeta()
        stageDao.insertStageMeta(position.toMeta())
    }

    private suspend fun failed(reply: SyncReply<*>, session: SyncSession): StageOutcome = when (reply) {
        is SyncReply.Ok -> error("A good answer is no failure")
        is SyncReply.Problem -> when {
            reply.accountId != null && reply.accountId != session.accountId -> StageOutcome.WrongAccount
            reply.status == 409 && reply.code == RESET_REQUIRED -> discard(reply)
            else -> StageOutcome.Failed(reply)
        }
        SyncReply.NoAnswer -> StageOutcome.Failed(SyncReply.NoAnswer)
        SyncReply.Unreadable -> StageOutcome.Failed(SyncReply.Unreadable)
    }

    /** The answer the server gives in the same situation. */
    private suspend fun changedGeneration(dataGeneration: Long, session: SyncSession): StageOutcome =
        discard(SyncReply.Problem(409, RESET_REQUIRED, dataGeneration = dataGeneration, accountId = session.accountId))

    /** Only a snapshot is removed. Before its first page, the rows staged here belong to an earlier pull. */
    private suspend fun discard(reply: SyncReply.Problem): StageOutcome {
        if (stageDao.findStageMeta()?.let(StagedSnapshot::from) != null) {
            writer.write(WriteOrigin.REMOTE) {
                dao.deleteAllStagedRows()
                stageDao.deleteStageMeta()
            }
        }
        return StageOutcome.Failed(reply)
    }

    /** Null for a page that is not the next one: every page but the last moves the key forward. */
    private fun SnapshotPage.positionAfter(before: StagedSnapshot?): StagedSnapshot? {
        val key = next.takeIf { hasMore }
        if (hasMore && (key == null || !isAfter(key, before?.nextKey))) return null
        return if (before != null) before.copy(nextKey = key) else StagedSnapshot(dataGeneration, startRevision ?: return null, key)
    }

    /** By entity in the server's order, then by ID. Keys are `<entity>:<id>`. */
    private fun isAfter(key: String, previous: String?): Boolean {
        val entity = entityOf(key.substringBefore(':')) ?: return false
        if (previous == null) return true
        val before = entityOf(previous.substringBefore(':')) ?: return false
        return if (entity == before) key > previous else entity > before
    }

    /** As for every pull: a page but the last moves the cursor, and the last one ends at `upTo`. */
    private fun ChangesPage.continues(cursor: Long, fixedUpTo: Long?): Boolean {
        if (fixedUpTo != null && upTo != fixedUpTo) return false
        if (hasMore) return nextCursor > cursor && nextCursor < upTo
        return nextCursor == upTo && upTo >= cursor && lastRevision.let { it != null && it >= upTo }
    }

    private companion object {
        /** Pulls that catch up before the rest is left to the next ordinary one. */
        const val MAX_PULLS = 3
    }
}
