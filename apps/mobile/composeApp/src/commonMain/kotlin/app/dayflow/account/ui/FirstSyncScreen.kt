package app.dayflow.account.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.account.AccountController
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.FirstSyncStep
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.ui.SyncText

/** The words of the first run, as approved in the prototype (V3-16, "First run"). */
internal object FirstSyncText {
    const val WELCOME_BODY =
        "Sign in or create an account to start planning. Your tasks sync between your devices, and you can plan offline too."
    const val SESSION_ENDED_BODY = "Sign in again to get your tasks."
    const val ACCOUNT_UNREADABLE = "Dayflow can't read which account this device used. " +
        "If signing in again doesn't work, log out first, then sign in."
    const val DELETED_BODY = "Your account was deleted, so Dayflow can't get your tasks. To keep it, sign in within 30 days of the " +
        "deletion and cancel it. To use another account on this device, log out first."
    const val GETTING = "Getting your tasks"
    const val STARTING = "Starting…"
    const val FAILED = "Couldn't get your tasks"
    const val OFFLINE_REASON = "Dayflow can't be reached. Check your connection, then try again."
    const val FAILED_REASON = "Something went wrong. Try again."
    const val UPGRADE = "Update Dayflow to continue"
    const val UPGRADE_REASON = "This version can't sync any more, so it can't get your tasks. Nothing in your account has changed."
    const val NEWER_REASON = "It's newer than the Dayflow service, so it can't get your tasks yet. Syncing starts by itself once the " +
        "service is updated."
    const val LOG_OUT = "Log out"
    const val LOGGING_OUT = "Logging out…"
    const val TRY_AGAIN = "Try again"
    const val READY = "You're signed in and ready to plan."
    const val EXISTING_DATA = "The tasks on this device stay only here: nothing is uploaded. " +
        "Adding them to your account comes in a later version of Dayflow."

    /** Under [AccountText.SESSION_ENDED] or [AccountText.DELETION_SCHEDULED], where the device's account is no longer signed in. */
    fun endedBody(status: AccountStatus): String = when {
        status is AccountStatus.Deleted -> DELETED_BODY
        status is AccountStatus.Ended && !status.isAccountReadable -> ACCOUNT_UNREADABLE
        else -> SESSION_ENDED_BODY
    }

    fun gettingFrom(email: String?): String = "Dayflow is getting your planner from ${email ?: "your account"}. This can take a moment."

    fun progress(items: Int): String = if (items == 0) STARTING else "$items ${if (items == 1) "item" else "items"} so far"

    fun stillSignedIn(email: String?): String =
        "You're still signed in${email?.let { " as $it" }.orEmpty()}, and nothing in your account has changed."
}

/**
 * What a new installation shows until its account's tasks are there (V3-16, dev only): the sign-in pages, then the first
 * synchronization. There is no way past it. Back leaves the app, except on a page that was opened from the first one.
 */
@Composable
internal fun FirstSyncScreen(accounts: AccountController, gate: PlannerGate, backHandler: PlatformBackHandler) {
    if (gate == PlannerGate.LOADING) {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column { PageHeader(title = null) }
        }
        return
    }
    val snackbarHostState = remember { SnackbarHostState() }
    // Not "on Profile" once, after a process death, is what makes the effects reopen the saved form.
    var isStarted by remember { mutableStateOf(accounts.uiState.form != null) }
    AccountEffects(accounts, isOnProfile = isStarted, onOpenProfile = {}, snackbarHostState = snackbarHostState)
    LaunchedEffect(Unit) { isStarted = true }

    val state = accounts.uiState
    val form = state.form
    when {
        gate == PlannerGate.PREPARING -> FirstSyncPage(accounts, snackbarHostState)
        state.status == AccountStatus.NotSignedIn && (form == null || form.page == AccountPage.WELCOME) ->
            FirstWelcomePage(form ?: AccountForm(AccountPage.WELCOME), accounts, snackbarHostState)
        form != null -> AccountPages(accounts, snackbarHostState, backHandler)
        else -> EndedPage(state.status, accounts, snackbarHostState)
    }
}

