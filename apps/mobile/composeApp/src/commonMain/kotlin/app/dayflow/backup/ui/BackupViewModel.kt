package app.dayflow.backup.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.BackupActions
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.DiscardedFile
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreIntoAccount
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.backupFileName
import app.dayflow.data.keepsDataSince
import app.dayflow.reminder.NotificationAccess
import app.dayflow.sync.restore.AccountRestoreActions
import app.dayflow.sync.restore.ConfirmRestoreOutcome
import app.dayflow.sync.restore.PrepareOutcome
import app.dayflow.sync.restore.ui.RestoreText
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/**
 * The export as the Log out question and "Before you delete" follow it (V3-16): Idle, Exporting or its result. [isSlow]: it
 * runs so long that it may never end, so nobody has to wait for it any more.
 */
data class ExportRun(val phase: BackupPhase = BackupPhase.Idle, val isSlow: Boolean = false)

/** How long the account's questions wait for a running export before they can be left without its result. */
internal val EXPORT_PATIENCE = 10.seconds

/** How long an export may take in an app with accounts, whose logout waits for it: far more than any file of a backup's size needs. */
internal val EXPORT_LIMIT = 2.minutes

/**
 * The Backup and restore screen's state machine (v2 section 5) on [BackupActions]. Export and restore each start with a
 * one-shot picker request ([BackupUiState.pickerRequest]) and continue when the host delivers the matching
 * [BackupFileResult] ([onFileResult]); a null handle (cancelled picker) returns to Idle with no message.
 *
 * Restoring and its result come from the process-wide [coordinator] (D-147), not from this ViewModel, so a recreated
 * screen (rotation, "Don't keep activities") shows the running restore or its result again. Only the checked file for
 * "Try again" lives here. Done, Back on the result and Cancel on a failure acknowledge the result through
 * [acknowledgeRestore] (the app wires the planner's `onRestoreFinished`, which acknowledges, shows Weekly and reopens the
 * restored draft); Try again acknowledges directly and restores again.
 *
 * An export ends with its result, with [cancelExport], or after [exportLimit]; null: there is no limit. A document provider
 * that hangs does not notice a cancellation, so nothing waits for it, and what it still answers belongs to an export that is
 * over ([ExportJob]) and changes nothing. A file that was written is never deleted. One that the system has just made for a request
 * that nobody waits for any more is, as long as it is empty ([discarded]): it would look like a backup.
 *
 * With [accountRestore] a file for a device whose data belongs to the signed-in account ([isBound]) is restored into that
 * account instead (V3-17). Its private copy is removed again when it is not restored. Once it has started it goes on by itself, and
 * the planner stays usable.
 */
