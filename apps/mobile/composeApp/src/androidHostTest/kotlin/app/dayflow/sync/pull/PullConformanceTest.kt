package app.dayflow.sync.pull

import app.dayflow.contract.PlannerChange
import app.dayflow.contract.PlannerFixtures
import app.dayflow.contract.string
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.writeAs
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.Tombstone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every pull of `conformance/sync-pull.json`, staged and applied on a device. The test server must give the answers of the
 * file, the device must ask for the pages the file asks for, and at the end it must show what the server holds.
 */
@RunWith(RobolectricTestRunner::class)
class PullConformanceTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val elsewhere = mapOf(
        "The snapshot and the pull after it: the bootstrap (S9)." to listOf(
            "snapshot-empty",
            "snapshot-populated",
            "snapshot-deterministic-pages",
            "snapshot-page-ends-at-entity-end",
            "snapshot-empty-entity-in-middle",
            "snapshot-retained-tombstones",
            "snapshot-first-page-generation",
            "snapshot-concurrent-changes-catch-up-complete",
            "retention-reset-then-snapshot-catch-up",
        ),
    )

    @Test
    fun everyPullCaseLeavesTheDeviceWithTheServersRows() = PlannerFixtures.runAll(PlannerFixtures.cases("sync-pull.json"), elsewhere) { case ->
        try {
            runBlocking { Run(case).drive() }
            emptyList()
        } catch (e: AssertionError) {
            listOf(e.message.orEmpty())
        }
    }

    private inner class Run(case: JsonObject) {
        private val steps = case.getValue("steps").jsonArray.map { resolved(it).jsonObject }
        private var next = 0
        private val server: PlannerServer
        private lateinit var scene: PullScene

        init {
            val removed = case["remove"]
            check(removed == null || removed == JsonPrimitive("all")) { "Only a whole account is removed in a pull case" }
            server = PlannerServer(if (removed == null) PlannerFixtures.state(case["before"]?.jsonObject).rows else emptyMap())
            server.intercept = ::answer
        }

        suspend fun drive() {
            scene = PullScene.open(databases, server)
            var pulls = 0
            while (true) {
                runServerSteps()
                val step = steps.getOrNull(next) ?: break
                prepare(step)
                val planner = scene.planner.everything()
                val outcome = scene.device.stage()
                assertEquals(planner, scene.planner.everything(), "staging is not visible")
                pulls++
                when (outcome) {
                    is StageOutcome.Complete -> {
                        assertEquals(server.lastRevision > (scene.device.database.stageDao().findStageMeta()?.upTo ?: -1), outcome.moreWaiting)
                        scene.device.apply()
                        if (!outcome.moreWaiting) scene.assertConverged()
                    }
                    is StageOutcome.Failed -> if (outcome.reply != SyncReply.NoAnswer) {
                        val expected = step.getValue("expect").jsonObject
                        val problem = outcome.reply as SyncReply.Problem
                        assertEquals(expected.getValue("http").jsonPrimitive.int, problem.status)
                        assertEquals(expected.getValue("problem").jsonObject.string("code"), problem.code)
                        scene.device.database.exec("DELETE FROM sync_stage_meta")
                    }
                    StageOutcome.WrongAccount -> error("It is the same account")
                }
            }
            assertTrue(pulls > 0, "nothing was pulled")
        }

        /** Every step up to the next pull. */
        private suspend fun runServerSteps() {
            while (next < steps.size && "pull" !in steps[next]) {
                val step = steps[next++]
                val expected = step["expect"]?.jsonObject
                when {
                    "converged" in step -> scene.assertConverged()
                    "body" in step -> if (expected?.get("http")?.jsonPrimitive?.int == 200) {
                        push(step.getValue("body").jsonObject.getValue("changes").jsonArray)
                        assertEquals(expected.getValue("revision").jsonPrimitive.long, server.lastRevision)
                    }
                    "retention" in step -> {
                        server.prunedThrough = checkNotNull(expected).getValue("prunedThrough").jsonPrimitive.long
                        server.rows.values.removeAll { it is ServerRow.Gone && it.revision <= server.prunedThrough }
                    }
                    // The age of records and a repeated push do not concern a pull.
                    "clock" in step || "replay" in step -> Unit
                    else -> error("Unknown step ${step.keys}")
                }
            }
        }

        /** Puts the device where [step] says that it pulls from. */
        private suspend fun prepare(step: JsonObject) {
            val database = scene.device.database
            val pull = step.getValue("pull").jsonObject
            step["headers"]?.jsonObject?.get("dayflow-data-generation")?.let {
                database.exec("UPDATE sync_state SET data_generation = ${it.jsonPrimitive.content}")
            }
            if (database.stageDao().findStageMeta() != null) return
            val cursor = pull["cursor"]?.jsonPrimitive?.longOrNull ?: return
            val upTo = pull["upTo"]?.jsonPrimitive?.long
            when {
                cursor == 0L -> {
                    val tables = SyncEntity.entries.map { it.table }.asReversed() + "sync_row_state"
                    database.writeAs(WriteOrigin.REMOTE, *tables.map { "DELETE FROM $it" }.toTypedArray())
                    database.exec("UPDATE sync_state SET cursor = 0")
                    if (upTo != null) database.exec("INSERT INTO sync_stage_meta (id, kind, data_generation, up_to, next_cursor) VALUES (1, 'pull', 1, $upTo, 0)")
                }
                // The run began earlier: its first page fixes `upTo`, and the case takes over from the second.
                upTo != null && isPossible(step) -> database.exec("UPDATE sync_state SET cursor = $SEED")
                else -> database.exec("UPDATE sync_state SET cursor = $cursor")
            }
        }

        /** Whether this client can send the request of [step] at all. */
        private fun isPossible(step: JsonObject) = step.getValue("expect").jsonObject.getValue("http").jsonPrimitive.int != 400

        private suspend fun answer(request: ChangesRequest): SyncReply<ChangesPage> {
            runServerSteps()
            val step = steps.getOrNull(next) ?: return server.answer(request)
            val pull = step.getValue("pull").jsonObject
            val expected = step.getValue("expect").jsonObject
            if (!isPossible(step)) {
                next++
                return SyncReply.Problem(400, expected.getValue("problem").jsonObject.string("code"))
            }
            val limit = pull["limit"]?.jsonPrimitive?.int ?: PULL_PAGE_CHANGES
            val cursor = pull["cursor"]?.jsonPrimitive?.long
            if (cursor != null && request.cursor < cursor) return server.answer(request.copy(limit = limit))
            next++
            if (cursor != null) assertEquals(cursor, request.cursor)
            if ("upTo" in pull) assertEquals(pull.getValue("upTo").jsonPrimitive.long, request.upTo)
            val reply = server.answer(request.copy(limit = limit))
            if (reply is SyncReply.Ok) {
                val body = json(reply.value)
                assertTrue(includes(expected - "http" - "absent", body), "step ${next - 1}: $body")
                assertEquals(emptyList(), expected["absent"]?.jsonArray.orEmpty().filter { it.jsonPrimitive.content in body })
            }
            // The case asks for the same page again: the first answer was lost.
            return if (steps.getOrNull(next)?.get("pull") == pull) SyncReply.NoAnswer else reply
        }

        private fun push(changes: JsonArray) {
            val live = server.rows.values.filterIsInstance<ServerRow.Live>().associate { it.key to it.values }
            val gone = server.rows.values.filterIsInstance<ServerRow.Gone>().associate { it.key to Tombstone(it.reason, it.revision, it.replacedBy) }
            val change = PlannerChange(PlannerState(live, gone))
            changes.map { it.jsonObject }.flatMap { it["changes"]?.jsonArray?.map(JsonElement::jsonObject) ?: listOf(it) }.forEach { operation ->
                val key = RowKey(SyncEntity.entries.single { it.wire == operation.string("entity") }, operation.string("id"))
                when (operation.string("kind")) {
                    "create" -> change.create(key, operation.getValue("values").jsonObject)
                    "update" -> operation.getValue("fields").jsonObject.forEach { (unit, sides) ->
                        change.update(key, unit, UnitChange(sides.jsonObject.getValue("from"), sides.jsonObject.getValue("to")))
                    }
                    else -> change.delete(key, null)
                }
            }
            val after = change.evaluate().after
            val written = after.rows.filter { (key, values) -> live[key] != values }.map { (key, values) -> ServerRow.Live(key, 0, values) }
            val removed = (live.keys - after.rows.keys).map { key ->
                val tombstone = after.tombstones.getValue(key)
                ServerRow.Gone(key, 0, tombstone.reason, tombstone.replacedBy)
            }
            server.commit(*(written + removed).toTypedArray())
        }
    }

    private companion object {
        /** `"+n"` is the seed revision plus `n`. */
        fun resolved(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.mapValues { resolved(it.value) })
            is JsonArray -> JsonArray(element.map(::resolved))
            is JsonPrimitive -> if (element.isString && Regex("\\+\\d+").matches(element.content)) JsonPrimitive(SEED + element.content.toLong()) else element
        }

        /** The answer as the contract writes it. */
        fun json(page: ChangesPage): JsonObject = buildJsonObject {
            put("accountId", page.accountId)
            put("dataGeneration", page.dataGeneration)
            put("upTo", page.upTo)
            put("changes", JsonArray(page.changes.map(::json)))
            put("nextCursor", page.nextCursor)
            put("hasMore", page.hasMore)
            page.lastRevision?.let { put("lastRevision", it) }
        }

        fun json(row: ServerRow): JsonObject = buildJsonObject {
            put("entity", row.key.entity.wire)
            put("id", row.key.id)
            put("revision", row.revision)
            when (row) {
                is ServerRow.Live -> put("values", row.values)
                is ServerRow.Gone -> {
                    put("deleted", true)
                    put("reason", row.reason.name.lowercase())
                }
            }
        }

        fun includes(expected: Map<String, JsonElement>, actual: JsonObject): Boolean =
            expected.all { (name, value) -> actual[name]?.let { includes(value, it) } == true }

        fun includes(expected: JsonElement, actual: JsonElement): Boolean = when (expected) {
            is JsonObject -> actual is JsonObject && includes(expected.toMap(), actual)
            is JsonArray -> actual is JsonArray && actual.size == expected.size && expected.indices.all { includes(expected[it], actual[it]) }
            is JsonPrimitive -> expected == actual
        }
    }
}
