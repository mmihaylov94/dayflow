package app.dayflow.sync.bootstrap

import app.dayflow.data.CategorySeed
import app.dayflow.data.DataEpoch
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.SyncSession
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.pull.readRows
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.push.PushScene
import app.dayflow.sync.push.PushServer
import app.dayflow.sync.push.decode
import app.dayflow.sync.push.readJson
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.wire.PushRequest
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.task.SortKeys
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal val SESSION = SyncSession("synthetic-token", ACCOUNT, "synthetic-installation")

internal data class SnapshotRequest(val generation: Long?, val after: String?, val limit: Int)

/** [account] with the snapshot too, by the rules of the backend's `snapshot.service.ts`. */
internal class SnapshotServer(val account: PlannerServer) : SyncApi {
    private val pushes = PushServer(account)
    val snapshots = ArrayList<SnapshotRequest>()

    /** Runs before each snapshot answer, so it can also change the server or the device; what it returns is the answer. */
    var onSnapshot: suspend (SnapshotRequest) -> SyncReply<SnapshotPage>? = { null }

    fun answer(request: SnapshotRequest): SyncReply<SnapshotPage> {
        val (generation, after, limit) = request
        if (after != null && generation == null) return SyncReply.Problem(400, "invalid")
        if (generation != null && generation != account.generation) {
            return SyncReply.Problem(409, "resetRequired", dataGeneration = account.generation, accountId = ACCOUNT)
        }
        val order = compareBy<RowKey>({ it.entity.ordinal }, { it.id })
        val from = after?.let { token -> RowKey(SyncEntity.entries.single { it.wire == token.substringBefore(':') }, token.substringAfter(':')) }
        val left = account.rows.keys.sortedWith(order).filter { from == null || order.compare(it, from) > 0 }
        val page = left.take(limit).map(account.rows::getValue)
        val hasMore = left.size > limit
        return SyncReply.Ok(
            SnapshotPage(
                ACCOUNT, account.generation, account.lastRevision.takeIf { after == null },
                page.filterIsInstance<ServerRow.Live>() + page.filterIsInstance<ServerRow.Gone>(),
                page.lastOrNull()?.takeIf { hasMore }?.let { "${it.key.entity.wire}:${it.key.id}" }, hasMore,
            ),
        )
    }

    override suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int): SyncReply<SnapshotPage> {
        val request = SnapshotRequest(generation, after, limit)
        snapshots += request
        return onSnapshot(request) ?: answer(request)
    }

    override suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int) = account.changes(token, generation, cursor, upTo, limit)

    override suspend fun push(token: String, request: PushRequest) =
        SyncReply.Ok(decode(pushes.push(Json.parseToJsonElement(request.body).jsonObject)))
}

/** A device and its account, with the production bootstrap between them. Each call makes its objects anew. */
internal class BootstrapScene(val scene: PushScene) {
    val account get() = scene.account
    val device get() = scene.device
    val planner get() = scene.planner
    val database get() = scene.device.database
    val api = SnapshotServer(scene.account)

    fun bootstrapper(pageRows: Int = 4, runtime: SyncRuntimeStore = scene.runtime): RoomBootstrapper {
        val conflicts = RoomConflictStore(database)
        return RoomBootstrapper(
            database, scene.epoch, api, RoomServerRowWriter(database, conflicts, planner.clock), conflicts, runtime, planner.clock, pageRows,
        )
    }

    /** One bootstrap as the engine runs it. */
    suspend fun bootstrap(reason: BootstrapReason = BootstrapReason.RESET, pageRows: Int = 4): BootstrapOutcome =
        withContext(DataEpoch(scene.epoch.value.value)) { bootstrapper(pageRows).run(SESSION, reason) }.also { database.assertCaptureConsistent() }

    /** A bootstrap that succeeds and leaves data that can be exported. */
    suspend fun replay(reason: BootstrapReason = BootstrapReason.RESET): ApplyReport {
        val report = assertIs<BootstrapOutcome.Done>(bootstrap(reason)).report
        assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_stage_meta"))
        planner.assertExports()
        return report
    }

