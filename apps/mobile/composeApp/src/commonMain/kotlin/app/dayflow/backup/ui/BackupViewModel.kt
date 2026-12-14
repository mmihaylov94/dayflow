package app.dayflow.backup.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.BackupActions
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.backupFileName
import app.dayflow.reminder.NotificationAccess
import kotlin.time.Clock
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/**
 * What the planner does around a restore (decision 002 M4). The app wires it to `WeeklyPlannerViewModel`.
 *
 * - [beforeRestore]: holds planner navigation and reminder taps, and quiesces draft writes, before the replacement.
 * - [onDataReplaced]: the replacement committed; reset transient planner state (the Restored screen stays).
 * - [onRestoreFailed]: the replacement rolled back; release the hold.
 * - [onRestoreFinished]: Done; show Weekly and reopen a restored draft, then release the hold.
 */
class BackupPlannerHooks(
    val beforeRestore: suspend () -> Unit = {},
    val onDataReplaced: () -> Unit = {},
    val onRestoreFailed: () -> Unit = {},
    val onRestoreFinished: () -> Unit = {},
)

/**
 * The Backup and restore screen's state machine (v2 section 5) on [BackupActions]. Export and restore each start with a
 * one-shot picker request ([BackupUiState.pickerRequest]) and continue when the host delivers the matching
 * [BackupFileResult] ([onFileResult]); a null handle (cancelled picker) returns to Idle with no message.
 *
 * A confirmed restore runs to the end: the controller is non-cancellable once called, so when this ViewModel's scope is
 * cancelled the outcome is kept by the controller and taken on the next [onShown] ([BackupActions.takeUnreportedRestore]).
 */
