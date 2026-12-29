package app.dayflow.sync.bootstrap

import app.dayflow.contract.PlannerFixtures
import app.dayflow.contract.string
import app.dayflow.contract.stringOrNull
import app.dayflow.data.TestDatabases
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.pull.ChangesRequest
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.pull.SEED
import app.dayflow.sync.push.PushScene
import app.dayflow.sync.push.PushServer
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every case of `conformance/sync-pull.json` with a snapshot. First the test server must give the answers of the file; then
 * a device takes over the account in pages of the case's size, with what the case changes in between, and must show what the
 * server holds.
 */
@RunWith(RobolectricTestRunner::class)
class SnapshotConformanceTest {
    private val databases = TestDatabases()
    private val cases = PlannerFixtures.cases("sync-pull.json").filter { case -> case.steps().any { "snapshot" in it } }

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun theFileHasTheCasesOfTheBootstrap() = assertEquals(
        setOf(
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
        cases.map { it.string("name") }.toSet(),
    )

    @Test
    fun theTestServerGivesTheAnswersOfTheFile() = PlannerFixtures.runAll(cases, emptyMap()) { case ->
        failures { Answers(server(case)).check(case.steps()) }
    }

    @Test
    fun aDeviceShowsTheAccountAfterEveryCase() = PlannerFixtures.runAll(cases, emptyMap()) { case ->
        failures { runBlocking { bootstrap(case) } }
    }

    private fun failures(run: () -> Unit): List<String> = try {
        run()
        emptyList()
    } catch (e: AssertionError) {
        listOf(e.message.orEmpty())
    }

    private suspend fun bootstrap(case: JsonObject) {
        val account = server(case)
        val isEmpty = account.rows.isEmpty()
        val scene = if (isEmpty) BootstrapScene.fresh(databases, account) else BootstrapScene(PushScene.open(databases, existing = account))
        val steps = case.steps()
        val first = steps.indexOfFirst { "snapshot" in it }
        val changes = steps.drop(first).filter { it.isChange() }.toMutableList()
        steps.take(first).forEach { account.change(it) }
        scene.api.onSnapshot = { request ->
            // Between the first page and the second one.
            if (request.after != null) while (changes.isNotEmpty()) account.change(changes.removeAt(0))
            null
        }
        val limit = steps[first].getValue("snapshot").jsonObject["limit"]?.jsonPrimitive?.int ?: 500
        assertIs<BootstrapOutcome.Done>(scene.bootstrap(if (isEmpty) BootstrapReason.FIRST else BootstrapReason.RESET, limit))
        assertEquals(account.lastRevision to account.generation, scene.position())
        if (isEmpty) scene.scene.pushAll()
        scene.scene.assertConverged()
    }

    /** Asks for each snapshot and pull of a case as it is written. */
    private class Answers(private val account: PlannerServer) {
        private val api = SnapshotServer(account)
        private var next: String? = null

        fun check(steps: List<JsonObject>) = steps.forEachIndexed { index, step ->
            val expected = step["expect"]?.jsonObject ?: JsonObject(emptyMap())
            when {
                "snapshot" in step -> checkSnapshot(step, expected, "step $index")
                "pull" in step -> checkPull(step.getValue("pull").jsonObject, expected, "step $index")
                step.isChange() -> {
                    account.change(step)
                    expected["revision"]?.let { assertEquals(it.jsonPrimitive.long, account.lastRevision, "step $index") }
                }
            }
        }

        private fun checkSnapshot(step: JsonObject, expected: JsonObject, name: String) {
            val asked = step.getValue("snapshot").jsonObject
            val after = asked.stringOrNull("after").let { if (it == "next") next else it }
            val header = step["headers"]?.jsonObject?.get("dayflow-data-generation")
            val generation = when {
                header == null -> account.generation.takeIf { after != null }
                else -> header.jsonPrimitive.contentOrNull?.toLong()
            }
            val reply = api.answer(SnapshotRequest(generation, after, asked["limit"]?.jsonPrimitive?.int ?: 500))
            if (reply !is SyncReply.Ok) return checkProblem(reply, expected, name)
            assertEquals(200, expected.getValue("http").jsonPrimitive.int, name)
            checkPage(reply.value, expected, name)
            next = reply.value.next
        }

        private fun checkPage(page: SnapshotPage, expected: JsonObject, name: String) {
            assertEquals(expected.getValue("hasMore").jsonPrimitive.boolean, page.hasMore, name)
            expected["startRevision"]?.let { assertEquals(it.jsonPrimitive.long, page.startRevision, name) }
            expected["dataGeneration"]?.let { assertEquals(it.jsonPrimitive.long, page.dataGeneration, name) }
            expected["next"]?.let { assertEquals(it.jsonPrimitive.content, page.next, name) }
            expected["rows"]?.let { rows ->
                assertEquals(
                    rows.jsonArray.map { it.jsonPrimitive.content },
                    page.rows.filterIsInstance<ServerRow.Live>().map { "${it.key.entity.wire}:${it.key.id}" }, name,
                )
            }
            expected["tombstones"]?.let { rows ->
                val tombstones = page.rows.filterIsInstance<ServerRow.Gone>()
                assertEquals(rows.jsonArray.map { it.jsonObject.string("entity") to it.jsonObject.string("id") }, tombstones.map { it.key.entity.wire to it.key.id }, name)
                rows.jsonArray.map { it.jsonObject }.zip(tombstones).forEach { (row, tombstone) ->
                    row["revision"]?.let { assertEquals(it.jsonPrimitive.long, tombstone.revision, name) }
                    row["reason"]?.let { assertEquals(it.jsonPrimitive.content, tombstone.reason.name.lowercase(), name) }
                    row["replacedBy"]?.let { assertEquals(it.jsonPrimitive.content, tombstone.replacedBy, name) }
                }
            }
            val absent = expected["absent"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
            if ("next" in absent) assertEquals(null, page.next, name)
            if ("startRevision" in absent) assertEquals(null, page.startRevision, name)
        }

        private fun checkPull(pull: JsonObject, expected: JsonObject, name: String) {
            val reply = account.answer(ChangesRequest(account.generation, pull.getValue("cursor").jsonPrimitive.long, null, 500))
            if (reply !is SyncReply.Ok<ChangesPage>) return checkProblem(reply, expected, name)
            assertEquals(expected.getValue("upTo").jsonPrimitive.long, reply.value.upTo, name)
            assertEquals(expected.getValue("lastRevision").jsonPrimitive.long, reply.value.lastRevision, name)
            expected["changes"]?.let { assertEquals(it.jsonArray.size, reply.value.changes.size, name) }
        }

        private fun checkProblem(reply: SyncReply<*>, expected: JsonObject, name: String) {
            val problem = assertIs<SyncReply.Problem>(reply, name)
            assertEquals(expected.getValue("http").jsonPrimitive.int, problem.status, name)
            assertEquals(expected.getValue("problem").jsonObject.string("code"), problem.code, name)
        }
    }

    private companion object {
        fun JsonObject.steps(): List<JsonObject> = getValue("steps").jsonArray.map { resolved(it).jsonObject }

        fun JsonObject.isChange() = "body" in this || "retention" in this || "setGeneration" in this

        /** `"+n"` is the seed revision plus `n`, which is 0 for an account without rows. */
        fun resolved(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.mapValues { resolved(it.value) })
            is JsonArray -> JsonArray(element.map(::resolved))
            is JsonPrimitive -> if (element.isString && Regex("\\+\\d+").matches(element.content)) JsonPrimitive(SEED + element.content.toLong()) else element
        }

        fun server(case: JsonObject): PlannerServer {
            val state = PlannerFixtures.state(case["before"]?.jsonObject)
            val removed = (case["remove"] as? JsonObject).orEmpty().flatMap { (table, ids) ->
                ids.jsonArray.map { RowKey(PlannerFixtures.entity(table), it.jsonPrimitive.content) }
            }
            if (case["remove"] is JsonPrimitive) return PlannerServer(emptyMap())
            return PlannerServer(state.rows - removed.toSet()).also { server ->
                state.tombstones.forEach { (key, tombstone) -> server.rows[key] = ServerRow.Gone(key, SEED, tombstone.reason, tombstone.replacedBy) }
            }
        }

        /** What another device or the server itself does in [step]; anything else changes no rows. */
        fun PlannerServer.change(step: JsonObject) {
            step["setGeneration"]?.let { generation = it.jsonPrimitive.long }
            step["retention"]?.let {
                prunedThrough = step.getValue("expect").jsonObject.getValue("prunedThrough").jsonPrimitive.long
                rows.values.removeAll { it is ServerRow.Gone && it.revision <= prunedThrough }
            }
            val known = SyncEntity.entries.map { it.wire }
            val changes = step["body"]?.jsonObject?.get("changes")?.jsonArray.orEmpty().filter { it.jsonObject.string("entity") in known }
            if (changes.isNotEmpty()) PushServer(this).push(JsonObject(mapOf("changes" to JsonArray(changes))))
        }
    }
}
