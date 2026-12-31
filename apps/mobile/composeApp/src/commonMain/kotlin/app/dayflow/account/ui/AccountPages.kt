package app.dayflow.account.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.account.AccountAlert
import app.dayflow.account.AccountController
import app.dayflow.account.AccountField
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountProgress
import app.dayflow.account.AccountStatus
import app.dayflow.account.WaitingChanges
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.StatusSurface
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.StatusBarStrip
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.planner.rememberIsShort
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.theme.LocalDayflowColors
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/**
 * The open account page (V3-14, dev only), as designed in the prototype: the compact plum top bar, one scrolling column
 * with what happened first, and the actions pinned above the navigation bar or the keyboard. What was typed lives in
 * [accounts], so a rotation keeps it; nothing here is saveable state, which would write a password to disk.
 *
 * [AccountController.openAccount] opens the signed-in account's own pages, whose parts are in [AccountPageModel]. [export]
 * and [syncProblem] belong to "Before you delete": the app's one export, and the title of the sync status while the last
 * changes cannot sync, such as "Not connected".
 */
@Composable
internal fun AccountPages(
    accounts: AccountController,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    export: BackupExport? = null,
    syncProblem: String? = null,
) {
    val state = accounts.uiState
    val form = state.form ?: return
    var isAsking by rememberSaveable(form.page) { mutableStateOf(false) }
    val dates = DeletionDates(LocalTaskDateFormat.current, rememberIs24HourFormat(), TimeZone.currentSystemDefault())
    val model = AccountPageModel(accounts, export, syncProblem, dates) { isAsking = true }
    backHandler(true) { if (model.canGoBack(form)) accounts.back() }
    val blocks = model.blocks(form)
    val scroll = rememberScrollState()
    val focus = remember { PageFocus() }
    val scope = rememberCoroutineScope()
    PageFocusEffect(focus, form, accounts, hasContent = blocks?.isNotEmpty() ?: true, scroll)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // As in the task editor: a keyboard in landscape or with large text leaves no room for both bars and a field.
        val isShort by rememberIsShort(maxHeight)
        Scaffold(
            topBar = { if (isShort) StatusBarStrip() else PageTopBar(form, model, accounts, WindowInsetsSides.Top + WindowInsetsSides.Horizontal) },
            bottomBar = { PageFooter(model.footer(form), isCompact = isShort) },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .verticalScroll(scroll),
            ) {
                if (isShort) PageTopBar(form, model, accounts, WindowInsetsSides.Horizontal)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .widthIn(max = ListMaxContentWidth)
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AccountMessages(accounts, form, model.progress(form), focus)
                    if (blocks == null) {
                        SignInContent(form, state.status, accounts, focus)
                    } else {
                        blocks.forEachIndexed { index, block -> Block(block, form, accounts, focus, isFirst = index == 0) }
                    }
                }
            }
        }
    }
    val others = form.otherDevices ?: 0
    if (isAsking && form.page == AccountPage.DEVICES && others > 0) {
        val dismiss: () -> Unit = {
            isAsking = false
            scope.launch {
                withFrameNanos { }
                runCatching { focus.asked.requestFocus() }
            }
        }
        ScrollingDialog(
            title = AccountText.signOutOthersTitle(others),
            onDismissRequest = dismiss,
            buttons = {
                TextButton(onClick = dismiss) { Text(AccountText.CANCEL) }
                Button(onClick = {
                    isAsking = false
                    accounts.signOutOthers()
                }) { Text(AccountText.SIGN_OUT_THERE) }
            },
        ) { Text(AccountText.SIGN_OUT_OTHERS_BODY) }
    }
}

/** The header of [form]'s page inside the insets of [sides]. */
@Composable
private fun PageTopBar(form: AccountForm, model: AccountPageModel, accounts: AccountController, sides: WindowInsetsSides) {
    val insets = WindowInsets.safeDrawing.only(sides)
    // The account is gone, so there is no page to go back to: Back is Done.
    if (form.page == AccountPage.DELETED) PageHeader(AccountText.title(form.page), insets)
    else CompactTopBar(AccountText.title(form.page), enabled = model.canGoBack(form), onBack = accounts::back, insets = insets)
}

/** Where focus goes on a page: its message, else the field that the controller names, else its first part. */
internal class PageFocus {
    val message = FocusRequester()
    val start = FocusRequester()

    /** The button that opened a question. */
    val asked = FocusRequester()
    val fields = AccountField.entries.associateWith { FocusRequester() }

