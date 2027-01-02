package app.dayflow.sync.restore

import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupCodec
import app.dayflow.backup.BackupDecodeResult
import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileIo
import app.dayflow.backup.BackupFormat
import app.dayflow.backup.BackupIoException
import app.dayflow.backup.BackupIoFailure
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.BackupValidation
import app.dayflow.backup.FileSeal
import app.dayflow.backup.PrivateDirectory
import app.dayflow.backup.counts
import app.dayflow.backup.validateBackup
import app.dayflow.data.synced
import app.dayflow.sync.migration.MAX_UPLOAD_BYTES
import app.dayflow.sync.migration.uploadDocument
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Free storage that a restore wants besides its own files: the database grows while the rows are replaced. */
internal const val RESTORE_MARGIN_BYTES = 5L * 1024 * 1024

internal sealed interface PayloadOutcome {
    class Ready(val payload: FileSeal, val upload: FileSeal, val backup: RestoredBackup) : PayloadOutcome

    /** [missingBytes] have to be freed first. */
    class NoSpace(val missingBytes: Long) : PayloadOutcome

    class Invalid(val problem: BackupProblem) : PayloadOutcome

    /** The copy could not be written, or is not what was written. */
    data object Failed : PayloadOutcome
}

/** The backup as the private copy has it. */
internal class RestoredBackup(val summary: BackupSummary, val snapshot: BackupSnapshot)

/**
 * The private copy of a backup that is restored into an account, in a directory named as the restore ID. The chosen file is
 * read once. What is checked, sent and restored afterwards is this copy, so the restore can finish when the file is gone.
 * The engine's lock guards the directory, so nothing here is called without it, except that [create] takes it itself.
 */
internal class RestorePayload(
    private val directory: PrivateDirectory,
    private val documents: BackupFileIo,
    private val digest: BackupDigest,
    private val clock: Clock,
    private val appVersion: BackupAppVersion,
) {
    @Serializable
    private data class Manifest(
        val restoreId: String,
        val accountId: String,
        val payload: FileSeal,
        val upload: FileSeal,
        val formatVersion: Int,
        val appVersionName: String,
        val appVersionCode: Long,
        val createdAt: Long,
    )

    /**
     * Copies [source] for the restore [id] into [accountId]. The provider of the document can take as long as it likes, so the
     * lock is not held meanwhile: until [exclusively] runs the rest, all there is is an unfinished directory of this [id], which
     * a sweep can take away. Without [PayloadOutcome.Ready] nothing is left behind.
     */
    suspend fun create(
        id: String,
        accountId: String,
        source: BackupFileHandle,
        exclusively: suspend (rest: suspend () -> PayloadOutcome) -> PayloadOutcome,
    ): PayloadOutcome {
        val draft = "$id$UNFINISHED"
        var isReady = false
        try {
            val stated = documents.sizeOf(source)
            if (stated != null) missing(2 * stated)?.let { return it }
            val payload = directory.copyIn(source, "$draft/$PAYLOAD", BackupFormat.MAX_FILE_BYTES)
            return exclusively { finish(id, accountId, payload).also { isReady = it is PayloadOutcome.Ready } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupIoException) {
            return if (e.failure == BackupIoFailure.TooLarge) PayloadOutcome.Invalid(BackupProblem.TooLarge) else PayloadOutcome.Failed
        } finally {
            if (!isReady) withContext(NonCancellable) {
                directory.delete(draft)
                directory.delete(id)
            }
        }
    }

    /** Checks the copy, writes what is sent beside it and gives the directory its name. */
    private suspend fun finish(id: String, accountId: String, payload: FileSeal): PayloadOutcome {
        val draft = "$id$UNFINISHED"
        // A size that nobody stated, or a wrong one: the document still has to be written.
        missing(payload.size)?.let { return it }
        val bytes = directory.read("$draft/$PAYLOAD", BackupFormat.MAX_FILE_BYTES) ?: return PayloadOutcome.Failed
        val backup = when (val read = readBackup(bytes)) {
            is Reading.Good -> read.backup
            is Reading.Bad -> return PayloadOutcome.Invalid(read.problem)
        }
        val document = uploadDocument(backup.snapshot.synced())
        if (document.size > MAX_UPLOAD_BYTES) return PayloadOutcome.Invalid(BackupProblem.TooLarge)
        val upload = directory.write("$draft/$UPLOAD", document)
        val manifest = Manifest(
            id, accountId, payload, upload, backup.summary.metadata.formatVersion, appVersion.name, appVersion.code, clock.now().toEpochMilliseconds(),
        )
        directory.write("$draft/$MANIFEST", Json.encodeToString(manifest).encodeToByteArray())
        directory.publish(draft, id)
        if (!isIntact(id, payload) || !isUploadIntact(id, upload)) return PayloadOutcome.Failed
        return PayloadOutcome.Ready(payload, upload, backup)
    }

    private suspend fun missing(needed: Long): PayloadOutcome.NoSpace? =
        (needed + RESTORE_MARGIN_BYTES - directory.usableBytes()).takeIf { it > 0 }?.let(PayloadOutcome::NoSpace)

    suspend fun isShortOfSpace(): Boolean = directory.usableBytes() < RESTORE_MARGIN_BYTES

    suspend fun isIntact(id: String, payload: FileSeal): Boolean = directory.seal("$id/$PAYLOAD") == payload

    suspend fun isUploadIntact(id: String, upload: FileSeal): Boolean = directory.seal(uploadPath(id)) == upload

    fun uploadPath(id: String) = "$id/$UPLOAD"

    /** The backup, checked again by the rules of a restore, or null when the copy is not what it was. */
    suspend fun read(id: String, payload: FileSeal): RestoredBackup? {
        val bytes = directory.read("$id/$PAYLOAD", BackupFormat.MAX_FILE_BYTES) ?: return null
        if (bytes.size.toLong() != payload.size || digest.sha256Hex(bytes) != payload.sha256) return null
        return (readBackup(bytes) as? Reading.Good)?.backup
    }

    /** Makes the document that is sent once more from the copy, or null when the copy is damaged as well. */
    suspend fun renewUpload(id: String, payload: FileSeal): FileSeal? {
        val backup = read(id, payload) ?: return null
        return directory.write(uploadPath(id), uploadDocument(backup.snapshot.synced())).takeIf { isUploadIntact(id, it) }
    }

    suspend fun delete(id: String) {
        directory.delete(id)
    }

    /** Removes everything but the directory [keep]. */
    suspend fun sweep(keep: String?) = directory.list().filter { it != keep }.forEach { directory.delete(it) }

    private sealed interface Reading {
        class Good(val backup: RestoredBackup) : Reading

        class Bad(val problem: BackupProblem) : Reading
    }

    private fun readBackup(bytes: ByteArray): Reading {
        val decoded = when (val result = BackupCodec.decode(bytes, digest)) {
            is BackupDecodeResult.Failed -> return Reading.Bad(result.problem)
            is BackupDecodeResult.Decoded -> result
        }
        (validateBackup(decoded.snapshot, decoded.metadata.formatVersion) as? BackupValidation.Invalid)?.let { return Reading.Bad(it.problem) }
        return Reading.Good(RestoredBackup(BackupSummary(decoded.metadata, decoded.snapshot.counts()), decoded.snapshot))
    }

    private companion object {
        const val UNFINISHED = ".tmp"
        const val PAYLOAD = "payload"
        const val UPLOAD = "upload"
        const val MANIFEST = "manifest"
    }
}
