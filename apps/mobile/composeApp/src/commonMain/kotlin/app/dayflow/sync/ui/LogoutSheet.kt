package app.dayflow.sync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.dayflow.account.AccountController
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountProgress
import app.dayflow.account.AccountStatus
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutStep
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WaitingChanges
import app.dayflow.account.ui.AccountProgressNote
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.BackupExport
import app.dayflow.account.ui.Body
import app.dayflow.account.ui.ExportNote
import app.dayflow.account.ui.Heading
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.PageButton
import app.dayflow.account.ui.WaitingCounts
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.sync.bootstrap.PlannerGate

/** The words of the Log out question, as approved in the prototype (V3-16). The failed removal has none there. */
internal object LogoutText {
    const val TITLE = "Log out"
    const val QUESTION = "Log out?"
    const val QUESTION_LOSING = "Log out and lose these?"
    const val SYNCING = "Syncing your latest changes first…"
    const val REMOVING = "Removing your data from this device…"
    const val CONFIRM = "Log out"
    const val CONFIRM_LOSING = "Log out and delete local data"
    const val DATA_STAYS = "The tasks on this device stay here, because they aren't part of your account."
    const val EXPORTS_KEPT = "Files you exported are kept."
    const val OFFLINE = "You're offline. You can still log out, but your account may count this device as signed in for a while."
    const val LOSES = "Logging out removes the account's data from this device, and these can't be brought back. $EXPORTS_KEPT"
    const val RESTORE_DISCARDED = "The unfinished restore is discarded on this device. Your account may already have the backup's data."
    const val QUESTION_UNCLEAR = "Log out now?"
    const val TASKS_STAY = "The tasks on this device stay here either way."
    const val SETUP_UNFINISHED = "Setting up sync is unfinished"
    const val SETUP_UNFINISHED_BODY = "Dayflow first cancels it. The tasks on this device stay here."
    const val RESTORE_UNFINISHED = "A restore is unfinished"
    const val RESTORE_UNFINISHED_BODY = "Dayflow first cancels it or, if your account already has the backup's data, finishes it. " +
        "Then it shows what would be lost."
    const val CANCELLING_UPLOAD = "Cancelling the upload…"
    const val FINISHING_RESTORE = "Finishing the restore…"
    const val SKIP = "Skip"
    const val FAILED = "Couldn't finish logging out"
    const val FAILED_BODY = "Some of your data may still be on this device. Try again to remove the rest."

    fun nothingLost(isSynced: Boolean, comesBack: Boolean): String =
        (if (isSynced) "Everything is synced. " else "Nothing is waiting to sync. ") +
            "Logging out removes the account's tasks, lists, goals and reminders from this device." +
            if (comesBack) " They come back when you sign in again." else ""

    /** Why the question is asked again. */
    fun problem(problem: LogoutProblem): String = when (problem) {
        LogoutProblem.MORE_WAITING -> "Something changed on this device in the meantime, so nothing was removed. Check again what would be lost."
        LogoutProblem.FAILED -> "Something went wrong, so you weren't logged out and nothing was removed. Try again."
        LogoutProblem.UPLOAD_UNCLEAR -> "Dayflow can't be reached. Your account may already contain this device's data."
        LogoutProblem.RESTORE_UNCLEAR -> "Dayflow can't be reached, so the restore can't be finished or cancelled."
        LogoutProblem.UNFINISHED -> "Dayflow closed before it finished logging out, and nothing was removed. Check again what would be lost."
    }

    /** Why the changes are still waiting, or null when nothing says so. */
    fun reason(status: AccountStatus, state: SyncState?): String? = when {
        status is AccountStatus.Deleted -> "This account is scheduled for deletion, so nothing can sync."
        status is AccountStatus.Ended -> "Your session has ended. To keep your changes, sign in again before you log out."
        else -> when (state) {
            SyncState.OFFLINE, SyncState.RESET_WAITING -> "Dayflow can't be reached right now."
            SyncState.UPGRADE, SyncState.NEWER -> "This version of Dayflow can't sync."
            SyncState.ERROR -> "Something went wrong while syncing."
            SyncState.SYNCING, SyncState.RESETTING -> "Syncing is taking longer than usual."
            null, SyncState.SYNCED, SyncState.PENDING -> null
        }
    }
}

internal const val CONTINUE_TAG = "logout_continue"
internal const val SKIP_TAG = "logout_skip"