class BackupViewModel(
    private val actions: BackupActions,
    private val clock: Clock,
    private val timeZone: () -> TimeZone,
    private val hooks: BackupPlannerHooks = BackupPlannerHooks(),
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(coroutineScope) {

    var uiState: BackupUiState by mutableStateOf(BackupUiState())
        private set

    private var lastRequestId = 0L
    private val handledResults = mutableSetOf<Long>()

    /** The running export or validation; dropped (its result ignored) when the screen is left or reset. */
    private var workJob: Job? = null

    /** The screen was shown: reports a restore that finished after its screen went away, once. */
    fun onShown() {
        val outcome = actions.takeUnreportedRestore() ?: return
        report(outcome, loaded = null)
    }

    /** "Export backup" and the export failure's "Try again": opens the save picker with today's suggested name. */
    fun export() = requestPicker(BackupPickerKind.Export)

    /** "Restore from backup" and "Choose another file": opens the file picker. */
    fun chooseBackupFile() = requestPicker(BackupPickerKind.Import)

    private fun requestPicker(kind: BackupPickerKind) {
        if (!uiState.canStart) return
        val name = backupFileName(clock.todayIn(timeZone()))
        uiState = uiState.copy(pickerRequest = BackupPickerRequest(++lastRequestId, kind, name), awaiting = kind)
    }

    /** The host launched the picker for request [id]. */
    fun onPickerLaunched(id: Long) {
        if (uiState.pickerRequest?.id == id) uiState = uiState.copy(pickerRequest = null)
    }

    /**
     * A picker result, handled once per id. Only the awaited kind is used; anything else (a repeat, the other kind, or
     * a result with nothing pending, for example after process death) is ignored.
     */
    fun onFileResult(result: BackupFileResult) {
        if (!handledResults.add(result.id)) return
        val kind = when (result) {
            is BackupFileResult.ExportTarget -> BackupPickerKind.Export
            is BackupFileResult.ImportSource -> BackupPickerKind.Import
        }
        if (uiState.awaiting != kind) return
        val handle = when (result) {
            is BackupFileResult.ExportTarget -> result.handle
            is BackupFileResult.ImportSource -> result.handle
        }
        uiState = uiState.copy(awaiting = null, pickerRequest = null)
        if (handle == null) {
            uiState = uiState.copy(phase = BackupPhase.Idle)
            return
        }
        when (kind) {
            BackupPickerKind.Export -> runExport(handle)
            BackupPickerKind.Import -> runLoad(handle)
        }
    }

    private fun runExport(handle: BackupFileHandle) {
        uiState = uiState.copy(phase = BackupPhase.Exporting)
        workJob?.cancel()
        workJob = viewModelScope.launch {
            val phase = when (val outcome = actions.export(handle)) {
                is ExportOutcome.Exported -> BackupPhase.ExportSaved(outcome.summary.counts)
                is ExportOutcome.Failed -> BackupPhase.ExportFailed(outcome.reason)
            }
            if (uiState.phase == BackupPhase.Exporting) uiState = uiState.copy(phase = phase)
        }
    }

    private fun runLoad(handle: BackupFileHandle) {
        uiState = uiState.copy(phase = BackupPhase.Validating)
        workJob?.cancel()
        workJob = viewModelScope.launch {
            val phase = when (val outcome = actions.load(handle)) {
                is LoadOutcome.Loaded -> BackupPhase.Preview(outcome)
                is LoadOutcome.Invalid -> BackupPhase.Invalid(outcome.problem)
            }
            if (uiState.phase == BackupPhase.Validating) uiState = uiState.copy(phase = phase)
        }
    }

    /** The preview's "Replace data…": asks for confirmation. */
    fun requestReplace() {
        val preview = uiState.phase as? BackupPhase.Preview ?: return
        uiState = uiState.copy(phase = preview.copy(isConfirming = true))
    }

    /** The confirmation's Cancel, Back or an outside tap: back to the preview; nothing is written. */
    fun dismissConfirmation() {
        val preview = uiState.phase as? BackupPhase.Preview ?: return
        uiState = uiState.copy(phase = preview.copy(isConfirming = false))
    }

    /** The confirmation's "Replace data". [notificationAccess] is read after the commit. */
    fun confirmReplace(notificationAccess: () -> NotificationAccess) {
        val preview = uiState.phase as? BackupPhase.Preview ?: return
        if (!preview.isConfirming) return
        runRestore(preview.loaded, notificationAccess)
    }

    /** The restore failure's "Try again": the same checked file, already confirmed. Nothing changed the first time. */
    fun retryRestore(notificationAccess: () -> NotificationAccess) {
        val failed = uiState.phase as? BackupPhase.RestoreFailed ?: return
        runRestore(failed.loaded ?: return, notificationAccess)
    }

    private fun runRestore(loaded: LoadOutcome.Loaded, notificationAccess: () -> NotificationAccess) {
        uiState = uiState.copy(phase = BackupPhase.Restoring)
        viewModelScope.launch {
            // Once restore() is called it is non-cancellable and reports itself (takeUnreportedRestore). Before that,
            // a cancellation (or a failure in the hook) must not leave the planner's hold up (review n-3).
            var started = false
            try {
                hooks.beforeRestore()
                started = true
                report(actions.restore(loaded, notificationAccess), loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (started) throw e
                uiState = uiState.copy(phase = BackupPhase.RestoreFailed(loaded))
            } finally {
                if (!started) hooks.onRestoreFailed()
            }
        }
    }

    private fun report(outcome: RestoreOutcome, loaded: LoadOutcome.Loaded?) {
        uiState = when (outcome) {
            is RestoreOutcome.Restored -> {
                hooks.onDataReplaced()
                uiState.copy(phase = BackupPhase.Restored(outcome.summary, outcome.notificationsUnavailable))
            }
            RestoreOutcome.Failed -> {
                hooks.onRestoreFailed()
                uiState.copy(phase = BackupPhase.RestoreFailed(loaded))
            }
        }
    }

    /** The Restored screen's Done: back to the Backup page state, then the planner shows Weekly and the draft. */
    fun done() {
        if (uiState.phase !is BackupPhase.Restored) return
        uiState = uiState.copy(phase = BackupPhase.Idle)
        hooks.onRestoreFinished()
    }

    /** Cancel on the invalid, preview and failure screens: back to the Backup page; nothing is written. */
    fun cancel() {
        when (uiState.phase) {
            is BackupPhase.Validating, is BackupPhase.Invalid, is BackupPhase.Preview, is BackupPhase.RestoreFailed -> {
                workJob?.cancel()
                uiState = uiState.copy(phase = BackupPhase.Idle)
            }
            else -> Unit
        }
    }

    /**
     * Back (toolbar or system). Returns true when the screen should close (the planner then returns to Profile). While
     * restoring it does nothing; after a restore it is Done; the confirmation closes first; a restore step returns to
     * the Backup page.
     */
    fun back(): Boolean {
        when (val phase = uiState.phase) {
            BackupPhase.Restoring -> return false
            is BackupPhase.Restored -> {
                done()
                return false
            }
            is BackupPhase.Preview -> if (phase.isConfirming) dismissConfirmation() else cancel()
            BackupPhase.Validating, is BackupPhase.Invalid, is BackupPhase.RestoreFailed -> cancel()
            BackupPhase.Idle, BackupPhase.Exporting, is BackupPhase.ExportSaved, is BackupPhase.ExportFailed -> {
                reset()
                return true
            }
        }
        return false
    }

    /**
     * The screen was left: back to Idle for the next visit. A running export finishes in the background with its result
     * dropped. A restore in progress or its result is never reset (Back cannot leave then).
     */
    fun reset() {
        if (uiState.phase is BackupPhase.Restoring || uiState.phase is BackupPhase.Restored) return
        // An export is not cancelled mid-write (that could leave a partial file); only its result is dropped.
        if (uiState.phase != BackupPhase.Exporting) workJob?.cancel()
        workJob = null
        uiState = BackupUiState()
    }
}
