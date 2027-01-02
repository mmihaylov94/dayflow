package app.dayflow.sync.wire

import app.dayflow.account.requireAccountEndpoint
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The sync protocol version this app speaks (SYNC_PROTOCOL section 15). */
internal const val SYNC_PROTOCOL = 2

/**
 * How [KtorSyncApi] and [KtorMigrationApi] send one request, as described at [KtorSyncApi]. A request waits [timeoutMillis]
 * at most unless it sets a limit of its own.
 */
internal class SyncHttp(engine: HttpClientEngine, baseUrl: String, timeoutMillis: Long) {
    private val base = requireAccountEndpoint(baseUrl)

    val json = Json { ignoreUnknownKeys = true }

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

    /**
     * One request. [addContent] sets what only this endpoint sends. [read] gets the body of an answer with a status in
     * [accepted] and throws for anything that is not in the contract.
     */
    suspend fun <T> call(
        token: String,
        path: String,
        generation: Long?,
        read: (String) -> T,
        accepted: Set<Int> = setOf(200),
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
            in accepted -> try {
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
