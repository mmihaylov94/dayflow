package app.dayflow.sync.restore

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.account.BindingState
import app.dayflow.account.LAST_SYNC_LIMIT
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.attempt
import app.dayflow.account.waitingChanges
import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.UnsavedWork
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
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [AccountRestoreActions] on Room. Like a run, everything that touches the private copy or the journal holds the engine's
 * lock, and so does the removal of an account's data, so no copy can appear after it. Only the chosen document is read
 * without the lock, because its provider may never answer. [account] gives nothing while the app is logging out.
 */
internal class RoomAccountRestores(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter,
    private val journals: ReplaceJournal,
    private val payloads: RestorePayload,
    private val runner: RestoreRunner,
    private val notices: RoomSyncNotices,
    private val unsaved: UnsavedWork,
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

    /** The last choice of a file, whose copy may still be on its way. Only under the lock. */
    private var copying: String? = null

    override val state: StateFlow<AccountRestoreState> =
        combine(journals.observe(), runner.percent, runner.isShortOfSpace, runner.isUnsaved, ::stateOf).stateIn(scope, SharingStarted.Eagerly, AccountRestoreState())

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

    override suspend fun prepare(source: BackupFileHandle): PrepareOutcome {
        val id = Uuid.random().toString()
        var current: SetupAccount? = null
        val refusal = lock.exclusively {
            current = account()
            refusal(current).also {
                if (it != null) return@also
                // A copy that is still being made for an earlier choice is not wanted any more.
                copying = id
                prepared = null
                payloads.sweep(keep = null)
            }
        }
        val asked = current
        if (refusal != null || asked == null) return refusal ?: PrepareOutcome.NotAvailable
        val outcome = payloads.create(id, asked.session.accountId, source) { rest ->
            lock.exclusively {
                val now = account()
                val isWanted = copying == id && now?.session?.accountId == asked.session.accountId && refusal(now) == null
                if (!isWanted) return@exclusively PayloadOutcome.Failed
                rest().also { if (it is PayloadOutcome.Ready) prepared = Prepared(id, asked.session.accountId, it) }
            }
        }
        return when (outcome) {
            is PayloadOutcome.Ready -> {
                val waiting = database.useReaderConnection { it.deferredTransaction { database.waitingChanges() } }
                PrepareOutcome.Ready(id, outcome.backup.summary, waiting.pending, asked.email)
            }
            is PayloadOutcome.NoSpace -> PrepareOutcome.NoSpace(outcome.missingBytes)
            is PayloadOutcome.Invalid -> PrepareOutcome.Invalid(outcome.problem)
            PayloadOutcome.Failed -> PrepareOutcome.Failed
        }
    }

    /** Why [current] cannot restore a backup now, or null. Only under the lock. */
    private suspend fun refusal(current: SetupAccount?): PrepareOutcome? {
        val binding = database.syncDao().findBinding()
        return when {
            // Also without a session: nothing of the account is here yet.
            binding?.bindingState == BindingState.MIGRATING.id -> PrepareOutcome.Unfinished(UnfinishedWork.SETUP)
            current == null -> PrepareOutcome.NotAvailable
            journals.find() != null -> PrepareOutcome.Unfinished(UnfinishedWork.RESTORE)
            binding?.bindingState != BindingState.BOUND.id || binding.accountId != current.session.accountId -> PrepareOutcome.NotAvailable
            else -> null
        }
    }

    override suspend fun discard(id: String) = lock.exclusively {
        if (journals.find()?.restoreId == id) return@exclusively
        if (prepared?.id == id) prepared = null
        if (copying == id) copying = null
        payloads.delete(id)
    }

    override suspend fun confirm(id: String): ConfirmRestoreOutcome {
        val current = account() ?: return ConfirmRestoreOutcome.CHANGED
        when (val reply = syncApi.snapshot(current.session.token, generation = null, after = null, limit = 1)) {
            is SyncReply.Ok -> if (reply.value.accountId != current.session.accountId) return ConfirmRestoreOutcome.CHANGED
            SyncReply.NoAnswer -> return ConfirmRestoreOutcome.OFFLINE
            else -> return ConfirmRestoreOutcome.FAILED
        }
        // What was typed before the confirmation belongs to what the restore replaces. When it cannot be stored, nobody could
        // tell it from what is typed afterwards, so the restore does not begin.
        if (!unsaved.settle().isStored) return ConfirmRestoreOutcome.UNSAVED
        val outcome = lock.exclusively {
            val now = account()
            val copy = prepared?.takeIf { it.id == id && it.accountId == now?.session?.accountId } ?: return@exclusively ConfirmRestoreOutcome.CHANGED
            if (!payloads.isIntact(id, copy.copy.payload) || !payloads.isUploadIntact(id, copy.copy.upload)) return@exclusively ConfirmRestoreOutcome.CHANGED
            if (attempt { begin(copy) } != true) return@exclusively ConfirmRestoreOutcome.FAILED
            prepared = null
            // What an earlier restore ran into says nothing about this one, which can be another account's.
            runner.isShortOfSpace.value = false
            runner.isUnsaved.value = false
            ConfirmRestoreOutcome.STARTED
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
            attempt { runner.run(session) }
        }
        journals.find() == null
    }

    private fun startRun() {
        scope.launch { engine.run(SyncTrigger.MANUAL) }
    }

    private fun stateOf(journal: SyncReplaceJournalEntity?, percent: Int?, isShortOfSpace: Boolean, isUnsaved: Boolean): AccountRestoreState = when {
        journal == null -> AccountRestoreState()
        journal.step == RestorePhase.SERVER_REPLACED -> AccountRestoreState(AccountRestorePhase.DEVICE, needsStorage = isShortOfSpace, isUnsaved = isUnsaved)
        journal.cancelRequested -> AccountRestoreState(AccountRestorePhase.CANCELLING)
        else -> AccountRestoreState(AccountRestorePhase.UPLOAD, percent.takeIf { journal.step == RestorePhase.UPLOADING })
    }
}
