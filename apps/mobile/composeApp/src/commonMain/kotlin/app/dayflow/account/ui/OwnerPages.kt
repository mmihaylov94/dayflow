package app.dayflow.account.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dayflow.account.AccountController
import app.dayflow.account.AccountStatus
import app.dayflow.account.ForeignRemoval
import app.dayflow.account.attempt
import app.dayflow.sync.migration.AnswerOutcome
import app.dayflow.sync.migration.MigrationActions
import app.dayflow.sync.migration.OwnerAnswer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The words about data that is not, or not yet, the signed-in account's (D-224, D-225). */
internal object OwnerText {
    const val QUESTION = "Whose tasks are these?"
    const val USE_DIFFERENT = "Use a different account"
    const val ONLY_ACCOUNT = "Use only your account's planner?"
    const val USE_IT = "Use it"
    const val FOREIGN = "These tasks belong to another account"
    const val FOREIGN_BODY = "The tasks on this device were saved with a different Dayflow account, so you can't open them with the one " +
        "you're signed in to."
    const val REMOVE = "Remove them from this device"
    const val REMOVE_TITLE = "Remove these tasks from this device?"
    const val REMOVE_BODY = "Changes that were never saved to the other account are lost. This can't be undone."
    const val REMOVE_CONFIRM = "Remove"
    const val SAVING = "Saving your answer…"
    const val REMOVING = "Removing the tasks…"
    const val NOT_SAVED = "Something went wrong. Try again."
    const val NOT_REMOVED = "Something went wrong, so nothing was removed. Try again."

    fun body(email: String?) = PageLine("This device has tasks that aren't in an account yet. You're signed in", email, ".", " as ")

    fun add(email: String?): String = "Add them to ${email ?: "your account"}"

    fun useOnly(email: String?): String = "Use only ${email ?: "your account"}'s planner"

    fun onlyAccountBody(email: String?): String = "The tasks on this device are replaced by the planner in ${email ?: "your account"}. " +
        "Dayflow keeps a copy of them on this device, and you can export it under Backup and restore."
}

/** The open question about the tasks on this device, for one signed-in account. */
internal class OwnerViewModel(private val migration: MigrationActions) : ViewModel() {
    /** The account has a planner of its own. Only then is there a choice between the two, so nothing is offered before it is known. */
    var accountHasData by mutableStateOf(false)
        private set
    var isAnswering by mutableStateOf(false)
        private set
    var hasFailed by mutableStateOf(false)
        private set

    /** Asks until there is an answer. */
    suspend fun look() {
        while (true) {
            attempt { migration.accountHasData() }?.let {
                accountHasData = it
                return
            }
            delay(LOOK_AGAIN_MILLIS)
        }
    }

    /** What follows shows by itself, also when somebody else has answered meanwhile. */
    fun answer(answer: OwnerAnswer) {
        if (isAnswering) return
        isAnswering = true
        hasFailed = false
        viewModelScope.launch {
            val outcome = attempt { migration.answer(answer) } ?: AnswerOutcome.FAILED
            hasFailed = outcome == AnswerOutcome.FAILED
            isAnswering = false
        }
    }

    private companion object {
        const val LOOK_AGAIN_MILLIS = 10_000L
    }
}

/** "Whose tasks are these?": asked once, when nobody has said it. Without a connection only the first two answers show. */
@Composable
internal fun OwnerQuestionPage(accounts: AccountController, migration: MigrationActions?, snackbarHostState: SnackbarHostState) {
    if (migration == null) return
    val question = viewModel(key = "owner-${accounts.accountId}") { OwnerViewModel(migration) }
    LaunchedEffect(question) { question.look() }
    val email = (accounts.uiState.status as? AccountStatus.SignedIn)?.email
    val isSigningOut = accounts.uiState.isSigningOut
    val isIdle = !isSigningOut && !question.isAnswering
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    GatePage(OwnerText.QUESTION, listOf(OwnerText.body(email)), snackbarHostState) {
        if (question.hasFailed) AccountNote(OwnerText.NOT_SAVED, isError = true)
        if (isSigningOut) AccountProgressNote(AccountText.SIGNING_OUT) else if (question.isAnswering) AccountProgressNote(OwnerText.SAVING)
        GateButton(PageAction(OwnerText.add(email), isIdle, PageAction.Style.PRIMARY) { question.answer(OwnerAnswer.ADD) })
        GateButton(PageAction(OwnerText.USE_DIFFERENT, isIdle, onClick = accounts::signOut))
        if (question.accountHasData) GateLink(OwnerText.useOnly(email), isIdle) { isConfirming = true }
    }
    if (isConfirming) {
        ScrollingDialog(
            title = OwnerText.ONLY_ACCOUNT,
            onDismissRequest = { isConfirming = false },
            buttons = {
                TextButton({ isConfirming = false }, Modifier.heightIn(min = 48.dp)) { Text(AccountText.CANCEL) }
                Button(
                    onClick = {
                        isConfirming = false
                        question.answer(OwnerAnswer.ACCOUNT_ONLY)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(OwnerText.USE_IT) }
            },
        ) { Text(OwnerText.onlyAccountBody(email)) }
    }
}

/**
 * The tasks here are another account's. Nothing about them or their owner is shown, counted or exported (AC13). Without a
 * connection both ways on work as well.
 */
@Composable
internal fun ForeignDataPage(accounts: AccountController, snackbarHostState: SnackbarHostState) {
    val state = accounts.uiState
    val isIdle = !state.isSigningOut
    var isConfirming by rememberSaveable { mutableStateOf(false) }
    GatePage(OwnerText.FOREIGN, listOf(PageLine(OwnerText.FOREIGN_BODY)), snackbarHostState) {
        if (state.foreignRemoval == ForeignRemoval.FAILED) AccountNote(OwnerText.NOT_REMOVED, isError = true)
        if (!isIdle) {
            AccountProgressNote(if (state.foreignRemoval == ForeignRemoval.RUNNING) OwnerText.REMOVING else AccountText.SIGNING_OUT)
        }
        GateButton(PageAction(OwnerText.USE_DIFFERENT, isIdle, PageAction.Style.PRIMARY, onClick = accounts::signOut))
        GateButton(PageAction(OwnerText.REMOVE, isIdle, PageAction.Style.DANGER) { isConfirming = true })
    }
    if (isConfirming) {
        ScrollingDialog(
            title = OwnerText.REMOVE_TITLE,
            onDismissRequest = { isConfirming = false },
            buttons = {
                TextButton({ isConfirming = false }, Modifier.heightIn(min = 48.dp)) { Text(AccountText.CANCEL) }
                Button(
                    onClick = {
                        isConfirming = false
                        accounts.removeForeignData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(OwnerText.REMOVE_CONFIRM) }
            },
        ) { Text(OwnerText.REMOVE_BODY) }
    }
}
