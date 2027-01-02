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

/** The words of the Log out question, as approved in the prototype. */
internal object LogoutText {
    const val TITLE = "Log out"
    const val QUESTION = "Log out?"
    const val QUESTION_LOSING = "Log out and lose these?"
    const val SYNCING = "Saving your latest changes…"
    const val REMOVING = "Logging out…"
    const val REMOVING_DELETED = "Removing your data from this device…"
    const val CONFIRM = "Log out"
    const val CONFIRM_LOSING = "Log out and lose them"
    const val NOTHING_HERE = "You can sign in again at any time."
    const val NOT_SAVED = "These aren't in your account yet."
    const val LOSES = "If you log out now, they can't be brought back. Files you exported are kept."
    const val RESTORE_UNCLEAR = "The restore can't be finished or cancelled right now. Your account may already have the backup's data."
    const val RESTORE_UNFINISHED = "A restore isn't finished"
    const val RESTORE_UNFINISHED_BODY = "Dayflow first finishes or cancels it. Then it shows what would be lost."
    const val FINISHING_RESTORE = "Finishing the restore…"
    const val SKIP = "Skip"
    const val FAILED = "Couldn't finish logging out"
    const val FAILED_BODY = "Some of your data may still be on this device. Try again to remove the rest."

    fun dataStays(email: String?): String =
        "Your tasks stay on this device. To open them, sign in ${email?.let { "as $it" } ?: "with the same account"} again."

    fun dataGoes(comesBack: Boolean): String = "Your tasks are removed from this device. " +
        (if (comesBack) "They're back when you sign in again. " else "") + "Files you exported are kept."

    /** Why the question is asked again; null where the question itself says it. */
    fun problem(problem: LogoutProblem): String? = when (problem) {
        LogoutProblem.MORE_WAITING -> "Something changed on this device in the meantime, so nothing was removed. Check again what would be lost."
        LogoutProblem.FAILED -> "Something went wrong, so you weren't logged out and nothing was removed. Try again."
        LogoutProblem.RESTORE_UNCLEAR -> null
        LogoutProblem.UNFINISHED -> "Dayflow closed before it finished logging out, and nothing was removed. Check again what would be lost."
    }