    /** A field that is not on the page leaves focus where it is. */
    fun request(field: AccountField) {
        runCatching { fields.getValue(field).requestFocus() }
    }
}

@Composable
internal fun PageFocusEffect(focus: PageFocus, form: AccountForm, accounts: AccountController, hasContent: Boolean, scroll: ScrollState) {
    val shownNotice = accounts.uiState.notice.takeIf { form.showsNotice }
    val hasMessage = form.alert != null || form.info != null || shownNotice != null
    val keyboard = rememberWindowKeyboard()
    // A page that is still being filled gets its focus when there is something to focus.
    var isPlaced by remember(form.page, form.way) { mutableStateOf(false) }
    // The field that had focus when the screen was made again, for example by a rotation. A message that is still there was
    // read before, so it does not take focus from the field a second time.
    var returning by remember { mutableStateOf(form.focused) }
    LaunchedEffect(form.page, form.way, form.alert, form.info, shownNotice, hasContent) {
        val field = returning
        returning = null
        if (field != null && form.focus == null) {
            isPlaced = true
            keyboard.returnTo { focus.request(field) }
            return@LaunchedEffect
        }
        if (!hasMessage && (isPlaced || !hasContent)) return@LaunchedEffect
        withFrameNanos { }
        when {
            hasMessage -> {
                runCatching { focus.message.requestFocus() }
                accounts.onFocused(null)
                // What happened is at the top: show it when it changes.
                scroll.animateScrollTo(0)
            }
            form.focus == null -> runCatching { focus.start.requestFocus() }
        }
        isPlaced = hasContent
    }
    // Once: the controller forgets it, and a rotation does not repeat it.
    LaunchedEffect(form.page, form.focus) {
        val field = form.focus ?: return@LaunchedEffect
        keyboard.openFor { focus.request(field) }
        // Last, because it ends this effect.
        accounts.acknowledgeFocus()
    }
}

private val AccountForm.showsNotice: Boolean get() = page == AccountPage.WELCOME || page == AccountPage.SIGN_IN

/** What happened and what runs, above the content of a page. */
@Composable
internal fun AccountMessages(accounts: AccountController, form: AccountForm, progress: String?, focus: PageFocus) {
    val notice = accounts.uiState.notice.takeIf { form.showsNotice }
    // Only the first of them takes focus; the others follow it.
    var messages = 0
    fun modifier() = if (messages++ == 0) Modifier.focusRequester(focus.message).focusable() else Modifier
    if (notice != null) {
        AccountNote(AccountText.noticeOnPage(notice, accounts.gate == PlannerGate.OPEN), isError = true, modifier = modifier())
    }
    form.alert?.let { AccountNote(AccountText.alert(it, form.waitSeconds > 0, form.page), isError = true, modifier = modifier()) }
    form.info?.let {
        val isSuccess = it == AccountInfo.PASSWORD_CHANGED || it == AccountInfo.GOOGLE_ADDED ||
            it == AccountInfo.OWN_PASSWORD_CHANGED
        AccountNote(AccountText.info(it), isError = false, isSuccess = isSuccess, modifier = modifier())
    }
    // Outside the live region, or every second would be spoken.
    if (form.waitSeconds > 0) Text(AccountText.retryIn(form.waitSeconds), style = MaterialTheme.typography.bodyMedium)
    if (form.alert == AccountAlert.IDENTITY_CONFLICT) {
        SecondaryButton(AccountText.SIGN_IN_WITH_PASSWORD, form.progress == null) { accounts.goTo(AccountPage.SIGN_IN) }
    }
    progress?.let { AccountProgressNote(it) }
}

// ---- The pages of the signed-in account ----

@Composable
private fun Block(block: PageBlock, form: AccountForm, accounts: AccountController, focus: PageFocus, isFirst: Boolean) {
    val start = if (isFirst) Modifier.focusRequester(focus.start).focusable() else Modifier
    when (block) {
        is PageBlock.Heading -> Heading(block.text, start)
        is PageBlock.Body -> Body(block.text, start)
        is PageBlock.Owner -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                PlannerIcons.Profile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(block.text, style = MaterialTheme.typography.bodyLarge, modifier = start.padding(start = 8.dp))
        }
        is PageBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            block.lines.forEach { line ->
                Row {
                    Text("\u2022", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(20.dp).clearAndSetSemantics {})
                    Body(line)
                }
            }
        }
        is PageBlock.Section -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(block.title, start)
            Body(block.text)
            block.action?.let { SecondaryButton(it.label, it.isEnabled, Modifier.focusRequester(focus.asked), it.onClick) }
        }
        is PageBlock.Rows -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { block.rows.forEach { PageRow(it) } }
        PageBlock.PasswordField -> {
            val label = if (form.page == AccountPage.CHANGE_PASSWORD) AccountText.CURRENT_PASSWORD else AccountText.PASSWORD
            PasswordField(label, form, focus.fields.getValue(AccountField.PASSWORD), accounts)
        }
        PageBlock.NewPasswordField ->
            PasswordField(AccountText.NEW_PASSWORD, form, focus.fields.getValue(AccountField.NEW_PASSWORD), accounts, AccountField.NEW_PASSWORD)
        PageBlock.CodeField -> CodeField(form, focus.fields.getValue(AccountField.CODE), accounts, isLast = true)
        is PageBlock.Links -> PageLinks { block.links.forEach { PageLink(it.label, it.isEnabled, it.onClick) } }
        is PageBlock.BeforeDeletion -> BeforeDeletion(block)
    }
}

