package app.dayflow.sync.restore

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.SyncReplaceJournalEntity
import app.dayflow.sync.SyncSession
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.UploadFile
import app.dayflow.sync.migration.UploadOutcome
import app.dayflow.sync.migration.UploadSession
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.UploadMode
import app.dayflow.sync.wire.UploadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

internal sealed interface RestoreProgress {
    /** No restore is in progress any more, whatever became of it. */
    data object Ended : RestoreProgress

    /** The result of an earlier restore is still on the screen. */
    data object Waiting : RestoreProgress

    /** The account has the backup, and this device gets it once what the user did last is stored. */
    data object Unsaved : RestoreProgress

    /** Another run goes on from the stored phase. */
    class Failed(val reply: SyncReply<Nothing>) : RestoreProgress

    /** An answer belongs to another account than the bound one; nothing of it was used. */
    data object WrongAccount : RestoreProgress
}

/**
 * Takes a confirmed restore from its stored phase to the end (`docs/SYNC_PROTOCOL.md` section 14, "Account replace
 * journal"). The engine calls [run] under its lock, before anything is sent or pulled. Only an answer of Dayflow's own decides
 * whether the account has the backup; everything else leaves the question open.
 *
 * Every step writes under the data epoch in which the run began, but not what follows the replacement: that is work on the
 * new data ([LocalPhase]). So whoever calls [run] must not put an epoch around it.
 */
