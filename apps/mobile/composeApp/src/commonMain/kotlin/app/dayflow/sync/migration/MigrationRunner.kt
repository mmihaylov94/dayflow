package app.dayflow.sync.migration

import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.PrivateDirectory
import app.dayflow.backup.UnsavedWork
import app.dayflow.backup.UnsavedWorkException
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncSession
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.push.KnownRevisions
import app.dayflow.sync.push.OwnRevision
import app.dayflow.sync.wire.MigrationApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.UploadMode
import app.dayflow.sync.wire.UploadResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.uuid.Uuid

internal sealed interface MigrationOutcome {
    /** The device belongs to the account now, and what waits can be sent. */
    class Bound(val remindersChanged: Boolean) : MigrationOutcome

    /** Only the user can go on, or the migration was given up. */
    data object Waiting : MigrationOutcome

    /** Nothing was replaced, because what the user did last on this device is not stored. Another run tries it again. */
    data object Unsaved : MigrationOutcome

    /** Another run goes on from the stored step. */
    class Failed(val reply: SyncReply<Nothing>) : MigrationOutcome

    /** An answer belongs to another account than the bound one; nothing of it was used. */
    data object WrongAccount : MigrationOutcome
}

/**
 * Takes a confirmed migration from its stored step to the end. The engine calls [run] under its lock and with the current
 * data epoch. Each step is stored before the request it is about, and [release] gives the migration up: it clears everything
 * but the planner's data, in one transaction that also stores the notice.
 */
