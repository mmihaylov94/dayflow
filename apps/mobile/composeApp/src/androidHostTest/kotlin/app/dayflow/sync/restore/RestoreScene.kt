package app.dayflow.sync.restore

import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupCodec
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.backup.backupMetadata
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.data.readPlanner
import app.dayflow.data.toSnapshot
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.migration.migration
import app.dayflow.sync.wire.SyncReply
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate

internal const val BACKUP = "backup"

/** The day on which the seed was made, and a day after the six occurrences of its series. */
internal val TODAY = LocalDate(2026, 12, 7)
internal val LATER = LocalDate(2027, 1, 17)

/** Runs [block] on a device whose data belongs to the account, with everything synchronized. */
internal fun TestDatabases.restoring(block: suspend MigrationScene.() -> Unit) = migration {
    process.confirm()
    process.migrations.skipExport()
    assertEquals(RunOutcome.COMPLETED, process.run())
    assertConverged()
    process.notices.open.first().forEach { process.notices.dismiss(it.id) }
    uploads.calls.clear()
    block()
}

internal suspend fun MigrationScene.snapshot(): BackupSnapshot = database.backupDao().readPlanner().toSnapshot()

/** A backup file of what is here now, with [change]. */
internal suspend fun MigrationScene.backup(change: (BackupSnapshot) -> BackupSnapshot = { it }): BackupSnapshot {
    val snapshot = change(snapshot())
    documents.files[BACKUP] = BackupCodec.encode(snapshot, backupMetadata(clock.now(), BackupAppVersion("test", 1), 16), Sha256BackupDigest)
    return snapshot
}

internal fun MigrationScene.goOffline() {
    uploads.before = { SyncReply.NoAnswer }
}

internal fun MigrationScene.goOnline() {
    uploads.before = { null }
    uploads.after = { null }
}

/** Confirms the restore of the file. A run for it has begun when this returns. */
internal suspend fun MigrationScene.startRestore() {
    val ready = assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
    assertEquals(ConfirmRestoreOutcome.STARTED, process.restore.confirm(ready.id))
}

/** Confirms it without a connection for the upload, so that everything after this comes after the confirmation. */
internal suspend fun MigrationScene.startWaitingRestore() {
    goOffline()
    startRestore()
    assertEquals(RunOutcome.OFFLINE, process.run())
    assertEquals("uploading", phase())
}

internal suspend fun MigrationScene.phase(): String? = process.journals.find()?.phase

internal fun MigrationScene.tasks() = TaskRepository(database, clock)

internal suspend fun MigrationScene.value(table: String, id: String, column: String): String? =
    database.rawRows("SELECT `$column` FROM $table WHERE id = '$id'").singleOrNull()?.single()

/** The restore is over, its copy is gone, and this device and the account hold the same. */
internal suspend fun MigrationScene.assertRestored() {
    assertEquals(null, process.journals.find())
    assertEquals(emptyList(), copies.list().orEmpty().toList())
    assertIs<RestoreOutcome.AccountRestored>(assertIs<RestoreState.Finished>(process.restores.state.value).outcome)
    assertConverged()
}
