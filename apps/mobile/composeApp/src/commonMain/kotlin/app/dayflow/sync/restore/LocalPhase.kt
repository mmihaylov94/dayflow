package app.dayflow.sync.restore

import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.UnsavedWork
import app.dayflow.backup.UnsavedWorkException
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PREFERENCE_PENDING_RESTORE
import app.dayflow.data.SyncReplaceJournalEntity
import app.dayflow.sync.SyncSession
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.migration.RoomSyncNotices
import app.dayflow.sync.migration.SyncNotice
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The part of a restore that takes place on this device: the account's data, which is the backup's, and the device's own
 * parts of the backup replace what is here, in one transaction. Only this part closes the planner. It cannot be stopped, and
 * when it fails, nothing has changed and it begins again later. So it does when something on this device cannot be stored
 * first ([UnsavedWork]).
 */
internal class LocalPhase(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val journals: ReplaceJournal,
    private val payloads: RestorePayload,
    private val digest: BackupDigest,
    private val bootstrapper: RoomBootstrapper,
    private val notices: RoomSyncNotices,
    private val platform: BackupPlatform,
    private val coordinator: RestoreCoordinator,
    private val unsaved: UnsavedWork,
) {
    /** [WAITING]: the result of an earlier restore is still on the screen. [UNSAVED]: what the user did last is not stored. */
    enum class End { DONE, WAITING, UNSAVED }

    /**
     * With the whole account staged. Unless it is [End.DONE], this device has what it had.
     * [started] is the data epoch of the run, for the writes up to the replacement. The reminder work after it has none.
     */
    suspend fun run(session: SyncSession, journal: SyncReplaceJournalEntity, moreWaiting: Boolean, started: Long): End {
        // While the planner is still open, so that a write that does not end never closes it.
        if (!unsaved.settle().isStored) return End.UNSAVED
        return replaceHere(session, journal, moreWaiting, started)
    }

    private suspend fun replaceHere(session: SyncSession, journal: SyncReplaceJournalEntity, moreWaiting: Boolean, started: Long): End = withContext(NonCancellable) {
        val stored = journal.localRestoreId
        val id = if (stored == null) coordinator.begin() ?: return@withContext End.WAITING else stored.takeIf(coordinator::begin) ?: return@withContext End.WAITING
        var isCommitted = false
        var backup: RestoredBackup? = null
        try {
            // Stored before the marks are recorded under it, so that a later try finds them again.
            val current = journal.copy(localRestoreId = id).also { if (stored == null) withContext(DataEpoch(started)) { journals.save(it) } }
            // Again, for what came until the planner closed. For a limited time: nobody can go on until this ends.
            if (!unsaved.settle().isStored) return@withContext End.UNSAVED
            backup = payloads.read(current.restoreId, current.payload)
            val sync = epoch.reportingRefused {
                platform.replaceData(id, backup?.snapshot?.reminderDelivery.orEmpty()) {
                    withContext(DataEpoch(started)) { replace(session, current, backup, moreWaiting) }
                    isCommitted = true
                }
            }
            finish(id, backup, sync, areRemindersExpected())
        } catch (_: UnsavedWorkException) {
            return@withContext End.UNSAVED
        } catch (e: Exception) {
            if (!isCommitted) throw e
            platform.log("The restore is complete; the reminder work after it failed and is retried", e)
            finish(id, backup, ReminderSync.Pending, areRemindersExpected())
        } finally {
            // Never after the commit: what is on the device now is the backup.
            if (isCommitted) finish(id, backup, ReminderSync.Pending, needsReminders = false) else coordinator.release(id)
        }
        End.DONE
    }

    /** The result shows a line about the access to reminders only while that is missing, so nothing here asks for it. */
    private fun finish(id: Long, backup: RestoredBackup?, sync: ReminderSync, needsReminders: Boolean) =
        coordinator.finish(id, RestoreOutcome.AccountRestored(backup?.summary, needsReminders, needsReminders, sync))

    private suspend fun areRemindersExpected(): Boolean = try {
        platform.remindersExpected()
    } catch (e: Exception) {
        platform.log("The restored reminders could not be read", e)
        false
    }

    /** [backup] is null when the private copy is damaged: the device keeps its own parts then. */
    private suspend fun replace(session: SyncSession, journal: SyncReplaceJournalEntity, backup: RestoredBackup?, moreWaiting: Boolean) {
        bootstrapper.commit(session, BootstrapReason.RESTORE, moreWaiting, journal.cutoffTxSeq) { replaceRows ->
            check(database.replaceJournalDao().find() == journal) { "The restore changed since the account was downloaded" }
            // First, because the replay can give a subtask in the draft its old ID back.
            val now = database.sectionFingerprints(digest)
            val kept = DeviceSection.entries.filterTo(HashSet()) { now[it] != journal.fingerprint(it) }
            replaceRows()
            if (backup != null) database.writeSections(backup.snapshot, kept)
            database.replaceJournalDao().deleteStrayCollapsedCategories()
            database.backupDao().putPreference(PREFERENCE_PENDING_RESTORE, journal.localRestoreId.toString())
            when {
                backup == null -> notices.add(SyncNotice.Kind.RESTORE_PARTIAL)
                kept.isNotEmpty() -> notices.add(SyncNotice.Kind.RESTORE_KEPT, kept.sumOf { it.flag })
            }
            check(database.bindingDao().deleteReplaceJournal() == 1) { "The restore is not there any more" }
            unsaved.requireSettled()
            0
        }
    }
}
