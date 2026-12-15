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
}

/**
 * Starts the system file pickers. The platform host builds it (Android: `MainActivity`'s `CreateDocument` and
 * `OpenDocument` launchers); the result arrives later as a [BackupFileResult].
 */
class BackupFilePicker(
    /** Opens the save picker with [suggestedName] ([backupFileName]) and [BackupFormat.MIME_TYPE]. */
    val requestExport: (suggestedName: String) -> Unit,
    /** Opens the open picker with [BackupFormat.OPEN_MIME_TYPES]. */
    val requestImport: () -> Unit,
)

/**
 * A one-shot picker result, handled once and then cleared (like the open-task request). [id] distinguishes repeated
 * results; a null handle means the user cancelled the picker. A result that arrives with no pending request (for
 * example after process death) is ignored.
 */
sealed interface BackupFileResult {
    val id: Long

    data class ExportTarget(override val id: Long, val handle: BackupFileHandle?) : BackupFileResult

    data class ImportSource(override val id: Long, val handle: BackupFileHandle?) : BackupFileResult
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
