package app.dayflow.sync.wire

import app.dayflow.sync.RowKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 * As in SyncApi.kt, no text of a type here repeats planner content.
 */

/** What an upload does to the account. [INITIAL] needs an account that never held anything. */
@Serializable
enum class UploadMode(val id: String) {
    @SerialName("initial") INITIAL("initial"),
    @SerialName("merge") MERGE("merge"),
    @SerialName("replace") REPLACE("replace"),
    ;

    companion object {
        /** Null for a value that is missing or that this version does not know. */
        fun of(id: String?): UploadMode? = entries.firstOrNull { it.id == id }
    }
}

/** One upload to open: a document of [totalBytes] with the [sha256], which arrives in [chunkCount] chunks. */
internal data class UploadRequest(val mode: UploadMode, val restoreId: String?, val totalBytes: Long, val chunkCount: Int, val sha256: String)

/** The endpoints that upload a whole planner. As with [SyncApi], no function throws for an answer or a failed connection. */
internal interface MigrationApi {
    /** Opens a session. With a restore ID the server gives back the session, or the result, that this ID already has. */
    suspend fun open(token: String, request: UploadRequest): SyncReply<OpenedUpload>

    /** Sends one chunk. Sending the same one again is harmless. */
    suspend fun chunk(token: String, uploadId: String, index: Int, bytes: ByteArray): SyncReply<ReceivedChunk>

    /** Applies the whole document in one transaction. A repeated commit gets the stored answer. */
    suspend fun commit(token: String, uploadId: String): SyncReply<UploadResult>

    /** Ends a session for good, unless it has already committed. */
    suspend fun abort(token: String, uploadId: String): SyncReply<AbortedUpload>
}

/** [result] is set only when the upload has committed before. */
internal data class OpenedUpload(val uploadId: String, val mode: UploadMode, val maxChunkBytes: Int, val result: UploadResult?)

internal data class ReceivedChunk(val index: Int, val receivedChunks: Int)

/** [alreadyCommitted] is the result of a commit that was faster; null says that the upload can never commit. */
internal data class AbortedUpload(val uploadId: String, val alreadyCommitted: UploadResult?)

/**
 * What a commit did. [revisions] has the known revision of the uploaded rows after an initial upload or a merge; [conflicts]
 * is what a merge could not take over as it was.
 */
internal data class UploadResult(
    val uploadId: String,
    val mode: UploadMode,
    val accountId: String,
    val dataGeneration: Long,
    val revision: Long,
    val revisions: List<UploadedRevision>,
    val conflicts: List<UploadConflict>,
) {
    override fun toString() = "UploadResult(mode=$mode, revision=$revision, revisions=${revisions.size}, conflicts=${conflicts.size})"
}

internal data class UploadedRevision(val key: RowKey, val revision: Long)

/** [result] is about the row [key], in the form of a pushed operation's; [uploaded] has the rows as this device sent them. */
internal data class UploadConflict(val key: RowKey, val result: ChangeResult.Op, val uploaded: List<UploadedRow>) {
    override fun toString() = "UploadConflict(key=$key, code=${result.code}, uploaded=${uploaded.size})"
}

internal data class UploadedRow(val key: RowKey, val values: JsonObject) {
    override fun toString() = "UploadedRow(key=$key)"
}
