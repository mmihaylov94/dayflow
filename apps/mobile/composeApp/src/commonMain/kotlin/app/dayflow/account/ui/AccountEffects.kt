package app.dayflow.account.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.dayflow.account.AccountController
import app.dayflow.account.AccountPage
import app.dayflow.account.SavedAccountForm

/** The form to reopen, read once from the saved state. */
internal class ReopenedForm(val form: SavedAccountForm?)

/**
 * Saves which form is open and its email, nothing else. It reads [accounts] at the moment the state is saved, so no
 * password, code or challenge ever passes through.
 */
internal fun reopenedFormSaver(accounts: AccountController) = Saver<ReopenedForm, List<String>>(
    save = { accounts.savedForm()?.let { form -> arrayListOf(form.page.name, form.email) } ?: arrayListOf() },
    restore = { saved ->
        val page = saved.firstOrNull()?.let { name -> AccountPage.entries.find { it.name == name } }
        ReopenedForm(page?.let { SavedAccountForm(it, saved[1]) })
    },
)

/**
 * Ties the account pages to the app: they belong to Profile, so leaving it closes them; after process death the open form
 * returns with its email; and account messages show as snackbars.
 */
@Composable
internal fun AccountEffects(
    accounts: AccountController,
    isOnProfile: Boolean,
    onOpenProfile: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val reopened = rememberSaveable(saver = reopenedFormSaver(accounts)) { ReopenedForm(null) }
    val openProfile by rememberUpdatedState(onOpenProfile)
    var isStarted by remember { mutableStateOf(false) }
    LaunchedEffect(isOnProfile) {
        val saved = reopened.form.takeIf { !isStarted }
        isStarted = true
        // Profile survives a rotation, and then so do the pages.
        if (isOnProfile) return@LaunchedEffect accounts.onProfileOpened()
        accounts.leave()
        if (saved != null) {
            openProfile()
            accounts.restore(saved)
        }
    }
    val message = accounts.uiState.message
    LaunchedEffect(message?.id) {
        if (message == null) return@LaunchedEffect
        snackbarHostState.showSnackbar(AccountText.message(message))
        accounts.onMessageShown(message)
    }
}
