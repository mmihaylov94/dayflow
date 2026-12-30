package app.dayflow.sync.pull

import app.dayflow.contract.PlannerFixtures
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.TestDatabases
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.SyncSession
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.RowWriterHarness
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.storedOf
import app.dayflow.sync.rows.values
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.PushRequest
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.testing.TestClock
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject

internal const val ACCOUNT = "30000000-0000-4000-8000-000000000001"
internal const val OTHER_ACCOUNT = "30000000-0000-4000-8000-000000000002"

/** The revision of every baseline row, on the server and on a device of [RowWriterHarness]. */
internal const val SEED = 1L

private val SESSION = SyncSession("synthetic-token", ACCOUNT, "synthetic-installation")

internal data class ChangesRequest(val generation: Long, val cursor: Long, val upTo: Long?, val limit: Int)

/** One account on the server, which answers a pull by the rules of the backend's `changes.service.ts`. */
internal class PlannerServer(initial: Map<RowKey, WireValues> = PlannerFixtures.state(null).rows) : SyncApi {
    val rows = LinkedHashMap<RowKey, ServerRow>()
    var generation = 1L
    var lastRevision = if (initial.isEmpty()) 0L else SEED
    var prunedThrough = 0L
    val requests = ArrayList<ChangesRequest>()

    /** Runs before each answer, so it can also change the server or the device; what it returns is the answer. */
    var intercept: suspend (ChangesRequest) -> SyncReply<ChangesPage>? = { null }

    init {
        initial.forEach { (key, values) -> rows[key] = ServerRow.Live(key, SEED, values) }
    }

    /** Another transaction, whose revision all of [changes] get. */
    fun commit(vararg changes: ServerRow) {
        lastRevision++
        changes.forEach {
            rows[it.key] = when (it) {
                is ServerRow.Live -> it.copy(revision = lastRevision)
                is ServerRow.Gone -> it.copy(revision = lastRevision)
            }
        }
    }

    fun edit(key: RowKey, vararg columns: Pair<String, Any?>) =
        commit(ServerRow.Live(key, 0, JsonObject((rows.getValue(key) as ServerRow.Live).values + values(*columns))))

    fun answer(request: ChangesRequest): SyncReply<ChangesPage> {
        val (generation, cursor, fixed, limit) = request
        if (generation != this.generation || cursor < prunedThrough || cursor > lastRevision || fixed != null && fixed > lastRevision) {
            return SyncReply.Problem(409, "resetRequired", dataGeneration = this.generation, accountId = ACCOUNT)
        }
        val upTo = fixed ?: lastRevision
        val changes = rows.values.filter { it.revision in cursor + 1..upTo }
            .sortedWith(compareBy({ it.revision }, { it.key.entity.ordinal }, { it.key.id }))
        val end = changes.getOrNull(limit - 1)?.revision?.takeIf { it < changes.last().revision }
        return SyncReply.Ok(
            ChangesPage(
                ACCOUNT, this.generation, upTo, changes.filter { it.revision <= (end ?: upTo) }, end ?: upTo,
                hasMore = end != null, lastRevision = lastRevision.takeIf { end == null },
            ),
        )
    }

    override suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int): SyncReply<ChangesPage> {
        val request = ChangesRequest(generation, cursor, upTo, limit)
        requests += request
        return intercept(request) ?: answer(request)
    }

    override suspend fun push(token: String, request: PushRequest) = error("A pull sends nothing")

    override suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int) = error("A pull reads no snapshot")
}

internal class MemoryRuntimeStore : SyncRuntimeStore {
    var value = SyncRuntime()

    override suspend fun read() = value

    override suspend fun update(change: (SyncRuntime) -> SyncRuntime) {
        value = change(value)
    }
}

/** The pull side on [database]. Each call makes its objects anew, so what lasts between calls is in the database. */
internal class PullDevice(val database: DayflowDatabase, private val server: PlannerServer, val runtime: MemoryRuntimeStore = MemoryRuntimeStore()) {
    val epoch = DataEpochCounter()
    val clock = TestClock(Instant.parse("2027-01-04T08:00:00Z"))
    val rowWriter = RoomServerRowWriter(database, RoomConflictStore(database), clock)

    suspend fun stage(pageChanges: Int = 1): StageOutcome = RoomPullStager(database, epoch, server, pageChanges).stage(SESSION)

    suspend fun apply(writer: ServerRowWriter = rowWriter): ApplyReport =
        RoomPullApplier(database, epoch, writer, runtime, clock).apply().also { database.assertCaptureConsistent() }

    /** Pulls until nothing more is waiting, as the engine does, and returns the last report. */
    suspend fun pull(): ApplyReport {
        while (true) {
            val outcome = assertIs<StageOutcome.Complete>(stage())
            val report = apply()
            if (!outcome.moreWaiting) return report
        }
    }

    suspend fun cursor(): Long? = database.syncStateDao().findPosition()?.cursor

    /** The staged rows with their revisions. */
    suspend fun staged(): Map<RowKey, Long> = database.stageDao().readRows().associate { it.key to it.revision }

    suspend fun staging(): List<List<List<String?>>> =
        listOf("sync_stage_rows", "sync_stage_meta").map { database.rawRows("SELECT * FROM $it ORDER BY rowid") }
}

/** A bound device that holds the baseline, and the server it pulls from. */
internal class PullScene(val planner: RowWriterHarness, val server: PlannerServer) {
    val device = PullDevice(planner.database, server)

    companion object {
        suspend fun open(databases: TestDatabases, server: PlannerServer = PlannerServer()): PullScene {
            val planner = RowWriterHarness.open(databases)
            planner.database.exec("UPDATE sync_state SET binding_state = 'bound', account_id = '$ACCOUNT', cursor = $SEED, data_generation = 1")
            return PullScene(planner, server)
        }
    }

    /** What the device shows differently from the server, when nothing is pending. */
    suspend fun differences(): List<String> = buildList {
        val live = server.rows.values.filterIsInstance<ServerRow.Live>()
        live.forEach { row ->
            if (planner.row(row.key)?.values != storedOf(row.key.entity, row.values)) add("${row.key} differs")
            if (planner.known(row.key) != row.revision) add("${row.key} is known at ${planner.known(row.key)}")
        }
        // A new database has the default categories, which this account never got.
        (SyncEntity.entries - SyncEntity.CATEGORY).forEach { entity ->
            val here = planner.database.rawRows("SELECT id FROM ${entity.table}").map { it.single() }.toSet()
            val extra = here - live.filter { it.key.entity == entity }.map { it.key.id }.toSet()
            if (extra.isNotEmpty()) add("$extra should be gone")
        }
        val tombstones = planner.database.rawRows("SELECT id FROM sync_tombstones").map { it.single() }.toSet()
        val expected = server.rows.values.filterIsInstance<ServerRow.Gone>().map { it.key.id }.toSet()
        if (tombstones != expected) add("tombstones $tombstones")
    }

    suspend fun assertConverged() = assertEquals(emptyList(), differences())
}

internal fun TestDatabases.scene(block: suspend PullScene.() -> Unit) = runBlocking { PullScene.open(this@scene).block() }
