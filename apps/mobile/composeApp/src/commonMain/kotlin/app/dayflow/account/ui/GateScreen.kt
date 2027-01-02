package app.dayflow.account.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dayflow.PlatformBackHandler
import app.dayflow.account.AccountController
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.FirstSyncStep
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.StatusBarStrip
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.migration.MigrationActions

/** The words of the pages in front of a closed planner, as approved in the prototype (D-223 to D-225). */
internal object GateText {
    const val WELCOME_BODY = "Plan your week, one task at a time."
    const val JOINS = "The tasks on this device will be saved to the account you use."
    const val STILL_HERE = "Your tasks are still on this device."
    const val UNREADABLE = "Dayflow can't read which account was used on this device. Sign in with the same one to open your planner."
    const val REMINDERS_PAUSED = "Reminders are paused until you sign in."
    const val OPENING = "Opening Dayflow"
    const val READING_FAILED = "Couldn't read your account"
    const val READING_FAILED_BODY = "Dayflow keeps trying. You can also try again now."
    const val GETTING = "Getting your tasks"
    const val GETTING_BODY = "This takes only a moment."
    const val FAILED = "Couldn't get your tasks"
    const val OFFLINE_BODY = "Check your connection, then try again."
    const val FAILED_BODY = "Something went wrong. Try again."
    const val UPGRADE = "Update Dayflow to continue"
    const val UPGRADE_BODY = "This version is too old to open your planner. Nothing in your account has changed."
    const val NEWER_BODY = "This version is newer than your account can be used with yet. Nothing in your account has changed. Try again later."
    const val LOG_OUT = "Log out"

    fun title(status: AccountStatus): String = when (status) {
        is AccountStatus.Deleted -> AccountText.DELETED_TITLE
        is AccountStatus.Ended -> AccountText.SIGN_IN_AGAIN
        else -> AccountText.WELCOME
    }

    /** What the first page says. [hasData]: there is a planner on this device. */
    fun body(status: AccountStatus, hasData: Boolean): List<PageLine> {
        val paused = listOfNotNull(PageLine(REMINDERS_PAUSED).takeIf { hasData })
        return when (status) {
            is AccountStatus.Deleted -> listOf(PageLine("To keep it, sign in", status.email, " and cancel the deletion.", " as ")) + paused
            is AccountStatus.Ended ->
                if (status.email == null) listOf(PageLine(UNREADABLE)) + paused
                else listOf(PageLine("Sign in", status.email, " to open your planner." + if (hasData) " $STILL_HERE" else "", " as ")) + paused
            else -> listOf(PageLine(WELCOME_BODY))
        }
    }
}

/** One paragraph with an [email] in it, which stands out. Without one, [before] and [after] follow each other. */
internal class PageLine(private val before: String, private val email: String? = null, private val after: String = "", private val joint: String = "") {
    val text: String get() = before + email?.let { joint + it }.orEmpty() + after

    fun styled(strong: SpanStyle): AnnotatedString = buildAnnotatedString {
        append(before)
        if (email != null) {
            append(joint)
            withStyle(strong) { append(email) }
        }
        append(after)
    }
}

/**
 * What shows in place of the planner while [gate] is closed: nothing of the planner is behind it. Back leaves the app, except
 * on a page that was opened from the first one. [migration] answers whose the tasks on this device are.
 */
@Composable
internal fun GateScreen(
    accounts: AccountController,
    gate: PlannerGate,
    migration: MigrationActions?,
    backHandler: PlatformBackHandler,
    snackbarHostState: SnackbarHostState,
) {
    if (gate == PlannerGate.LOADING) {
        if (accounts.hasReadingFailed) ReadingFailedPage(accounts, snackbarHostState) else NeutralPage()
        return
    }
    // Not "on Profile" once, after a process death, is what makes the effects reopen the saved form.
    var isStarted by remember { mutableStateOf(accounts.uiState.form != null) }
    AccountEffects(accounts, isOnProfile = isStarted, onOpenProfile = {}, snackbarHostState = snackbarHostState)
    LaunchedEffect(Unit) { isStarted = true }

    val form = accounts.uiState.form
    when (gate) {
        PlannerGate.PREPARING -> DownloadPage(accounts, snackbarHostState)
        PlannerGate.QUESTION -> OwnerQuestionPage(accounts, migration, snackbarHostState)
        PlannerGate.FOREIGN -> ForeignDataPage(accounts, snackbarHostState)
        PlannerGate.SIGN_IN ->
            if (form == null || form.page == AccountPage.WELCOME) StartPage(form ?: AccountForm(AccountPage.WELCOME), accounts, snackbarHostState)
            else AccountPages(accounts, snackbarHostState, backHandler)
        PlannerGate.LOADING, PlannerGate.OPEN -> Unit
    }
}

