package app.dayflow.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [BackupFileIo] on Storage Access Framework documents: a [BackupFileHandle] is a document `Uri` string from the
 * `CreateDocument` or `OpenDocument` picker, opened through the [ContentResolver] on [ioContext].
 *
 * - [write] opens the document in `wt` mode, so an existing longer file is truncated. A provider that rejects `wt`
 *   is written with `w`; the controller reads the file back afterwards, so leftover old bytes are reported as a
 *   failed write rather than kept silently. Nothing is deleted on failure: the document is the user's. Only [deleteIfEmpty] deletes
 *   one, in which there is nothing.
 * - [read] reads at most `maxBytes + 1` bytes, so an oversized file is refused without reading it all.
 * - Not found, permission, I/O and any other provider runtime errors become [BackupIoException] with
 *   [BackupIoFailure.Failed]; cancellation is rethrown.
 */
class AndroidBackupFileIo(
    context: Context,
    private val ioContext: CoroutineContext = Dispatchers.IO,
) : BackupFileIo {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) = withContext(ioContext) {
        val uri = Uri.parse(handle.value)
        failures("write") {
            (openForWrite(uri) ?: throw IOException("No output stream for the document")).use { it.write(bytes) }
        }
    }

    override suspend fun read(handle: BackupFileHandle, maxBytes: Long): ByteArray = withContext(ioContext) {
        val uri = Uri.parse(handle.value)
        failures("read") {
            val input = resolver.openInputStream(uri) ?: throw IOException("No input stream for the document")
            input.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw BackupIoException(BackupIoFailure.TooLarge, "The file is larger than $maxBytes bytes")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    /** The size is only a hint, so a provider that fails here states none. */
    override suspend fun sizeOf(handle: BackupFileHandle): Long? = withContext(ioContext) {
        try {
            resolver.query(Uri.parse(handle.value), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)) cursor.getLong(column).takeIf { it >= 0 } else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
    }

    override suspend fun deleteIfEmpty(handle: BackupFileHandle): DiscardedFile {
        try {
            // Read, because the size that a provider states can be wrong.
            read(handle, maxBytes = 0)
        } catch (e: BackupIoException) {
            return if (e.failure == BackupIoFailure.TooLarge) DiscardedFile.KEPT else DiscardedFile.EMPTY
        }
        return withContext(ioContext) {
            val isDeleted = try {
                failures("delete") { DocumentsContract.deleteDocument(resolver, Uri.parse(handle.value)) }
            } catch (_: BackupIoException) {
                false
            }
            if (isDeleted) DiscardedFile.DELETED else DiscardedFile.EMPTY
        }
    }

    private fun openForWrite(uri: Uri): OutputStream? = try {
        resolver.openOutputStream(uri, "wt")
    } catch (e: FileNotFoundException) {
        resolver.openOutputStream(uri, "w")
    } catch (e: IllegalArgumentException) {
        resolver.openOutputStream(uri, "w")
    } catch (e: UnsupportedOperationException) {
        resolver.openOutputStream(uri, "w")
    }

    /**
     * Maps every provider failure to [BackupIoException] with [BackupIoFailure.Failed], so a misbehaving provider
     * (Binder can deliver `IllegalStateException`, `NullPointerException` or any other `RuntimeException`) never crashes
     * the app. Cancellation is rethrown.
     */
    private inline fun <T> failures(action: String, block: () -> T): T = try {
        block()
    } catch (e: BackupIoException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw BackupIoException(BackupIoFailure.Failed, "Could not $action the file", e)
    } catch (e: SecurityException) {
        throw BackupIoException(BackupIoFailure.Failed, "No permission to $action the file", e)
    } catch (e: RuntimeException) {
        throw BackupIoException(BackupIoFailure.Failed, "Could not $action the file", e)
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