    /** Why the changes are not in the account, or null when nothing says so. */
    fun reason(status: AccountStatus, problem: SavingProblem?): String? = when {
        status is AccountStatus.Deleted -> "Your account is scheduled for deletion."
        status is AccountStatus.Ended -> "Sign in again to keep them."
        else -> problem?.text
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
 * its confirming button. [export] is the app's export, or the gate's while the planner is closed; null: there is nothing to
 * export, or nowhere to do it. While it runs nothing can be removed, and leaving waits for its result, too, as long as one can
 * be expected. Cancel export ends it at once.
 */
internal fun logoutOf(accounts: AccountController, export: BackupExport?): ShownLogout? {
    val state = accounts.uiState
    val logout = state.logout
    // The page that asked for the account's deletion was left, and its removal goes on here.
    val isDeletion = state.form?.progress == AccountProgress.REMOVING_DATA
    val removing =
        if (isDeletion) ShownLogout(AccountText.title(AccountPage.DELETED), progress = LogoutText.REMOVING_DELETED)
        else ShownLogout(LogoutText.TITLE, progress = LogoutText.REMOVING)
    // Finishing the removal of an earlier process, which has no question of its own.
    if (logout == null) return removing.takeIf { state.isSigningOut && accounts.gate == PlannerGate.LOADING }
    return when (logout.step) {
        LogoutStep.SYNCING ->
            ShownLogout(LogoutText.TITLE, progress = LogoutText.SYNCING, actions = listOf(cancel(accounts::cancelLogout)), onDismiss = accounts::cancelLogout)
        LogoutStep.UNFINISHED -> ShownLogout(
            LogoutText.RESTORE_UNFINISHED,
            lines = listOf(LogoutText.RESTORE_UNFINISHED_BODY),
            actions = listOf(
                cancel(accounts::cancelLogout),
                PageAction(AccountText.CONTINUE, style = PageAction.Style.PRIMARY, onClick = accounts::continueLogout).tagged(CONTINUE_TAG),
            ),
            onDismiss = accounts::cancelLogout,
        )
        LogoutStep.RESOLVING -> ShownLogout(
            LogoutText.TITLE,
            progress = LogoutText.FINISHING_RESTORE,
            actions = listOf(cancel(accounts::cancelLogout), PageAction(LogoutText.SKIP, onClick = accounts::skipLogoutSync).tagged(SKIP_TAG)),
            onDismiss = accounts::cancelLogout,
        )
        LogoutStep.REMOVING -> removing
        LogoutStep.FAILED -> ShownLogout(
            LogoutText.FAILED,
            lines = listOf(LogoutText.FAILED_BODY),
            actions = listOf(PageAction(AccountText.TRY_AGAIN, style = PageAction.Style.PRIMARY, onClick = accounts::confirmLogout)),
        )
        LogoutStep.ASKING -> {
            val problem = listOfNotNull(logout.problem?.let(LogoutText::problem))
            when {
                !logout.removesData && !accounts.holdsData -> question(accounts, problem + LogoutText.NOTHING_HERE, export = null, offersExport = false)
                !logout.removesData -> question(accounts, problem + LogoutText.dataStays(state.status.email), export, offersExport = true)
                // What an open planner has nothing to lose of needs no backup first; behind a closed one nobody can look (AC14).
                logout.waiting.isEmpty -> question(
                    accounts, problem + LogoutText.dataGoes(comesBack = state.status !is AccountStatus.Deleted), export,
                    offersExport = accounts.gate != PlannerGate.OPEN,
                )
                else -> losing(accounts, problem, logout.waiting, export)
            }
        }
    }
}

private val AccountStatus.email: String?
    get() = when (this) {
        is AccountStatus.SignedIn -> email
        is AccountStatus.Unreadable -> email
        is AccountStatus.Ended -> email
        is AccountStatus.Deleted -> email
        AccountStatus.Loading, AccountStatus.NotSignedIn -> null
    }

/** Leaving the question; null while the result of [export] has to show first. */
private fun leaving(accounts: AccountController, export: BackupExport?): (() -> Unit)? =
    if (export?.mustWait == true) null else accounts::cancelLogout

private fun cancel(leave: (() -> Unit)?) = PageAction(AccountText.CANCEL, isEnabled = leave != null) { leave?.invoke() }

/** Nothing would be lost. [offersExport]: a backup can be exported first. */
private fun question(accounts: AccountController, lines: List<String>, export: BackupExport?, offersExport: Boolean): ShownLogout {
    val leave = leaving(accounts, export)
    val logOut = PageAction(LogoutText.CONFIRM, export?.isRunning != true, PageAction.Style.PRIMARY, onClick = accounts::confirmLogout)
    val isStacked = offersExport && export != null
    return ShownLogout(
        LogoutText.QUESTION,
        lines = lines,
        // Started for an earlier question, or on the Backup page.
        export = export?.phase,
        actions = if (isStacked) listOf(export.action(), logOut, cancel(leave)) else listOfNotNull(export?.cancel, cancel(leave), logOut),
        isStacked = isStacked,
        onDismiss = leave,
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
    // No sync keeps a draft, and nothing else is sent while a restore is unfinished.
    val canSave = status is AccountStatus.SignedIn && waiting.pending > 0 && waiting.restoreId == null
    return ShownLogout(
        LogoutText.QUESTION_LOSING,
        lines = problem + listOfNotNull(
            if (waiting.restoreId != null) LogoutText.RESTORE_UNCLEAR
            else listOfNotNull(LogoutText.NOT_SAVED, LogoutText.reason(status, accounts.savingProblem).takeIf { canSave || status !is AccountStatus.SignedIn })
                .joinToString(" "),
        ),
        lost = waiting,
        afterLost = LogoutText.LOSES,
        export = export?.phase,
        actions = listOfNotNull(
            if (canSave) PageAction(AccountText.TRY_AGAIN, isIdle, PageAction.Style.PRIMARY, onClick = accounts::logOut) else null,
            export?.action(),
            PageAction(LogoutText.CONFIRM_LOSING, isIdle, PageAction.Style.DANGER, onClick = accounts::confirmLogout),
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
