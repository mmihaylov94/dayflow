package app.dayflow.sync.wire

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import kotlinx.serialization.json.Json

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
    private val http = SyncHttp(engine, baseUrl, timeoutMillis)

    private val json = http.json

    override suspend fun push(token: String, request: PushRequest): SyncReply<PushResponse> =
        http.call(token, "/v1/sync/push", request.generation, { json.decodeFromString<PushResponseDto>(it).toResponse() }) {
            method = HttpMethod.Post
            header("Idempotency-Key", request.batchId)
            setBody(ByteArrayContent(request.body.encodeToByteArray(), ContentType.Application.Json))
        }

    override suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int): SyncReply<ChangesPage> =
        http.call(token, "/v1/sync/changes", generation, { json.decodeFromString<ChangesPageDto>(it).toPage() }) {
            parameter("cursor", cursor)
            parameter("upTo", upTo)
            parameter("limit", limit)
        }

    override suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int): SyncReply<SnapshotPage> =
        http.call(token, "/v1/sync/snapshot", generation, { json.decodeFromString<SnapshotPageDto>(it).toPage(first = after == null) }) {
            parameter("after", after)
            parameter("limit", limit)
        }
}
