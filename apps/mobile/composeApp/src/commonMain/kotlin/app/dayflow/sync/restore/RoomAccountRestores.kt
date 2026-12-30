package app.dayflow.sync.restore

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.account.BindingState
import app.dayflow.account.LAST_SYNC_LIMIT
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WRITES_LIMIT
import app.dayflow.account.attempt
import app.dayflow.account.waitingChanges
import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncReplaceJournalEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncEngine
import app.dayflow.sync.SyncLock
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.RoomSyncNotices
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.wire.MigrationApi
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [AccountRestoreActions] on Room. Like a run, everything that touches the private copy or the journal holds the engine's
 * lock, and so does the removal of an account's data, so no copy can appear after it. [account] gives nothing while the app
 * is logging out.
 */
internal class RoomAccountRestores(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val journals: ReplaceJournal,
    private val payloads: RestorePayload,
    private val runner: RestoreRunner,
    private val notices: RoomSyncNotices,
    private val coordinator: RestoreCoordinator,
    private val engine: SyncEngine,
    private val lock: SyncLock,
    private val account: suspend () -> SetupAccount?,
    private val syncApi: SyncApi,
    private val migrationApi: MigrationApi,
    private val digest: BackupDigest,
    private val clock: Clock,
    private val scope: CoroutineScope,
) : AccountRestoreActions {
    private val writer = PlannerWriter(database, epoch)

    /** The copy that the user is looking at, with the account it was made for. Only under the lock. */
    private class Prepared(val id: String, val accountId: String, val copy: PayloadOutcome.Ready)

    private var prepared: Prepared? = null

    override val state: StateFlow<AccountRestoreState> =
        combine(journals.observe(), runner.percent, runner.isShortOfSpace, ::stateOf).stateIn(scope, SharingStarted.Eagerly, AccountRestoreState())

    init {
        scope.launch {
            var reported = epoch.refusedWrites.value
            epoch.refusedWrites.collect { count ->
                if (count > reported) attempt { writer.write(WriteOrigin.REMOTE) { notices.add(SyncNotice.Kind.CHANGE_NOT_SAVED) } }
                reported = count
            }
        }
    }

    /** Removes the copies that no restore needs. Call it once at the start of the app, before one can be made. */
    suspend fun sweep() = lock.exclusively { payloads.sweep(keep = journals.find()?.restoreId) }

    override suspend fun prepare(source: BackupFileHandle): PrepareOutcome = lock.exclusively {
        val current = account() ?: return@exclusively PrepareOutcome.NotAvailable
        if (journals.find() != null) return@exclusively PrepareOutcome.Unfinished(UnfinishedWork.RESTORE)
        val binding = database.syncDao().findBinding()
        when {
            binding?.bindingState == BindingState.MIGRATING.id -> return@exclusively PrepareOutcome.Unfinished(UnfinishedWork.SETUP)
            binding?.bindingState != BindingState.BOUND.id || binding.accountId != current.session.accountId ->
                return@exclusively PrepareOutcome.NotAvailable
        }
        prepared = null
        payloads.sweep(keep = null)
        val id = Uuid.random().toString()
        when (val outcome = payloads.create(id, current.session.accountId, source)) {
            is PayloadOutcome.Ready -> {
                prepared = Prepared(id, current.session.accountId, outcome)
                PrepareOutcome.Ready(id, outcome.backup.summary, database.useReaderConnection { it.deferredTransaction { database.waitingChanges() } }.pending, current.email)
            }
            is PayloadOutcome.NoSpace -> PrepareOutcome.NoSpace(outcome.missingBytes)
            is PayloadOutcome.Invalid -> PrepareOutcome.Invalid(outcome.problem)
            PayloadOutcome.Failed -> PrepareOutcome.Failed
        }
    }

    override suspend fun discard(id: String) = lock.exclusively {
        if (journals.find()?.restoreId == id) return@exclusively
        if (prepared?.id == id) prepared = null
        payloads.delete(id)
    }

    override suspend fun confirm(id: String): ConfirmRestoreOutcome {
        val current = account() ?: return ConfirmRestoreOutcome.CHANGED
        when (val reply = syncApi.snapshot(current.session.token, generation = null, after = null, limit = 1)) {
            is SyncReply.Ok -> if (reply.value.accountId != current.session.accountId) return ConfirmRestoreOutcome.CHANGED
            SyncReply.NoAnswer -> return ConfirmRestoreOutcome.OFFLINE
            else -> return ConfirmRestoreOutcome.FAILED
        }
        // What was typed before the confirmation belongs to what the restore replaces.
        withTimeoutOrNull(WRITES_LIMIT) { coordinator.flushDraft() }
        epoch.awaitWrites(WRITES_LIMIT)
        val outcome = lock.exclusively {
            val now = account()
            val copy = prepared?.takeIf { it.id == id && it.accountId == now?.session?.accountId } ?: return@exclusively ConfirmRestoreOutcome.CHANGED
            if (!payloads.isIntact(id, copy.copy.payload) || !payloads.isUploadIntact(id, copy.copy.upload)) return@exclusively ConfirmRestoreOutcome.CHANGED
            if (attempt { begin(copy) } == true) ConfirmRestoreOutcome.STARTED.also { prepared = null } else ConfirmRestoreOutcome.FAILED
        }
        if (outcome == ConfirmRestoreOutcome.STARTED) startRun()
        return outcome
    }

    /** From this transaction on, everything the user does comes after the restore. */
    private suspend fun begin(copy: Prepared): Boolean = writer.write {
        val binding = database.syncDao().findBinding()
        if (binding?.bindingState != BindingState.BOUND.id || binding.accountId != copy.accountId || database.replaceJournalDao().exists()) return@write false
        val sections = database.sectionFingerprints(digest)
        notices.end(SyncNotice.RESTORE_RESULTS)
        database.replaceJournalDao().insert(
            SyncReplaceJournalEntity(
                restoreId = copy.id,
                phase = RestorePhase.UPLOADING.id,
                cutoffTxSeq = checkNotNull(database.replaceJournalDao().findLastTxSeq()),
                payloadSha256 = copy.copy.payload.sha256,
                payloadSize = copy.copy.payload.size,
                uploadSha256 = copy.copy.upload.sha256,
                uploadSize = copy.copy.upload.size,
                uploadId = null,
                localRestoreId = null,
                draftFingerprint = sections.getValue(DeviceSection.DRAFT),
                collapsedFingerprint = sections.getValue(DeviceSection.COLLAPSED),
                preferencesFingerprint = sections.getValue(DeviceSection.PREFERENCES),
                cancelRequested = false,
                createdAt = clock.now().toEpochMilliseconds(),
            ),
        )
        true
    }

    override suspend fun cancel(): CancelOutcome {
        val outcome = engine.shutDown { cancelNow() }
        if (outcome == CancelOutcome.REQUESTED || outcome == CancelOutcome.TOO_LATE) startRun()
        return outcome
    }

    /** Only under the lock with no run active. */
    private suspend fun cancelNow(): CancelOutcome {
        val journal = journals.find() ?: return CancelOutcome.NOTHING
        return when (journal.step) {
            RestorePhase.UPLOADING -> {
                journals.remove(notice = null)
                payloads.delete(journal.restoreId)
                // Only so that the server does not keep the chunks until they expire. It can never commit them.
                journal.uploadId?.let { uploadId -> scope.launch { attempt { account()?.let { migrationApi.abort(it.session.token, uploadId) } } } }
                CancelOutcome.CANCELLED
            }
            RestorePhase.COMMITTING -> {
                journals.save(journal.copy(cancelRequested = true))
                CancelOutcome.REQUESTED
            }
            RestorePhase.SERVER_REPLACED -> CancelOutcome.TOO_LATE
        }
    }

    /** See [app.dayflow.account.AccountSync.endRestore]. */
    suspend fun endForLogout(): Boolean = engine.shutDown {
        if (cancelNow().let { it == CancelOutcome.NOTHING || it == CancelOutcome.CANCELLED }) return@shutDown true
        val session = account()?.session ?: return@shutDown false
        // The part on this device cannot be stopped, so it can take longer than this.
        withTimeoutOrNull(LAST_SYNC_LIMIT) {
            withContext(DataEpoch(epoch.value.value)) { attempt { runner.run(session) } }
        }
        journals.find() == null
    }

    private fun startRun() {
        scope.launch { engine.run(SyncTrigger.MANUAL) }
    }

    private fun stateOf(journal: SyncReplaceJournalEntity?, percent: Int?, isShortOfSpace: Boolean): AccountRestoreState = when {
        journal == null -> AccountRestoreState()
        journal.step == RestorePhase.SERVER_REPLACED -> AccountRestoreState(AccountRestorePhase.DEVICE, needsStorage = isShortOfSpace)
        journal.cancelRequested -> AccountRestoreState(AccountRestorePhase.CANCELLING)
        else -> AccountRestoreState(AccountRestorePhase.UPLOAD, percent.takeIf { journal.step == RestorePhase.UPLOADING })
    }
}
