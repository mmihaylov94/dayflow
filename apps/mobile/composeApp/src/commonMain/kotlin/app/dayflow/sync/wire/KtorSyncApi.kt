package app.dayflow.sync.wire

import app.dayflow.account.requireAccountEndpoint
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The sync protocol version this app speaks (SYNC_PROTOCOL section 15). */
internal const val SYNC_PROTOCOL = 1

/** Longer than the server's own limit for a push, 60 seconds, so its answer normally arrives first. */
internal const val SYNC_TIMEOUT_MILLIS = 90_000L

/**
 * [SyncApi] over HTTP on a platform [engine]. One call sends one request: nothing here retries, and no redirect is followed,
 * so the token goes only to [baseUrl]. Nothing is logged. Response members the app does not know are ignored.
 *
 * Only HTTP 200 is an answer. Every 4xx and 5xx is a [SyncReply.Problem], also one from a proxy without a readable body,
 * whose `code` is then null, so that the caller can still tell a passing server failure from a broken answer.
 */
internal class KtorSyncApi(engine: HttpClientEngine, baseUrl: String, timeoutMillis: Long = SYNC_TIMEOUT_MILLIS) : SyncApi {
    private val base = requireAccountEndpoint(baseUrl)

    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            // The server is silent while it works, so silence alone ends a request no sooner than the whole limit.
            socketTimeoutMillis = timeoutMillis
            requestTimeoutMillis = timeoutMillis
        }
    }

    override suspend fun push(token: String, request: PushRequest): SyncReply<PushResponse> =
        call(token, "/v1/sync/push", request.generation, { json.decodeFromString<PushResponseDto>(it).toResponse() }) {
            method = HttpMethod.Post
            header("Idempotency-Key", request.batchId)
            setBody(ByteArrayContent(request.body.encodeToByteArray(), ContentType.Application.Json))
        }

    override suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int): SyncReply<ChangesPage> =
        call(token, "/v1/sync/changes", generation, { json.decodeFromString<ChangesPageDto>(it).toPage() }) {
            parameter("cursor", cursor)
            parameter("upTo", upTo)
            parameter("limit", limit)
        }

    override suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int): SyncReply<SnapshotPage> =
        call(token, "/v1/sync/snapshot", generation, { json.decodeFromString<SnapshotPageDto>(it).toPage(first = after == null) }) {
            parameter("after", after)
            parameter("limit", limit)
        }

    /**
     * One request. [addContent] sets what only this endpoint sends. [read] gets the body of a 200 and throws for anything that
     * is not in the contract.
     */
    private suspend fun <T> call(
        token: String,
        path: String,
        generation: Long?,
        read: (String) -> T,
        addContent: HttpRequestBuilder.() -> Unit,
    ): SyncReply<T> {
        val status: Int
        val retryAfter: String?
        val body: ByteArray
        try {
            val response = client.request(base + path) {
                accept(ContentType.Application.Json)
                accept(ContentType.Application.ProblemJson)
                bearerAuth(token)
                header("Dayflow-Sync-Protocol", SYNC_PROTOCOL)
                if (generation != null) header("Dayflow-Data-Generation", generation)
                addContent()
            }
            status = response.status.value
            retryAfter = response.headers[HttpHeaders.RetryAfter]
            body = response.readRawBytes()
        } catch (_: Exception) {
            // The caller's own cancellation ends it here; one that only ended the request inside the client is no answer.
            currentCoroutineContext().ensureActive()
            return SyncReply.NoAnswer
        }
        return when (status) {
            200 -> try {
                SyncReply.Ok(read(body.decodeToString(throwOnInvalidSequence = true)))
            } catch (_: Exception) {
                SyncReply.Unreadable
            }
            in 400..599 -> problem(status, retryAfter, body)
            else -> SyncReply.Unreadable
        }
    }

    /** Reads each member on its own, so a member of another type hides only itself. */
    private fun problem(status: Int, retryAfter: String?, body: ByteArray): SyncReply.Problem {
        val members = try {
            json.parseToJsonElement(body.decodeToString()) as? JsonObject
        } catch (_: Exception) {
            null
        }
        fun member(name: String, text: Boolean) = (members?.get(name) as? JsonPrimitive)?.takeIf { it.isString == text }
        fun text(name: String) = member(name, text = true)?.content
        fun number(name: String) = member(name, text = false)?.longOrNull?.takeIf { it > 0 }
        fun count(name: String) = number(name)?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
        return SyncReply.Problem(
            status = status,
            code = text("code"),
            retryAfterSeconds = retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 },
            dataGeneration = number("dataGeneration"),
            accountId = text("accountId")?.lowercase(),
            maxChanges = count("maxChanges"),
            processedChanges = count("processedChanges"),
            reason = text("reason"),
        )
    }
}