class BackupViewModel(
    private val actions: BackupActions,
    private val clock: Clock,
    private val timeZone: () -> TimeZone,
    private val coordinator: RestoreCoordinator,
    private val acknowledgeRestore: (Long) -> Unit = { coordinator.acknowledge(it) },
    private val exportLimit: Duration? = null,
    private val accountRestore: AccountRestoreActions? = null,
    private val isBound: () -> Boolean = { false },
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(coroutineScope) {

    var uiState: BackupUiState by mutableStateOf(BackupUiState())
        private set

    /**
     * Unlike [uiState] it goes on when a screen is left and [reset], because the export still reads the data that a logout or
     * an account deletion would remove.
     */
    var exportRun: ExportRun by mutableStateOf(ExportRun())
        private set

    /** What became of the file for a request that nobody waits for any more, until it was told ([onDiscardedTold]). */
    var discarded: DiscardedFile? by mutableStateOf(null)
        private set

    /** Any export, also one that was started before its page was left. */
    val isExportRunning: Boolean get() = exportRun.phase == BackupPhase.Exporting

    /** One export, from the chosen file to its result. Its identity is what a result is matched by. */
    private class ExportJob {
        var jobs: List<Job> = emptyList()
    }

    private val runningExports = mutableSetOf<ExportJob>()

    /** The one the Backup page shows. */
    private var shownExport: ExportJob? = null
    private var lastRequestId = 0L
    private val handledResults = mutableSetOf<Long>()

    /** The export request whose save screen was open when a restore began. Whoever still chooses a file there gets no backup. */
    private var lostRequest: Long? = null

    /** The running validation; dropped (its result ignored) when the screen is left or reset. An export is never one ([ExportJob]). */
    private var workJob: Job? = null

    /** The confirmed backup, kept for "Try again" while this ViewModel lives. */
    private var confirmed: LoadOutcome.Loaded? = null

    /** The data that the exports here are about. */
    private var dataEpoch = coordinator.dataEpoch.value

    init {
        viewModelScope.launch { coordinator.state.collect(::show) }
        viewModelScope.launch { coordinator.dataEpoch.collect(::follow) }
    }

    /**
     * After a logout or a deletion this object lives on for the next account, which must neither hear of an export of the last
     * one, over or not, nor save into a file chosen for it. A reset or repair of the same account changes nothing here, and
     * neither does a restore: the same person may still wait for a backup of what was there before.
     */
    private fun follow(epoch: Long) {
        val isSameUser = coordinator.dataEpoch.keepsDataSince(dataEpoch) || coordinator.state.value != RestoreState.Idle
        val hasChanged = epoch != dataEpoch
        dataEpoch = epoch
        if (!hasChanged || isSameUser) return
        cancelExport()
        forgetExport()
        lostRequest = null
        reset()
    }

    /** The screen was shown: it reflects the coordinator again (its collector normally already did). */
    fun onShown() = show(coordinator.state.value)

    /** Mirrors the coordinator: Restoring and Finished replace the page's own phase; Idle ends a shown result. */
    private fun show(state: RestoreState) {
        // Also an export over this very result goes on.
        if (state is RestoreState.Finished && uiState.phase.resultOf == state.id) return
        if (state != RestoreState.Idle && uiState.awaiting == BackupPickerKind.Export) lostRequest = lastRequestId
        uiState = when (state) {
            is RestoreState.Restoring -> uiState.copy(phase = BackupPhase.Restoring, pickerRequest = null, awaiting = null)
            is RestoreState.Finished -> uiState.copy(
                phase = when (val outcome = state.outcome) {
                    is RestoreOutcome.Restored -> BackupPhase.Restored(
                        summary = outcome.summary,
                        notificationsUnavailable = outcome.notificationsUnavailable,
                        exactTimingUnavailable = outcome.exactTimingUnavailable,
                        reminderSync = outcome.reminderSync,
                        restoreId = state.id,
                    )
                    is RestoreOutcome.AccountRestored -> BackupPhase.Restored(
                        summary = outcome.summary,
                        notificationsUnavailable = outcome.notificationsUnavailable,
                        exactTimingUnavailable = outcome.exactTimingUnavailable,
                        reminderSync = outcome.reminderSync,
                        restoreId = state.id,
                    )
                    RestoreOutcome.Failed -> BackupPhase.RestoreFailed(confirmed, state.id)
                },
                pickerRequest = null,
                awaiting = null,
            )
            RestoreState.Idle -> when (uiState.phase) {
                BackupPhase.Restoring, is BackupPhase.Restored, is BackupPhase.RestoreFailed ->
                    uiState.copy(phase = BackupPhase.Idle)
                else -> uiState
            }
        }
    }

    /** Of the restore whose result this is; null for anything else. */
    private val BackupPhase.resultOf: Long?
        get() = when (this) {
            is BackupPhase.Restored -> restoreId
            is BackupPhase.RestoreFailed -> restoreId
            else -> null
        }

    /** "Export backup" and the export failure's "Try again": opens the save picker with today's suggested name. */
    fun export() = requestPicker(BackupPickerKind.Export)

    /** "Restore from backup" and "Choose another file": opens the file picker. */
    fun chooseBackupFile() = requestPicker(BackupPickerKind.Import)

    private fun requestPicker(kind: BackupPickerKind) {
        val isFirst = kind == BackupPickerKind.Export && uiState.awaiting == null && uiState.phase is BackupPhase.AccountPreview && !isExportRunning
        // Over the result of a restore only the export of a logout can start; the result itself is still to be read.
        val isOverResult = kind == BackupPickerKind.Export && uiState.canExport && uiState.isRestoreOver && !isExportRunning
        if (!isOverResult && (!uiState.canStart && !isFirst || coordinator.state.value != RestoreState.Idle)) return
        lostRequest = null
        val name = backupFileName(clock.todayIn(timeZone()))
        uiState = uiState.copy(pickerRequest = BackupPickerRequest(++lastRequestId, kind, name), awaiting = kind)
    }

    /** The host launched the picker for request [id]. */
    fun onPickerLaunched(id: Long) {
        if (uiState.pickerRequest?.id == id) uiState = uiState.copy(pickerRequest = null)
    }

    /**
     * A picker result, handled once per id. Only the awaited kind is used; anything else (a repeat, the other kind, or
     * a result with nothing pending, for example after process death) is ignored, but what was to become a backup does not stay
     * behind as an empty file. A file for an export that a restore has overtaken gets the ordinary failure. [isTaken]: it was
     * the answer to somebody else, who uses it.
     */
    fun onFileResult(result: BackupFileResult, isTaken: Boolean = false) {
        if (!handledResults.add(result.id) || isTaken) return
        val kind = when (result) {
            is BackupFileResult.ExportTarget -> BackupPickerKind.Export
            is BackupFileResult.ImportSource -> BackupPickerKind.Import
        }
        if (uiState.awaiting != kind) {
            if (result is BackupFileResult.ExportTarget) onLostTarget(result)
            return
        }
        // The picker of a request that was given up answers late. Only the last request can be awaited.
        if (result is BackupFileResult.ExportTarget && result.requestId != null && result.requestId != lastRequestId) return discard(result)
        val handle = when (result) {
            is BackupFileResult.ExportTarget -> result.handle
            is BackupFileResult.ImportSource -> result.handle
        }
        uiState = uiState.copy(awaiting = null, pickerRequest = null)
        if (handle == null) {
            if (uiState.phase !is BackupPhase.AccountPreview && !uiState.isRestoreOver) uiState = uiState.copy(phase = BackupPhase.Idle)
            forgetExport()
            return
        }
        when (kind) {
            BackupPickerKind.Export -> runExport(handle)
            BackupPickerKind.Import -> runLoad(handle)
        }
    }

    private fun onLostTarget(result: BackupFileResult.ExportTarget) {
        val lost = lostRequest ?: return discard(result)
        if (result.requestId != null && result.requestId != lost) return discard(result)
        lostRequest = null
        if (result.handle == null) return
        val failed = BackupPhase.ExportFailed(ExportFailure.WriteFailed)
        if (runningExports.isEmpty()) exportRun = ExportRun(failed)
        if (uiState.phase == BackupPhase.Idle) uiState = uiState.copy(phase = failed)
    }

    private fun discard(result: BackupFileResult.ExportTarget) {
        val handle = result.handle ?: return
        viewModelScope.launch { discarded = actions.discard(handle) }
    }

    fun onDiscardedTold() {
        discarded = null
    }

    private fun runExport(handle: BackupFileHandle) {
        val export = ExportJob()
        val preview = uiState.phase as? BackupPhase.AccountPreview
        if (!uiState.isRestoreOver) uiState = uiState.copy(phase = preview?.copy(export = BackupPhase.Exporting) ?: BackupPhase.Exporting)
        exportRun = ExportRun(BackupPhase.Exporting)
        runningExports += export
        shownExport = export
        workJob?.cancel()
        workJob = null
        val work = viewModelScope.launch {
            val phase = when (val outcome = actions.export(handle)) {
                is ExportOutcome.Exported -> BackupPhase.ExportSaved(outcome.summary.counts)
                is ExportOutcome.Failed -> BackupPhase.ExportFailed(outcome.reason)
            }
            end(export, phase)
        }
        val watch = viewModelScope.launch {
            delay(EXPORT_PATIENCE)
            exportRun = exportRun.copy(isSlow = true)
            delay((exportLimit ?: return@launch) - EXPORT_PATIENCE)
            end(export, BackupPhase.ExportFailed(ExportFailure.TimedOut))
        }
        export.jobs = listOf(work, watch)
        // It may be over already, on a dispatcher that runs it at once.
        if (export !in runningExports) watch.cancel()
    }

    /** The first word about [export] counts, and stops whatever of it still goes on. */
    private fun end(export: ExportJob, phase: BackupPhase) {
        if (!runningExports.remove(export)) return
        // An earlier one that was left on the Backup page may still run.
        val isLast = runningExports.isEmpty()
        if (isLast) exportRun = ExportRun(phase)
        val isShown = shownExport == export
        if (isShown) shownExport = null
        val preview = uiState.phase as? BackupPhase.AccountPreview
        // The question has waited for any export, so it also says how an earlier one ended.
        if (preview != null) {
            if (isShown || isLast && preview.isConfirming) uiState = uiState.copy(phase = preview.copy(export = phase))
        } else if (isShown && uiState.phase == BackupPhase.Exporting) uiState = uiState.copy(phase = phase)
        export.jobs.forEach { it.cancel() }
    }

    /**
     * Ends every running export at once, for a user who wants to go on without one. One that has not reached its file never
     * does. A file that a provider is just opening or writing may still get its backup, because stopping in the middle would
     * leave it empty.
     */
    fun cancelExport() {
        for (export in runningExports.toList()) end(export, BackupPhase.ExportFailed(ExportFailure.Cancelled))
    }

    /** The result in [exportRun] was seen. A running export stays. */
    fun forgetExport() {
        if (runningExports.isEmpty()) exportRun = ExportRun()
    }

    private fun runLoad(handle: BackupFileHandle) {
        val accountRestore = accountRestore
        uiState = uiState.copy(phase = if (accountRestore != null && isBound()) BackupPhase.Preparing else BackupPhase.Validating)
        workJob?.cancel()
        workJob = viewModelScope.launch {
            if (accountRestore != null && prepare(accountRestore, handle)) return@launch
            if (uiState.phase == BackupPhase.Preparing) uiState = uiState.copy(phase = BackupPhase.Validating)
            val phase = when (val outcome = actions.load(handle)) {
                is LoadOutcome.Loaded -> BackupPhase.Preview(outcome)
                is LoadOutcome.Invalid -> if (outcome.problem == RestoreIntoAccount && accountRestore != null) BackupPhase.NotNow(RestoreText.SIGN_IN)
                    else BackupPhase.Invalid(outcome.problem)
            }
            if (uiState.phase == BackupPhase.Validating) uiState = uiState.copy(phase = phase)
        }
    }

    /** Returns false when the restore has nothing to do with an account. */
    private suspend fun prepare(restore: AccountRestoreActions, handle: BackupFileHandle): Boolean {
        val outcome = attempt(PrepareOutcome.Failed) { restore.prepare(handle) }
        if (outcome == PrepareOutcome.NotAvailable) return false
        if (uiState.phase != BackupPhase.Preparing && uiState.phase != BackupPhase.Validating) {
            (outcome as? PrepareOutcome.Ready)?.let { discard(it.id) }
            return true
        }
        val phase = when (outcome) {
            is PrepareOutcome.Ready -> BackupPhase.AccountPreview(outcome)
            is PrepareOutcome.NoSpace -> BackupPhase.NotNow(RestoreText.noSpace(outcome.missingBytes))
            is PrepareOutcome.Invalid -> BackupPhase.Invalid(outcome.problem)
            is PrepareOutcome.Unfinished -> BackupPhase.NotNow(RestoreText.unfinished(outcome.work))
            PrepareOutcome.Failed, PrepareOutcome.NotAvailable -> BackupPhase.NotNow(RestoreText.COPY_FAILED)
        }
        uiState = uiState.copy(phase = phase)
        return true
    }

    /** The private copy is not needed. The next start of the app removes one that is left. */
    private fun discard(id: String) {
        val restore = accountRestore ?: return
        viewModelScope.launch { attempt(Unit) { restore.discard(id) } }
    }

    private suspend fun <T> attempt(failed: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        failed
    }

    /** The confirmation's "Restore": from here on the whole account is replaced, and later changes are kept. */
    fun confirmAccountRestore() {
        val restore = accountRestore ?: return
        val preview = uiState.phase as? BackupPhase.AccountPreview ?: return
        // Also an export that was started earlier still reads this data, and the user may be waiting for it to be saved.
        if (!preview.isConfirming || isExportRunning) return
        uiState = uiState.copy(phase = preview.copy(isConfirming = false, isStarting = true, problem = null))
        viewModelScope.launch {
            val outcome = attempt(ConfirmRestoreOutcome.FAILED) { restore.confirm(preview.ready.id) }
            val isShown = uiState.phase is BackupPhase.AccountPreview
            when (outcome) {
                ConfirmRestoreOutcome.STARTED -> if (isShown) uiState = uiState.copy(phase = BackupPhase.Idle)
                ConfirmRestoreOutcome.CHANGED -> if (isShown) uiState = uiState.copy(phase = BackupPhase.NotNow(RestoreText.CHANGED))
                ConfirmRestoreOutcome.OFFLINE, ConfirmRestoreOutcome.UNSAVED, ConfirmRestoreOutcome.FAILED ->
                    if (isShown) uiState = uiState.copy(phase = preview.copy(isConfirming = false, problem = outcome, export = BackupPhase.Idle))
            }
        }
    }

    /** The preview's "Replace data…": asks for confirmation. */
    fun requestReplace() {
        (uiState.phase as? BackupPhase.AccountPreview)?.takeIf { !it.isStarting }?.let { uiState = uiState.copy(phase = it.copy(isConfirming = true, problem = null)) }
        val preview = uiState.phase as? BackupPhase.Preview ?: return
        uiState = uiState.copy(phase = preview.copy(isConfirming = true))
    }

    /** The confirmation's Cancel, Back or an outside tap: back to the preview; nothing is written. */
    fun dismissConfirmation() {
        (uiState.phase as? BackupPhase.AccountPreview)?.let { uiState = uiState.copy(phase = it.copy(isConfirming = false)) }
        val preview = uiState.phase as? BackupPhase.Preview ?: return
        uiState = uiState.copy(phase = preview.copy(isConfirming = false))
    }

    /** The confirmation's "Replace data". The access is read after the commit. */
    fun confirmReplace(notificationAccess: () -> NotificationAccess, exactTimingAllowed: () -> Boolean = { true }) {
        val preview = uiState.phase as? BackupPhase.Preview ?: return
        if (!preview.isConfirming) return
        runRestore(preview.loaded, notificationAccess, exactTimingAllowed)
    }

    /**
     * The restore failure's "Try again": acknowledges the failure through [acknowledgeRestore] (like Cancel, so a
     * recreated planner's deferred draft load and queued tap are released or handed to the next result), then restores
     * the same checked file through the confirmed path. Only while the file is still in memory (nothing changed the
     * first time).
     */
    fun retryRestore(notificationAccess: () -> NotificationAccess, exactTimingAllowed: () -> Boolean = { true }) {
        val failed = uiState.phase as? BackupPhase.RestoreFailed ?: return
        val loaded = failed.loaded ?: return
        acknowledgeRestore(failed.restoreId)
        runRestore(loaded, notificationAccess, exactTimingAllowed)
    }

    private fun runRestore(
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
        exactTimingAllowed: () -> Boolean,
    ) {
        confirmed = loaded
        workJob?.cancel()
        workJob = null
        uiState = uiState.copy(phase = BackupPhase.Restoring)
        // The controller moves the coordinator to Restoring and then Finished, which [show] mirrors; it is
        // non-cancellable once called, so the outcome survives this ViewModel. Started undispatched, so the coordinator
        // is Restoring before this returns (Try again's acknowledgement never shows an Idle gap to the planner).
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val outcome = actions.restore(loaded, notificationAccess, exactTimingAllowed)
            // A restore that could not begin (another one is running or unacknowledged) left the coordinator as it was.
            if (outcome == RestoreOutcome.Failed && coordinator.state.value == RestoreState.Idle &&
                uiState.phase == BackupPhase.Restoring
            ) {
                uiState = uiState.copy(phase = BackupPhase.RestoreFailed(loaded))
            }
        }
    }

    /** The Restored screen's Done (and Back): acknowledges the result; the planner shows Weekly and the draft. */
    fun done() {
        val restored = uiState.phase as? BackupPhase.Restored ?: return
        uiState = uiState.copy(phase = BackupPhase.Idle)
        acknowledgeRestore(restored.restoreId)
    }

    /** Cancel on the invalid, preview and failure screens: back to the Backup page; nothing is written. */
    fun cancel() {
        when (val phase = uiState.phase) {
            BackupPhase.Validating, BackupPhase.Preparing, is BackupPhase.Invalid, is BackupPhase.NotNow, is BackupPhase.Preview -> {
                workJob?.cancel()
                uiState = uiState.copy(phase = BackupPhase.Idle)
            }
            is BackupPhase.AccountPreview -> if (!phase.isStarting) leavePreview(phase)
            is BackupPhase.RestoreFailed -> {
                confirmed = null
                uiState = uiState.copy(phase = BackupPhase.Idle)
                if (coordinator.state.value is RestoreState.Finished) acknowledgeRestore(phase.restoreId)
            }
            else -> Unit
        }
    }

    /** A backup that is being saved goes on, and [exportRun] tells how it ended. */
    private fun leavePreview(preview: BackupPhase.AccountPreview) {
        shownExport = null
        uiState = BackupUiState()
        discard(preview.ready.id)
    }

    /**
     * Back (toolbar or system). Returns true when the screen should close (the planner then returns to Profile). While
     * restoring it does nothing; after a restore it is Done; on a failure it is Cancel; the confirmation closes first; a
     * restore step returns to the Backup page.
     */
    fun back(): Boolean {
        when (val phase = uiState.phase) {
            BackupPhase.Restoring -> return false
            is BackupPhase.Restored -> done()
            is BackupPhase.Preview -> if (phase.isConfirming) dismissConfirmation() else cancel()
            is BackupPhase.AccountPreview -> if (phase.isConfirming) dismissConfirmation() else cancel()
            BackupPhase.Validating, BackupPhase.Preparing, is BackupPhase.NotNow, is BackupPhase.Invalid, is BackupPhase.RestoreFailed -> cancel()
            BackupPhase.Idle, BackupPhase.Exporting, is BackupPhase.ExportSaved, is BackupPhase.ExportFailed -> {
                reset()
                return true
            }
        }
        return false
    }

    /**
     * The screen was left: back to Idle for the next visit. A running export finishes in the background with its result
     * dropped here; [exportRun] keeps it. A restore in progress or its unacknowledged result is never reset (the screen cannot be left then).
     */
    fun reset() {
        if (coordinator.state.value != RestoreState.Idle) return
        (uiState.phase as? BackupPhase.AccountPreview)?.let { preview ->
            // What was confirmed goes on, and its own answer ends the page.
            if (!preview.isStarting) leavePreview(preview)
            return
        }
        // An export is not cancelled mid-write (that could leave a partial file); only its result is dropped.
        workJob?.cancel()
        workJob = null
        shownExport = null
        confirmed = null
        uiState = BackupUiState()
    }
}
