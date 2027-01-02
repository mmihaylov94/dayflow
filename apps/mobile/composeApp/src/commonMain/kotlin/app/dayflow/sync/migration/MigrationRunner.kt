package app.dayflow.sync.migration

import app.dayflow.account.SetupFailure
import app.dayflow.account.attempt
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.PrivateDirectory
import app.dayflow.backup.UnsavedWork
import app.dayflow.backup.UnsavedWorkException
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DataSupersededException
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
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException

internal sealed interface MigrationOutcome {
    /** The device belongs to the account now, and what waits can be sent. */
    class Bound(val remindersChanged: Boolean) : MigrationOutcome

    /** Only the user can go on, or another version of the app ([SetupRecord.isBlocked]). */
    data object Waiting : MigrationOutcome

    /** The prepared document was damaged before the account had it. The device is released, and another run prepares a new one. */
    data object GivenUp : MigrationOutcome

    /** Nothing was replaced, because what the user did last on this device is not stored. Another run tries it again. */
    data object Unsaved : MigrationOutcome

    /** Another run goes on from the stored step. */
    class Failed(val reply: SyncReply<Nothing>) : MigrationOutcome

    /** An answer belongs to another account than the bound one; nothing of it was used. */
    data object WrongAccount : MigrationOutcome
}

/**
 * Takes a migration from its stored step to the end, also one that version 3.0.0 has stored and that waited there for the user.
 * The engine calls [run] under its lock and with the current data epoch. Each step is stored before the request it is about,
 * and [release] gives the migration up: it clears everything but the planner's data and its owner, in one transaction that
 * also changes what is known about the account.
 */