/** Only the logo, for as long as nobody knows who may see the planner. Usually that is one moment. */
@Composable
private fun NeutralPage() = Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
    Column {
        StatusBarStrip()
        Box(Modifier.fillMaxSize().semantics { contentDescription = GateText.OPENING }, contentAlignment = Alignment.Center) { Logo(BigLogo) }
    }
}

@Composable
private fun ReadingFailedPage(accounts: AccountController, snackbarHostState: SnackbarHostState) = GatePage(
    GateText.READING_FAILED,
    listOf(PageLine(GateText.READING_FAILED_BODY)),
    snackbarHostState,
) { GateButton(PageAction(AccountText.TRY_AGAIN, style = PageAction.Style.PRIMARY, onClick = accounts::retryReading)) }

/** Welcome, or for a device that has an account already: sign in again. */
@Composable
private fun StartPage(form: AccountForm, accounts: AccountController, snackbarHostState: SnackbarHostState) {
    val status = accounts.uiState.status
    val isKnown = AccountText.isKnown(status)
    val isIdle = form.progress == null && !accounts.uiState.isSigningOut
    val scroll = rememberScrollState()
    val focus = remember { PageFocus() }
    PageFocusEffect(focus, form, accounts, hasContent = true, scroll, isMessageOnTop = false)
    GatePage(
        GateText.title(status), GateText.body(status, accounts.holdsData), snackbarHostState, isWelcome = !isKnown, scroll = scroll, focus = focus.start,
    ) {
        AccountMessages(accounts, form, form.progress?.let(AccountText::progress), focus)
        if (accounts.joinsDeviceData) {
            Text(
                GateText.JOINS,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 4.dp),
            )
        }
        GateButton(googleAction(form, isEnabled = !accounts.uiState.isSigningOut, accounts::continueWithGoogle))
        GateButton(PageAction(AccountText.SIGN_IN_WITH_EMAIL, isIdle) { accounts.goTo(AccountPage.SIGN_IN) })
        if (isKnown) GateLink(GateText.LOG_OUT, isIdle, accounts::logOut)
        else GateLink(AccountText.CREATE_ACCOUNT, isIdle) { accounts.goTo(AccountPage.REGISTER) }
    }
}

/** The account's planner is on its way here. There is nothing else to see before it has come. */
@Composable
private fun DownloadPage(accounts: AccountController, snackbarHostState: SnackbarHostState) {
    val step = accounts.firstSync
    if (step == FirstSyncStep.WORKING) {
        GatePage(GateText.GETTING, listOf(PageLine(GateText.GETTING_BODY)), snackbarHostState, below = {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentDescription = GateText.GETTING })
        }) {}
        return
    }
    val isIdle = !accounts.uiState.isSigningOut
    val (title, body) = when (step) {
        FirstSyncStep.UPGRADE -> GateText.UPGRADE to GateText.UPGRADE_BODY
        FirstSyncStep.NEWER -> GateText.FAILED to GateText.NEWER_BODY
        FirstSyncStep.OFFLINE -> GateText.FAILED to GateText.OFFLINE_BODY
        FirstSyncStep.FAILED, FirstSyncStep.WORKING -> GateText.FAILED to GateText.FAILED_BODY
    }
    GatePage(
        title, listOf(PageLine(body)), snackbarHostState,
        footer = listOf(
            PageAction(GateText.LOG_OUT, isIdle, onClick = accounts::logOut),
            PageAction(AccountText.TRY_AGAIN, isIdle, PageAction.Style.PRIMARY, onClick = accounts::retryFirstSync),
        ),
    ) {}
}

// ---- Shared parts ----