/** The first page without a way back and without the promise that planning works without an account. */
@Composable
private fun FirstWelcomePage(form: AccountForm, accounts: AccountController, snackbarHostState: SnackbarHostState) {
    val scroll = rememberScrollState()
    val focus = remember { PageFocus() }
    PageFocusEffect(focus, form, accounts, hasContent = true, scroll)
    Page(snackbarHostState, scroll = scroll) {
        AccountMessages(accounts, form, form.progress?.let(AccountText::progress), focus)
        Heading(AccountText.WELCOME, Modifier.focusRequester(focus.start).focusable())
        Body(FirstSyncText.WELCOME_BODY)
        SignInChoices(form, canRegister = true, accounts) { action ->
            // Every action of the pages belongs to an open form, so the first one opens it. An open one keeps its codes.
            if (accounts.uiState.form == null) accounts.open()
            action()
        }
    }
}

/** The device belongs to an account that is no longer signed in. Logging out makes it free for any account. */
@Composable
private fun EndedPage(status: AccountStatus, accounts: AccountController, snackbarHostState: SnackbarHostState) {
    val isIdle = !accounts.uiState.isSigningOut
    val isDeleted = status is AccountStatus.Deleted
    val signIn = if (isDeleted) AccountText.SIGN_IN_TO_CANCEL else AccountText.SIGN_IN_AGAIN
    Page(
        snackbarHostState,
        actions = listOf(
            PageAction(FirstSyncText.LOG_OUT, isIdle, onClick = accounts::signOut),
            PageAction(signIn, isIdle, PageAction.Style.PRIMARY, accounts::open),
        ),
    ) {
        if (!isIdle) AccountProgressNote(FirstSyncText.LOGGING_OUT)
        accounts.uiState.notice?.let { AccountNote(AccountText.noticeOnProfile(it, isPlannerOpen = false), isError = true) }
        FocusedHeading(if (isDeleted) AccountText.DELETION_SCHEDULED else AccountText.SESSION_ENDED)
        Body(FirstSyncText.endedBody(status))
    }
}

/** A heading that takes focus when it appears: the page has no field, and what it says is news. */
@Composable
private fun FocusedHeading(text: String) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(text) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    Heading(text, Modifier.focusRequester(focus).focusable())
}

@Composable
private fun FirstSyncPage(accounts: AccountController, snackbarHostState: SnackbarHostState) {
    val step = accounts.firstSync
    val email = (accounts.uiState.status as? AccountStatus.SignedIn)?.email
    val isIdle = !accounts.uiState.isSigningOut
    if (step == FirstSyncStep.WORKING && isIdle) {
        Page(snackbarHostState) {
            FocusedHeading(FirstSyncText.GETTING)
            Body(FirstSyncText.gettingFrom(email))
            LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = FirstSyncText.GETTING })
            // Not spoken: it changes with every page.
            Text(
                FirstSyncText.progress(accounts.firstSyncItems),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        return
    }
    Page(
        snackbarHostState,
        actions = listOf(
            PageAction(FirstSyncText.LOG_OUT, isIdle, onClick = accounts::signOut),
            PageAction(FirstSyncText.TRY_AGAIN, isIdle, PageAction.Style.PRIMARY, accounts::retryFirstSync),
        ),
    ) {
        if (!isIdle) AccountProgressNote(FirstSyncText.LOGGING_OUT)
        val isUpgrade = step == FirstSyncStep.UPGRADE
        Column(
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FocusedHeading(
                when (step) {
                    FirstSyncStep.UPGRADE -> FirstSyncText.UPGRADE
                    FirstSyncStep.NEWER -> SyncText.NEWER
                    FirstSyncStep.OFFLINE, FirstSyncStep.FAILED, FirstSyncStep.WORKING -> FirstSyncText.FAILED
                },
            )
            Body(
                when (step) {
                    FirstSyncStep.UPGRADE -> FirstSyncText.UPGRADE_REASON
                    FirstSyncStep.NEWER -> FirstSyncText.NEWER_REASON
                    FirstSyncStep.OFFLINE -> FirstSyncText.OFFLINE_REASON
                    FirstSyncStep.FAILED, FirstSyncStep.WORKING -> FirstSyncText.FAILED_REASON
                },
            )
            if (!isUpgrade) Body(FirstSyncText.stillSignedIn(email))
        }
    }
}

/** A page as the account pages look, without Back. */
@Composable
private fun Page(
    snackbarHostState: SnackbarHostState,
    actions: List<PageAction> = emptyList(),
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = { PageHeader(AccountText.ACCOUNT) },
        bottomBar = { PageFooter(actions) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(scroll)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}
