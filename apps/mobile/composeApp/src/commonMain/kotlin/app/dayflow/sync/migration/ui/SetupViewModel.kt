package app.dayflow.sync.migration.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.backupFileName
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupPickerKind
import app.dayflow.backup.ui.BackupPickerRequest
import app.dayflow.backup.ui.BackupText
import app.dayflow.backup.ui.EXPORT_LIMIT
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.ChoiceReason
import app.dayflow.sync.migration.ConfirmOutcome
import app.dayflow.sync.migration.MigrationActions
import app.dayflow.sync.migration.MigrationChoice
import app.dayflow.sync.migration.MigrationLook
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.MigrationState
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.SyncNotices
import app.dayflow.sync.restore.AccountRestoreActions
import app.dayflow.sync.restore.AccountRestoreState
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

/** A page of "Set up sync". What is on it before a confirmation lives in memory only: nothing has happened yet. */
internal sealed interface SetupPage {
    data object Checking : SetupPage
    data object Offline : SetupPage
    data object Failed : SetupPage

    /** Asks whose data it is. The account is empty. */
    data class Own(val counts: BackupCounts) : SetupPage

    /** [reason]: the question comes again, after a confirmation. Null: for the first time. */
    data class Choice(val reason: ChoiceReason?) : SetupPage

    /** [replaces]: this device's data goes afterwards. [isRenewed]: the first copy was damaged, so this one is needed. */
    data class Export(val replaces: Boolean, val isRenewed: Boolean) : SetupPage
}

/**
 * [isWorking]: a confirmation is being prepared. [export] says how the backup goes that is asked for first, [savedCopy] the
 * same of the automatic one on the Backup page.
 */
internal data class SetupUiState(
    val page: SetupPage? = null,
    val isWorking: Boolean = false,
    val problem: ConfirmOutcome? = null,
    val export: BackupPhase = BackupPhase.Idle,
    val isAskingToSkip: Boolean = false,
    val savedCopy: BackupPhase = BackupPhase.Idle,
    val pickerRequest: BackupPickerRequest? = null,
    /** A one-time snackbar. */
    val message: String? = null,
)

/**
 * The pages and the card of "Set up sync" (V3-17) on [migration], whose stored [MigrationState] decides what is under way:
 * this object only remembers the page before a confirmation, so nothing is lost with it. [runAgain] tries a waiting upload
 * once more. What the card says about a [restore] into the account comes from here too. An export ends after [exportLimit],
 * because the provider of the chosen document may never answer.
 */
