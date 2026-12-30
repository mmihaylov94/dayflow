package app.dayflow.sync.pull

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.rows.ServerRowReport
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.ServerRows
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/** How long this device keeps its copy of a tombstone, by its own clock. As long as the server does by default. */
internal val TOMBSTONE_RETENTION = 180.days

/** Applies a completely staged pull in one transaction and moves the cursor with it. */
internal interface PullApplier {
    /** Never while a batch is frozen, and only after [PullStager.stage] was complete. */
    suspend fun apply(): ApplyReport
}

/**
 * Hands every staged row to [rowWriter], also the ones this device caused itself: such a row can hold another device's
 * change that no answer has shown yet. A row the writer holds back stays staged and is tried again with every later pull.
 * The write has the data epoch the caller's coroutine carries. It also forgets tombstones older than [TOMBSTONE_RETENTION].
 */
internal class RoomPullApplier(
    database: DayflowDatabase,
    epoch: DataEpochCounter,
    private val rowWriter: ServerRowWriter,
    private val runtime: SyncRuntimeStore,
    private val clock: Clock,
) : PullApplier {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.stageDao()
    private val rowDao = database.serverRowDao()

    override suspend fun apply(): ApplyReport = writer.write(WriteOrigin.REMOTE) {
        check(!dao.hasFrozenBatch()) { "A frozen batch gets its answer before a pull is applied" }
        val pull = checkNotNull(dao.findStageMeta()?.let(StagedPull::from)?.takeIf { it.isComplete }) { "No pull is completely staged" }
        val rows = dao.readRows()
        val report = rowWriter.apply(this, ServerRows(rows, mayDefer = pull.moreWaiting))
        dao.removeRows(rows.map { it.key }.filter { it !in report.held })
        dao.deleteStageMeta()
        check(dao.moveCursor(pull.dataGeneration, pull.upTo) == 1) { "The position changed since the pull was staged" }
        rowDao.deleteAgedTombstones((clock.now() - TOMBSTONE_RETENTION).toEpochMilliseconds())
        ApplyReport(report.remindersChanged, report.newEntries, requestResync(report, pull.moreWaiting))
    }

    /**
     * Asks for a full resynchronization when a local change was taken back without its server value, and once for references
     * that are missing although nothing more comes. `resyncTried` stays set while they are missing, so they ask only once.
     */
    private suspend fun requestResync(report: ServerRowReport, moreWaiting: Boolean): Boolean {
        val tried = runtime.read().resyncTried
        val missing = if (moreWaiting) tried else report.unresolved.isNotEmpty()
        val request = report.needsResync || missing && !tried
        if (request || missing != tried) runtime.update { it.copy(resync = it.resync || request, resyncTried = missing) }
        return request
    }
}
