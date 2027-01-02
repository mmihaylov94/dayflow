package app.dayflow.sync.push

import app.dayflow.contract.PlannerFixtures
import app.dayflow.contract.string
import app.dayflow.contract.stringOrNull
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.storedOf
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.wire.WireColumnCodec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The request side of `conformance/sync-push.json`: each change of each case, captured as the device would, is sent as
 * the file has it. IDs of operations and groups are the builder's own, and `+n` revisions are counted from 1.
 */
@RunWith(RobolectricTestRunner::class)
class PushRequestConformanceTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val elsewhere = mapOf(
        "The device cannot capture such a change, or sets it aside instead of sending it." to listOf(
            "A dependent anywhere but schedule, with another column, or beside a reminder unit is invalid per op",
            "An unknown kind, restore, an unknown entity or a bad column is invalid per op and the rest applies",
            "A group with one invalid member is rejected whole and the next op still applies",
            "intent-too-large: a group whose intent is over the size limit is rejected invalid/too_large and the unrelated operations apply",
        ),
        "The device sends the whole image of a row, and one operation for a row of a group." to listOf(
            "A null-base delete whose image differs is rejected changed with the row; an incomplete image is invalid",
            "group-too-large: a group over the member limit is rejected invalid/too_large and the unrelated operations apply",
        ),
    )

    @Test
    fun everyChangeIsSentAsTheContractHasIt() = runBlocking {
        val device = PushDevice.open(databases)
        PlannerFixtures.runAll(PlannerFixtures.cases("sync-push.json"), elsewhere) { case ->
            case.getValue("steps").jsonArray.map { it.jsonObject }.flatMapIndexed { step, content ->
                content["body"]?.jsonObject?.getValue("changes")?.jsonArray.orEmpty().map { it.jsonObject }.mapIndexedNotNull { index, change ->
                    val expected = comparable(change)
                    val sent = runBlocking { device.send(change) }
                    "step $step, change $index: sent $sent, not $expected".takeIf { sent != expected }
                }
            }
        }
    }

    /** Captures [change] as the only pending one and returns it as sent, in [comparable] form. */
    private suspend fun PushDevice.send(change: JsonObject): JsonObject {
        listOf("sync_outbox", "sync_row_images", "sync_row_state").forEach { database.exec("DELETE FROM $it") }
        val group = change["groupId"]?.let { "'group'" } ?: "NULL"
        var intent = change["intent"]?.jsonObject
        intent?.revision(CHAIN_REVISION)?.let { chain ->
            val pieces = JsonObject(mapOf(SERIES_ID to JsonPrimitive(chain)))
            intent = JsonObject(checkNotNull(intent) - CHAIN_REVISION + (CHAIN to JsonObject(mapOf("id" to JsonPrimitive(SERIES_ID), "pieces" to pieces))))
        }
        val operations = change["changes"]?.jsonArray?.map { it.jsonObject } ?: listOf(change)
        operations.firstNotNullOfOrNull { it["values"]?.jsonObject?.get("replaced_by") }
            ?.let { intent = JsonObject(intent.orEmpty() + ("replacementId" to it)) }
        operations.forEach { capture(database, it, group, intent?.let { json -> "'${json.toString().replace("'", "''")}'" } ?: "NULL") }
        val sent = comparable(freeze().sent.single())
        return if ("intent" !in sent || "replacementId" in change["intent"]?.jsonObject.orEmpty()) sent
        else JsonObject(sent + ("intent" to JsonObject(sent.getValue("intent").jsonObject - "replacementId")))
    }

    private suspend fun PushDevice.capture(database: DayflowDatabase, operation: JsonObject, group: String, intent: String) {
        val entity = SyncEntity.entries.single { it.wire == operation.string("entity") }
        val id = operation.string("id")
        val kind = operation.string("kind")
        val revision = operation.revision("baseRevision")
        val origin = operation.stringOrNull("origin") ?: "user"
        fun text(value: String?) = value?.let { "'${it.replace("'", "''")}'" } ?: "NULL"
        suspend fun entry(column: String?, from: String?, to: String?, base: Long?) = database.exec(
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin, column_name, from_value, to_value, base_revision, group_id, intent) " +
                "VALUES (1, '${entity.wire}', '$id', '$kind', '$origin', ${text(column)}, ${text(from)}, ${text(to)}, ${base ?: "NULL"}, $group, $intent)",
        )
        when (kind) {
            CREATE, DELETE -> {
                val values = if (kind == CREATE) operation.getValue("values") else operation["base"]
                val image = values?.let { checkNotNull(storedOf(entity, PlannerFixtures.complete(entity, it.jsonObject))) } ?: mapOf("title" to "x")
                entry(null, (operation["base"].takeIf { kind == CREATE })?.toString(), null, revision)
                image.forEach { (column, value) ->
                    database.exec("INSERT INTO sync_row_images (seq, column_name, value) VALUES ((SELECT MAX(seq) FROM sync_outbox), '$column', ${text(value)})")
                }
                if (operation["untouched"] == JsonPrimitive(true)) {
                    // A copied item is untouched with its occurrence.
                    val task = if (entity == SyncEntity.TASK_ITEM) checkNotNull(image["task_id"]) else id
                    database.exec("DELETE FROM sync_row_state WHERE entity = 'task' AND id = '$task'")
                    database.exec("INSERT INTO sync_row_state (entity, id, generated_untouched) VALUES ('task', '$task', 1)")
                }
            }
            else -> {
                revision?.let { know(RowKey(entity, id), it) }
                suspend fun unit(name: String, change: JsonObject) {
                    val unit = checkNotNull(MergeUnits.find(entity, name))
                    val (from, to) = listOf("from", "to").map { unit.columnsOf(change.getValue(it)) }
                    unit.columns.forEach { column ->
                        entry(
                            column, WireColumnCodec.toStored(entity, column, from.getValue(column)),
                            WireColumnCodec.toStored(entity, column, to.getValue(column)), null,
                        )
                    }
                }
                operation.getValue("fields").jsonObject.forEach { (name, change) ->
                    unit(name, change.jsonObject)
                    change.jsonObject["dependent"]?.jsonObject?.forEach { (dependent, shift) -> unit(dependent, shift.jsonObject) }
                }
            }
        }
    }

    /** Without the IDs the builder chooses, with counted revisions, every column of a row and a delete's revision. */
    private fun comparable(change: JsonObject): JsonObject {
        if ("groupId" in change) {
            val intent = change.getValue("intent").jsonObject
            return JsonObject(
                mapOf(
                    "intent" to JsonObject(intent + listOfNotNull(intent.revision(CHAIN_REVISION)?.let { CHAIN_REVISION to JsonPrimitive(it) })),
                    "changes" to JsonArray(change.getValue("changes").jsonArray.map { comparable(it.jsonObject) }),
                ),
            )
        }
        val entity = SyncEntity.entries.single { it.wire == change.string("entity") }
        fun complete(name: String): Pair<String, JsonElement>? = (change[name] as? JsonObject)
            ?.let { name to if ("replaced_by" in it) it else PlannerFixtures.complete(entity, it) }
        val revision = change.revision("baseRevision")?.let { JsonPrimitive(it) } ?: JsonNull
        // The contract reads a create without an origin as the user's.
        val origin = ("origin" to JsonPrimitive("user")).takeIf { change.string("kind") == CREATE && "origin" !in change }
        return JsonObject(
            change - "opId" + listOfNotNull(origin, complete("values"), complete("base"), ("baseRevision" to revision).takeIf { "baseRevision" in change }),
        )
    }

    /** `"+2"` is two after the first revision. */
    private fun JsonObject.revision(name: String): Long? = stringOrNull(name)?.let { if (it.startsWith("+")) it.drop(1).toLong() + 1 else it.toLong() }

    private companion object {
        const val SERIES_ID = "10000000-0000-4000-8000-000000000004"
    }
}
