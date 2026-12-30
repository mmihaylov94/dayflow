package app.dayflow.sync.wire

import app.dayflow.sync.RowKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 * The migration requests and responses of `packages/contracts/openapi/openapi.yaml` as they are on the wire. The rules of
 * SyncDtos.kt hold here too: a part that this version does not know makes the whole answer unreadable.
 */

@Serializable
internal class UploadRequestDto(val mode: UploadMode, val restoreId: String? = null, val totalBytes: Long, val chunkCount: Int, val sha256: String)

@Serializable
internal class OpenedUploadDto(
    val uploadId: String,
    val mode: UploadMode,
    val state: UploadStateDto,
    val maxChunkBytes: Int,
    val result: UploadResultDto? = null,
) {
    fun toOpened(): OpenedUpload {
        require((state == UploadStateDto.COMMITTED) == (result != null)) { "Only a committed upload has a result" }
        require(maxChunkBytes > 0) { "No chunk is possible" }
        return OpenedUpload(uploadId, mode, maxChunkBytes, result?.toResult())
    }
}

@Serializable
internal enum class UploadStateDto {
    @SerialName("open") OPEN,
    @SerialName("committed") COMMITTED,
}

@Serializable
internal class ReceivedChunkDto(val index: Int, val receivedChunks: Int) {
    fun toReceived() = ReceivedChunk(index, receivedChunks)
}

@Serializable
internal class AbortedUploadDto(val uploadId: String, val status: AbortStatusDto, val result: UploadResultDto? = null) {
    fun toAborted(): AbortedUpload {
        require((status == AbortStatusDto.ALREADY_COMMITTED) == (result != null)) { "Only a committed upload has a result" }
        return AbortedUpload(uploadId, result?.toResult())
    }
}

@Serializable
internal enum class AbortStatusDto {
    @SerialName("aborted") ABORTED,
    @SerialName("already_committed") ALREADY_COMMITTED,
}

@Serializable
internal class UploadResultDto(
    val uploadId: String,
    val mode: UploadMode,
    val accountId: String,
    val dataGeneration: Long,
    val revision: Long,
    val rowRevisions: List<UploadedRevisionDto> = emptyList(),
    val conflicts: List<UploadConflictDto>,
) {
    fun toResult() = UploadResult(
        uploadId, mode, accountId(accountId), dataGeneration, revision, rowRevisions.map { it.toRevision() }, conflicts.map { it.toConflict() },
    )
}

@Serializable
internal class UploadedRevisionDto(val entity: String, val id: String, val revision: Long) {
    fun toRevision() = UploadedRevision(rowKey(entity, id), revision)
}

@Serializable
internal class UploadConflictDto(val result: ResultDto, val uploaded: List<UploadedRowDto> = emptyList()) {
    fun toConflict(): UploadConflict {
        val op = requireNotNull(result.toResult() as? ChangeResult.Op) { "A merge has no groups" }
        return UploadConflict(uploadedKey(op.opId), op, uploaded.map { it.toRow() })
    }

    /** The row that the server names as `<entity>:<id>`. */
    private fun uploadedKey(opId: String): RowKey {
        val id = opId.substringAfter(':', "")
        require(id.isNotEmpty()) { "A conflict names no row" }
        return rowKey(opId.substringBefore(':'), id)
    }
}

@Serializable
internal class UploadedRowDto(val entity: String, val id: String, val values: JsonObject) {
    fun toRow() = UploadedRow(rowKey(entity, id), values)
}
