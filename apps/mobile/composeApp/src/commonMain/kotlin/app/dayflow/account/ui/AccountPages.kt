package app.dayflow.account.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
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
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.backup.ui.StatusSurface
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.rememberIs24HourFormat
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The open account page (V3-14, dev only), as designed in the prototype: the compact plum top bar, one scrolling column
 * with what happened first, and one filled action pinned above the navigation bar or the keyboard. What was typed lives in
 * [accounts], so a rotation keeps it; nothing here is saveable state, which would write a password to disk.
 */
@Composable
internal fun AccountPages(accounts: AccountController, snackbarHostState: SnackbarHostState, backHandler: PlatformBackHandler) {
    val state = accounts.uiState
    val form = state.form ?: return
    backHandler(true, accounts::back)
    val scroll = rememberScrollState()
    // What happened is at the top: show it when it changes.
    LaunchedEffect(form.page, form.alert, form.info, state.notice) {
        if (form.alert != null || form.info != null || state.notice != null) scroll.animateScrollTo(0)
    }
    Scaffold(
        topBar = {
            CompactTopBar(
                title = AccountText.title(form.page),
                enabled = true,
                onBack = accounts::back,
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        bottomBar = {
            AccountText.action(form)?.let { label ->
                AccountAction(label, form.canSend) { if (form.page == AccountPage.DELETION) accounts.back() else accounts.submit() }
            }
        },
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
        ) {
            if (form.page == AccountPage.WELCOME || form.page == AccountPage.SIGN_IN) {
                state.notice?.let { AccountNote(AccountText.noticeOnPage(it), isError = true) }
            }
            form.alert?.let { Alert(it, form, accounts) }
            form.info?.let { AccountNote(AccountText.info(it), isError = false, isSuccess = it == AccountInfo.PASSWORD_CHANGED) }
            form.progress?.let { AccountProgressNote(AccountText.progress(it)) }
            PageContent(form, state.status, accounts)
        }
    }
}

@Composable
private fun Alert(alert: AccountAlert, form: AccountForm, accounts: AccountController) {
    val isTimed = form.waitSeconds > 0
    AccountNote(AccountText.alert(alert, isTimed), isError = true)
    // Outside the live region, or every second would be spoken.
    if (isTimed) Text(AccountText.retryIn(form.waitSeconds), style = MaterialTheme.typography.bodyMedium)
    if (alert == AccountAlert.IDENTITY_CONFLICT) {
        SecondaryButton(AccountText.SIGN_IN_WITH_PASSWORD, form.progress == null) { accounts.goTo(AccountPage.SIGN_IN) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.PageContent(form: AccountForm, status: AccountStatus, accounts: AccountController) {
    val idle = form.progress == null
    val fields = remember { AccountField.entries.associateWith { FocusRequester() } }
    LaunchedEffect(form.page, form.focus) {
        val field = form.focus ?: return@LaunchedEffect
        delay(1)
        runCatching { fields.getValue(field).requestFocus() }
        accounts.acknowledgeFocus()
    }

    @Composable
    fun link(text: String, enabled: Boolean = idle, onClick: () -> Unit) {
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(text) }
    }

    @Composable
    fun email() = EmailField(form, fields.getValue(AccountField.EMAIL), accounts, isLast = form.page == AccountPage.FORGOT)

    @Composable
    fun code() = CodeField(form, fields.getValue(AccountField.CODE), accounts, isLast = form.page == AccountPage.CODE)

    @Composable
    fun password(label: String) = PasswordField(label, form, fields.getValue(AccountField.PASSWORD), accounts)

    when (form.page) {
        AccountPage.WELCOME -> {
            val ended = status as? AccountStatus.Ended
            Heading(if (ended != null) AccountText.SIGN_IN_AGAIN else AccountText.WELCOME)
            Body(if (ended != null) AccountText.welcomeAgain(ended.email) else AccountText.WELCOME_BODY)
            Button(
                onClick = accounts::continueWithGoogle,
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
            if (ended == null) SecondaryButton(AccountText.CREATE_WITH_EMAIL, idle) { accounts.goTo(AccountPage.REGISTER) }
            SecondaryButton(AccountText.SIGN_IN_WITH_EMAIL, idle) { accounts.goTo(AccountPage.SIGN_IN) }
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                link(AccountText.FORGOT) { accounts.goTo(AccountPage.FORGOT) }
                if (status !is AccountStatus.Ended) link(AccountText.CREATE_ACCOUNT) { accounts.goTo(AccountPage.REGISTER) }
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                link(AccountText.REQUEST_NEW_CODE, form.canSend, accounts::requestNewCode)
                link(AccountText.CHANGE_EMAIL) { accounts.goTo(AccountPage.FORGOT) }
            }
        }
        AccountPage.DELETION -> {
            Heading(AccountText.DELETION_SCHEDULED)
            form.purgeAt?.let { Body(deletedOn(it)) }
            Body(AccountText.DELETION_NOT_SIGNED_IN)
            Body(AccountText.DELETION_CANNOT_CANCEL)
        }
    }
}

@Composable
private fun deletedOn(purgeAt: Instant): String {
    val local = purgeAt.toLocalDateTime(TimeZone.currentSystemDefault())
    val dates = LocalTaskDateFormat.current
    return AccountText.deletedOn(dates.fullDate(local.date), dates.time(local.time, rememberIs24HourFormat()))
}

@Composable
private fun Heading(text: String) = Text(
    text,
    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    modifier = Modifier.semantics { heading() },
)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

@Composable
private fun Small(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SecondaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
private fun EmailField(form: AccountForm, focus: FocusRequester, accounts: AccountController, isLast: Boolean) = AccountTextField(
    field = AccountField.EMAIL,
    label = AccountText.EMAIL,
    value = form.email,
    onValueChange = accounts::setEmail,
    form = form,
    onDone = accounts::submit,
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
    onDone = accounts::submit,
    keyboard = KeyboardOptions(
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Number,
        imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
    ),
    modifier = Modifier.focusRequester(focus),
)

/** A password with the platform's password semantics, autofill and keyboard. It starts hidden, also after a rotation. */
@Composable
private fun PasswordField(label: String, form: AccountForm, focus: FocusRequester, accounts: AccountController) {
    var isShown by remember(form.page) { mutableStateOf(false) }
    val isNew = form.page != AccountPage.SIGN_IN
    AccountTextField(
        field = AccountField.PASSWORD,
        label = label,
        value = form.password,
        onValueChange = accounts::setPassword,
        form = form,
        onDone = accounts::submit,
        help = AccountText.PASSWORD_HELP.takeIf { isNew },
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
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
    onDone: () -> Unit,
    keyboard: KeyboardOptions,
    modifier: Modifier,
    help: String? = null,
    transformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val wrong = form.errors[field]?.let(AccountText::fieldError)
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
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.fillMaxWidth().semantics { if (wrong != null) error(wrong) },
    )
}

/** What happened, announced politely, with an icon so that color is not the only difference. */
@Composable
internal fun AccountNote(text: String, isError: Boolean, isSuccess: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    StatusSurface(error = isError) {
        Icon(
            if (isError) PlannerIcons.ErrorOutline else if (isSuccess) PlannerIcons.Check else PlannerIcons.InfoOutline,
            contentDescription = null,
            tint = if (isError) scheme.error else scheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun AccountProgressNote(text: String) {
    StatusSurface(error = false) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

/** The page's one filled action, above the navigation bar or the keyboard. */
@Composable
private fun AccountAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .heightIn(min = 48.dp),
        ) { Text(label, textAlign = TextAlign.Center) }
    }
}