    /** What replaced the account's data elsewhere: another generation, in which [keys] are gone without a trace. */
    fun replaceAccount(vararg keys: RowKey) {
        account.generation++
        account.lastRevision++
        forget(*keys)
    }

    /** Rows whose tombstones the server no longer keeps. */
    fun forget(vararg keys: RowKey) = keys.forEach(account.rows::remove)

    fun commit(vararg rows: ServerRow) = account.commit(*rows)

    suspend fun known(key: RowKey) = planner.known(key)

    suspend fun position() = database.syncStateDao().findPosition()?.let { it.cursor to it.dataGeneration }

    suspend fun bindingState() = database.syncDao().findBinding()?.bindingState

    suspend fun staged(): Set<RowKey> = database.stageDao().readRows().map { it.key }.toSet()

    /** The `base` that the pending create of [key] is sent with. */
    suspend fun baseOf(key: RowKey): WireValues? = planner.pending(key).single { it.kind == "create" }.from?.let(::readJson)

    /** Sends everything that waits and then shows exactly the account. */
    suspend fun assertSettles() {
        scene.pushAll()
        scene.assertConverged()
        planner.assertExports()
    }

    companion object {
        /** A bound device with the baseline that the account also holds. */
        suspend fun bound(databases: TestDatabases) = BootstrapScene(PushScene.open(databases))

        /** A new installation that has just been bound: only the default categories, nothing pending and no position. */
        suspend fun fresh(databases: TestDatabases, account: PlannerServer): BootstrapScene {
            val scene = PushScene.open(databases, existing = account)
            val keys = SyncEntity.entries.flatMap { entity ->
                scene.device.database.rawRows("SELECT id FROM ${entity.table}").map { RowKey(entity, checkNotNull(it.single())) }
            }
            scene.planner.write(WriteOrigin.REMOTE) {
                keys.asReversed().forEach { delete(it) }
                val sortKeys = SortKeys.initial(CategorySeed.defaults.size)
                CategorySeed.defaults.forEachIndexed { position, (id, name, icon) ->
                    create(RowKey(SyncEntity.CATEGORY, id), "name" to name, "icon" to icon.key, "color" to CategorySeed.defaultColor.key, "sort_key" to sortKeys[position])
                }
            }
            scene.device.database.exec("DELETE FROM sync_row_state")
            scene.device.database.exec("UPDATE sync_state SET binding_state = 'migrating', cursor = NULL, data_generation = NULL")
            return BootstrapScene(scene)
        }
    }
}

internal val DEFAULTS = CategorySeed.defaults.map { (id) -> RowKey(SyncEntity.CATEGORY, id) }

/** The columns that make a task an occurrence of the baseline's series. */
internal fun slot(date: String) = arrayOf<Pair<String, Any?>>(
    "series_id" to SERIES.id, "occurrence_date" to date, "due_date" to date, "week_start" to "2027-01-04", "planned_time" to "09:00", "content_mode" to "checklist",
)

/** A default category as the account has it after another device sent it. */
internal fun seeded(id: String, revision: Long, vararg changes: Pair<String, Any?>): ServerRow.Live {
    val position = CategorySeed.defaults.indexOfFirst { it.first == id }
    val (_, name, icon) = CategorySeed.defaults[position]
    return live(
        RowKey(SyncEntity.CATEGORY, id), revision,
        "name" to name, "icon" to icon.key, "color" to CategorySeed.defaultColor.key,
        "sort_key" to SortKeys.initial(CategorySeed.defaults.size)[position], *changes,
    )
}

internal fun gone(key: RowKey, reason: TombstoneReason = TombstoneReason.DELETED, replacedBy: String? = null) = ServerRow.Gone(key, 0, reason, replacedBy)

internal fun newKey(entity: SyncEntity, number: Int) = key(entity, 200 + number)

internal fun TestDatabases.reset(block: suspend BootstrapScene.() -> Unit) = runBlocking { BootstrapScene.bound(this@reset).block() }
