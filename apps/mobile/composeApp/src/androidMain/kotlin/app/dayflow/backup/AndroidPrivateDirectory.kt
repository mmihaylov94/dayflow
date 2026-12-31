package app.dayflow.backup

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [PrivateDirectory] at [root], which is created when something is written. [open] opens a document the user picked. The
 * caller names the root, and whoever removes an account's data must know it (`AndroidAccountWipe`).
 */
class AndroidPrivateDirectory(
    private val root: File,
    private val io: CoroutineContext = Dispatchers.IO,
    private val open: (BackupFileHandle) -> InputStream?,
) : PrivateDirectory {
    constructor(context: Context, root: File) : this(
        root, open = { context.applicationContext.contentResolver.openInputStream(Uri.parse(it.value)) },
    )

    override suspend fun usableBytes(): Long = withContext(io) {
        checkNotNull(generateSequence(root.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }).usableSpace
    }

    override suspend fun list(path: String?): List<String> = withContext(io) { (if (path == null) root else file(path)).list().orEmpty().sorted() }

    override suspend fun copyIn(source: BackupFileHandle, path: String, maxBytes: Long): FileSeal = withContext(io) {
        val target = file(path)
        failures("copy") {
            store(target) { out ->
                (open(source) ?: throw IOException("No input stream for the document")).use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) throw BackupIoException(BackupIoFailure.TooLarge, "The file is larger than $maxBytes bytes")
                        out(buffer, read)
                    }
                }
            }
        }
    }

    override suspend fun write(path: String, bytes: ByteArray): FileSeal = withContext(io) {
        val target = file(path)
        failures("write") { store(target) { out -> out(bytes, bytes.size) } }
    }

    /** Writes [target] through [fill] and forces it to the disk. A failure removes it. */
    private inline fun store(target: File, fill: ((ByteArray, Int) -> Unit) -> Unit): FileSeal {
        val parent = checkNotNull(target.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("The directory could not be created")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        var isStored = false
        try {
            FileOutputStream(target).use { stream ->
                fill { bytes, count ->
                    stream.write(bytes, 0, count)
                    digest.update(bytes, 0, count)
                    size += count
                }
                stream.fd.sync()
            }
            syncDirectory(parent)
            isStored = true
        } finally {
            if (!isStored) target.delete()
        }
        return FileSeal(digest.digest().toHexString(), size)
    }

    override suspend fun seal(path: String): FileSeal? = withContext(io) {
        orNull {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            file(path).inputStream().use { input ->
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    size += read
                }
            }
            FileSeal(digest.digest().toHexString(), size)
        }
    }

    override suspend fun read(path: String, maxBytes: Long): ByteArray? = withContext(io) {
        orNull {
            file(path).inputStream().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (out.size() + read > maxBytes) return@orNull null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    override suspend fun readRange(path: String, offset: Long, size: Int): ByteArray = withContext(io) {
        val target = file(path)
        failures("read") {
            RandomAccessFile(target, "r").use { file ->
                file.seek(offset)
                ByteArray(minOf(size.toLong(), (file.length() - offset).coerceAtLeast(0)).toInt()).also(file::readFully)
            }
        }
    }

    override suspend fun publish(from: String, to: String) = withContext(io) {
        val source = file(from)
        val target = file(to)
        failures("publish") {
            if (target.exists()) throw IOException("The name is taken")
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(checkNotNull(target.parentFile))
        }
    }

    override suspend fun delete(path: String): Boolean = withContext(io) {
        val target = file(path)
        target.deleteRecursively().also { target.parentFile?.takeIf { it.isDirectory }?.let(::syncDirectory) }
    }

    /** A path that is not inside is the caller's mistake and no failure of the storage. */
    private fun file(path: String): File {
        require(path.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Not a path inside the directory" }
        return File(root, path)
    }

    private fun syncDirectory(directory: File) {
        try {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
            // Not every system can; it then writes the directory a little later.
        }
    }

    private inline fun <T> orNull(read: () -> T?): T? = try {
        read()
    } catch (_: IOException) {
        null
    }

    /** A document's provider can throw any [RuntimeException]. */
    private inline fun <T> failures(action: String, block: () -> T): T = try {
        block()
    } catch (e: BackupIoException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw BackupIoException(BackupIoFailure.Failed, "Could not $action the private file", e)
    } catch (e: RuntimeException) {
        throw BackupIoException(BackupIoFailure.Failed, "Could not $action the private file", e)
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
