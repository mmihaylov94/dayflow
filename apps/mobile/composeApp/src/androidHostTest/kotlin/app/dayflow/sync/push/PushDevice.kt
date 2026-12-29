package app.dayflow.sync.push

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GroupKind
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.RowWriterHarness
import app.dayflow.sync.rules.text
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** The limit of the worked examples in `docs/SYNC_PROTOCOL.md` section 5. */
internal val THREE = BatchLimits(maxChanges = 3)

internal fun deleteGroup() = WriteIntent(GroupKind.DELETE, "task_delete")

internal fun intent(kind: GroupKind, details: JsonObjectBuilder.() -> Unit = {}) = WriteIntent(kind, "test", details = details)

/** A bound device with the conformance baseline at revision 1, which has pulled up to 1, and its batch builder. */
internal class PushDevice private constructor(private val databases: TestDatabases, val planner: RowWriterHarness) {
    var database: DayflowDatabase = planner.database
        private set
    val conflicts get() = RoomConflictStore(database)
    private var ids = 0

    /** Runs inside the freeze, each time it takes an ID. */
    var onNewId: () -> Unit = {}
    var builder = newBuilder()
        private set

    companion object {
        suspend fun open(databases: TestDatabases) = PushDevice(databases, RowWriterHarness.open(databases)).apply {
            database.exec("UPDATE sync_state SET cursor = 1, data_generation = 1, installation_id = 'device-a' WHERE id = 1")
        }
    }

    private fun newBuilder(): BatchBuilder =
        RoomBatchBuilder(database, PlannerWriter(database, DataEpochCounter()), RoomConflictStore(database), planner.clock) {
            onNewId()
            "id-${++ids}"
        }

    /** Ends the process: only the file is left. [planner] cannot be used after it. */
    suspend fun reopen() {
        val file = File(checkNotNull(database.rawRows("PRAGMA database_list").first { it[1] == "main" }[2])).name
        databases.close(database)
        database = databases.open(file)
        builder = newBuilder()
    }

    suspend fun freeze(limits: BatchLimits = BatchLimits(), mode: FreezeMode = FreezeMode.NORMAL): FrozenBatch {
        val batch = assertIs<FreezeOutcome.Frozen>(builder.freezeNext(limits, mode)).batch
        database.assertCaptureConsistent()
        assertUnchanged(batch)
        assertEquals(batch.operations.size, batch.changeCount)
        return batch
    }

    suspend fun assertUnchanged(batch: FrozenBatch) {
        val again = checkNotNull(builder.frozen())
        assertContentEquals(batch.request.body.encodeToByteArray(), again.request.body.encodeToByteArray())
        assertEquals(batch.wire, again.wire)
        assertEquals(batch.changes, again.changes)
    }

    /** What the result applier does when every change is `applied` at [revision]: the delete base rule included. */
    suspend fun applied(batch: FrozenBatch, revision: Long) {
        batch.changes.flatMap { it.ops }.forEach { op ->
            val row = "entity = '${op.key.entity.wire}' AND entity_id = '${op.key.id}'"
            if (op.kind == DELETE) return@forEach
            val seen = if (op.kind == CREATE) "base_revision IS NULL" else "base_revision >= ${op.baseRevision}"
            database.exec("UPDATE sync_outbox SET base_revision = $revision WHERE $row AND kind = 'delete' AND batch_id IS NULL AND $seen")
            know(op.key, revision)
        }
        answered(batch)
    }

    /** Any other answer to a row that is already deleted here: nothing but the entries goes. */
    suspend fun answered(batch: FrozenBatch) = batch.changes.flatMap { it.seqs }.joinToString().let { seqs ->
        database.exec("DELETE FROM sync_row_images WHERE seq IN ($seqs)")
        database.exec("DELETE FROM sync_outbox WHERE seq IN ($seqs)")
    }

    suspend fun know(key: RowKey, revision: Long) {
        val row = "entity = '${key.entity.wire}' AND id = '${key.id}'"
        database.exec("UPDATE sync_row_state SET known_revision = $revision WHERE $row")
        database.exec(
            "INSERT INTO sync_row_state (entity, id, known_revision, generated_untouched) SELECT '${key.entity.wire}', '${key.id}', $revision, 0 " +
                "WHERE NOT EXISTS (SELECT 1 FROM sync_row_state WHERE $row)",
        )
    }

    suspend fun pulledTo(cursor: Long) = database.exec("UPDATE sync_state SET cursor = $cursor WHERE id = 1")

    suspend fun pendingTransactions(): List<Long> =
        database.rawRows("SELECT DISTINCT tx_seq FROM sync_outbox ORDER BY tx_seq").map { checkNotNull(it[0]).toLong() }
}

/** Everything a resend repeats. */
internal val FrozenBatch.wire get() = Triple(request.batchId, request.generation, request.body)

/** The changes of a request as sent. */
internal val FrozenBatch.sent: List<JsonObject>
    get() = Json.parseToJsonElement(request.body).jsonObject.getValue("changes").jsonArray.map { it.jsonObject }

/** Every operation as sent, those in groups included. */
internal val FrozenBatch.operations: List<JsonObject>
    get() = sent.flatMap { change -> if ("groupId" in change) change.getValue("changes").jsonArray.map { it.jsonObject } else listOf(change) }

internal fun FrozenBatch.operation(key: RowKey): JsonObject = operations.single { it.text("id") == key.id }

/**
 * The request in short: `update 1 title @5` for an update of row 1 based on revision 5, `delete 1 base` for a delete that
 * is compared by value, `delete{…}` for a group. Numbers are those of `key` and `generatedKey`.
 */
internal val FrozenBatch.summary: List<String>
    get() = sent.map { change ->
        if ("groupId" !in change) summaryOf(change)
        else change.getValue("changes").jsonArray.joinToString(
            prefix = "${change.getValue("intent").jsonObject.text("kind")}{",
            postfix = "}",
        ) { summaryOf(it.jsonObject) }
    }

private fun summaryOf(operation: JsonObject): String = listOfNotNull(
    operation.text("kind"),
    checkNotNull(operation.text("id")).let { it.substringAfterLast('-').trimStart('0').ifEmpty { it } },
    operation["fields"]?.jsonObject?.keys?.joinToString("+"),
    operation["baseRevision"]?.takeIf { it != JsonNull }?.let { "@$it" },
    "base".takeIf { it in operation },
).joinToString(" ")

internal fun JsonObject.field(unit: String): JsonObject = getValue("fields").jsonObject.getValue(unit).jsonObject

internal fun JsonObject.value(column: String): JsonElement = getValue("values").jsonObject.getValue(column)
