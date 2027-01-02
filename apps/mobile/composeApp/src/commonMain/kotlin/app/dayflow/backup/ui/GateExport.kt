package app.dayflow.backup.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dayflow.BackupHost
import app.dayflow.BackupPickerEffect
import app.dayflow.ExportPlaceEffect
import app.dayflow.LeftExportEffect
import app.dayflow.account.AccountController
import app.dayflow.account.ui.BackupExport
import app.dayflow.account.ui.exportOf
import app.dayflow.sync.bootstrap.PlannerGate
import kotlin.time.Clock
import kotlinx.datetime.TimeZone

/**
 * The export of a backup in front of a closed planner, for the Log out question only (AC14): whoever leaves here may lose work
 * that is in no account. Null where there is nothing to export that this account may see, above all with another account's tasks
 * on the device (AC13). It has a ViewModel of its own in the activity's store, because the planner's are gone. That one also takes
 * the answer of a save screen that was opened before the gate closed.
 */
@Composable
internal fun gateExport(host: BackupHost, accounts: AccountController, gate: PlannerGate, snackbarHostState: SnackbarHostState): BackupExport? {
    val actions = host.actions
    val coordinator = host.coordinator
    if (actions == null || coordinator == null || host.picker == null) return null
    val backup = viewModel(key = "gate-export") {
        BackupViewModel(actions, Clock.System, TimeZone::currentSystemDefault, coordinator, exportLimit = EXPORT_LIMIT)
    }
    val place = if (accounts.uiState.logout != null) "logout" else null
    ExportPlaceEffect(place, backup)
    LeftExportEffect(place, backup, snackbarHostState)
    BackupPickerEffect(backup, host.picker)
    DiscardedFileEffect(backup, snackbarHostState)
    val onHandled by rememberUpdatedState(host.onResultHandled)
    val isLoading = gate == PlannerGate.LOADING
    LaunchedEffect(host.result?.id, isLoading) {
        val result = host.result ?: return@LaunchedEffect
        // After a process death the planner that asked for it may be about to open.
        if (isLoading) return@LaunchedEffect
        backup.onFileResult(result)
        onHandled()
    }
    return exportOf(backup).takeIf { gate == PlannerGate.SIGN_IN && accounts.holdsData }
}

/** Says that no backup was saved, after a save screen has answered a request that nobody waits for any more. */
@Composable
internal fun DiscardedFileEffect(backup: BackupViewModel, snackbarHostState: SnackbarHostState) {
    val discarded = backup.discarded
    LaunchedEffect(discarded) {
        if (discarded == null) return@LaunchedEffect
        snackbarHostState.showSnackbar(BackupText.discarded(discarded))
        backup.onDiscardedTold()
    }
}
