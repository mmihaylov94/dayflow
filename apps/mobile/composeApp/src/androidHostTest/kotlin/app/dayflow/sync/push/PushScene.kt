package app.dayflow.sync.push

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.MemoryRuntimeStore
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.pull.PullDevice
import app.dayflow.sync.pull.PullScene
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.wire.PushResponse
import app.dayflow.sync.wire.PushResponseDto
import app.dayflow.sync.wire.Tombstone
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A bound device, its account on a server that answers pushes and pulls, and the applier between them. */
internal class PushScene private constructor(val device: PushDevice, val account: PlannerServer) {
    val server = PushServer(account)
    val planner get() = device.planner
    val runtime = MemoryRuntimeStore()
    val epoch = DataEpochCounter()
    val applier: ResultApplier get() = applier()

    fun applier(writer: PlannerWriter = PlannerWriter(device.database, epoch)): ResultApplier {
        val conflicts = RoomConflictStore(device.database)
        return RoomResultApplier(device.database, writer, RoomServerRowWriter(device.database, conflicts, planner.clock), conflicts, runtime, planner.clock)
    }

    companion object {
        /** [rows] and [tombstones] are at revision 1 on both sides. A further device of an [existing] account starts from them too. */
        suspend fun open(
            databases: TestDatabases,
            rows: Map<RowKey, WireValues>? = null,
            tombstones: Map<RowKey, Tombstone> = emptyMap(),
            existing: PlannerServer? = null,
        ): PushScene {
            val device = PushDevice.open(databases)
            // The account never got a new database's default categories.
            device.database.rawRows("SELECT id FROM categories WHERE id <> 'work_tasks'").map { RowKey(SyncEntity.CATEGORY, checkNotNull(it.single())) }
                .forEach { key -> device.planner.write(WriteOrigin.REMOTE) { delete(key) } }
            device.database.exec("UPDATE sync_state SET binding_state = 'bound', account_id = '$ACCOUNT' WHERE id = 1")
            val account = if (rows == null) PlannerServer() else PlannerServer(rows)
            tombstones.forEach { (key, tombstone) -> account.rows[key] = ServerRow.Gone(key, 1, tombstone.reason, tombstone.replacedBy) }
            if (rows != null) device.planner.apply(account.rows.values.toList())
            return PushScene(device, existing ?: account)
        }
    }

    fun answer(batch: FrozenBatch): PushResponse = decode(server.push(Json.parseToJsonElement(batch.request.body).jsonObject))

    suspend fun apply(batch: FrozenBatch, response: PushResponse): ApplyReport = applier.apply(batch, response).also { device.database.assertCaptureConsistent() }

    /** Sends the next batch and applies the answer. */
    suspend fun push(mode: FreezeMode = FreezeMode.NORMAL): ApplyReport = device.freeze(mode = mode).let { apply(it, answer(it)) }

    /** Pushes until nothing is left to send. */
    suspend fun pushAll() {
        repeat(20) {
            when (val next = device.builder.freezeNext(BatchLimits())) {
                is FreezeOutcome.Frozen -> apply(next.batch, answer(next.batch))
                FreezeOutcome.NeedsPull -> pull()
                FreezeOutcome.Nothing -> return
                is FreezeOutcome.Parked -> Unit
            }
        }
        error("The device pushes without end")
    }

    suspend fun pull(): ApplyReport = PullDevice(device.database, account, runtime).pull()

    suspend fun entries(): List<ConflictEntry> = planner.entries()

    suspend fun entry(): ConflictEntry = entries().single()

    /** What the device shows differently from the server after it has everything. */
    suspend fun differences(): List<String> = PullScene(planner, account).differences()

    suspend fun assertConverged() {
        pull()
        assertEquals(emptyList(), device.pendingTransactions())
        assertEquals(emptyList(), differences())
    }

    /** The whole account, as a snapshot brings it. */
    suspend fun resynchronize() {
        val extra = SyncEntity.entries.flatMap { entity -> device.database.rawRows("SELECT id FROM ${entity.table}").map { RowKey(entity, checkNotNull(it.single())) } } - account.rows.keys
        planner.write(WriteOrigin.REMOTE) { extra.forEach { delete(it) } }
        planner.apply(account.rows.values.toList())
        device.database.exec("UPDATE sync_state SET cursor = ${account.lastRevision} WHERE id = 1")
        runtime.update { it.copy(resync = false) }
    }

    fun isDeletedOnServer(key: RowKey): Boolean = (account.rows[key] as? ServerRow.Gone)?.reason == TombstoneReason.DELETED

    fun onServer(key: RowKey, column: String) = (account.rows.getValue(key) as ServerRow.Live).values[column]
}

private val answers = Json { ignoreUnknownKeys = true }

/** As `KtorSyncApi` reads it. */
internal fun decode(response: JsonObject): PushResponse = answers.decodeFromString<PushResponseDto>(response.toString()).toResponse()

internal fun TestDatabases.push(block: suspend PushScene.() -> Unit) = runBlocking { PushScene.open(this@push).block() }
