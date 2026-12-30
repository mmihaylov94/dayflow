package app.dayflow.sync.migration

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupFormat
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ComposedBackup
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.PrivateDirectory
import app.dayflow.backup.backupMetadata
import app.dayflow.backup.composeBackup
import app.dayflow.data.BACKUP_ROOM_SCHEMA_VERSION
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerRows
import app.dayflow.data.readPlanner
import app.dayflow.data.synced
import app.dayflow.data.toSnapshot
import kotlin.time.Clock

/** The files of a migration cannot be made from the data as it is. */
internal class PreparationException(val outcome: ConfirmOutcome) : Exception("The migration cannot be prepared")

/**
 * The automatic backup and the upload document of a migration, below [directory]: one directory each, named as
 * [MigrationRecord.id]. The engine's lock guards them, so nothing here is called without it.
 */
internal class MigrationFiles(
    private val database: DayflowDatabase,
    private val directory: PrivateDirectory,
    private val digest: BackupDigest,
    private val clock: Clock,
    private val appVersion: BackupAppVersion,
) {
    class Prepared(val backup: StoredFile, val upload: StoredFile, val summary: BackupSummary)

    /**
     * Writes both files from one read of the planner, inside the caller's transaction, so what is captured afterwards starts
     * exactly at them. They exist completely under [id] or not at all. Throws [PreparationException].
     */
    suspend fun prepare(id: String, marks: List<DeliveredMark>): Prepared {
        val rows = database.backupDao().readPlanner()
        val backup = compose(rows, marks)
        val document = uploadDocument(rows.synced())
        if (document.size > MAX_UPLOAD_BYTES) throw PreparationException(ConfirmOutcome.TooLarge)
        val draft = "$id$UNFINISHED"
        val backupSeal = directory.write("$draft/$BACKUP", backup.bytes)
        val uploadSeal = directory.write("$draft/$UPLOAD", document)
        directory.publish(draft, id)
        return Prepared(StoredFile("$id/$BACKUP", backupSeal), StoredFile("$id/$UPLOAD", uploadSeal), backup.summary)
    }

    /** Writes a backup of the data as it is now into the directory [id]. [name] is one that no record names yet. */
    suspend fun renewBackup(id: String, name: String, marks: List<DeliveredMark>): Pair<StoredFile, BackupSummary> {
        val rows = database.useReaderConnection { it.deferredTransaction { database.backupDao().readPlanner() } }
        val backup = compose(rows, marks)
        val path = "$id/backup-$name.json"
        return StoredFile(path, directory.write(path, backup.bytes)) to backup.summary
    }

    private fun compose(rows: PlannerRows, marks: List<DeliveredMark>): ComposedBackup.Ready {
        val snapshot = rows.toSnapshot().copy(reminderDelivery = marks.sortedBy { it.taskId })
        return when (val composed = composeBackup(snapshot, backupMetadata(clock.now(), appVersion, BACKUP_ROOM_SCHEMA_VERSION), digest)) {
            is ComposedBackup.Ready -> composed
            is ComposedBackup.TooLarge -> throw PreparationException(ConfirmOutcome.TooLarge)
            is ComposedBackup.Unrestorable -> throw PreparationException(ConfirmOutcome.Unrestorable(composed.problem))
        }
    }

    /** Whether [file] is still what was written. */
    suspend fun isIntact(file: StoredFile): Boolean = directory.seal(file.path) == file.seal

    /** The content of [file], or null when it is not what was written any more. */
    suspend fun read(file: StoredFile): ByteArray? = directory.read(file.path, BackupFormat.MAX_FILE_BYTES)
        ?.takeIf { it.size.toLong() == file.seal.size && digest.sha256Hex(it) == file.seal.sha256 }

    suspend fun delete(file: StoredFile) {
        directory.delete(file.path)
    }

    /** Removes everything but the files that [keep] names. A process that ended just after a step can have left more. */
    suspend fun sweep(keep: MigrationRecord?) {
        directory.list().filter { it != keep?.id }.forEach { directory.delete(it) }
        if (keep == null) return
        val named = setOfNotNull(keep.backup.path, keep.upload?.path)
        directory.list(keep.id).map { "${keep.id}/$it" }.filter { it !in named }.forEach { directory.delete(it) }
    }

    private companion object {
        const val UNFINISHED = ".tmp"
        const val BACKUP = "backup.json"
        const val UPLOAD = "upload.json"
    }
}