/** A row that opens another page, as on Profile. */
@Composable
private fun PageRow(action: PageAction) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = action.onClick,
        enabled = action.isEnabled,
        shape = RoundedCornerShape(12.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Button },
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                action.label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = if (action.style == PageAction.Style.DANGER) scheme.error else scheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BeforeDeletion(block: PageBlock.BeforeDeletion) = Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.fillMaxWidth(),
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(AccountText.BEFORE_YOU_DELETE)
        block.text?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        block.lost?.let { WaitingCounts(it) }
        if (block.isSyncing) AccountProgressNote(AccountText.progress(AccountProgress.SYNCING))
        block.problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            block.actions.forEach { PageButton(it) }
        }
        block.export?.let { ExportNote(it) }
    }
}

/** What would be lost, each read as one line: both counts, zeros included, and the editor's draft if there is one. */
@Composable
internal fun WaitingCounts(waiting: WaitingChanges) = CountRows(AccountText.counts(waiting))

/** [counts] below each other, each read as one line. */
@Composable
internal fun CountRows(counts: List<Pair<String, Int>>) = Column {
    counts.forEach { (label, count) ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Text(count.toString(), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** How the export went, under the button that started it. Shows nothing before the first one. */
@Composable
internal fun ExportNote(phase: BackupPhase) {
    val text = AccountText.export(phase) ?: return
    when (phase) {
        BackupPhase.Exporting -> AccountProgressNote(text)
        is BackupPhase.ExportSaved -> AccountNote(text, isError = false, isSuccess = true)
        else -> {
            val focus = remember { FocusRequester() }
            LaunchedEffect(phase) {
                withFrameNanos { }
                runCatching { focus.requestFocus() }
            }
            val isCancelled = phase == BackupPhase.ExportFailed(ExportFailure.Cancelled)
            AccountNote(text, isError = !isCancelled, modifier = Modifier.focusRequester(focus).focusable())
        }
    }
}

// ---- The sign-in pages ----

@Composable
private fun SignInContent(form: AccountForm, status: AccountStatus, accounts: AccountController, focus: PageFocus) {
    val idle = form.progress == null
    val fields = focus.fields
    val isKnown = AccountText.isKnown(status)

    @Composable
    fun link(text: String, enabled: Boolean = idle, onClick: () -> Unit) = PageLink(text, enabled, onClick)

    @Composable
    fun email() = EmailField(form, fields.getValue(AccountField.EMAIL), accounts, isLast = form.page == AccountPage.FORGOT)

    @Composable
    fun code() = CodeField(form, fields.getValue(AccountField.CODE), accounts, isLast = form.page == AccountPage.CODE)

    @Composable
    fun password(label: String) = PasswordField(label, form, fields.getValue(AccountField.PASSWORD), accounts)

    when (form.page) {
        AccountPage.WELCOME -> {
            Heading(if (isKnown) AccountText.SIGN_IN_AGAIN else AccountText.WELCOME, Modifier.focusRequester(focus.start).focusable())
            Body(AccountText.welcomeBody(status, isPlannerOpen = accounts.gate == PlannerGate.OPEN))
            SignInChoices(form, canRegister = !isKnown, accounts) { it() }
        }
        AccountPage.REGISTER -> {
            Body(AccountText.REGISTER_BODY)
            email()
            password(AccountText.PASSWORD)
            link(AccountText.HAVE_ACCOUNT) { accounts.goTo(AccountPage.SIGN_IN) }
        }
        AccountPage.CODE -> {
            Body(if (form.isGoogleCode) AccountText.GOOGLE_CODE_BODY else AccountText.codeSent(form.email))
            code()
            Small(if (form.isGoogleCode) AccountText.GOOGLE_CODE_HELP else AccountText.CODE_HELP)
            PageLinks {
                link(AccountText.REQUEST_NEW_CODE, form.canSend, accounts::requestNewCode)
                if (form.isGoogleCode) {
                    if (form.hasEarlierCode) link(AccountText.USE_EARLIER_CODE, onClick = accounts::useEarlierCode)
                    if (form.usesEarlierCode) link(AccountText.USE_NEWEST_CODE, onClick = accounts::useNewestCode)
                } else {
                    link(AccountText.CHANGE_EMAIL) { accounts.goTo(AccountPage.REGISTER) }
                    link(AccountText.SIGN_IN) { accounts.goTo(AccountPage.SIGN_IN) }
                }
            }
        }
        AccountPage.SIGN_IN -> {
            email()
            password(AccountText.PASSWORD)
            PageLinks {
                link(AccountText.FORGOT) { accounts.goTo(AccountPage.FORGOT) }
                if (!isKnown) link(AccountText.CREATE_ACCOUNT) { accounts.goTo(AccountPage.REGISTER) }
            }
        }
        AccountPage.FORGOT -> {
            Body(AccountText.FORGOT_BODY)
            email()
        }
        AccountPage.NEW_PASSWORD -> {
            Body(AccountText.resetCodeSent(form.email))
            code()
            password(AccountText.NEW_PASSWORD)
            Small(AccountText.NEW_PASSWORD_HELP)
            PageLinks {
                link(AccountText.REQUEST_NEW_CODE, form.canSend, accounts::requestNewCode)
                link(AccountText.CHANGE_EMAIL) { accounts.goTo(AccountPage.FORGOT) }
            }
        }
        AccountPage.DELETION, AccountPage.ACCOUNT, AccountPage.METHODS, AccountPage.ADD_GOOGLE, AccountPage.CHANGE_PASSWORD,
        AccountPage.DEVICES, AccountPage.DELETE, AccountPage.DELETE_PROOF, AccountPage.DELETED,
        -> Unit
    }
}

/** The ways to sign in on the first page. [act] runs what a tap asks for. */
@Composable
internal fun SignInChoices(form: AccountForm, canRegister: Boolean, accounts: AccountController, act: (() -> Unit) -> Unit) {
    val idle = form.progress == null
    Button(
        onClick = { act(accounts::continueWithGoogle) },
        enabled = form.canSend,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(AccountText.CONTINUE_WITH_GOOGLE, textAlign = TextAlign.Center) }
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f))
        Text(AccountText.OR, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f))
    }
    if (canRegister) SecondaryButton(AccountText.CREATE_WITH_EMAIL, idle) { act { accounts.goTo(AccountPage.REGISTER) } }
    SecondaryButton(AccountText.SIGN_IN_WITH_EMAIL, idle) { act { accounts.goTo(AccountPage.SIGN_IN) } }
}

