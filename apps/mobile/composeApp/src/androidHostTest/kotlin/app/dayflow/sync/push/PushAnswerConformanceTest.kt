package app.dayflow.sync.push

import app.dayflow.contract.PlannerFixtures
import app.dayflow.contract.contains
import app.dayflow.contract.string
import app.dayflow.contract.stringOrNull
import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.storedOf
import app.dayflow.sync.rules.MergeUnits
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The response side of `conformance/sync-push.json`. [PushServer] must give the answers of the file. The device then makes
 * the same changes itself, sends them, applies the answer twice and pulls: it must show what the server holds, and have
 * the listed entries and no others.
 */
@RunWith(RobolectricTestRunner::class)
class PushAnswerConformanceTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val withoutResults = "The answer has no results: the client (S1) and the engine (S6)." to listOf(
        "A protocol below the supported range is 426 and nothing is written",
        "A protocol above the supported range is 400 unsupported_protocol and nothing is written",
        "A data generation other than the stored one is 409 resetRequired with the generation and account",
        "protocol 2: an outcome goal raises the account and protocol 1 then needs an upgrade",
        "protocol 2: a batch frozen by protocol 1 replays its stored answer after the raise, with header 2 only",
    )
    private val malformed = "The device never sends such a change; the tests of refused changes use the answer itself." to listOf(
        "A dependent anywhere but schedule, with another column, or beside a reminder unit is invalid per op",
        "An unknown kind, restore, an unknown entity or a bad column is invalid per op and the rest applies",
        "A group with one invalid member is rejected whole and the next op still applies",
        "A null-base delete whose image differs is rejected changed with the row; an incomplete image is invalid",
        "group-too-large: a group over the member limit is rejected invalid/too_large and the unrelated operations apply",
        "intent-too-large: a group whose intent is over the size limit is rejected invalid/too_large and the unrelated operations apply",
    )

    private val impossibleHere = "The device's own tables or requests rule it out; the tests of the row writer and of single results have the case." to listOf(
        "Two recurring occurrences with one natural key: the second is natural_key_conflict with the existing row and no remap",
        "A category with a taken name is adjusted name_taken",
        "A content group with a stale mode is rejected group_conflict",
    )

    /** The entries of each case that has any, over all its devices, and whether a full resynchronization is needed. */
    private val expectedEntries = mapOf(
        "The same unit changed differently conflicts and shows both values" to "FIELD field_conflict",
        "Monday 10:00: a cleared day then a moved time conflicts and applies no part of the unit" to "FIELD field_conflict",
        "Monday 10:00: a moved time then a cleared day conflicts in the other order" to "FIELD field_conflict",
        "M3: two devices that change different goal dates conflict on the whole unit" to "FIELD field_conflict",
        "One op with a conflicting unit and a free unit applies the free one" to "FIELD field_conflict",
        "A derived reminder shift is not applied when its schedule unit conflicts" to "FIELD field_conflict",
        "A series group on a chain that moved is rejected chain_changed and returns the chain" to "SERIES chain_changed",
        "A delete group that leaves a live child is rejected changed with the parent and its children" to "NOTICE changed",
        "A delete after another device edited the row is rejected changed and returns the row" to "NOTICE changed",
        "Deleting twice is a noop, an update of a deleted row is rejected deleted with the tombstone" to "DELETED deleted",
        "An update or delete of an unknown row is rejected not_found" to "DELETED not_found",
        "A null-base delete of an unknown ID writes a tombstone and a later create of that ID is rejected deleted" to "DELETED deleted",
        "A task whose series does not exist is an invariant_conflict (T7)" to "INVARIANT T7",
        "Complete all is one group; a second device completing at another instant is a noop that keeps the server instant; a reopen is rejected" to "NOTICE completion_changed",
        "G4 and G5: invalid goal columns are rejected per operation and leave the account on protocol 1" to "INVALID invalid, INVARIANT G4, INVARIANT G5",
        "A planned day outside the week is an invariant_conflict and applies nothing" to "INVARIANT T2",
        "A category replacement chain that ends at nothing falls back to the first category and is adjusted category_replaced" to "NOTICE category_replaced",
        "A later write that references a deleted category is rewritten and adjusted" to "NOTICE category_replaced",
        "M17: a schedule group whose list item is linked to another live task saves the task and answers link_taken" to "NOTICE link_taken",
        "M16: a goal delete group clears the links of tasks the device never saw" to "NOTICE goal_deleted, NOTICE goal_deleted",
        "M3: a convert group whose source item another device already deleted still saves the new task" to "resync",
        "M3: a convert group whose source item moved to another task saves the new task and leaves the item alone" to "resync",
        "M3: a convert group whose source item never existed saves the new task and writes no tombstone for the source" to "resync",
        "M3: a convert group whose source item was edited in place is rejected group_conflict with the source row and no new task" to "SERIES group_conflict",
        "m3: a checklist item created under a tombstoned parent is rejected deleted (C2) with the parent tombstone and the parent as a deleted current row" to "DELETED deleted",
        "series-delete-unseen-generated-unbumped: a live occurrence the device never saw makes the whole-series delete changed, and nothing is written" to "NOTICE changed",
        "series-delete-unseen-generated-bumped: an occurrence generated elsewhere, with the series revision bumped, also makes the group changed" to "NOTICE changed",
        "series-delete-unseen-edited: an occurrence the user edited on another device is uncovered" to "NOTICE changed",
        "series-delete-unseen-completed: a completed occurrence is a live row and must be covered" to "NOTICE changed",
        "series-delete-unseen-with-items: the checklist items of an uncovered occurrence are returned with it" to "NOTICE changed",
        "series-delete-known-edited-elsewhere: a covered occurrence whose base is stale is changed and returned in current" to "NOTICE changed",
        "series-delete-with-unrelated: a changed series delete does not stop the unrelated operations of the batch" to "NOTICE changed",
        "replay-after-reset-adjustment: an adjusted create is a noop the second time" to "NOTICE category_replaced",
        "replay-after-reset-convert-group: a satisfied convert group is applied without a revision" to "resync",
        "series-delete-detach-conflict: a covered occurrence detached by the group but moved to another date elsewhere makes the group changed and is returned in current" to "NOTICE changed",
    )

    @Test
    fun theTestServerAnswersAsTheContract() = PlannerFixtures.runAll(PlannerFixtures.cases("sync-push.json"), mapOf(withoutResults, malformed)) { case ->
        val state = PlannerFixtures.state(case["before"]?.jsonObject)
        val account = PlannerServer(state.rows)
        state.tombstones.forEach { (key, tombstone) -> account.rows[key] = ServerRow.Gone(key, 1, tombstone.reason, tombstone.replacedBy) }
        val server = PushServer(account)
        var last: JsonObject? = null
        case.getValue("steps").jsonArray.map { it.jsonObject }.flatMapIndexed { step, content ->
            val response = content["body"]?.let { server.push(counted(it).jsonObject) } ?: checkNotNull(last)
            last = response
            decode(response)
            // A repeated batch gets the stored answer.
            val expected = content.getValue("expect").jsonObject["results"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            response.getValue("results").jsonArray.map { it.jsonObject }.zip(expected).mapIndexedNotNull { index, (actual, wanted) ->
                val absent = wanted["\$absent"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                "step $step, result $index: $actual, not $wanted".takeIf {
                    !contains(JsonObject(counted(wanted).jsonObject - "\$absent" - "units"), actual) || absent.any { it in actual }
                }
            }
        } + case["after"]?.jsonObject?.let { PlannerFixtures.differences(it, server.state(), exactTombstones = false) }.orEmpty()
    }

    @Test
    fun theDeviceEndsWhereTheServerIs() = PlannerFixtures.runAll(PlannerFixtures.cases("sync-push.json"), mapOf(withoutResults, malformed, impossibleHere)) { case ->
        runBlocking { problems(case) }
    }

    private suspend fun problems(case: JsonObject): List<String> = buildList {
        val state = PlannerFixtures.state(case["before"]?.jsonObject)
        val first = PushScene.open(databases, state.rows, state.tombstones)
        val scenes = HashMap<String, PushScene>()
        val entries = ArrayList<String>()
        case.getValue("steps").jsonArray.map { it.jsonObject }.filter { "body" in it }.forEachIndexed { step, content ->
            val changes = content.getValue("body").jsonObject.getValue("changes").jsonArray.map { it.jsonObject }
            suspend fun fresh() = PushScene.open(databases, state.rows, state.tombstones, first.account).also { scenes[content.string("device")] = it }
            suspend fun PushScene.frozen(): FrozenBatch? {
                changes.forEach { make(it) }
                return (device.builder.freezeNext(BatchLimits()) as? FreezeOutcome.Frozen)?.batch
            }
            var scene = scenes[content.string("device")]?.takeIf { it.canMake(changes) } ?: fresh()
            // A device that has the change already stands for one that sends it again after a reset, from its old state.
            val batch = scene.frozen() ?: fresh().also { scene = it }.frozen()
                ?: return@forEachIndexed Unit.also { add("step $step: there is nothing to send") }
            val answer = scene.answer(batch)
            scene.apply(batch, answer)
            val once = scene.planner.everything()
            scene.apply(batch, answer)
            if (scene.planner.everything() != once) add("step $step: the second apply changed something")
            // Entries of one answer have the same time, so their own order is by chance.
            entries += scene.entries().map { "${it.kind} ${it.code}" }.sorted()
            scene.pushAll()
            if (scene.runtime.value.resync) {
                entries += "resync"
                scene.resynchronize()
            }
            scene.pull()
            scene.differences().forEach { add("step $step: $it") }
            if (scene.device.pendingTransactions().isNotEmpty()) add("step $step: something is still pending")
            scene.entries().forEach { scene.device.database.exec("DELETE FROM sync_conflicts WHERE id = '${it.id}'") }
        }
        val expected = expectedEntries[case.string("name")].orEmpty()
        if (entries.joinToString() != expected) add("entries: ${entries.joinToString()}, not $expected")
    }

    private fun key(operation: JsonObject) = RowKey(SyncEntity.entries.single { it.wire == operation.string("entity") }, operation.string("id"))

    private fun operations(change: JsonObject) = change["changes"]?.jsonArray?.map { it.jsonObject } ?: listOf(change)

    private suspend fun PushScene.canMake(changes: List<JsonObject>) = changes.flatMap(::operations).all { operation ->
        (planner.row(key(operation)) == null) == (operation.string("kind") == CREATE)
    }

    /** Makes [change] with the planner's own tables, so the triggers capture it. */
    private suspend fun PushScene.make(change: JsonObject) {
        val intent = change["intent"]?.jsonObject
        val operations = operations(change)
        val replacement = operations.firstNotNullOfOrNull { it["values"]?.jsonObject?.get("replaced_by") }
        operations.filter { it.string("kind") != CREATE && planner.row(key(it)) == null }.forEach { operation ->
            // Another device's reset removed what this one still has.
            val name = key(operation).takeIf { it.entity == SyncEntity.CATEGORY }?.id?.let { mapOf("name" to JsonPrimitive(it), "name_key" to JsonPrimitive(it)) }
            planner.write(WriteOrigin.REMOTE) { create(key(operation), *(name.orEmpty() + operation["base"]?.jsonObject.orEmpty()).toList().toTypedArray()) }
            if ("base" !in operation || operation["baseRevision"]?.jsonPrimitive?.isString == true) device.know(key(operation), 1)
        }
        operations.filter { it.string("kind") == CREATE && planner.row(key(it)) != null }.forEach { operation ->
            // It created the row itself and never got the answer, or both devices did.
            planner.write(WriteOrigin.REMOTE) { delete(key(operation)) }
            device.database.exec("DELETE FROM sync_row_state WHERE id = '${operation.string("id")}'")
        }
        planner.write(
            origin = WriteOrigin.entries.single { it.id == (change.stringOrNull("origin") ?: "user") }.let { if (it == WriteOrigin.SEED) WriteOrigin.USER else it },
            intent = intent?.let {
                WriteIntent(GroupKind.entries.single { kind -> kind.id == it.string("kind") }, it.string("type"), it.stringOrNull("sourceTaskId")) {
                    replacement?.let { id -> put("replacementId", id) }
                    if ("chainRevision" in it) {
                        val pieces = operations.map(::key).filter { key -> key.entity == SyncEntity.TASK_SERIES }.map { key -> key.id }
                        put("chain", JsonObject(mapOf("id" to JsonPrimitive(CHAIN_ID), "pieces" to JsonObject((pieces + CHAIN_ID).associateWith { JsonPrimitive(1) }))))
                    }
                }
            },
        ) {
            operations.forEach { operation ->
                val key = key(operation)
                when (operation.string("kind")) {
                    CREATE -> create(key, *PlannerFixtures.complete(key.entity, operation.getValue("values").jsonObject).toList().toTypedArray())
                    UPDATE -> {
                        val fields = operation.getValue("fields").jsonObject
                        val units = fields.mapValues { it.value.jsonObject.getValue("to") } +
                            fields["schedule"]?.jsonObject?.get("dependent")?.jsonObject.orEmpty().mapValues { it.value.jsonObject.getValue("to") }
                        val row = checkNotNull(planner.row(key))
                        val wire = units.flatMap { (unit, value) -> checkNotNull(MergeUnits.find(key.entity, unit)).columnsOf(value).toList() }
                        val stored = checkNotNull(storedOf(key.entity, JsonObject(app.dayflow.sync.rows.wireOf(key.entity, row.values) + wire)))
                        edit(key, *stored.toList().toTypedArray())
                    }
                    else -> delete(key)
                }
            }
        }
        operations.filter { it.string("kind") == CREATE && "base" in it }.forEach { operation ->
            val base = PlannerFixtures.complete(key(operation).entity, operation.getValue("base").jsonObject).toString().replace("'", "''")
            device.database.exec("UPDATE sync_outbox SET from_value = '$base' WHERE entity_id = '${operation.string("id")}' AND kind = 'create'")
        }
    }

    /** `"+2"` is two after the first revision. */
    private fun counted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (name, value) ->
            val text = (value as? JsonPrimitive)?.takeIf { it.isString && name in REVISIONS }?.content
            if (text?.startsWith("+") == true) JsonPrimitive(text.drop(1).toLong() + 1) else counted(value)
        })
        is JsonArray -> JsonArray(element.map(::counted))
        else -> element
    }

    private companion object {
        const val CHAIN_ID = "10000000-0000-4000-8000-000000000004"
        val REVISIONS = setOf("revision", "previousRevision", "baseRevision", "chainRevision")
    }
}
