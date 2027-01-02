package app.dayflow.sync.wire

import app.dayflow.contract.ContractFiles
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** [KtorSyncApi] against the examples and conformance cases in `packages/contracts`, on Ktor's MockEngine. */
class KtorSyncApiTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun example(name: String) = ContractFiles.example("sync-$name.json")

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun with(json: String, vararg members: Pair<String, JsonElement>) = JsonObject(json(json) + members).toString()

    private fun without(json: String, key: String) = JsonObject(json(json) - key).toString()

    private fun api(answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        KtorSyncApi(MockEngine { request -> requests += request; answer(request) }, "https://api.example.invalid/")

    private fun api(status: Int, body: String, retryAfter: String? = null) = api {
        respond(body, HttpStatusCode.fromValue(status), if (retryAfter == null) headersOf() else headersOf(HttpHeaders.RetryAfter, retryAfter))
    }

    private fun push(status: Int, body: String, retryAfter: String? = null) =
        runBlocking { api(status, body, retryAfter).push(TOKEN, PushRequest("b-1", 3, "{}")) }

    private fun changes(body: String) = runBlocking { api(200, body).changes(TOKEN, 3, 0, null, 500) }

    private fun snapshot(body: String, after: String? = null) =
        runBlocking { api(200, body).snapshot(TOKEN, if (after == null) null else 3, after, 500) }

    private fun <T> SyncReply<T>.value(): T = assertIs<SyncReply.Ok<T>>(this).value

    private fun assertHeaders(request: HttpRequestData, generation: String?) {
        assertEquals("Bearer $TOKEN", request.headers[HttpHeaders.Authorization])
        assertEquals("2", request.headers["Dayflow-Sync-Protocol"])
        assertEquals(generation, request.headers["Dayflow-Data-Generation"])
        assertEquals("application/json,application/problem+json", request.headers.getAll(HttpHeaders.Accept)?.joinToString(","))
    }

    @Test
    fun aPushSendsTheGivenBytes() {
        // Neither the order, the spacing, the escapes nor the unknown member would survive another encoding.
        val body = "{ \"batchId\":\"b-1\",\n\"b\" : 1.0, \"a\":\"\\u0041 Работа \uD83C\uDFC3\" }\n"
        runBlocking { api(200, example("push-response")).push(TOKEN, PushRequest("b-1", 3, body)) }.value()
        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://api.example.invalid/v1/sync/push", request.url.toString())
        assertHeaders(request, generation = "3")
        assertEquals("b-1", request.headers["Idempotency-Key"])
        val content = assertIs<OutgoingContent.ByteArrayContent>(request.body)
        assertEquals("application/json", content.contentType.toString())
        assertContentEquals(body.encodeToByteArray(), content.bytes())
    }

    @Test
    fun aPullSendsUpToOnlyAfterTheFirstPage() {
        val api = api(200, example("changes-response"))
        runBlocking {
            api.changes(TOKEN, generation = 3, cursor = 0, upTo = null, limit = 500)
            api.changes(TOKEN, generation = 3, cursor = 1251, upTo = 9_007_199_254_740_991, limit = 1000)
        }
        assertEquals(
            listOf(
                "https://api.example.invalid/v1/sync/changes?cursor=0&limit=500",
                "https://api.example.invalid/v1/sync/changes?cursor=1251&upTo=9007199254740991&limit=1000",
            ),
            requests.map { it.url.toString() },
        )
        for (request in requests) {
            assertEquals(HttpMethod.Get, request.method)
            assertHeaders(request, generation = "3")
            assertNull(request.headers["Idempotency-Key"])
        }
    }

    @Test
    fun theFirstSnapshotPageSendsNoGeneration() {
        val api = api(200, example("snapshot-response"))
        runBlocking {
            api.snapshot(TOKEN, generation = null, after = null, limit = 500)
            api.snapshot(TOKEN, generation = 3, after = "category:fitness", limit = 500)
        }
        val (first, second) = requests
        assertEquals(HttpMethod.Get, first.method)
        assertEquals("https://api.example.invalid/v1/sync/snapshot?limit=500", first.url.toString())
        assertHeaders(first, generation = null)
        assertEquals("/v1/sync/snapshot", second.url.encodedPath)
        assertEquals(listOf("category:fitness"), second.url.parameters.getAll("after"))
        assertHeaders(second, generation = "3")
    }

    /** A new example must be added here with the value it stands for. */
    @Test
    fun everySyncExampleIsRead() {
        val problems = mapOf(
            "push-batch-too-complex" to SyncReply.Problem(413, "batch_too_complex", processedChanges = 1250),
            "push-batch-too-large" to SyncReply.Problem(413, "batch_too_large", maxChanges = 400),
            "push-busy-timeout" to SyncReply.Problem(503, "sync_busy", retryAfterSeconds = 5, reason = "timeout"),
            "push-idempotency-mismatch" to SyncReply.Problem(422, "idempotency_mismatch"),
            "push-reset-required" to SyncReply.Problem(409, "resetRequired", dataGeneration = 4, accountId = ACCOUNT),
            "push-unsupported-protocol" to SyncReply.Problem(400, "unsupported_protocol"),
            "push-upgrade-required" to SyncReply.Problem(426, "client_upgrade_required"),
        )
        for ((name, problem) in problems) {
            assertEquals(problem, push(problem.status, example(name), problem.retryAfterSeconds?.toString()), name)
        }
        val answers = setOf("push-response", "changes-response", "changes-final-response", "snapshot-response", "snapshot-last-page-response")
        val files = File(checkNotNull(System.getProperty("dayflow.contracts")), "examples").list().orEmpty().filter { it.startsWith("sync-") }
        assertEquals((problems.keys + answers + "push-request" + "push-outcome-goal-request").map { "sync-$it.json" }.toSet(), files.toSet())
    }

    @Test
    fun thePushExampleIsRead() {
        val task = RowKey(SyncEntity.TASK, "6a0d9e52-1c3b-4f7a-9d2e-8b4c5f6a7d10")
        val op = ChangeResult.Op(
            "o1", ResultStatus.APPLIED, code = null, revision = 1301, previousRevision = 1188, conflicts = emptyList(), row = null,
            current = emptyList(), tombstone = null, existingId = null, rule = null, adjustments = emptyList(), errors = emptyList(),
        )
        val expected = listOf(
            op,
            op.copy(opId = "o2", status = ResultStatus.NOOP, revision = null, previousRevision = null),
            op.copy(
                opId = "o3", status = ResultStatus.CONFLICT, code = "field_conflict", revision = null, previousRevision = null,
                conflicts = listOf(UnitConflict("title", JsonPrimitive("Gym 1h"))),
                row = ServerRow.Live(task, 1240, json("""{"title":"Gym 1h","category_id":"fitness","created_at":"2027-01-02T09:30:00.000Z"}""")),
            ),
            op.copy(
                opId = "o4", status = ResultStatus.REJECTED, code = "deleted", revision = null, previousRevision = null,
                tombstone = Tombstone(TombstoneReason.DELETED, 1250, replacedBy = null),
            ),
            op.copy(
                opId = "o5", status = ResultStatus.ADJUSTED, previousRevision = null,
                adjustments = listOf(
                    Adjustment(
                        RowKey(SyncEntity.TASK, "7e1f2a3b-4c5d-4e6f-8a9b-0c1d2e3f4a5b"), "category_replaced", "category_id", JsonPrimitive("work_tasks"),
                    ),
                ),
            ),
            ChangeResult.Group(
                "g1", ResultStatus.APPLIED, code = null, revision = 1301,
                rows = listOf(GroupRow(RowKey(SyncEntity.TASK_SERIES, "9c8b7a6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d"), 1301, 1200, deleted = false)),
                current = emptyList(), chain = emptyList(), rule = null, adjustments = emptyList(), errors = emptyList(),
            ),
        )
        assertEquals(PushResponse(ACCOUNT, 3, 1301, expected), push(200, example("push-response")).value())
    }

    @Test
    fun thePullExamplesAreRead() {
        val page = changes(example("changes-response")).value()
        val values = json(example("changes-response")).getValue("changes").jsonArray[0].jsonObject.getValue("values").jsonObject
        val expected = listOf(
            ServerRow.Live(RowKey(SyncEntity.TASK, "6a0d9e52-1c3b-4f7a-9d2e-8b4c5f6a7d10"), 1250, values),
            ServerRow.Gone(RowKey(SyncEntity.CATEGORY, "8f1e2d3c-4b5a-4968-8776-655443322110"), 1251, TombstoneReason.DELETED, "random"),
            ServerRow.Gone(RowKey(SyncEntity.TASK, "7e1f2a3b-4c5d-4e6f-8a9b-0c1d2e3f4a5b"), 1251, TombstoneReason.DELETED, null),
        )
        assertEquals(ChangesPage(ACCOUNT, 3, 1410, expected, 1251, hasMore = true, lastRevision = null), page)

        val final = changes(example("changes-final-response")).value()
        assertEquals(listOf(1410L, 1410L, 1412L), listOf(final.upTo, final.nextCursor, final.lastRevision))
        assertFalse(final.hasMore)
        assertEquals(RowKey(SyncEntity.GOAL, "3c2b1a09-8f7e-4d6c-9b5a-493827160514"), final.changes.single().key)
    }

    @Test
    fun theSnapshotExamplesAreRead() {
        val first = snapshot(example("snapshot-response")).value()
        assertEquals(
            listOf(ACCOUNT, 3L, 1410L, "category:fitness", true),
            listOf(first.accountId, first.dataGeneration, first.startRevision, first.next, first.hasMore),
        )
        assertEquals(RowKey(SyncEntity.CATEGORY, "fitness"), assertIs<ServerRow.Live>(first.rows[0]).key)
        assertEquals("random", assertIs<ServerRow.Gone>(first.rows[1]).replacedBy)
        assertEquals(2, first.rows.size)

        val last = snapshot(example("snapshot-last-page-response"), after = "category:fitness").value()
        assertEquals(listOf(null, null, false), listOf(last.startRevision, last.next, last.hasMore))
        assertEquals(listOf(1388L, 1402L), last.rows.map { it.revision })
    }

    /** The expected results are subsets, so the members a full answer always has are filled in. */
    @Test
    fun everyResultOfTheConformanceCasesIsRead() {
        val statuses = mutableSetOf<String>()
        val codes = mutableSetOf<String?>()
        for (case in Json.parseToJsonElement(ContractFiles.conformance("sync-push.json")).jsonArray) {
            for (step in case.jsonObject.getValue("steps").jsonArray) {
                for (expected in step.jsonObject.getValue("expect").jsonObject["results"]?.jsonArray.orEmpty()) {
                    val result = resolved(expected).jsonObject
                    val conflict = json("""{"field":${result["field"] ?: "\"title\""},"server":null}""")
                    val conflicts = result["conflicts"] ?: JsonArray(if (result.text("status") == "conflict") listOf(conflict) else emptyList())
                    val filled = result.filterKeys { it in COMPLETE_MEMBERS } + ("conflicts" to conflicts)
                    val read = push(200, with(example("push-response"), "results" to JsonArray(listOf(JsonObject(filled))))).value().results.single()
                    assertEquals(result.text("status"), read.status.name.lowercase())
                    assertEquals(result.text("code"), read.code)
                    val adjustments = if (read is ChangeResult.Op) read.adjustments else (read as ChangeResult.Group).adjustments
                    assertEquals(result["adjustments"]?.jsonArray.orEmpty().map { it.jsonObject["value"] }, adjustments.map { it.value })
                    statuses += read.status.name
                    codes += read.code
                }
            }
        }
        assertEquals(ResultStatus.entries.map { it.name }.toSet(), statuses)
        assertEquals(true, codes.containsAll(setOf("already_generated", "chain_changed", "changed", "group_conflict", "natural_key_conflict")))
    }

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull

    /** The fixture's shorthand: `"+n"` is the seed revision plus n, and `$contains` lists some elements. */
    private fun resolved(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> element["\$contains"]?.let(::resolved) ?: JsonObject(element.mapValues { resolved(it.value) })
        is JsonArray -> JsonArray(element.map(::resolved))
        is JsonPrimitive -> if (Regex("\\+[0-9]+").matches(element.content)) JsonPrimitive(100 + element.content.toLong()) else element
    }

    @Test
    fun everyProblemCodeKeepsItsStatus() {
        val codes = listOf(
            400 to "invalid", 400 to "unsupported_protocol", 401 to "session_revoked", 401 to "account_deleted", 409 to "resetRequired",
            413 to "payload_too_large", 413 to "batch_too_large", 413 to "batch_too_complex", 415 to "unsupported_media_type",
            422 to "idempotency_mismatch", 426 to "client_upgrade_required", 500 to "internal", 503 to "sync_busy", 418 to "later_code",
        )
        for ((status, code) in codes) {
            val body = with(ContractFiles.example("problems/internal-error.json"), "code" to JsonPrimitive(code), "status" to JsonPrimitive(status))
            assertEquals(SyncReply.Problem(status, code), push(status, body), code)
        }
    }

    @Test
    fun aFailureWithoutAProblemBodyKeepsItsStatusAndWait() {
        for (body in listOf("", "<html>Bad gateway</html>", "null", "[]", """{"code":7,"maxChanges":"400","dataGeneration":0}""")) {
            assertEquals(SyncReply.Problem(502, code = null, retryAfterSeconds = 20), push(502, body, "20"), body)
        }
        for (wait in listOf(null, "0", "-5", "Wed, 21 Oct 2026 07:28:00 GMT")) {
            assertEquals(SyncReply.Problem(503, code = null), push(503, "", wait))
        }
    }

    @Test
    fun unknownMembersAreIgnored() {
        fun later(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.mapValues { (name, value) -> if (name == "values") value else later(value) } + ("later" to JsonPrimitive(1)))
            is JsonArray -> JsonArray(element.map(::later))
            is JsonPrimitive -> element
        }
        fun extended(name: String) = later(json(example(name))).toString()
        assertEquals(push(200, example("push-response")), push(200, extended("push-response")))
        assertEquals(changes(example("changes-response")), changes(extended("changes-response")))
        assertEquals(snapshot(example("snapshot-response")), snapshot(extended("snapshot-response")))
        assertEquals(push(409, example("push-reset-required")), push(409, extended("push-reset-required")))
    }

    @Test
    fun anAnswerOutsideTheContractIsUnreadable() {
        fun results(result: String) = with(example("push-response"), "results" to Json.parseToJsonElement("[$result]"))
        val row = """"entity":"task","id":"a","revision":1"""
        val pushes = listOf(
            "", "null", "<html>", without(example("push-response"), "results"), with(example("push-response"), "accountId" to JsonPrimitive("me")),
            results("""{"opId":"o1","status":"postponed"}"""), results("""{"status":"applied"}"""),
            results("""{"opId":"o1","groupId":"g1","status":"applied"}"""),
            results("""{"opId":"o1","status":"conflict","code":"field_conflict"}"""),
            results("""{"opId":"o1","status":"noop","row":{"entity":"habit","id":"a","revision":1,"values":{}}}"""),
            results("""{"opId":"o1","status":"noop","row":{$row}}"""),
            results("""{"opId":"o1","status":"noop","row":{$row,"deleted":true,"reason":"lost"}}"""),
            results("""{"opId":"o1","status":"noop","row":{$row,"deleted":true,"reason":"deleted","values":{}}}"""),
            results("""{"groupId":"g1","status":"applied","rows":[{$row}]}"""),
        )
        for (body in pushes) assertSame(SyncReply.Unreadable, push(200, body), body)
        for (status in listOf(201, 204, 302)) assertSame(SyncReply.Unreadable, push(status, example("push-response")), "$status")
        assertSame(SyncReply.Unreadable, changes(without(example("changes-final-response"), "lastRevision")))
        assertSame(SyncReply.Unreadable, snapshot(without(example("snapshot-response"), "next")))
        assertSame(SyncReply.Unreadable, snapshot(without(example("snapshot-response"), "startRevision")))
        val broken = api { respond(example("changes-response").encodeToByteArray().also { it[it.size / 2] = 0xFF.toByte() }, HttpStatusCode.OK) }
        assertSame(SyncReply.Unreadable, runBlocking { broken.changes(TOKEN, 3, 0, null, 500) }, "bytes that are not UTF-8 are not replaced")
    }

    @Test
    fun oneCallMakesOneRequest() {
        val answers = listOf<suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData>(
            { throw IOException("refused") },
            { throw IllegalStateException("closed") },
            { respond("", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.RetryAfter, "1")) },
            { respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://elsewhere.example.invalid/")) },
        )
        val replies = answers.map { answer ->
            requests.clear()
            runBlocking { api(answer).changes(TOKEN, 3, 0, null, 500) }.also { assertEquals(1, requests.size) }
        }
        assertEquals(listOf(SyncReply.NoAnswer, SyncReply.NoAnswer, SyncReply.Problem(503, null, retryAfterSeconds = 1), SyncReply.Unreadable), replies)
    }

    @Test
    fun aRequestEndsAfterNinetySeconds() {
        push(200, example("push-response"))
        val limits = checkNotNull(requests.single().getCapabilityOrNull(HttpTimeoutCapability))
        assertEquals(listOf<Long?>(90_000, 90_000, 10_000), listOf(limits.requestTimeoutMillis, limits.socketTimeoutMillis, limits.connectTimeoutMillis))

        val slow = KtorSyncApi(MockEngine { awaitCancellation() }, "https://api.example.invalid", timeoutMillis = 50)
        assertSame(SyncReply.NoAnswer, runBlocking { slow.push(TOKEN, PushRequest("b-1", 3, "{}")) })
    }

    @Test
    fun aCancelledCallerGetsTheCancellation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val api = api { started.complete(Unit); awaitCancellation() }
        var reply: SyncReply<PushResponse>? = null
        val call = async { api.push(TOKEN, PushRequest("b-1", 3, "{}")).also { reply = it } }
        started.await()
        call.cancel()
        assertFailsWith<CancellationException> { call.await() }
        assertNull(reply, "a cancellation is never turned into an answer")
    }

    @Test
    fun onlyHttpsOrTheEmulatorHostIsAnEndpoint() {
        val engine = MockEngine { respond("") }
        KtorSyncApi(engine, "http://10.0.2.2:3000")
        assertFailsWith<IllegalArgumentException> { KtorSyncApi(engine, "http://api.example.invalid") }
    }

    @Test
    fun noTextShowsTheTokenOrContent() {
        val secret = "Synthetic title"
        val row = """{"entity":"task","id":"a","revision":1,"values":{"title":"$secret"}}"""
        val adjustment = """{"entity":"category","id":"a","code":"name_taken","field":"name","value":"$secret"}"""
        val body = with(
            example("push-response"),
            "results" to Json.parseToJsonElement(
                """[{"opId":"o1","status":"conflict","conflicts":[{"field":"title","server":"$secret"}],"row":$row,"current":[$row],"adjustments":[$adjustment]},
                    {"groupId":"g1","status":"rejected","current":[$row],"chain":[$row],"adjustments":[$adjustment]}]""",
            ),
        )
        val reply = push(200, body)
        val results = reply.value().results
        val op = assertIs<ChangeResult.Op>(results[0])
        val request = PushRequest("b-1", 3, secret)
        val page = """{"accountId":"$ACCOUNT","dataGeneration":3,"upTo":1,"nextCursor":1,"startRevision":1,"lastRevision":1,
            "hasMore":false,"changes":[$row],"rows":[$row],"tombstones":[]}"""
        val pages = listOf(changes(page).also { it.value() }, snapshot(page).also { it.value() })
        val texts = (pages + listOf(reply, op, results[1], op.conflicts, op.adjustments, request, api(200, ""))).map { it.toString() }
        for (text in texts) {
            assertFalse(secret in text, text)
            assertFalse(TOKEN in text, text)
        }
    }

    private companion object {
        const val TOKEN = "synthetic-token"
        const val ACCOUNT = "2d4e6f80-1a3c-4b5d-8e7f-9a0b1c2d3e4f"

        /** The members of a result that the conformance cases always give whole. */
        val COMPLETE_MEMBERS =
            setOf("opId", "groupId", "status", "code", "revision", "previousRevision", "existingId", "rule", "adjustments")
    }
}