// ---- Shared parts ----

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    modifier = modifier.semantics { heading() },
)

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    modifier = modifier.semantics { heading() },
)

@Composable
internal fun Body(text: String, modifier: Modifier = Modifier) = Text(text, style = MaterialTheme.typography.bodyLarge, modifier = modifier)

@Composable
private fun Small(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageLinks(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun PageLink(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(text) }
}

/** A filled or outlined button as wide as its label. */
@Composable
internal fun PageButton(action: PageAction, modifier: Modifier = Modifier) {
    @Suppress("NAME_SHADOWING")
    val modifier = action.tag?.let { modifier.testTag(it) } ?: modifier
    val label: @Composable () -> Unit = { Text(action.label, textAlign = TextAlign.Center) }
    if (action.style == PageAction.Style.PRIMARY) {
        Button(action.onClick, modifier.heightIn(min = 48.dp), action.isEnabled) { label() }
    } else {
        val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        OutlinedButton(action.onClick, modifier.heightIn(min = 48.dp), action.isEnabled, border = border) { label() }
    }
}

@Composable
private fun SecondaryButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
private fun EmailField(form: AccountForm, focus: FocusRequester, accounts: AccountController, isLast: Boolean) = AccountTextField(
    field = AccountField.EMAIL,
    label = AccountText.EMAIL,
    value = form.email,
    onValueChange = accounts::setEmail,
    form = form,
    accounts = accounts,
    keyboard = KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Email,
        imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
    ),
    modifier = Modifier.focusRequester(focus).semantics { contentType = ContentType.EmailAddress },
)

