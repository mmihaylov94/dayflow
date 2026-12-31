package app.dayflow.backup

import kotlinx.serialization.Serializable

/** What a stored file must still be when it is used: its SHA-256 in lowercase hex and its size in bytes. */
@Serializable
data class FileSeal(val sha256: String, val size: Long)

/**
 * One private directory of this app, for copies of planner data that must outlive the process. A path is relative, with `/`
 * between names. What [write], [copyIn] and [publish] have done is on the disk when they return, so a state that is stored
 * afterwards never names a file that a power loss took away. Every function but [read], [seal] and [delete] throws
 * [BackupIoException] when it cannot do its work. Android: `AndroidPrivateDirectory`.
 */
interface PrivateDirectory {
    /** The free storage that this app may still use here. */
    suspend fun usableBytes(): Long

    /** The names directly in the directory, or in the one at [path] below it; empty when it does not exist. */
    suspend fun list(path: String? = null): List<String>

    /**
     * Copies the document [source] to [path] and returns what was written. More than [maxBytes] fail with
     * [BackupIoFailure.TooLarge]. A failed copy leaves no file.
     */
    suspend fun copyIn(source: BackupFileHandle, path: String, maxBytes: Long): FileSeal

    /** Replaces [path] with [bytes]. */
    suspend fun write(path: String, bytes: ByteArray): FileSeal

    /** Reads the whole file and says what it is now, or null when it is missing or cannot be read. */
    suspend fun seal(path: String): FileSeal?

    /** The content of [path], or null when it is missing, longer than [maxBytes] or cannot be read. */
    suspend fun read(path: String, maxBytes: Long): ByteArray?

    /** [size] bytes of [path] from [offset]; fewer only at its end. */
    suspend fun readRange(path: String, offset: Long, size: Int): ByteArray

    /** Gives the directory [from] the name [to], which must be free: either all of it is there or nothing. */
    suspend fun publish(from: String, to: String)

    /** Removes [path] with everything in it. False when something is left. */
    suspend fun delete(path: String): Boolean
}