/** One step of logging out. [isStacked]: the actions are below each other. [onDismiss]: Back and a tap outside; null: neither leaves. */
internal class ShownLogout(
    val title: String,
    val progress: String? = null,
    val lines: List<String> = emptyList(),
    val lost: WaitingChanges? = null,
    val afterLost: String? = null,
    val export: BackupPhase? = null,
    val actions: List<PageAction> = emptyList(),
    val isStacked: Boolean = false,
    val onDismiss: (() -> Unit)? = null,
)

/**
 * What the Log out question shows for the state of [accounts], or null while nobody is logging out. Nothing is removed before
 * its confirming button. [export] is the app's one export; without it, as before the planner is open, there is no such button.
 * While it runs nothing can be removed, and leaving waits for its result, too, as long as one can be expected. Cancel export
 * ends it at once.
 */
internal fun logoutOf(accounts: AccountController, export: BackupExport?): ShownLogout? {
    val state = accounts.uiState
    val logout = state.logout
    // The page that asked for the account's deletion was left, and its removal goes on here.
    val isDeletion = state.form?.progress == AccountProgress.REMOVING_DATA
    val removing = ShownLogout(if (isDeletion) AccountText.title(AccountPage.DELETED) else LogoutText.TITLE, progress = LogoutText.REMOVING)
    // Finishing the removal of an earlier process, which has no question of its own.
    if (logout == null) return removing.takeIf { state.isSigningOut && accounts.gate == PlannerGate.LOADING }
    val problem = listOfNotNull(logout.problem?.let(LogoutText::problem))
    return when (logout.step) {
        LogoutStep.SYNCING ->
            ShownLogout(LogoutText.TITLE, progress = LogoutText.SYNCING, actions = listOf(cancel(accounts::cancelLogout)), onDismiss = accounts::cancelLogout)
        LogoutStep.UNFINISHED -> {
            val isRestore = logout.unfinished == UnfinishedWork.RESTORE
            ShownLogout(
                if (isRestore) LogoutText.RESTORE_UNFINISHED else LogoutText.SETUP_UNFINISHED,
                lines = listOf(if (isRestore) LogoutText.RESTORE_UNFINISHED_BODY else LogoutText.SETUP_UNFINISHED_BODY),
                actions = listOf(
                    cancel(accounts::cancelLogout),
                    PageAction(AccountText.CONTINUE, style = PageAction.Style.PRIMARY, onClick = accounts::continueLogout).tagged(CONTINUE_TAG),
                ),
                onDismiss = accounts::cancelLogout,
            )
        }
        LogoutStep.RESOLVING -> ShownLogout(
            LogoutText.TITLE,
            progress = if (logout.unfinished == UnfinishedWork.RESTORE) LogoutText.FINISHING_RESTORE else LogoutText.CANCELLING_UPLOAD,
            actions = listOf(cancel(accounts::cancelLogout), PageAction(LogoutText.SKIP, onClick = accounts::skipLogoutSync).tagged(SKIP_TAG)),
            onDismiss = accounts::cancelLogout,
        )
        LogoutStep.REMOVING -> removing
        LogoutStep.FAILED -> ShownLogout(
            LogoutText.FAILED,
            lines = listOf(LogoutText.FAILED_BODY),
            actions = listOf(PageAction(AccountText.TRY_AGAIN, style = PageAction.Style.PRIMARY, onClick = accounts::confirmLogout)),
        )
        LogoutStep.ASKING -> when {
            logout.problem == LogoutProblem.UPLOAD_UNCLEAR -> question(accounts, problem + LogoutText.TASKS_STAY, title = LogoutText.QUESTION_UNCLEAR)
            !logout.removesData -> question(accounts, problem + LogoutText.DATA_STAYS)
            logout.waiting.isEmpty -> question(accounts, problem + nothingLost(accounts), export)
            else -> losing(accounts, problem, logout.waiting, export)
        }
    }
}

/** Leaving the question; null while the result of [export] has to show first. */
private fun leaving(accounts: AccountController, export: BackupExport?): (() -> Unit)? =
    if (export?.mustWait == true) null else accounts::cancelLogout

private fun cancel(leave: (() -> Unit)?) = PageAction(AccountText.CANCEL, isEnabled = leave != null) { leave?.invoke() }

