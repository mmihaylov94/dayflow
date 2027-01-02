package app.dayflow.sync.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.backupFileName
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupPickerKind
import app.dayflow.backup.ui.BackupPickerRequest
import app.dayflow.backup.ui.EXPORT_LIMIT
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.MigrationActions
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.SyncNotices
import app.dayflow.sync.restore.AccountRestoreActions
import app.dayflow.sync.restore.CancelOutcome
import app.dayflow.sync.restore.ui.RestoreCardModel
import app.dayflow.sync.restore.ui.RestoreText
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/**
 * [savedCopy]: how the export of the copy goes that Dayflow made before this device's data met the account's. [message] is a
 * one-time snackbar.
 */
internal data class AccountDataUiState(
    val pickerRequest: BackupPickerRequest? = null,
    val savedCopy: BackupPhase = BackupPhase.Idle,
    val message: String? = null,
)

/**
 * What there is to do and to say about this device's data and its account, on Profile, on the Backup page and above the planner:
 * a failure to bring it there, a restore under way, results that stay until they are dismissed, and the saved copy. [runAgain]
 * tries a waiting restore once more. An export ends after [exportLimit], because the provider of the chosen document may never
 * answer.
 */
class AccountDataViewModel internal constructor(
    private val migration: MigrationActions,
    private val notices: SyncNotices,
    private val runAgain: suspend () -> Unit,
    private val restore: AccountRestoreActions,
    private val clock: Clock = Clock.System,
    private val timeZone: () -> TimeZone = TimeZone::currentSystemDefault,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val exportLimit: Duration = EXPORT_LIMIT,
) : ViewModel(coroutineScope) {
    internal var uiState by mutableStateOf(AccountDataUiState())
        private set

    internal var hasSavedCopy by mutableStateOf(migration.hasSavedCopy.value)
        private set

    internal var restoreState by mutableStateOf(restore.state.value)
        private set

    internal var openNotices by mutableStateOf(emptyList<SyncNotice>())
        private set

    private var isCancellingRestore by mutableStateOf(false)
    private var trying: Job? = null
    private var exporting: Job? = null

    /** The request whose answer is waited for. */
    private var awaiting: Long? = null

    /** Below zero, so that no answer is taken for one that the Backup page asked for. */
    private var lastRequestId = 0L

    init {
        viewModelScope.launch { migration.hasSavedCopy.collect { hasSavedCopy = it } }
        viewModelScope.launch { notices.open.collect { openNotices = it } }
        viewModelScope.launch { restore.state.collect { restoreState = it } }
    }

    /** The failure card's "Try again". */
    internal fun tryAgain() {
        if (trying?.isActive == true) return
        trying = viewModelScope.launch { attempt(Unit) { migration.tryAgain() } }
    }

    internal fun exportSavedCopy() {
        if (exporting?.isActive == true || uiState.pickerRequest != null) return
        val id = --lastRequestId
        awaiting = id
        uiState = uiState.copy(pickerRequest = BackupPickerRequest(id, BackupPickerKind.Export, backupFileName(clock.todayIn(timeZone()))))
    }

    internal fun onPickerLaunched(id: Long) {
        if (uiState.pickerRequest?.id == id) uiState = uiState.copy(pickerRequest = null)
    }

    /** Only the answer to the last request here counts. Returns whether it was that. */
    internal fun onFileResult(result: BackupFileResult): Boolean {
        val id = awaiting
        if (id == null || result !is BackupFileResult.ExportTarget || result.requestId != id) return false
        awaiting = null
        result.handle?.let(::runExport)
        return true
    }

    private fun runExport(handle: BackupFileHandle) {
        uiState = uiState.copy(savedCopy = BackupPhase.Exporting)
        val export = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val watch = launch {
                delay(exportLimit)
                exporting?.cancel()
                end(BackupPhase.ExportFailed(ExportFailure.TimedOut))
            }
            val outcome = attempt(ExportOutcome.Failed(ExportFailure.WriteFailed)) { migration.exportSavedCopy(handle) }
            // It was given up, and what the document's provider answers now is of no interest.
            ensureActive()
            watch.cancel()
            end(
                when (outcome) {
                    is ExportOutcome.Failed -> BackupPhase.ExportFailed(outcome.reason)
                    is ExportOutcome.Exported -> BackupPhase.ExportSaved(outcome.summary.counts)
                },
            )
        }
        exporting = export
        export.start()
    }

    private fun end(phase: BackupPhase) {
        exporting = null
        uiState = uiState.copy(savedCopy = phase)
    }

    /** The Backup page was left. */
    internal fun forgetSavedCopy() {
        if (uiState.savedCopy != BackupPhase.Exporting) uiState = uiState.copy(savedCopy = BackupPhase.Idle)
    }

    /** The restore under way, or null. [sync] is what the engine says of itself. */
    internal fun restoreCard(sync: SyncStatus?): RestoreCardModel? =
        if (restoreState.isActive) RestoreCardModel(restoreState, sync, isFree = !isCancellingRestore, ::cancelRestore, ::retryRestore) else null

    /** When the account has to be asked first, a notice says later what became of it. */
    private fun cancelRestore() {
        if (isCancellingRestore) return
        isCancellingRestore = true
        viewModelScope.launch {
            val outcome = attempt(null) { restore.cancel() }
            isCancellingRestore = false
            if (outcome == CancelOutcome.CANCELLED) uiState = uiState.copy(message = RestoreText.CANCELLED)
        }
    }

    private fun retryRestore() {
        viewModelScope.launch { attempt(Unit) { runAgain() } }
    }

    internal fun dismissNotice(id: String) {
        viewModelScope.launch { attempt(Unit) { notices.dismiss(id) } }
    }

    internal fun onMessageShown() {
        uiState = uiState.copy(message = null)
    }

    private suspend fun <T> attempt(failed: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        failed
    }
}
