package app.dayflow.sync.migration

import app.dayflow.backup.AndroidPrivateDirectory
import app.dayflow.backup.FileSeal
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.contract.ContractFiles
import app.dayflow.contract.PlannerFixtures
import app.dayflow.data.TestDatabases
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.OpenedUpload
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.UploadMode
import app.dayflow.sync.wire.UploadRequest
import app.dayflow.sync.wire.UploadResult
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * `conformance/migration-upload.json` with [UploadSession] as the client. The cases also check [MigrationServer], on which the
 * other tests of the migration rely. Which field an `invalid` names is not checked: the app does not read it.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationConformanceTest {
    private val cases = Json.parseToJsonElement(ContractFiles.conformance("migration-upload.json")).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    private class Client(val server: MigrationServer, val uploads: UploadSession, val files: AndroidPrivateDirectory)

    private fun document(spec: JsonElement): ByteArray {
        val rows = PlannerFixtures.state(null).rows
        val sections = SyncEntity.entries.associate { entity ->
            entity.wire to JsonArray(rows.filterKeys { it.entity == entity }.map { (key, values) -> JsonObject(mapOf("id" to JsonPrimitive(key.id), "values" to values)) })
        }
        val extra = (spec as? JsonObject)?.get("extraSections")?.jsonObject.orEmpty()
        return JsonObject(mapOf("format" to JsonPrimitive("app.dayflow.upload"), "version" to JsonPrimitive(1), "sections" to JsonObject(sections + extra)))
            .toString().encodeToByteArray()
    }

    /** What the client has to make of an answer. */
    private fun assertDecision(problem: String, outcome: UploadOutcome) {
        when (problem) {
            "aborted" -> assertSame(UploadOutcome.Superseded, outcome)
            "account_not_empty" -> assertSame(UploadOutcome.AccountNotEmpty, outcome)
            "invalid" -> assertEquals("invalid", assertIs<UploadOutcome.Refused>(outcome).code)
            else -> error("A new problem in the contract: $problem")
        }
    }

    private fun assertBody(expected: JsonObject, result: UploadResult) = expected.forEach { (name, value) ->
        when (name) {
            "mode" -> assertEquals(value.jsonPrimitive.content, result.mode.id)
            "revision" -> assertEquals(value.jsonPrimitive.int.toLong(), result.revision)
            "dataGeneration" -> assertEquals(value.jsonPrimitive.int.toLong(), result.dataGeneration)
            "conflicts" -> assertEquals(value.jsonArray.size, result.conflicts.size)
            else -> error("A new member in the contract: $name")
        }
    }

    @Test
    fun theClientUnderstandsEveryCase() {
        assertEquals(7, cases.size)
        for (case in cases) runBlocking {
            val clock = TestClock(Instant.parse("2027-01-04T08:00:00Z"))
            val account = if (case.text("account") == "empty") PlannerServer(emptyMap()) else PlannerServer()
            val server = MigrationServer(account, clock)
            val root = File(TestDatabases().context.cacheDir, "conformance-${System.nanoTime()}")
            val files = AndroidPrivateDirectory(root) { null }
            try {
                play(case, Client(server, UploadSession(server, files), files), clock)
            } catch (e: AssertionError) {
                throw AssertionError("${case.text("name")}: ${e.message}", e)
            } finally {
                root.deleteRecursively()
            }
        }
    }

    private suspend fun play(case: JsonObject, client: Client, clock: TestClock) {
        var id = ""
        var mode = UploadMode.INITIAL
        var file: UploadFile? = null
        var parts = 1
        var last: UploadResult? = null
        for (step in case.getValue("steps").jsonArray.map { it.jsonObject }) {
            val expected = step["expect"]?.jsonObject
            val problem = expected?.text("problem")
            val body = expected?.get("body")?.jsonObject
            step["open"]?.jsonObject?.let { open ->
                mode = checkNotNull(UploadMode.of(open.text("mode")))
                parts = open.getValue("parts").jsonPrimitive.int
                val seal = client.files.write("document", document(step.getValue("document")))
                file = UploadFile("document", seal, mode, open.text("restoreId"))
                val reply = assertIs<SyncReply.Ok<*>>(client.server.open("t", UploadRequest(mode, open.text("restoreId"), seal.size, parts, seal.sha256)))
                val opened = reply.value as OpenedUpload
                id = opened.uploadId
                assertEquals(body?.text("state") == "committed", opened.result != null)
            }
            step["chunks"]?.let { chunks ->
                val indices = if (chunks is JsonArray) chunks.map { it.jsonPrimitive.int } else (0 until parts).toList()
                val sent = checkNotNull(file)
                val size = ((sent.seal.size + parts - 1) / parts).toInt()
                indices.forEach { index ->
                    val reply = client.server.chunk("t", id, index, client.files.readRange("document", index.toLong() * size, size))
                    if (problem == null) assertIs<SyncReply.Ok<*>>(reply) else assertEquals(problem, assertIs<SyncReply.Problem>(reply).code)
                }
                // The client's own way into the same session ends the same way.
                if (problem != null) assertDecision(problem, client.uploads.send("t", sent, id, {}, {}))
            }
            if ("commit" in step) {
                val outcome = client.uploads.commit("t", id, mode)
                if (problem != null) assertDecision(problem, outcome) else {
                    val result = assertIs<UploadOutcome.Committed>(outcome).result
                    if (expected?.get("identical") != null) assertEquals(last, result)
                    if (body != null) assertBody(body, result)
                    last = result
                }
            }
            if ("abort" in step) {
                val outcome = client.uploads.abort("t", id, mode)
                if (body?.text("status") == "already_committed") assertEquals(last, assertIs<UploadOutcome.Committed>(outcome).result) else assertSame(UploadOutcome.Superseded, outcome)
            }
            step.text("clock")?.let {
                assertEquals("+7d+1ms", it)
                clock.advanceBy(7.days + 1.milliseconds)
            }
        }
    }

    /** A document is cut at the right places, whatever its size is, and read from the disk piece by piece. */
    @Test
    fun aDocumentArrivesWhole() = runBlocking {
        val root = File(TestDatabases().context.cacheDir, "chunks-${System.nanoTime()}")
        try {
            val files = AndroidPrivateDirectory(root) { null }
            val bytes = document(JsonPrimitive("baseline"))
            val seal = files.write("document", bytes)
            assertEquals(FileSeal(Sha256BackupDigest.sha256Hex(bytes), bytes.size.toLong()), seal)
            for (chunk in listOf(bytes.size, bytes.size - 1, 1_000)) {
                val server = MigrationServer(PlannerServer(emptyMap()), TestClock(Instant.parse("2027-01-04T08:00:00Z")))
                val order = ArrayList<String>()
                val outcome = UploadSession(server, files, chunk).send(
                    "t", UploadFile("document", seal, UploadMode.INITIAL), null, onOpened = { order += "open ${server.calls.size}" }, beforeCommit = { order += "commit ${server.calls.size}" },
                )
                assertIs<UploadOutcome.Committed>(outcome)
                val count = (bytes.size + chunk - 1) / chunk
                assertEquals(listOf("open 1", "commit ${count + 1}"), order, "each step is stored before its request")
                assertTrue(server.calls.count { it == "chunk" } == count)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
