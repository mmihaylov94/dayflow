package app.dayflow.sync.wire

import app.dayflow.contract.ContractFiles
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

private const val UPLOADS = "https://api.example.invalid/v1/migration/uploads"
private const val ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
private const val SHA = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"

/** [KtorMigrationApi] against the examples in `packages/contracts`, on Ktor's MockEngine. */
class KtorMigrationApiTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun example(name: String) = ContractFiles.example("migration-$name.json")

    private fun <T> call(status: Int, body: String, call: suspend MigrationApi.() -> SyncReply<T>): SyncReply<T> = runBlocking {
        KtorMigrationApi(MockEngine { requests += it; respond(body, HttpStatusCode.fromValue(status)) }, "https://api.example.invalid/").call()
    }

    private fun <T> SyncReply<T>.value(): T = assertIs<SyncReply.Ok<T>>(this).value

    private fun assertRequest(method: HttpMethod, url: String): HttpRequestData = requests.last().also {
        assertEquals(method, it.method)
        assertEquals(url, it.url.toString())
        assertEquals("Bearer synthetic", it.headers[HttpHeaders.Authorization])
        assertEquals("1", it.headers["Dayflow-Sync-Protocol"])
        assertNull(it.headers["Dayflow-Data-Generation"], "this device has none yet")
    }

    @Test
    fun anOpenDescribesTheDocument() {
        val request = UploadRequest(UploadMode.REPLACE, "restore-2027-01-05", 5_242_880, 2, SHA)
        val opened = call(201, example("open-response")) { open("synthetic", request) }.value()
        assertEquals(OpenedUpload(ID, UploadMode.REPLACE, 4_194_304, result = null), opened)
        val body = assertIs<OutgoingContent.ByteArrayContent>(assertRequest(HttpMethod.Post, UPLOADS).body).bytes().decodeToString()
        assertEquals(Json.parseToJsonElement(example("open-request")), Json.parseToJsonElement(body))
        call(201, example("open-response")) { open("synthetic", request.copy(mode = UploadMode.INITIAL, restoreId = null)) }
        assertFalse("restoreId" in assertIs<OutgoingContent.ByteArrayContent>(requests.last().body).bytes().decodeToString())
        val done = call(200, example("open-committed-response")) { open("synthetic", request) }.value()
        assertEquals(3, done.result?.dataGeneration)
    }

    @Test
    fun aChunkIsSentAsItIs() {
        val bytes = byteArrayOf(0, 1, -1, 127)
        assertEquals(ReceivedChunk(1, 2), call(200, example("chunk-response")) { chunk("synthetic", ID, 1, bytes) }.value())
        val body = assertIs<OutgoingContent.ByteArrayContent>(assertRequest(HttpMethod.Put, "$UPLOADS/$ID/chunks/1").body)
        assertContentEquals(bytes, body.bytes())
        assertEquals("application/octet-stream", body.contentType.toString())
        assertEquals(SyncReply.Unreadable, call(201, example("chunk-response")) { chunk("synthetic", ID, 1, bytes) }, "only an open answers 201")
    }

    @Test
    fun aCommitSaysWhatBecameOfEachRow() {
        val initial = call(200, example("commit-initial-response")) { commit("synthetic", ID) }.value()
        assertRequest(HttpMethod.Post, "$UPLOADS/$ID/commit")
        assertEquals(UploadedRevision(RowKey(SyncEntity.CATEGORY, "work_tasks"), 1), initial.revisions.first())
        assertEquals(emptyList(), initial.conflicts)

        val merge = call(200, example("commit-merge-response")) { commit("synthetic", ID) }.value()
        assertEquals(listOf("field_conflict", "deleted", "name_taken", "natural_key_conflict"), merge.conflicts.map { it.result.code })
        assertEquals("10000000-0000-4000-8000-000000000001", merge.conflicts.first().key.id)
        assertEquals(listOf(SyncEntity.TASK, SyncEntity.TASK_ITEM), merge.conflicts[1].uploaded.map { it.key.entity })
        assertFalse("Prepare" in merge.toString() + merge.conflicts, "no text names what the user wrote")

        assertEquals(emptyList(), call(200, example("commit-replace-response")) { commit("synthetic", ID) }.value().revisions)
        val strange = example("commit-initial-response").replace("\"category\"", "\"unheard_of\"")
        assertEquals(SyncReply.Unreadable, call(200, strange) { commit("synthetic", ID) })
    }

    @Test
    fun anAbortEndsTheSessionOrNamesItsResult() {
        assertEquals(AbortedUpload(ID, null), call(200, example("abort-aborted-response")) { abort("synthetic", ID) }.value())
        assertRequest(HttpMethod.Post, "$UPLOADS/$ID/abort")
        assertEquals(215, call(200, example("abort-already-committed-response")) { abort("synthetic", ID) }.value().alreadyCommitted?.revision)
        val halfAnswer = """{"uploadId":"$ID","status":"already_committed"}"""
        assertEquals(SyncReply.Unreadable, call(200, halfAnswer) { abort("synthetic", ID) })
    }

    @Test
    fun aProblemKeepsItsCode() {
        fun problem(status: Int, body: String) = assertIs<SyncReply.Problem>(call(status, body) { commit("synthetic", ID) })
        assertEquals("aborted", problem(409, example("aborted-problem")).code)
        assertEquals("account_not_empty", problem(409, example("account-not-empty-problem")).code)
        assertEquals("invalid", problem(400, example("invalid-problem")).code)
        assertNull(problem(502, "<html>").code)
    }

    /** The server may take five minutes to commit; nothing else may. */
    @Test
    fun onlyACommitWaitsLong() {
        runBlocking {
            val slow = KtorMigrationApi(MockEngine { requests += it; awaitCancellation() }, "https://api.example.invalid", timeoutMillis = 50, commitTimeoutMillis = 60)
            assertEquals(SyncReply.NoAnswer, slow.commit("synthetic", ID))
            assertEquals(60, requests.last().getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis)
            assertEquals(SyncReply.NoAnswer, slow.abort("synthetic", ID))
            assertEquals(50, requests.last().getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis)
        }
        assertTrue(COMMIT_TIMEOUT_MILLIS > 300_000)
    }
}
