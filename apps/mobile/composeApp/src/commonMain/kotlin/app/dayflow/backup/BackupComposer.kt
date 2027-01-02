package app.dayflow.backup

import app.dayflow.task.CategoryPaint
import kotlin.time.Instant

/** A backup file in memory, before it goes anywhere. */
internal sealed interface ComposedBackup {
    /** This version can restore [bytes]. */
    class Ready(val bytes: ByteArray, val summary: BackupSummary) : ComposedBackup

    /** [size] bytes are more than a restore reads. */
    class TooLarge(val size: Int) : ComposedBackup

    /** A restore would refuse the file with [problem]. */
    class Unrestorable(val problem: BackupProblem) : ComposedBackup
}

/**
 * Encodes [snapshot] and proves that this version would restore the file. Nothing is written. A malformed custom color, which
 * only an older file or an upload can have brought, is written as the Plum it shows as, so it never stops a backup.
 */
internal fun composeBackup(snapshot: BackupSnapshot, metadata: BackupMetadata, digest: BackupDigest): ComposedBackup {
    val readable = snapshot.copy(categories = snapshot.categories.map { if (it.hasBrokenCustomColor) it.copy(color = CategoryPaint.DEFAULT.key) else it })
    val bytes = BackupCodec.encode(readable, metadata, digest)
    // The cheap size refusal first: the check decodes the whole file again in memory.
    if (bytes.size > BackupFormat.MAX_FILE_BYTES) return ComposedBackup.TooLarge(bytes.size)
    val problem = when (val decoded = BackupCodec.decode(bytes, digest)) {
        is BackupDecodeResult.Failed -> decoded.problem
        is BackupDecodeResult.Decoded -> (validateBackup(decoded.snapshot) as? BackupValidation.Invalid)?.problem
    }
    return if (problem == null) ComposedBackup.Ready(bytes, BackupSummary(metadata, snapshot.counts())) else ComposedBackup.Unrestorable(problem)
}

/**
 * Writes [bytes] to [target] and reads them back, which proves that the provider kept exactly these: no failed truncation and
 * no old content after them. Throws [BackupIoException] as [write][BackupFileIo.write] and [read][BackupFileIo.read] do.
 */
internal suspend fun BackupFileIo.writeVerified(target: BackupFileHandle, bytes: ByteArray): Boolean {
    write(target, bytes)
    return read(target, BackupFormat.MAX_FILE_BYTES).contentEquals(bytes)
}

/** The metadata of a backup made [now]. Its time has the milliseconds that the file can hold. */
internal fun backupMetadata(now: Instant, appVersion: BackupAppVersion, schemaVersion: Int) = BackupMetadata(
    formatVersion = BackupFormat.VERSION,
    provisional = BackupFormat.PROVISIONAL,
    createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds()),
    appVersion = appVersion,
    roomSchemaVersion = schemaVersion,
)
