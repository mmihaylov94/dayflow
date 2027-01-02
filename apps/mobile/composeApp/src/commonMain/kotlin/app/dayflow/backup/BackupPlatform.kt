package app.dayflow.backup

import kotlin.jvm.JvmInline

/** Computes the SHA-256 of [bytes] as 64 lowercase hex digits. Android: `Sha256BackupDigest`. */
fun interface BackupDigest {
    fun sha256Hex(bytes: ByteArray): String
}

/** A file the user picked in the system file picker (Android: a content `Uri` string). */
@JvmInline
value class BackupFileHandle(val value: String)

/** Why [BackupFileIo] failed. */
enum class BackupIoFailure {
    /** The file is larger than the read limit. */
    TooLarge,

    /** Not found, no permission, or an I/O error. */
    Failed,
}

/** A [BackupFileIo] failure. */
class BackupIoException(val failure: BackupIoFailure, message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Reads and writes picked files. Android: `AndroidBackupFileIo`, on the IO dispatcher. */
interface BackupFileIo {
    /** Replaces [handle]'s whole content with [bytes] (truncating it). Throws [BackupIoException]. */
    suspend fun write(handle: BackupFileHandle, bytes: ByteArray)

    /**
     * Reads [handle]'s whole content. Throws [BackupIoException] with [BackupIoFailure.TooLarge] when it is longer than
     * [maxBytes], and with [BackupIoFailure.Failed] when it cannot be read.
     */
    suspend fun read(handle: BackupFileHandle, maxBytes: Long): ByteArray

    /** The size of [handle] in bytes as its provider states it, or null when it does not. It can be wrong. */
    suspend fun sizeOf(handle: BackupFileHandle): Long? = null

    /** Deletes the document of [handle] only if it has no content, as one that the save screen has just made. It never throws. */
    suspend fun deleteIfEmpty(handle: BackupFileHandle): DiscardedFile = DiscardedFile.KEPT
}

/** [EMPTY]: it has no content, or its provider does not say, and it is still there. [KEPT]: it has content, which was not changed. */
enum class DiscardedFile { DELETED, EMPTY, KEPT }

/**
 * Starts the system file pickers. The platform host builds it (Android: `MainActivity`'s `CreateDocument` and
 * `OpenDocument` launchers); the result arrives later as a [BackupFileResult].
 */
class BackupFilePicker(
    /** Opens the save picker with [suggestedName] ([backupFileName]) and [BackupFormat.MIME_TYPE] for the request [requestId]. */
    val requestExport: (suggestedName: String, requestId: Long) -> Unit,
    /** Opens the open picker with [BackupFormat.OPEN_MIME_TYPES]. */
    val requestImport: () -> Unit,
)

/**
 * A one-shot picker result, handled once and then cleared (like the open-task request). [id] distinguishes repeated
 * results; a null handle means the user cancelled the picker. A result that arrives with no pending request (for
 * example after process death) is ignored, and so is an [ExportTarget] whose [ExportTarget.requestId] is another one; null:
 * the host does not know it.
 */
sealed interface BackupFileResult {
    val id: Long

    data class ExportTarget(override val id: Long, val handle: BackupFileHandle?, val requestId: Long? = null) : BackupFileResult

    data class ImportSource(override val id: Long, val handle: BackupFileHandle?) : BackupFileResult
}

/**
 * The save pickers that a host has opened and that have not answered, by the requests they were opened for. They lie on top
 * of each other, so the last one answers first. [requests] is what the host keeps when it is recreated.
 */
class OpenSavePickers(requests: List<Long> = emptyList()) {
    private val open = requests.toMutableList()

    /** The last one was given up already. */
    private var isGivenUp = false

    val requests: List<Long> get() = open.toList()

    fun onOpened(requestId: Long) {
        open += requestId
        isGivenUp = false
    }

    /** A picker has answered. Returns its request. */
    fun onAnswered(): Long? {
        isGivenUp = true
        return open.removeLastOrNull()
    }

    /**
     * The host is in front again, and answers come before that. Returns the request of a picker that is gone without one,
     * once. If it answers later all the same, it is still known whose answer that is.
     */
    fun giveUp(): Long? = if (isGivenUp) null else open.lastOrNull().also { isGivenUp = true }
}

/**
 * The platform side of a backup that shared code cannot do itself. Android: `ReminderBackupPlatform` on the app's
 * `ReminderReconciler`.
 */
interface BackupPlatform {
    /** The app version written into [BackupMetadata.appVersion]. */
    val appVersion: BackupAppVersion

    /** This device's delivered reminder marks, read under the reminder lock. */
    suspend fun deliveredMarks(): List<DeliveredMark>

    /**
     * Runs [commit] (the database replacement for restore [restoreId]) under the reminder lock, after recording
     * [restoredDelivered] in a device-local journal so the work after the commit survives process death (D-148). When
     * [commit] returns, merges the marks into the delivered record and reconciles reminders, non-cancellably; a failure
     * there is logged and reported as [ReminderSync.Pending] (the marker stays and the next check finishes it), not
     * thrown, because the data is committed. When [commit] throws, the journal is cleared, nothing else is changed and
     * the exception is rethrown.
     */
    suspend fun replaceData(
        restoreId: Long,
        restoredDelivered: List<DeliveredMark>,
        commit: suspend () -> Unit,
    ): ReminderSync

    /**
     * Whether the current data wants notifications: an unfinished task with a future reminder or an active series
     * reminder template. Called after a restore commits.
     */
    suspend fun remindersExpected(): Boolean

    /** Logs a failure that is not shown to the user. */
    fun log(message: String, error: Throwable?)
}