internal class RestoreRunner(
    private val epoch: DataEpochCounter,
    private val journals: ReplaceJournal,
    private val payloads: RestorePayload,
    private val uploads: UploadSession,
    private val bootstrapper: RoomBootstrapper,
    private val localPhase: LocalPhase,
) {
    /** How much of the backup has arrived in this process; null while none is on its way. */
    val percent = MutableStateFlow<Int?>(null)

    /** The last try on this device failed, and there is hardly any storage left. */
    val isShortOfSpace = MutableStateFlow(false)

    /** The last try on this device stopped before it replaced anything, because something here could not be stored. */
    val isUnsaved = MutableStateFlow(false)

    suspend fun isActive(): Boolean = journals.find() != null

    suspend fun run(session: SyncSession): RestoreProgress {
        var progress: RestoreProgress? = null
        // Only a run that has ended knows.
        isUnsaved.value = false
        try {
            return Run(session).toEnd().also { progress = it }
        } finally {
            percent.value = null
            isUnsaved.value = progress == RestoreProgress.Unsaved
        }
    }

    private class DamagedCopyException : Exception("The private copy of the backup is damaged")

    private inner class Run(private val session: SyncSession) {
        private var sessions = 0
        private val started = epoch.value.value

        private suspend fun <T> tagged(step: suspend () -> T): T = withContext(DataEpoch(started)) { step() }

        suspend fun toEnd(): RestoreProgress {
            while (true) {
                val journal = journals.find() ?: return RestoreProgress.Ended
                val end = when (journal.step) {
                    RestorePhase.UPLOADING -> tagged { if (isIntact(journal)) upload(journal) else giveUp(journal, SyncNotice.Kind.RESTORE_DAMAGED) }
                    RestorePhase.COMMITTING -> tagged { isIntact(journal).let { if (it && !journal.cancelRequested) commit(journal) else cancel(journal, it) } }
                    RestorePhase.SERVER_REPLACED -> restoreHere(journal)
                }
                if (end != null) return end
            }
        }

        private suspend fun isIntact(journal: SyncReplaceJournalEntity) = payloads.isIntact(journal.restoreId, journal.payload)

        private suspend fun upload(journal: SyncReplaceJournalEntity): RestoreProgress? {
            if (!payloads.isUploadIntact(journal.restoreId, journal.upload)) {
                val renewed = payloads.renewUpload(journal.restoreId, journal.payload) ?: return giveUp(journal, SyncNotice.Kind.RESTORE_DAMAGED)
                // The old session was opened for another document, and a new one takes its place.
                journals.save(journal.copy(uploadSha256 = renewed.sha256, uploadSize = renewed.size, uploadId = null))
                return null
            }
            val file = UploadFile(payloads.uploadPath(journal.restoreId), journal.upload, UploadMode.REPLACE, journal.restoreId)
            var current = journal
            val outcome = try {
                uploads.send(
                    session.token, file, journal.uploadId,
                    onOpened = {
                        current = current.copy(uploadId = it)
                        journals.save(current)
                    },
                    beforeCommit = {
                        // The last moment at which the account can be left alone.
                        if (!isIntact(journal)) throw DamagedCopyException()
                        current = current.copy(phase = RestorePhase.COMMITTING.id)
                        journals.save(current)
                    },
                    onSent = { percent.value = it },
                )
            } catch (_: DamagedCopyException) {
                return giveUp(current, SyncNotice.Kind.RESTORE_DAMAGED)
            }
            percent.value = null
            if (current.step == RestorePhase.COMMITTING) return decide(current, outcome)
            return when (outcome) {
                // This restore has another session by now, or this one was too old.
                UploadOutcome.Superseded -> if (++sessions > MAX_REPEATS) RestoreProgress.Failed(SyncReply.Unreadable) else {
                    journals.save(current.copy(uploadId = null))
                    null
                }
                else -> decide(current, outcome)
            }
        }

        private suspend fun commit(journal: SyncReplaceJournalEntity): RestoreProgress? =
            decide(journal, uploads.commit(session.token, uploadOf(journal), UploadMode.REPLACE))

        /** Only the abort is sent from here, never the commit. */
        private suspend fun cancel(journal: SyncReplaceJournalEntity, isIntact: Boolean): RestoreProgress? {
            val outcome = uploads.abort(session.token, uploadOf(journal), UploadMode.REPLACE)
            return if (outcome == UploadOutcome.Superseded && !isIntact && !journal.cancelRequested) {
                giveUp(journal, SyncNotice.Kind.RESTORE_DAMAGED)
            } else {
                decide(journal, outcome)
            }
        }

        private fun uploadOf(journal: SyncReplaceJournalEntity) = checkNotNull(journal.uploadId) { "A commit without a session" }

        /** What [outcome] says about a restore whose commit was sent. */
        private suspend fun decide(journal: SyncReplaceJournalEntity, outcome: UploadOutcome): RestoreProgress? = when (outcome) {
            is UploadOutcome.Committed -> if (outcome.result.accountId != session.accountId) RestoreProgress.WrongAccount else {
                onReplaced(journal, outcome.result)
                null
            }
            UploadOutcome.Superseded -> giveUp(journal, SyncNotice.Kind.RESTORE_CANCELLED)
            is UploadOutcome.Refused -> giveUp(journal, SyncNotice.Kind.RESTORE_REFUSED)
            is UploadOutcome.Failed -> RestoreProgress.Failed(outcome.reply)
            // No answer to a replacement.
            UploadOutcome.AccountNotEmpty -> RestoreProgress.Failed(SyncReply.Unreadable)
        }

        private suspend fun onReplaced(journal: SyncReplaceJournalEntity, result: UploadResult) =
            journals.onReplaced(journal.copy(uploadId = result.uploadId))

        /** The restore did not happen. Nothing on this device has changed. */
        private suspend fun giveUp(journal: SyncReplaceJournalEntity, notice: SyncNotice.Kind): RestoreProgress {
            journals.remove(notice)
            payloads.delete(journal.restoreId)
            // Only so that the server does not keep the chunks until they expire. It can never commit them.
            val uploadId = journal.uploadId
            if (uploadId != null && notice != SyncNotice.Kind.RESTORE_CANCELLED) try {
                uploads.abort(session.token, uploadId, UploadMode.REPLACE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // It ends by itself.
            }
            return RestoreProgress.Ended
        }

        private suspend fun restoreHere(journal: SyncReplaceJournalEntity): RestoreProgress {
            val staged = when (val outcome = tagged { bootstrapper.stageAnew(session) }) {
                is StageOutcome.Complete -> outcome
                is StageOutcome.Failed -> return RestoreProgress.Failed(outcome.reply)
                StageOutcome.WrongAccount -> return RestoreProgress.WrongAccount
            }
            val end = try {
                localPhase.run(session, journal, staged.moreWaiting, started)
            } catch (e: Exception) {
                isShortOfSpace.value = payloads.isShortOfSpace()
                throw e
            }
            // A full storage is also why a draft cannot be stored, and then it is what the user has to know.
            isShortOfSpace.value = end == LocalPhase.End.UNSAVED && payloads.isShortOfSpace()
            when (end) {
                LocalPhase.End.WAITING -> return RestoreProgress.Waiting
                LocalPhase.End.UNSAVED -> return RestoreProgress.Unsaved
                LocalPhase.End.DONE -> Unit
            }
            payloads.delete(journal.restoreId)
            return RestoreProgress.Ended
        }
    }

    private companion object {
        /** New sessions in one run. */
        const val MAX_REPEATS = 3
    }
}