internal class MigrationRunner(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val store: MigrationStore,
    private val setups: SetupStore,
    private val files: MigrationFiles,
    directory: PrivateDirectory,
    api: MigrationApi,
    private val bootstrapper: RoomBootstrapper,
    private val entries: MergeEntries,
    private val notices: RoomSyncNotices,
    private val deliveredMarks: suspend () -> List<DeliveredMark>,
    private val release: suspend ((SetupRecord) -> SetupRecord) -> Unit,
    private val unsaved: UnsavedWork,
    /** As the engine's: another value than the stored one is an update. */
    private val appVersion: Long,
    chunkBytes: Int = UPLOAD_CHUNK_BYTES,
) {
    private val writer = PlannerWriter(database, epoch)
    private val uploads = UploadSession(api, directory, chunkBytes)
    private val revisions = KnownRevisions(database)

    /** Counts the failures of this device in a row, and stores what only the user or another version can change. */
    suspend fun run(session: SyncSession): MigrationOutcome {
        val account = session.accountId
        if (setups.isBlocked(account, appVersion)) return MigrationOutcome.Waiting
        val outcome = try {
            Run(session).toEnd()
        } catch (e: CancellationException) {
            throw e
        } catch (e: DataSupersededException) {
            // Nothing failed: the engine repeats it on the new data.
            throw e
        } catch (e: PreparationException) {
            val failure = e.outcome.failure ?: throw e
            setups.update(account) { it.blocked(failure, appVersion) }
            return MigrationOutcome.Waiting
        } catch (e: Exception) {
            attempt { setups.update(account, SetupRecord::afterLocalFailure) }
            throw e
        }
        setups.update(account, SetupRecord::afterLocalSuccess)
        return outcome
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
        private var renewals = 0

        suspend fun toEnd(): MigrationOutcome {
            while (true) {
                val current = store.active() ?: return MigrationOutcome.Waiting
                if (current.row.accountId != session.accountId) return MigrationOutcome.WrongAccount
                if (current.isWaiting) return MigrationOutcome.Waiting
                val record = current.record
                val end = when {
                    record == null || record.cancel != null -> cancel(current)
                    record.step == MigrationStep.EXPORT -> goOn(record, current.uploadId)
                    // Everything else that is at this step waits.
                    record.step == MigrationStep.CHOICE -> merge(record)
                    record.step == MigrationStep.DOWNLOAD -> download(record, current.uploadId)
                    else -> upload(record, current.uploadId)
                }
                if (end != null) return end
            }
        }

        /** Version 3.0.0 waited here for an export. The automatic backup stays and can be exported later. */
        private suspend fun goOn(record: MigrationRecord, uploadId: String?): MigrationOutcome? {
            store.save(record.copy(step = record.next ?: record.mode?.firstStep ?: MigrationStep.CHOICE, next = null), uploadId)
            return null
        }

        /** The account holds something, or has held it. The same document joins it, and nothing is ever sent as for an empty one again. */
        private suspend fun merge(record: MigrationRecord): MigrationOutcome? {
            writer.write(WriteOrigin.REMOTE) {
                setups.put(setups.find(session.accountId).copy(ask = false, notEmpty = true))
                store.put(record.copy(step = MigrationStep.UPLOAD, mode = MigrationMode.MERGE, reason = null), uploadId = null)
            }
            return null
        }

        private suspend fun upload(record: MigrationRecord, uploadId: String?): MigrationOutcome? {
            val file = record.upload
            val mode = record.mode?.upload
            val isCommitted = record.committed && uploadId != null
            if (file == null || mode == null || !isCommitted && !files.isIntact(file)) {
                if (record.step != MigrationStep.COMMIT || uploadId == null) return giveUpDamaged()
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
                )
            }
            return when (outcome) {
                is UploadOutcome.Committed -> complete(outcome.result, record)
                // Nobody asked for the end, so the session was too old or another one took its place. The file is still right.
                UploadOutcome.Superseded -> if (++sessions > MAX_REPEATS) MigrationOutcome.Failed(SyncReply.Unreadable) else {
                    store.save(record.copy(step = MigrationStep.UPLOAD), uploadId = null)
                    null
                }
                // Only an upload for an empty account can be told that.
                UploadOutcome.AccountNotEmpty -> if (mode == UploadMode.MERGE) MigrationOutcome.Failed(SyncReply.Unreadable) else {
                    val refused = store.active()?.uploadId
                    merge(record)
                    // It is of no use any more. If this fails, it ends by itself.
                    refused?.let { uploads.abort(session.token, it, mode) }
                    null
                }
                is UploadOutcome.Refused -> {
                    store.active()?.uploadId?.let { uploads.abort(session.token, it, mode) }
                    giveUp { it.blocked(SetupFailure.REFUSED, appVersion) }
                    MigrationOutcome.Waiting
                }
                is UploadOutcome.Failed -> MigrationOutcome.Failed(outcome.reply)
            }
        }

        /** Only the abort is sent from here, never the commit. */
        private suspend fun cancel(current: StoredMigration): MigrationOutcome? {
            val record = current.record
            val uploadId = current.uploadId
            val mode = current.mode?.upload
            if (uploadId == null || mode == null) return end(record)
            return when (val outcome = uploads.abort(session.token, uploadId, mode)) {
                UploadOutcome.Superseded -> end(record)
                is UploadOutcome.Committed -> complete(outcome.result, record)
                is UploadOutcome.Failed -> MigrationOutcome.Failed(outcome.reply)
                UploadOutcome.AccountNotEmpty, is UploadOutcome.Refused -> MigrationOutcome.Failed(SyncReply.Unreadable)
            }
        }

        /** The upload never counts. What the user has stopped, or nobody can tell any more, is asked about before it begins again. */
        private suspend fun end(record: MigrationRecord?): MigrationOutcome {
            if (record?.cancel == CancelCause.DAMAGED) return giveUpDamaged()
            giveUp { it.copy(ask = true, choice = null) }
            return MigrationOutcome.Waiting
        }

        private suspend fun giveUpDamaged(): MigrationOutcome {
            giveUp { it.afterDamage(appVersion) }
            return if (setups.find(session.accountId).isBlocked) MigrationOutcome.Waiting else MigrationOutcome.GivenUp
        }

        private suspend fun giveUp(change: (SetupRecord) -> SetupRecord) {
            release(change)
            files.sweep(keep = null)
        }

        /** The upload is in the account. [record] is null when what was stored about it cannot be read. */
        private suspend fun complete(result: UploadResult, record: MigrationRecord?): MigrationOutcome? {
            if (result.accountId != session.accountId) return MigrationOutcome.WrongAccount
            if (result.mode == UploadMode.INITIAL) return adopt(result, record)
            merged = result
            val isLate = record?.cancel == CancelCause.USER
            val next = record?.copy(step = MigrationStep.DOWNLOAD, committed = true, cancel = null) ?: withNewBackup(null)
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
                if (record?.cancel == CancelCause.USER) notices.add(SyncNotice.Kind.TOO_LATE)
                check(database.bootstrapDao().markBound() == 1) { "No migration is in progress" }
            }
            record?.upload?.let { files.delete(it) }
            return MigrationOutcome.Bound(remindersChanged = false)
        }

        /** Nothing about the set-up matters any more. Without a readable record there is no backup to keep, and the sweep takes the files. */
        private suspend fun finish(record: MigrationRecord?) {
            setups.delete()
            if (record != null) {
                store.put(record.copy(step = MigrationStep.DONE, upload = null, next = null, cancel = null, committed = true), uploadId = null)
            } else {
                database.migrationDao().setUpload(null, null)
                database.migrationDao().deleteRecord()
            }
        }

        private suspend fun download(record: MigrationRecord, uploadId: String?): MigrationOutcome? {
            // What the download replaces is only in the automatic backup afterwards.
            if (!files.isIntact(record.backup)) return renew(record, uploadId)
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
                        setups.put(setups.find(session.accountId).copy(choice = null))
                        store.put(record.copy(step = MigrationStep.CHOICE, mode = null, reason = ChoiceReason.ACCOUNT_EMPTY), uploadId = null)
                    }
                    return MigrationOutcome.Waiting
                }
                // The screens start again, so what they are still writing ends first and is then sent like any later change, and
                // the text of an open editor is stored, which the planner opens again. The other ways to the end keep the screens.
                if (!unsaved.settle().isStored) return MigrationOutcome.Unsaved
            }
            // Again: the download can have taken long.
            if (!files.isIntact(record.backup)) return renew(record, uploadId)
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
                if (isAnswerLost) notices.add(SyncNotice.Kind.ANSWER_LOST)
                added
            }
        }

        /** The automatic backup is damaged, so a new one of the data as it is now takes its place before the download goes on. */
        private suspend fun renew(record: MigrationRecord, uploadId: String?): MigrationOutcome? {
            check(++renewals <= MAX_REPEATS) { "The automatic backup does not stay intact" }
            store.save(withNewBackup(record), uploadId)
            files.delete(record.backup)
            return null
        }

        /** [record] at the download, with a backup made now. Null stands for a merge that the account has and no record tells of. */
        private suspend fun withNewBackup(record: MigrationRecord?): MigrationRecord {
            val id = record?.id ?: Uuid.random().toString()
            val backup = files.renewBackup(id, Uuid.random().toString(), deliveredMarks())
            val base = record ?: MigrationRecord(id, MigrationStep.DOWNLOAD, MigrationMode.MERGE, backup, committed = true)
            return base.copy(backup = backup)
        }
    }

    private companion object {
        /** New sessions in one run, and new backups. */
        const val MAX_REPEATS = 3
    }
}

/** What the server said about an upload whose commit had no answer. */
internal enum class SetupAnswer { CLEAR, UPLOADED }