/** "Continue with Google" on [form]'s page. It is busy while anything of the page runs. */
internal fun googleAction(form: AccountForm, isEnabled: Boolean, onClick: () -> Unit) =
    PageAction(AccountText.CONTINUE_WITH_GOOGLE, isEnabled && form.canSend, PageAction.Style.GOOGLE, onClick = onClick).busy(form.progress != null)

/**
 * A page without a top bar: the logo, one heading, a short text with [below] under it, then the [actions] at the bottom of the
 * window. All of it scrolls where there is too little room. [footer] stays in place instead. The heading takes focus when it is
 * new, unless the caller does that ([focus]).
 */
@Composable
internal fun GatePage(
    title: String,
    lines: List<PageLine>,
    snackbarHostState: SnackbarHostState,
    isWelcome: Boolean = false,
    scroll: ScrollState = rememberScrollState(),
    focus: FocusRequester? = null,
    footer: List<PageAction> = emptyList(),
    below: @Composable ColumnScope.() -> Unit = {},
    actions: @Composable ColumnScope.() -> Unit,
) {
    val own = remember { FocusRequester() }
    if (focus == null) {
        LaunchedEffect(title) {
            withFrameNanos { }
            runCatching { own.requestFocus() }
        }
    }
    Scaffold(
        topBar = { StatusBarStrip() },
        bottomBar = { PageFooter(footer) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { innerPadding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .heightIn(min = maxHeight)
                    .wrapContentWidth()
                    .widthIn(max = ListMaxContentWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Takes half of the room that is left, so the welcome stands in the middle of it.
                if (isWelcome) Spacer(Modifier)
                Column(
                    Modifier.fillMaxWidth().padding(top = if (isWelcome) 20.dp else 28.dp, bottom = if (isWelcome) 20.dp else 24.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = if (isWelcome) Alignment.CenterHorizontally else Alignment.Start,
                ) {
                    Logo(if (isWelcome) BigLogo else SmallLogo, if (isWelcome) Modifier.padding(bottom = 10.dp) else Modifier)
                    Text(
                        title,
                        style = if (isWelcome) WelcomeTitle else GateTitle,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = if (isWelcome) TextAlign.Center else null,
                        modifier = Modifier.focusRequester(focus ?: own).focusable().semantics { heading() },
                    )
                    val strong = SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    lines.forEach { line ->
                        Text(
                            line.styled(strong),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = if (isWelcome) TextAlign.Center else null,
                        )
                    }
                    below()
                }
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = actions,
                )
            }
        }
    }
}

private val GateTitle = TextStyle(fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp)
private val WelcomeTitle = GateTitle.copy(fontSize = 29.sp, lineHeight = 35.sp)

/** A button of a gate page, as wide as the page. All of them are equally high. */
@Composable
internal fun GateButton(action: PageAction) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    if (action.style != PageAction.Style.DANGER) return PageButton(action, modifier)
    val error = MaterialTheme.colorScheme.error
    OutlinedButton(
        onClick = action.onClick,
        enabled = action.isEnabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
        border = BorderStroke(1.dp, if (action.isEnabled) error else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) { Text(action.label, textAlign = TextAlign.Center) }
}

/** The last way on, without an outline. */
@Composable
internal fun ColumnScope.GateLink(text: String, isEnabled: Boolean, onClick: () -> Unit) =
    TextButton(onClick, Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp), isEnabled) { Text(text, textAlign = TextAlign.Center) }

private val BigLogo = 92.dp
private val SmallLogo = 56.dp
private val LogoFill = Color(0xFF553249)
private val LogoStroke = Color(0xFFF8EEF3)

/** The launcher's mark on its own ground, the same in both themes. Decorative. */
@Composable
private fun Logo(size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val unit = this.size.width / 160f
    drawRoundRect(LogoFill, cornerRadius = CornerRadius(36 * unit))
    fun at(x: Int, y: Int) = Offset((80 + x) * unit, (80 + y) * unit)
    val width = 10 * unit
    listOf(at(-42, -21) to at(42, -21), at(-42, 0) to at(7, 0), at(-42, 21) to at(-15, 21)).forEach { (from, to) ->
        drawLine(LogoStroke, from, to, width, StrokeCap.Round)
    }
    val check = Path().apply {
        listOf(at(9, 13), at(19, 23), at(42, -2)).forEachIndexed { index, it -> if (index == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
    }
    drawPath(check, LogoStroke, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
