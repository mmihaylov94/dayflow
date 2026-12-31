package app.dayflow.sync.migration

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.account.BindingState
import app.dayflow.account.LAST_SYNC_LIMIT
import app.dayflow.account.SetupExit
import app.dayflow.account.attempt
import app.dayflow.backup.BackupCodec
import app.dayflow.backup.BackupDecodeResult
import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileIo
import app.dayflow.backup.BackupIoException
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.counts
import app.dayflow.backup.writeVerified
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.hasUserData
import app.dayflow.data.readPlanner
import app.dayflow.data.toSnapshot
import app.dayflow.sync.SyncEngine
import app.dayflow.sync.SyncLock
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.wire.MigrationApi
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The stored session with the email the user knows it by. */
internal class SetupAccount(val session: SyncSession, val email: String?)

/**
 * [MigrationActions] on Room. It changes the stored state only under the engine's lock, where no run is working on it, and
 * then asks for a run. [account] gives nothing while the app is logging out.
 */
internal class RoomMigrations(
    private val database: DayflowDatabase,
    private val coordinator: RoomBindingCoordinator,
    private val store: MigrationStore,
    private val files: MigrationFiles,
    private val runner: MigrationRunner,
    private val notices: RoomSyncNotices,
    private val engine: SyncEngine,
    private val lock: SyncLock,
    private val account: suspend () -> SetupAccount?,
    private val syncApi: SyncApi,
    private val migrationApi: MigrationApi,
    private val documents: BackupFileIo,
    private val digest: BackupDigest,
    private val platform: BackupPlatform,
    private val scope: CoroutineScope,
) : MigrationActions {
    /** The account of the last [look]. The user has agreed to no other. */
    private var shown: String? = null

    override val state: StateFlow<MigrationState> =
        combine(store.observe(), runner.percent, runner.isUnsaved, ::stateOf).stateIn(scope, SharingStarted.Eagerly, MigrationState())

    /** Removes the files that no migration needs any more, or that never belonged to one. Call it once at the start of the app. */
    suspend fun sweep() = lock.exclusively { sweepFiles() }

    /** Only under the lock. A record that cannot be read is worked off without its files. */
    private suspend fun sweepFiles() = files.sweep(keep = store.find()?.record)

    override suspend fun look(): MigrationLook {
        shown = null
        val current = account() ?: return MigrationLook.NotAvailable
        val stored = store.find()
        val isOffer = stored?.row?.bindingState == BindingState.NONE.id && database.hasUserData()
        val isQuestion = stored != null && stored.isWaiting && stored.record?.step == MigrationStep.CHOICE
        if (!isOffer && !isQuestion) return MigrationLook.NotAvailable
        return when (val reply = syncApi.snapshot(current.session.token, generation = null, after = null, limit = 1)) {
            is SyncReply.Ok -> {
                if (reply.value.accountId != current.session.accountId) return MigrationLook.Failed
                val counts = database.useReaderConnection { it.deferredTransaction { database.backupDao().readPlanner() } }.toSnapshot().counts()
                shown = current.session.accountId
                MigrationLook.Ready(current.email, counts, hasAccountData = reply.value.rows.isNotEmpty())
            }
            SyncReply.NoAnswer -> MigrationLook.Offline
            else -> MigrationLook.Failed
        }
    }

    override suspend fun confirm(choice: MigrationChoice): ConfirmOutcome {
        // The reminder lock comes before the database's writer everywhere.
        val marks = attempt { platform.deliveredMarks() } ?: return ConfirmOutcome.Failed
        val (outcome, mayRun) = lock.exclusively {
            // What the last set-up waited for says nothing about this one.
            runner.isUnsaved.value = false
            val current = account()
            val stored = store.find()
            val isQuestion = stored != null && stored.isWaiting && stored.record?.step == MigrationStep.CHOICE
            val expected = if (isQuestion) stored.row.accountId else shown
            when {
                current == null || expected == null || current.session.accountId != expected -> ConfirmOutcome.Changed to false
                isQuestion -> choose(checkNotNull(stored.record), MigrationMode.of(choice)) to true
                else -> prepare(current, MigrationMode.of(choice), marks) to false
            }
        }
        if (mayRun) startRun()
        return outcome
    }

    /** The user answers again. The files are still those of the first time, and every later change is in the outbox. */
    private suspend fun choose(record: MigrationRecord, mode: MigrationMode): ConfirmOutcome {
        store.save(record.copy(step = mode.firstStep, mode = mode, reason = null), uploadId = null)
        return ConfirmOutcome.Started
    }

    private suspend fun prepare(account: SetupAccount, mode: MigrationMode, marks: List<DeliveredMark>): ConfirmOutcome {
        val id = Uuid.random().toString()
        var isPrepared = false
        val outcome = try {
            sweepFiles()
            coordinator.beginMigration(account.session, account.email) {
                if (!database.hasUserData()) throw PreparationException(ConfirmOutcome.Changed)
                val prepared = files.prepare(id, marks)
                store.put(
                    MigrationRecord(
                        id, MigrationStep.EXPORT, mode, prepared.backup, prepared.upload, next = mode.firstStep, counts = prepared.summary.counts,
                    ),
                    uploadId = null,
                )
                isPrepared = true
            }.let { if (it == BindingStep.WAITING && isPrepared) ConfirmOutcome.Started else ConfirmOutcome.Changed }
        } catch (e: CancellationException) {
            // The transaction may have committed before the caller left, so what is stored decides about the files.
            withContext(NonCancellable) { attempt { sweepFiles() } }
            throw e
        } catch (e: PreparationException) {
            e.outcome
        } catch (e: Exception) {
            platform.log("The migration could not be prepared", e)
            ConfirmOutcome.Failed
        }
        if (outcome != ConfirmOutcome.Started) attempt { sweepFiles() }
        return outcome
    }

    /**
     * The lock is not held while [target] is written, which takes as long as the document's provider likes. By then the set-up
     * can have gone on or ended, and another one can ask for its own export; this one is no answer to that.
     */
    override suspend fun export(target: BackupFileHandle): ExportOutcome {
        val (backup, bytes) = lock.exclusively {
            val stored = store.active() ?: return@exclusively null
            val record = stored.record?.takeIf { it.step == MigrationStep.EXPORT } ?: return@exclusively null
            files.read(record.backup)?.let { record.backup to it } ?: renew(record, stored.uploadId)
        } ?: return ExportOutcome.Failed(ExportFailure.ReadFailed)
        val written = write(bytes, target)
        if (written is ExportOutcome.Exported && lock.exclusively { store.active()?.record?.backup == backup && goOn(isExported = true) }) startRun()
        return written
    }

    /** The automatic backup is damaged, so a new one of the data as it is now takes its place. Null when that fails. */
    private suspend fun renew(record: MigrationRecord, uploadId: String?): Pair<StoredFile, ByteArray>? {
        val renewed = try {
            val (backup, summary) = files.renewBackup(record.id, Uuid.random().toString(), platform.deliveredMarks())
            record.copy(backup = backup, counts = summary.counts, renewed = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            platform.log("The automatic backup could not be made again", e)
            return null
        }
        store.save(renewed, uploadId)
        files.delete(record.backup)
        return files.read(renewed.backup)?.let { renewed.backup to it }
    }

    private suspend fun write(bytes: ByteArray, target: BackupFileHandle): ExportOutcome {
        val summary = summaryOf(bytes) ?: return ExportOutcome.Failed(ExportFailure.ReadFailed)
        return try {
            if (documents.writeVerified(target, bytes)) ExportOutcome.Exported(summary, bytes.size) else ExportOutcome.Failed(ExportFailure.WriteFailed)
        } catch (e: BackupIoException) {
            platform.log("The automatic backup could not be exported", e)
            ExportOutcome.Failed(ExportFailure.WriteFailed)
        }
    }

    private fun summaryOf(bytes: ByteArray): BackupSummary? =
        (BackupCodec.decode(bytes, digest) as? BackupDecodeResult.Decoded)?.let { BackupSummary(it.metadata, it.snapshot.counts()) }

    override suspend fun skipExport() {
        val isSkipped = lock.exclusively { goOn(isExported = false) }
        if (isSkipped) startRun()
    }

    private suspend fun goOn(isExported: Boolean): Boolean {
        val stored = store.active() ?: return false
        val record = stored.record?.takeIf { it.step == MigrationStep.EXPORT } ?: return false
        store.save(record.copy(step = record.next ?: checkNotNull(record.mode).firstStep, next = null, exported = isExported), stored.uploadId)
        return true
    }

    override suspend fun cancel(): CancelOutcome {
        var open: String? = null
        val outcome = engine.shutDown {
            val stored = store.active()
            val record = stored?.record
            when {
                stored == null -> CancelOutcome.NOTHING
                record?.committed == true -> CancelOutcome.TOO_LATE
                stored.isUnanswered -> {
                    // Without a readable record a run already does nothing but this.
                    if (record != null) store.save(record.copy(cancel = CancelCause.USER), stored.uploadId)
                    CancelOutcome.REQUESTED
                }
                else -> {
                    open = stored.uploadId
                    giveUp()
                    CancelOutcome.CANCELLED
                }
            }
        }
        if (outcome == CancelOutcome.REQUESTED || outcome == CancelOutcome.TOO_LATE) startRun()
        // Only so that the server does not keep the chunks until they expire. It can never commit them.
        open?.let { uploadId -> scope.launch { attempt { account()?.let { migrationApi.abort(it.session.token, uploadId) } } } }
        return outcome
    }

    private suspend fun giveUp() {
        coordinator.abandonMigration(notice = null)
        sweepFiles()
    }

    override suspend fun exportSavedCopy(target: BackupFileHandle): ExportOutcome {
        // Not under the lock while the target is written: that can take as long as the document's provider likes.
        val bytes = lock.exclusively { store.find()?.record?.let { files.read(it.backup) } } ?: return ExportOutcome.Failed(ExportFailure.ReadFailed)
        return write(bytes, target)
    }

    /** See [app.dayflow.account.AccountSync.endSetup]. */
    suspend fun endSetup(): SetupExit {
        val stored = store.active() ?: return SetupExit.NONE
        if (stored.record?.committed == true) return SetupExit.UPLOADED
        return engine.shutDown { exit() }
    }

    /** [endSetup] with no run active and none able to begin, inside [SyncEngine.shutDown]. */
    suspend fun exit(): SetupExit {
        val now = store.active()
        return when {
            now == null -> SetupExit.NONE
            now.record?.committed == true -> SetupExit.UPLOADED
            !now.isUnanswered -> SetupExit.CLEAR
            else -> when (account()?.let { current -> withTimeoutOrNull(LAST_SYNC_LIMIT) { runner.settle(current.session) } }) {
                SetupAnswer.CLEAR -> SetupExit.CLEAR
                SetupAnswer.UPLOADED -> SetupExit.UPLOADED
                null -> SetupExit.UNCLEAR
            }
        }
    }

    /** See [app.dayflow.account.AccountSync.dropSetup]. */
    suspend fun drop() {
        if (store.active() == null) return
        engine.shutDown { giveUp() }
    }

    /** Nothing of the account stays after a sign-out. Only under the lock, once the binding is released. */
    suspend fun clearAfterSignOut() {
        notices.clear()
        sweepFiles()
    }

    private fun startRun() {
        scope.launch { engine.run(SyncTrigger.MANUAL) }
    }

    private fun stateOf(stored: StoredMigration?, percent: Int?, isUnsaved: Boolean): MigrationState {
        val record = stored?.record
        if (stored == null || !stored.isActive) return MigrationState(hasSavedCopy = record?.step == MigrationStep.DONE)
        return MigrationState(
            phase = when {
                record == null || record.cancel != null -> MigrationPhase.CANCELLING
                record.step == MigrationStep.EXPORT -> MigrationPhase.EXPORT
                record.step == MigrationStep.CHOICE -> MigrationPhase.CHOICE
                record.step == MigrationStep.DOWNLOAD -> MigrationPhase.DOWNLOAD
                else -> MigrationPhase.UPLOAD
            },
            choice = when (stored.mode) {
                MigrationMode.INITIAL -> MigrationChoice.UPLOAD
                MigrationMode.MERGE -> MigrationChoice.MERGE
                MigrationMode.ACCOUNT -> MigrationChoice.ACCOUNT
                null -> null
            },
            reason = record?.reason,
            counts = record?.counts,
            isExported = record?.exported == true,
            isBackupRenewed = record?.renewed == true,
            isCommitted = record?.committed == true,
            hasSavedCopy = record != null,
            isUnsaved = isUnsaved && record?.step == MigrationStep.DOWNLOAD,
            percent = percent.takeIf { record?.step == MigrationStep.UPLOAD },
            isFinishing = record?.step == MigrationStep.COMMIT,
        )
    }
}