/** The one code field: digits only, never sent by itself, because the server counts wrong codes. */
@Composable
private fun CodeField(form: AccountForm, focus: FocusRequester, accounts: AccountController, isLast: Boolean) = AccountTextField(
    field = AccountField.CODE,
    label = if (form.usesEarlierCode) AccountText.EARLIER_CODE else AccountText.CODE,
    value = form.code,
    onValueChange = accounts::setCode,
    form = form,
    accounts = accounts,
    keyboard = KeyboardOptions(
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Number,
        imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
    ),
    modifier = Modifier.focusRequester(focus),
)

/** A password with the platform's password semantics, autofill and keyboard. It starts hidden, also after a rotation. */
@Composable
private fun PasswordField(
    label: String,
    form: AccountForm,
    focus: FocusRequester,
    accounts: AccountController,
    field: AccountField = AccountField.PASSWORD,
) {
    var isShown by remember(form.page) { mutableStateOf(false) }
    val isNew = field == AccountField.NEW_PASSWORD || form.page == AccountPage.REGISTER || form.page == AccountPage.CODE ||
        form.page == AccountPage.NEW_PASSWORD
    val isLast = field == AccountField.NEW_PASSWORD || form.page != AccountPage.CHANGE_PASSWORD
    AccountTextField(
        field = field,
        label = label,
        value = if (field == AccountField.NEW_PASSWORD) form.newPassword else form.password,
        onValueChange = if (field == AccountField.NEW_PASSWORD) accounts::setNewPassword else accounts::setPassword,
        form = form,
        accounts = accounts,
        help = AccountText.PASSWORD_HELP.takeIf { isNew },
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (isLast) ImeAction.Done else ImeAction.Next),
        transformation = if (isShown) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = {
            IconToggleButton(checked = isShown, onCheckedChange = { isShown = it }, enabled = form.progress == null) {
                Icon(
                    if (isShown) PlannerIcons.VisibilityOff else PlannerIcons.Visibility,
                    contentDescription = AccountText.SHOW_PASSWORD,
                )
            }
        },
        modifier = Modifier.focusRequester(focus)
            .semantics { contentType = if (isNew) ContentType.NewPassword else ContentType.Password },
    )
}

/** A field with its error, and optional [help], as text under it. The keyboard's Done is the page's action. */
@Composable
private fun AccountTextField(
    field: AccountField,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    form: AccountForm,
    accounts: AccountController,
    keyboard: KeyboardOptions,
    modifier: Modifier,
    help: String? = null,
    transformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val wrong = form.errors[field]?.let { AccountText.fieldError(it, form.page) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = form.progress == null,
        isError = wrong != null,
        visualTransformation = transformation,
        trailingIcon = trailing,
        supportingText = if (help == null && wrong == null) null else {
            {
                Column {
                    if (help != null) Text(help)
                    if (wrong != null) Text(wrong)
                }
            }
        },
        keyboardOptions = keyboard,
        keyboardActions = KeyboardActions(onDone = { accounts.submit() }),
        // Losing focus is not told: a screen that is taken down for a rotation loses it too.
        modifier = modifier.onFocusChanged { if (it.isFocused) accounts.onFocused(field) }
            .fillMaxWidth().semantics { if (wrong != null) error(wrong) },
    )
}

/**
 * What happened, announced politely, with an icon so that color is not the only difference. [modifier] is for its text,
 * so that focus put there reads it.
 */
@Composable
internal fun AccountNote(text: String, isError: Boolean, isSuccess: Boolean = false, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    StatusSurface(error = isError) {
        Icon(
            if (isError) PlannerIcons.ErrorOutline else if (isSuccess) PlannerIcons.Check else PlannerIcons.InfoOutline,
            contentDescription = null,
            tint = if (isError) scheme.error else scheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun AccountProgressNote(text: String) {
    StatusSurface(error = false) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

/** A page's [actions] above the navigation bar or the keyboard: a single one is as wide as the page, and more wrap when they are long. [isCompact]: without its vertical padding. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PageFooter(actions: List<PageAction>, isCompact: Boolean = false) {
    if (actions.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.surface) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (isCompact) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { actions.forEach { PageButton(it, if (actions.size == 1) Modifier.fillMaxWidth() else Modifier) } }
    }
}

/** The plum header without Back, behind the status bar, whose icons are always light. Its title starts where the content does. */
@Composable
internal fun PageHeader(
    title: String?,
    insets: WindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
) {
    val colors = LocalDayflowColors.current
    Surface(color = colors.header, contentColor = colors.onHeader) {
        Text(
            title.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .wrapContentHeight()
                .padding(horizontal = 16.dp),
        )
    }
}
