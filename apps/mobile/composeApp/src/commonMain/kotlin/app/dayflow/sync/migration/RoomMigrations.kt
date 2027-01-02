package app.dayflow.sync.migration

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
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.counts
import app.dayflow.backup.writeVerified
import app.dayflow.sync.SyncEngine
import app.dayflow.sync.SyncLock
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The stored session with the email the user knows it by. */
internal class SetupAccount(val session: SyncSession, val email: String?)

/**
 * [MigrationActions] on Room. It changes the stored state only under the engine's lock, where no run is working on it, and
 * then asks for a run. [account] gives nothing while the app is logging out.
 */
internal class RoomMigrations(
    private val coordinator: RoomBindingCoordinator,
    private val store: MigrationStore,
    private val setups: SetupStore,
    private val files: MigrationFiles,
    private val runner: MigrationRunner,
    private val notices: RoomSyncNotices,
    private val engine: SyncEngine,
    private val lock: SyncLock,
    private val account: suspend () -> SetupAccount?,
    private val syncApi: SyncApi,
    private val documents: BackupFileIo,
    private val digest: BackupDigest,
    private val platform: BackupPlatform,
    private val scope: CoroutineScope,
) : MigrationActions {
    override val hasSavedCopy: StateFlow<Boolean> =
        store.observe().map { it?.hasSavedCopy == true }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * Removes the files that no migration needs any more, or that never belonged to one, and the notices of version 3.0.0 that
     * nobody is told any more. Call it once at the start of the app.
     */
    suspend fun sweep() {
        lock.exclusively { sweepFiles() }
        notices.removeRetired()
    }

    /** Only under the lock. A record that cannot be read is worked off without its files. */
    private suspend fun sweepFiles() = files.sweep(keep = store.find()?.record)

    override suspend fun accountHasData(): Boolean? {
        val session = account()?.session ?: return null
        val standing = coordinator.standing(session)
        if (standing.step != BindingStep.QUESTION) return null
        if (standing.setup?.notEmpty == true) return true
        return (syncApi.holdsData(session) as? SyncReply.Ok)?.value
    }

    override suspend fun answer(answer: OwnerAnswer): AnswerOutcome {
        val outcome = lock.exclusively {
            val session = attempt { account() }?.session ?: return@exclusively AnswerOutcome.CHANGED
            when (attempt { coordinator.answer(session, answer) }) {
                true -> AnswerOutcome.STORED
                false -> AnswerOutcome.CHANGED
                null -> AnswerOutcome.FAILED
            }
        }
        if (outcome == AnswerOutcome.STORED) startRun()
        return outcome
    }

    override suspend fun tryAgain() {
        // A run that is stored to be blocked would only find the reason again.
        attempt { lock.exclusively { account()?.let { setups.update(it.session.accountId, SetupRecord::withoutFailures) } } }
        startRun()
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
        engine.shutDown {
            coordinator.dropMigration()
            sweepFiles()
        }
    }

    /** Nothing of the account stays after a sign-out. Only under the lock, once the binding is released. */
    suspend fun clearAfterSignOut() {
        notices.clear()
        sweepFiles()
    }

    private fun startRun() {
        scope.launch { engine.run(SyncTrigger.MANUAL) }
    }
}
