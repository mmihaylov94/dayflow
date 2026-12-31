package app.dayflow.sync.restore

import app.dayflow.backup.FileSeal
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncReplaceJournalEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.migration.RoomSyncNotices
import app.dayflow.sync.migration.SyncNotice
import kotlinx.coroutines.flow.Flow

/**
 * Where a confirmed restore is. [UPLOADING]: the account has not been asked to take it. [COMMITTING]: it has, and nobody
 * here knows the answer. [SERVER_REPLACED]: the account has the backup's data and this device does not.
 */
internal enum class RestorePhase(val id: String) {
    UPLOADING("uploading"),
    COMMITTING("committing"),
    SERVER_REPLACED("server-replaced"),
    ;

    companion object {
        /** A phase that this version does not know can only follow a commit, so nothing but the server's answer may end it. */
        fun of(id: String): RestorePhase = entries.firstOrNull { it.id == id } ?: COMMITTING
    }
}

internal val SyncReplaceJournalEntity.step: RestorePhase get() = RestorePhase.of(phase)
internal val SyncReplaceJournalEntity.payload: FileSeal get() = FileSeal(payloadSha256, payloadSize)
internal val SyncReplaceJournalEntity.upload: FileSeal get() = FileSeal(uploadSha256, uploadSize)

internal fun SyncReplaceJournalEntity.fingerprint(section: DeviceSection): String = when (section) {
    DeviceSection.DRAFT -> draftFingerprint
    DeviceSection.COLLAPSED -> collapsedFingerprint
    DeviceSection.PREFERENCES -> preferencesFingerprint
}

/** The one row of `sync_replace_journal`. Every change of it is one transaction with what belongs to it. */
internal class ReplaceJournal(private val database: DayflowDatabase, epoch: DataEpochCounter, private val notices: RoomSyncNotices) {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.replaceJournalDao()

    fun observe(): Flow<SyncReplaceJournalEntity?> = dao.observe()

    suspend fun find(): SyncReplaceJournalEntity? = dao.find()

    suspend fun save(journal: SyncReplaceJournalEntity) = writer.write(WriteOrigin.REMOTE) { put(journal) }

    private suspend fun put(journal: SyncReplaceJournalEntity) = check(dao.update(journal) == 1) { "The restore is not there any more" }

    /** The account has the backup's data. What an earlier download has left belongs to the data before it. */
    suspend fun onReplaced(journal: SyncReplaceJournalEntity) = writer.write(WriteOrigin.REMOTE) {
        database.bootstrapDao().deleteAllStagedRows()
        database.stageDao().deleteStageMeta()
        put(journal.copy(phase = RestorePhase.SERVER_REPLACED.id, cancelRequested = false))
        if (journal.cancelRequested) notices.add(SyncNotice.Kind.RESTORE_TOO_LATE)
    }

    /** Ends a restore that did not happen, and leaves [notice] about it. Every change of the user is still in the outbox. */
    suspend fun remove(notice: SyncNotice.Kind?) = writer.write(WriteOrigin.REMOTE) {
        if (database.bindingDao().deleteReplaceJournal() > 0 && notice != null) notices.add(notice)
    }
}