private fun question(
    accounts: AccountController,
    lines: List<String>,
    export: BackupExport? = null,
    title: String = LogoutText.QUESTION,
): ShownLogout {
    val leave = leaving(accounts, export)
    return ShownLogout(
        title,
        lines = lines,
        // Started for an earlier question, or on the Backup page.
        export = export?.phase,
        actions = listOfNotNull(
            export?.cancel,
            cancel(leave),
            PageAction(LogoutText.CONFIRM, export?.isRunning != true, PageAction.Style.PRIMARY, accounts::confirmLogout),
        ),
        onDismiss = leave,
    )
}

private fun nothingLost(accounts: AccountController): List<String> {
    val status = accounts.uiState.status
    val sync = accounts.syncState
    val isOffline = sync == SyncState.OFFLINE || (status as? AccountStatus.SignedIn)?.isOffline == true
    return listOfNotNull(
        LogoutText.nothingLost(isSynced = sync == SyncState.SYNCED && !isOffline, comesBack = status !is AccountStatus.Deleted),
        LogoutText.EXPORTS_KEPT,
        LogoutText.OFFLINE.takeIf { isOffline },
    )
}

private fun losing(
    accounts: AccountController,
    problem: List<String>,
    waiting: WaitingChanges,
    export: BackupExport?,
): ShownLogout {
    val status = accounts.uiState.status
    val leave = leaving(accounts, export)
    // The export still reads the data that a removal would take away.
    val isIdle = export?.isRunning != true
    return ShownLogout(
        LogoutText.QUESTION_LOSING,
        lines = problem + listOfNotNull(
            if (waiting.restoreId != null) LogoutText.RESTORE_DISCARDED
            else if (waiting.isSynced) null else LogoutText.reason(status, accounts.syncState),
        ),
        lost = waiting,
        afterLost = LogoutText.LOSES,
        export = export?.phase,
        actions = listOfNotNull(
            when (status) {
                // No sync keeps a draft.
                // Nothing else is sent while a restore is unfinished.
                is AccountStatus.SignedIn -> if (waiting.isSynced || waiting.restoreId != null) null else PageAction(AccountText.SYNC_NOW, isIdle, PageAction.Style.PRIMARY, accounts::logOut)
                is AccountStatus.Ended -> PageAction(AccountText.SIGN_IN_AGAIN, isIdle, PageAction.Style.PRIMARY, accounts::open)
                else -> null
            },
            export?.action(),
            PageAction(LogoutText.CONFIRM_LOSING, isIdle, PageAction.Style.DANGER, accounts::confirmLogout),
            cancel(leave),
        ),
        isStacked = true,
        onDismiss = leave,
    )
}

/** The Log out question over whatever shows, from the first sync to the removal; nothing while nobody is logging out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogoutSheet(accounts: AccountController, export: BackupExport? = null) {
    val shown = logoutOf(accounts, export) ?: return
    val canLeave = shown.onDismiss != null
    Dialog(
        onDismissRequest = { shown.onDismiss?.invoke() },
        properties = DialogProperties(dismissOnBackPress = canLeave, dismissOnClickOutside = canLeave),
    ) {
        val title = remember { FocusRequester() }
        // Every step is news. The export says by itself how it went.
        LaunchedEffect(shown.title, shown.progress, shown.lost) {
            withFrameNanos { }
            runCatching { title.requestFocus() }
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Heading(shown.title, Modifier.focusRequester(title).focusable())
                shown.progress?.let { AccountProgressNote(it) }
                shown.lines.forEach { Body(it) }
                shown.lost?.let { WaitingCounts(it) }
                shown.afterLost?.let { Body(it) }
                shown.export?.let { ExportNote(it) }
                if (shown.isStacked) {
                    shown.actions.forEach { SheetButton(it, Modifier.fillMaxWidth()) }
                } else {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { shown.actions.forEach { SheetButton(it) } }
                }
            }
        }
    }
}

@Composable
private fun SheetButton(action: PageAction, modifier: Modifier = Modifier) {
    if (action.style != PageAction.Style.DANGER) return PageButton(action, modifier)
    val error = MaterialTheme.colorScheme.error
    OutlinedButton(
        onClick = action.onClick,
        enabled = action.isEnabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
        border = BorderStroke(1.dp, if (action.isEnabled) error else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.heightIn(min = 48.dp),
    ) { Text(action.label, textAlign = TextAlign.Center) }
}
