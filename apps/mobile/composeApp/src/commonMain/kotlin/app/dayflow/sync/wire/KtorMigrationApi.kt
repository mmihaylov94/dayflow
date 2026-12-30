package app.dayflow.sync.wire

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.timeout
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodeURLPathPart

/** Longer than the server's own limit for a commit, 300 seconds, so its answer normally arrives first. */
internal const val COMMIT_TIMEOUT_MILLIS = 330_000L

/** [MigrationApi] over HTTP. It sends and reads as [KtorSyncApi] does. */
internal class KtorMigrationApi(
    engine: HttpClientEngine,
    baseUrl: String,
    timeoutMillis: Long = SYNC_TIMEOUT_MILLIS,
    private val commitTimeoutMillis: Long = COMMIT_TIMEOUT_MILLIS,
) : MigrationApi {
    private val http = SyncHttp(engine, baseUrl, timeoutMillis)

    private val json = http.json

    override suspend fun open(token: String, request: UploadRequest): SyncReply<OpenedUpload> {
        val body = UploadRequestDto(request.mode, request.restoreId, request.totalBytes, request.chunkCount, request.sha256)
        // 201 for a session, 200 for a restore ID that has its result.
        return http.call(token, UPLOADS, null, { json.decodeFromString<OpenedUploadDto>(it).toOpened() }, accepted = setOf(200, 201)) {
            method = HttpMethod.Post
            setBody(ByteArrayContent(json.encodeToString(body).encodeToByteArray(), ContentType.Application.Json))
        }
    }

    override suspend fun chunk(token: String, uploadId: String, index: Int, bytes: ByteArray): SyncReply<ReceivedChunk> =
        http.call(token, "${path(uploadId)}/chunks/$index", null, { json.decodeFromString<ReceivedChunkDto>(it).toReceived() }) {
            method = HttpMethod.Put
            setBody(ByteArrayContent(bytes, ContentType.Application.OctetStream))
        }

    override suspend fun commit(token: String, uploadId: String): SyncReply<UploadResult> =
        http.call(token, "${path(uploadId)}/commit", null, { json.decodeFromString<UploadResultDto>(it).toResult() }) {
            method = HttpMethod.Post
            timeout {
                socketTimeoutMillis = commitTimeoutMillis
                requestTimeoutMillis = commitTimeoutMillis
            }
        }

    override suspend fun abort(token: String, uploadId: String): SyncReply<AbortedUpload> =
        http.call(token, "${path(uploadId)}/abort", null, { json.decodeFromString<AbortedUploadDto>(it).toAborted() }) {
            method = HttpMethod.Post
        }

    private fun path(uploadId: String) = "$UPLOADS/${uploadId.encodeURLPathPart()}"

    private companion object {
        const val UPLOADS = "/v1/migration/uploads"
    }
}
