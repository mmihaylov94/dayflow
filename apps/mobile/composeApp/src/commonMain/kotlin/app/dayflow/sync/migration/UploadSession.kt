package app.dayflow.sync.migration

import app.dayflow.backup.FileSeal
import app.dayflow.backup.PrivateDirectory
import app.dayflow.sync.wire.MigrationApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.UploadMode
import app.dayflow.sync.wire.UploadRequest
import app.dayflow.sync.wire.UploadResult

/** Small enough for a slow connection. A server can be set to take less, and says so when a session opens. */
internal const val UPLOAD_CHUNK_BYTES = 1024 * 1024

internal sealed interface UploadOutcome {
    class Committed(val result: UploadResult) : UploadOutcome

    /** The server says that this session can never commit: another one replaced it, or it is too old. Nothing was applied. */
    data object Superseded : UploadOutcome

    /** The account has data after all. Nothing was applied, and the session is still open. */
    data object AccountNotEmpty : UploadOutcome

    /** The server will never take this document. Nothing was applied. */
    class Refused(val code: String) : UploadOutcome

    /** Nothing is decided. After a commit was sent, it may have been applied. */
    class Failed(val reply: SyncReply<Nothing>) : UploadOutcome
}

/** What there is to send: the file at [path], which must still be what [seal] says. */
internal class UploadFile(val path: String, val seal: FileSeal, val mode: UploadMode, val restoreId: String? = null)

/**
 * Sends one document in chunks and commits it. Only an answer with a code of Dayflow's own decides anything: a proxy's error
 * page, a broken answer and a timeout all leave the question open, and the next run asks it again.
 */
internal class UploadSession(
    private val api: MigrationApi,
    private val files: PrivateDirectory,
    private val chunkBytes: Int = UPLOAD_CHUNK_BYTES,
) {
    /**
     * Sends [file] into the session [uploadId], or into a new one, whose ID [onOpened] stores before anything goes there. All
     * chunks go again after an interruption; that is harmless. [beforeCommit] stores that a commit is on its way, and [onSent]
     * hears how much has arrived.
     */
    suspend fun send(
        token: String,
        file: UploadFile,
        uploadId: String?,
        onOpened: suspend (String) -> Unit,
        beforeCommit: suspend () -> Unit,
        onSent: (percent: Int) -> Unit = {},
    ): UploadOutcome {
        val size = file.seal.size
        var bytes = chunkBytes
        var id = uploadId
        while (id == null) {
            val opened = when (val reply = api.open(token, UploadRequest(file.mode, file.restoreId, size, chunksOf(size, bytes), file.seal.sha256))) {
                is SyncReply.Ok -> reply.value
                else -> return decided(reply)
            }
            if (opened.mode != file.mode || opened.maxChunkBytes < 1) return UploadOutcome.Failed(SyncReply.Unreadable)
            if (opened.result == null && opened.maxChunkBytes < bytes) {
                // The number of chunks belongs to the session, so another one takes its place. If this fails, it ends by itself.
                api.abort(token, opened.uploadId)
                bytes = opened.maxChunkBytes
                continue
            }
            onOpened(opened.uploadId)
            opened.result?.let { return committed(opened.uploadId, file.mode, it) }
            id = opened.uploadId
        }
        val chunks = chunksOf(size, bytes)
        for (index in 0 until chunks) {
            val reply = api.chunk(token, id, index, files.readRange(file.path, index.toLong() * bytes, bytes))
            // A session from an earlier process may have been opened for smaller chunks. Nobody knows, so a new one is needed.
            if (uploadId != null && (reply as? SyncReply.Problem)?.let { it.status == 413 && it.code != null } == true) return UploadOutcome.Superseded
            if (reply !is SyncReply.Ok) return decided(reply)
            onSent((index + 1) * 100 / chunks)
        }
        beforeCommit()
        return commit(token, id, file.mode)
    }

    private fun chunksOf(size: Long, bytes: Int): Int = ((size + bytes - 1) / bytes).toInt()

    /** Asks for the answer of a commit that may have been applied already: the server keeps it. */
    suspend fun commit(token: String, uploadId: String, mode: UploadMode): UploadOutcome = when (val reply = api.commit(token, uploadId)) {
        is SyncReply.Ok -> committed(uploadId, mode, reply.value)
        else -> decided(reply)
    }

    /** Ends the session. [UploadOutcome.Superseded] says that it can never commit now, [UploadOutcome.Committed] that it already has. */
    suspend fun abort(token: String, uploadId: String, mode: UploadMode): UploadOutcome = when (val reply = api.abort(token, uploadId)) {
        is SyncReply.Ok -> when {
            reply.value.uploadId != uploadId -> UploadOutcome.Failed(SyncReply.Unreadable)
            else -> reply.value.alreadyCommitted?.let { committed(uploadId, mode, it) } ?: UploadOutcome.Superseded
        }
        else -> decided(reply)
    }

    private fun committed(uploadId: String, mode: UploadMode, result: UploadResult): UploadOutcome =
        if (result.uploadId == uploadId && result.mode == mode) UploadOutcome.Committed(result) else UploadOutcome.Failed(SyncReply.Unreadable)

    private fun decided(reply: SyncReply<*>): UploadOutcome = when (reply) {
        is SyncReply.Ok -> error("An answer is not a refusal")
        is SyncReply.Problem -> when {
            reply.status == 409 && reply.code == "aborted" || reply.status == 404 && reply.code == "not_found" -> UploadOutcome.Superseded
            reply.status == 409 && reply.code == "account_not_empty" -> UploadOutcome.AccountNotEmpty
            reply.code != null && (reply.status == 400 && reply.code == "invalid" || reply.status == 413 || reply.status == 422) ->
                UploadOutcome.Refused(reply.code)
            else -> UploadOutcome.Failed(reply)
        }
        SyncReply.NoAnswer -> UploadOutcome.Failed(SyncReply.NoAnswer)
        SyncReply.Unreadable -> UploadOutcome.Failed(SyncReply.Unreadable)
    }
}