internal class MigrationRunner(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val store: MigrationStore,
    private val files: MigrationFiles,
    directory: PrivateDirectory,
    api: MigrationApi,
    private val bootstrapper: RoomBootstrapper,
    private val entries: MergeEntries,
    private val notices: RoomSyncNotices,
    private val deliveredMarks: suspend () -> List<DeliveredMark>,
    private val release: suspend (SyncNotice.Kind?) -> Unit,
    private val unsaved: UnsavedWork,
    chunkBytes: Int = UPLOAD_CHUNK_BYTES,
) {
    private val writer = PlannerWriter(database, epoch)
    private val uploads = UploadSession(api, directory, chunkBytes)
    private val revisions = KnownRevisions(database)

    /** How much of the upload has arrived in this process; null while none is under way. */
    val percent = MutableStateFlow<Int?>(null)

    /** The account's data waits, because something on this device could not be stored. */
    val isUnsaved = MutableStateFlow(false)

    suspend fun run(session: SyncSession): MigrationOutcome {
        var outcome: MigrationOutcome? = null
        // Only a run that has ended knows.
        isUnsaved.value = false
        try {
            return Run(session).toEnd().also { outcome = it }
        } finally {
            percent.value = null
            isUnsaved.value = outcome == MigrationOutcome.Unsaved
        }
    }

    /**
     * Asks the server to end a session whose commit has no answer, and stores what it said, so that this is not asked again.
     * Null when it said nothing.
     */
    suspend fun settle(session: SyncSession): SetupAnswer? {
        val current = store.active() ?: return SetupAnswer.CLEAR
        val uploadId = current.uploadId ?: return SetupAnswer.CLEAR
        val mode = current.mode?.upload ?: return SetupAnswer.CLEAR
        val answer = uploads.abort(session.token, uploadId, mode)
        return when {
            answer == UploadOutcome.Superseded -> {
                current.record?.let { store.save(it.copy(step = MigrationStep.UPLOAD), uploadId = null) }
                SetupAnswer.CLEAR
            }
            answer is UploadOutcome.Committed && answer.result.accountId == session.accountId -> {
                current.record?.let { store.save(it.copy(committed = true), uploadId) }
                SetupAnswer.UPLOADED
            }
            else -> null
        }
    }

    private inner class Run(private val session: SyncSession) {
        /** The answer of a merge, which is asked for again after a restart: the server keeps it. */
        private var merged: UploadResult? = null
        private var isAnswerLost = false
        private var sessions = 0

        suspend fun toEnd(): MigrationOutcome {
            while (true) {
                val current = store.active() ?: return MigrationOutcome.Waiting
                if (current.row.accountId != session.accountId) return MigrationOutcome.WrongAccount
                if (current.isWaiting) return MigrationOutcome.Waiting
                val record = current.record
                val end = when {
                    record == null || record.cancel != null -> cancel(current)
                    record.step == MigrationStep.DOWNLOAD -> download(record, current.uploadId)
                    else -> upload(record, current.uploadId)
                }
                if (end != null) return end
            }
        }

        private suspend fun upload(record: MigrationRecord, uploadId: String?): MigrationOutcome? {
            val file = record.upload
            val mode = record.mode?.upload
            val isCommitted = record.committed && uploadId != null
            if (file == null || mode == null || !isCommitted && !files.isIntact(file)) {
                if (record.step != MigrationStep.COMMIT || uploadId == null) return giveUp(SyncNotice.Kind.DAMAGED)
                // It may be in the account already. Nothing of a damaged file may be sent again, so only the abort is left.
                store.save(record.copy(cancel = CancelCause.DAMAGED), uploadId)
                return null
            }
            val outcome = if (record.step == MigrationStep.COMMIT && uploadId != null) {
                uploads.commit(session.token, uploadId, mode)
            } else {
                var opened = uploadId
                uploads.send(
                    session.token, UploadFile(file.path, file.seal, mode), uploadId,
                    onOpened = {
                        opened = it
                        store.save(record.copy(step = MigrationStep.UPLOAD), it)
                    },
                    beforeCommit = { store.save(record.copy(step = MigrationStep.COMMIT), opened) },
                    onSent = { percent.value = it },
                )
            }
            return when (outcome) {
                is UploadOutcome.Committed -> complete(outcome.result, record)
                // Nobody asked for the end, so the session was too old or another one took its place. The file is still right.
                UploadOutcome.Superseded -> if (++sessions > MAX_REPEATS) MigrationOutcome.Failed(SyncReply.Unreadable) else {
                    store.save(record.copy(step = MigrationStep.UPLOAD), uploadId = null)
                    null
                }
                UploadOutcome.AccountNotEmpty -> {
                    // The refused session is of no use to the choice. If this fails, it ends by itself.
                    store.active()?.uploadId?.let { uploads.abort(session.token, it, mode) }
                    ask(record, ChoiceReason.ACCOUNT_NOT_EMPTY)
                }
                is UploadOutcome.Refused -> {
                    store.active()?.uploadId?.let { uploads.abort(session.token, it, mode) }
                    giveUp(SyncNotice.Kind.REFUSED)
                }
                is UploadOutcome.Failed -> MigrationOutcome.Failed(outcome.reply)
            }
        }

        /** Only the abort is sent from here, never the commit. */
        private suspend fun cancel(current: StoredMigration): MigrationOutcome? {
            val record = current.record
            val kind = if (record?.cancel == CancelCause.USER) SyncNotice.Kind.CANCELLED else SyncNotice.Kind.DAMAGED
            val uploadId = current.uploadId
            val mode = current.mode?.upload
            if (uploadId == null || mode == null) return giveUp(kind)
            return when (val outcome = uploads.abort(session.token, uploadId, mode)) {
                UploadOutcome.Superseded -> giveUp(kind)
                is UploadOutcome.Committed -> complete(outcome.result, record)
                is UploadOutcome.Failed -> MigrationOutcome.Failed(outcome.reply)
                UploadOutcome.AccountNotEmpty, is UploadOutcome.Refused -> MigrationOutcome.Failed(SyncReply.Unreadable)
            }
        }

        private suspend fun giveUp(kind: SyncNotice.Kind): MigrationOutcome {
            release(kind)
            files.sweep(keep = null)
            return MigrationOutcome.Waiting
        }

        private suspend fun ask(record: MigrationRecord, reason: ChoiceReason): MigrationOutcome {
            store.save(record.copy(step = MigrationStep.CHOICE, mode = null, reason = reason), uploadId = null)
            return MigrationOutcome.Waiting
        }

        /** The upload is in the account. [record] is null when what was stored about it cannot be read. */
        private suspend fun complete(result: UploadResult, record: MigrationRecord?): MigrationOutcome? {
            if (result.accountId != session.accountId) return MigrationOutcome.WrongAccount
            if (result.mode == UploadMode.INITIAL) return adopt(result, record)
            merged = result
            val isLate = record?.cancel == CancelCause.USER
            val next = record?.copy(step = MigrationStep.DOWNLOAD, committed = true, cancel = null) ?: withNewBackup(null, MigrationMode.MERGE)
            writer.write(WriteOrigin.REMOTE) {
                store.put(next, result.uploadId)
                if (isLate) notices.add(SyncNotice.Kind.TOO_LATE)
            }
            return null
        }

        /**
         * After an initial upload the account is exactly what was uploaded, so no row has to come back. Only a link of a list item
         * to a task that is not there is null in the account, so it becomes null here as well; it was shown as no link before.
         */
        private suspend fun adopt(result: UploadResult, record: MigrationRecord?): MigrationOutcome {
            writer.write(WriteOrigin.REMOTE) {
                check(store.active()?.row?.accountId == session.accountId) { "The binding changed since the upload" }
                revisions.advance(result.revisions.map { OwnRevision(it.key, it.revision, previous = null) })
                result.revisions.forEach { revisions.store(it.key, it.revision) }
                database.migrationDao().clearLinksToNothing()
                database.migrationDao().clearSeenLinksToNothing()
                database.bootstrapDao().setPosition(result.revision, result.dataGeneration)
                finish(record)
                notices.add(if (record?.cancel == CancelCause.USER) SyncNotice.Kind.TOO_LATE else SyncNotice.Kind.DONE)
                check(database.bootstrapDao().markBound() == 1) { "No migration is in progress" }
            }
            record?.upload?.let { files.delete(it) }
            return MigrationOutcome.Bound(remindersChanged = false)
        }

        /** Without a readable record there is no backup to keep, and the sweep takes the files. */
        private suspend fun finish(record: MigrationRecord?) {
            if (record != null) {
                store.put(record.copy(step = MigrationStep.DONE, upload = null, next = null, cancel = null, committed = true), uploadId = null)
            } else {
                database.migrationDao().setUpload(null, null)
                database.migrationDao().deleteRecord()
            }
        }

        private suspend fun download(record: MigrationRecord, uploadId: String?): MigrationOutcome? {
            // What the download replaces is only in the automatic backup afterwards.
            if (!files.isIntact(record.backup)) return askForExport(record, uploadId)
            val isMerge = record.mode == MigrationMode.MERGE
            if (isMerge && merged == null && !isAnswerLost) {
                when (val outcome = uploads.commit(session.token, checkNotNull(uploadId) { "A merge without a session" }, UploadMode.MERGE)) {
                    is UploadOutcome.Committed -> {
                        if (outcome.result.accountId != session.accountId) return MigrationOutcome.WrongAccount
                        merged = outcome.result
                    }
                    UploadOutcome.Superseded -> isAnswerLost = true
                    is UploadOutcome.Failed -> return MigrationOutcome.Failed(outcome.reply)
                    UploadOutcome.AccountNotEmpty, is UploadOutcome.Refused -> return MigrationOutcome.Failed(SyncReply.Unreadable)
                }
            }
            val staged = when (val outcome = bootstrapper.stageAnew(session)) {
                is StageOutcome.Complete -> outcome
                is StageOutcome.Failed -> return MigrationOutcome.Failed(outcome.reply)
                StageOutcome.WrongAccount -> return MigrationOutcome.WrongAccount
            }
            if (!isMerge) {
                if (!database.migrationDao().hasStagedRows()) {
                    writer.write(WriteOrigin.REMOTE) {
                        database.stageDao().deleteStageMeta()
                        store.put(record.copy(step = MigrationStep.CHOICE, mode = null, reason = ChoiceReason.ACCOUNT_EMPTY), uploadId = null)
                    }
                    return MigrationOutcome.Waiting
                }
                // The screens start again, so what they are still writing ends first and is then sent like any later change, and
                // the text of an open editor is stored, which the planner opens again. The other ways to the end keep the screens.
                if (!unsaved.settle().isStored) return MigrationOutcome.Unsaved
            }
            // Again: the download can have taken long.
            if (!files.isIntact(record.backup)) return askForExport(record, uploadId)
            val report = try {
                if (isMerge) replaceRows(record, staged.moreWaiting) else epoch.reportingRefused { replaceRows(record, staged.moreWaiting) }
            } catch (_: UnsavedWorkException) {
                return MigrationOutcome.Unsaved
            }
            record.upload?.let { files.delete(it) }
            return MigrationOutcome.Bound(report.remindersChanged)
        }

        /** The transaction that puts the downloaded account in the place of this device's rows and ends the migration. */
        private suspend fun replaceRows(record: MigrationRecord, moreWaiting: Boolean): ApplyReport {
            val isMerge = record.mode == MigrationMode.MERGE
            val reason = if (isMerge) BootstrapReason.MIGRATION else BootstrapReason.FIRST
            return bootstrapper.commit(session, reason, moreWaiting, last = { if (!isMerge) unsaved.requireSettled() }) { replace ->
                check(store.active()?.record == record) { "The migration changed since the download began" }
                // The account never had such a link, so a change that started from one meets no other device's change.
                database.migrationDao().clearSeenLinksToNothing()
                val answer = merged
                val added = if (answer != null) entries.around(this, answer, replace) else replace().let { 0 }
                finish(record)
                when {
                    isAnswerLost -> notices.add(SyncNotice.Kind.ANSWER_LOST)
                    isMerge -> notices.add(SyncNotice.Kind.DONE, database.syncStateDao().findOpenConflictIds().size)
                    else -> notices.add(SyncNotice.Kind.ACCOUNT_DATA)
                }
                added
            }
        }

        private suspend fun askForExport(record: MigrationRecord, uploadId: String?): MigrationOutcome {
            store.save(withNewBackup(record, record.mode), uploadId)
            files.delete(record.backup)
            return MigrationOutcome.Waiting
        }

        /** Asks for an export of a backup made now, before the download. */
        private suspend fun withNewBackup(record: MigrationRecord?, mode: MigrationMode?): MigrationRecord {
            val id = record?.id ?: Uuid.random().toString()
            val (backup, summary) = files.renewBackup(id, Uuid.random().toString(), deliveredMarks())
            val base = record ?: MigrationRecord(id, MigrationStep.EXPORT, mode, backup, committed = true)
            return base.copy(
                step = MigrationStep.EXPORT, next = MigrationStep.DOWNLOAD, backup = backup, counts = summary.counts, exported = false, renewed = true,
            )
        }
    }

    private companion object {
        /** New sessions in one run. */
        const val MAX_REPEATS = 3
    }
}

/** What the server said about an upload whose commit had no answer. */
internal enum class SetupAnswer { CLEAR, UPLOADED }