class SetupViewModel internal constructor(
    private val migration: MigrationActions,
    private val notices: SyncNotices,
    private val runAgain: suspend () -> Unit,
    private val restore: AccountRestoreActions? = null,
    private val clock: Clock = Clock.System,
    private val timeZone: () -> TimeZone = TimeZone::currentSystemDefault,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val exportLimit: Duration = EXPORT_LIMIT,
) : ViewModel(coroutineScope) {
    internal var uiState by mutableStateOf(SetupUiState())
        private set

    internal var state by mutableStateOf(migration.state.value)
        private set

    internal var restoreState by mutableStateOf(restore?.state?.value ?: AccountRestoreState())
        private set

    private var isCancellingRestore by mutableStateOf(false)

    internal var openNotices by mutableStateOf(emptyList<SyncNotice>())
        private set

    /** The look at the account or the preparation that the open page waits for. */
    private var work: Job? = null
    private var exporting: Job? = null

    /** The picker's answer that is waited for: its request, and whether it is for the automatic backup. */
    private var awaiting: Pair<Long, Boolean>? = null

    /** Below zero, so that no answer is taken for one that the Backup page asked for. */
    private var lastRequestId = 0L

    init {
        viewModelScope.launch {
            migration.state.collect {
                state = it
                closeOutdatedPage(it)
            }
        }
        viewModelScope.launch { notices.open.collect { openNotices = it } }
        if (restore != null) viewModelScope.launch { restore.state.collect { restoreState = it } }
    }

    /** What a page asks can be decided without it, by a run or on another way to the account's end. */
    private fun closeOutdatedPage(now: MigrationState) {
        val page = uiState.page
        val isOutdated = when (page) {
            is SetupPage.Export -> now.phase != MigrationPhase.EXPORT && exporting?.isActive != true && !uiState.isWorking
            is SetupPage.Choice -> page.reason != null && now.phase != MigrationPhase.CHOICE && !uiState.isWorking
            is SetupPage.Own, SetupPage.Checking, SetupPage.Offline, SetupPage.Failed, null -> false
        }
        if (isOutdated) close()
    }

    /** "Set up sync" and "Try again": looks at the account. */
    internal fun open() {
        work?.cancel()
        uiState = uiState.copy(page = SetupPage.Checking, isWorking = false, problem = null, export = BackupPhase.Idle)
        work = viewModelScope.launch {
            val page = when (val look = attempt(MigrationLook.Failed) { migration.look() }) {
                is MigrationLook.Ready -> if (look.hasAccountData) SetupPage.Choice(reason = null) else SetupPage.Own(look.counts)
                MigrationLook.NotAvailable -> null
                MigrationLook.Offline -> SetupPage.Offline
                MigrationLook.Failed -> SetupPage.Failed
            }
            if (uiState.page == SetupPage.Checking) uiState = uiState.copy(page = page)
        }
    }

    /** "Continue" on the card, once something was confirmed. */
    internal fun goOn() {
        val page = when (state.phase) {
            MigrationPhase.EXPORT -> exportPage(state)
            MigrationPhase.CHOICE -> SetupPage.Choice(state.reason ?: ChoiceReason.ACCOUNT_NOT_EMPTY)
            else -> return
        }
        uiState = uiState.copy(page = page, problem = null, export = if (isExporting) uiState.export else BackupPhase.Idle)
    }

    private fun exportPage(state: MigrationState) = SetupPage.Export(state.choice == MigrationChoice.ACCOUNT, state.isBackupRenewed)

    private val isExporting: Boolean get() = exporting?.isActive == true

    /** The answer on [SetupPage.Own] and [SetupPage.Choice]. */
    internal fun confirm(choice: MigrationChoice) {
        val page = uiState.page
        if (uiState.isWorking || page !is SetupPage.Own && page !is SetupPage.Choice) return
        val isAgain = (page as? SetupPage.Choice)?.reason != null
        uiState = uiState.copy(isWorking = true, problem = null)
        work = viewModelScope.launch {
            val outcome = attempt(ConfirmOutcome.Failed) { migration.confirm(choice) }
            val isOpen = uiState.page == page
            uiState = uiState.copy(isWorking = false)
            when {
                !isOpen -> Unit
                outcome != ConfirmOutcome.Started -> uiState = uiState.copy(problem = outcome)
                isAgain -> close()
                else -> uiState = uiState.copy(page = SetupPage.Export(replaces = choice == MigrationChoice.ACCOUNT, isRenewed = false))
            }
        }
    }

    /** "Export backup", and "Try again" after a failure: opens the system's save screen. */
    internal fun export() = ask(isSavedCopy = false)

    internal fun exportSavedCopy() = ask(isSavedCopy = true)

    private fun ask(isSavedCopy: Boolean) {
        if (isExporting || uiState.pickerRequest != null) return
        val id = --lastRequestId
        awaiting = id to isSavedCopy
        uiState = uiState.copy(pickerRequest = BackupPickerRequest(id, BackupPickerKind.Export, backupFileName(clock.todayIn(timeZone()))))
    }

    internal fun onPickerLaunched(id: Long) {
        if (uiState.pickerRequest?.id == id) uiState = uiState.copy(pickerRequest = null)
    }

    /** Only the answer to the last request here counts. */
    internal fun onFileResult(result: BackupFileResult) {
        val (id, isSavedCopy) = awaiting ?: return
        if (result !is BackupFileResult.ExportTarget || result.requestId != id) return
        awaiting = null
        val handle = result.handle ?: return
        show(isSavedCopy, BackupPhase.Exporting)
        val export = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val failed = ExportOutcome.Failed(ExportFailure.WriteFailed)
            val watch = launch {
                delay(exportLimit)
                endExport(ExportFailure.TimedOut)
            }
            val outcome = attempt(failed) { if (isSavedCopy) migration.exportSavedCopy(handle) else migration.export(handle) }
            // It was given up, and what the document's provider answers now is of no interest.
            ensureActive()
            watch.cancel()
            exporting = null
            when (outcome) {
                is ExportOutcome.Failed -> show(isSavedCopy, BackupPhase.ExportFailed(outcome.reason))
                is ExportOutcome.Exported -> {
                    show(isSavedCopy, BackupPhase.ExportSaved(outcome.summary.counts))
                    if (!isSavedCopy) {
                        if (uiState.page is SetupPage.Export) close()
                        uiState = uiState.copy(message = BackupText.EXPORT_SAVED)
                    }
                }
            }
        }
        exporting = export
        export.start()
    }

    private fun show(isSavedCopy: Boolean, phase: BackupPhase) {
        uiState = if (isSavedCopy) uiState.copy(savedCopy = phase) else uiState.copy(export = phase)
    }

    /** Ends the running export. The file it was writing may be incomplete. */
    internal fun cancelExport() = endExport(ExportFailure.Cancelled)

    private fun endExport(reason: ExportFailure) {
        if (!isExporting) return
        exporting?.cancel()
        exporting = null
        val phase = BackupPhase.ExportFailed(reason)
        uiState = if (uiState.savedCopy == BackupPhase.Exporting) uiState.copy(savedCopy = phase) else uiState.copy(export = phase)
    }

    internal fun askToSkip() {
        if (!isExporting && uiState.page is SetupPage.Export) uiState = uiState.copy(isAskingToSkip = true)
    }

    internal fun dismissSkip() {
        uiState = uiState.copy(isAskingToSkip = false)
    }

    internal fun skip() {
        if (!uiState.isAskingToSkip || uiState.isWorking) return
        uiState = uiState.copy(isAskingToSkip = false, isWorking = true)
        viewModelScope.launch {
            attempt(Unit) { migration.skipExport() }
            uiState = uiState.copy(isWorking = false)
            // It stays while it could not be stored, so that it can be tried again.
            if (migration.state.value.phase != MigrationPhase.EXPORT || state.phase != MigrationPhase.EXPORT) close()
        }
    }

    /** Gives the set-up up. What becomes of an upload that may have arrived is told by a notice later. */
    internal fun cancel() {
        if (uiState.isWorking) return
        cancelExport()
        uiState = uiState.copy(isWorking = true)
        viewModelScope.launch {
            val outcome = attempt(null) { migration.cancel() }
            uiState = uiState.copy(isWorking = false, message = SetupText.CANCELLED.takeIf { outcome == CancelOutcome.CANCELLED })
            close()
        }
    }

    /** The restore under way, or null. [sync] is what the engine says of itself. */
    internal fun restoreCard(sync: SyncStatus?): RestoreCardModel? =
        if (restoreState.isActive) RestoreCardModel(restoreState, sync, ::cancelRestore, ::retry) else null

    internal val mayCancelRestore: Boolean get() = !isCancellingRestore

    /** When the account has to be asked first, a notice says later what became of it. */
    private fun cancelRestore() {
        val restore = restore ?: return
        if (isCancellingRestore) return
        isCancellingRestore = true
        viewModelScope.launch {
            val outcome = attempt(null) { restore.cancel() }
            isCancellingRestore = false
            if (outcome == CancelOutcome.CANCELLED) uiState = uiState.copy(message = RestoreText.CANCELLED)
        }
    }

    internal fun retry() {
        viewModelScope.launch { runAgain() }
    }

    internal fun dismissNotice(id: String) {
        viewModelScope.launch { attempt(Unit) { notices.dismiss(id) } }
    }

    internal fun onMessageShown() {
        uiState = uiState.copy(message = null)
    }

    /** Back and "Not now". What was confirmed goes on, and the card leads back to it. */
    internal fun close() {
        if (uiState.page == SetupPage.Checking) work?.cancel()
        uiState = uiState.copy(
            page = null, problem = null, isAskingToSkip = false, export = if (isExporting) uiState.export else BackupPhase.Idle,
        )
    }

    /** The Backup page was left. */
    internal fun forgetSavedCopy() {
        if (uiState.savedCopy != BackupPhase.Exporting) uiState = uiState.copy(savedCopy = BackupPhase.Idle)
    }

    private suspend fun <T> attempt(failed: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        failed
    }
}
