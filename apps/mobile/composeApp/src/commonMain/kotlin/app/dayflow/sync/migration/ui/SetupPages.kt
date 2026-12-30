package app.dayflow.sync.migration.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.account.ui.AccountNote
import app.dayflow.account.ui.AccountProgressNote
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.Body
import app.dayflow.account.ui.CountRows
import app.dayflow.account.ui.ExportNote
import app.dayflow.account.ui.Heading
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.PageButton
import app.dayflow.account.ui.PageFooter
import app.dayflow.backup.BackupCounts
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.StatusBarStrip
import app.dayflow.planner.rememberIsShort
import app.dayflow.sync.migration.ChoiceReason
import app.dayflow.sync.migration.MigrationChoice

/** One answer to "Your account already has data". */
internal class SetupOption(val title: String, val text: String, val action: PageAction)

/** A page of the set-up, everything but its looks. */
internal class ShownSetup(
    val heading: String,
    val info: String? = null,
    val lines: List<String> = emptyList(),
    val counts: BackupCounts? = null,
    val afterCounts: String? = null,
    val options: List<SetupOption> = emptyList(),
    val progress: String? = null,
    val problem: String? = null,
    val export: BackupPhase? = null,
    val footer: List<PageAction> = emptyList(),
)

/** What the open page of [setup] shows for the account of [email]; null without one. */
internal fun setupPageOf(setup: SetupViewModel, email: String?): ShownSetup? {
    val state = setup.uiState
    val isIdle = !state.isWorking
    fun secondary(label: String, isEnabled: Boolean = isIdle, onClick: () -> Unit) =
        PageAction(label, isEnabled, onClick = onClick).tagged(SetupTestTags.SECONDARY)
    fun primary(label: String, isEnabled: Boolean = isIdle, onClick: () -> Unit) =
        PageAction(label, isEnabled, PageAction.Style.PRIMARY, onClick).tagged(SetupTestTags.PRIMARY)
    val problem = state.problem?.let(SetupText::problem)
    val preparing = SetupText.PREPARING.takeIf { state.isWorking }
    return when (val page = state.page) {
        null -> null
        SetupPage.Checking -> ShownSetup(SetupText.CHECKING, progress = SetupText.LOOKING)
        SetupPage.Offline, SetupPage.Failed -> ShownSetup(
            if (page == SetupPage.Offline) SetupText.OFFLINE else SetupText.FAILED,
            lines = listOf(if (page == SetupPage.Offline) SetupText.OFFLINE_BODY else SetupText.FAILED_BODY, SetupText.NOTHING_CHANGED),
            footer = listOf(secondary(SetupText.NOT_NOW, onClick = setup::close), primary(SetupText.TRY_AGAIN, onClick = setup::open)),
        )
        is SetupPage.Own -> ShownSetup(
            SetupText.uploadTo(email),
            lines = listOf(SetupText.OWN_BODY),
            counts = page.counts,
            afterCounts = SetupText.KEEP_PLANNING,
            progress = preparing,
            problem = problem,
            footer = listOf(
                secondary(SetupText.NOT_NOW, onClick = setup::close),
                if (state.problem == null) primary(SetupText.CONTINUE) { setup.confirm(MigrationChoice.UPLOAD) }
                else primary(SetupText.TRY_AGAIN, onClick = setup::open),
            ),
        )
        is SetupPage.Choice -> {
            val isEmpty = page.reason == ChoiceReason.ACCOUNT_EMPTY
            fun option(title: String, text: String, tag: String, choice: MigrationChoice) =
                SetupOption(title, text, PageAction(SetupText.CHOOSE, isIdle) { setup.confirm(choice) }.tagged(tag))
            ShownSetup(
                if (isEmpty) SetupText.WHAT_NOW else SetupText.HAS_DATA,
                info = SetupText.info(page.reason),
                lines = listOf(if (isEmpty) SetupText.isEmpty(email) else SetupText.hasData(email)),
                options = listOfNotNull(
                    option(SetupText.USE_ACCOUNT, SetupText.USE_ACCOUNT_BODY, SetupTestTags.USE_ACCOUNT, MigrationChoice.ACCOUNT).takeUnless { isEmpty },
                    option(
                        SetupText.ADD_DEVICE, SetupText.ADD_DEVICE_BODY, SetupTestTags.ADD_DEVICE,
                        if (isEmpty) MigrationChoice.UPLOAD else MigrationChoice.MERGE,
                    ),
                ),
                progress = preparing.takeIf { page.reason == null },
                problem = problem,
                footer = listOf(
                    if (page.reason == null) secondary(SetupText.NOT_NOW, onClick = setup::close)
                    else secondary(SetupText.CANCEL, onClick = setup::cancel),
                ),
            )
        }
        is SetupPage.Export -> {
            val isExporting = state.export == BackupPhase.Exporting
            ShownSetup(
                SetupText.EXPORT_TITLE,
                lines = listOf(if (page.isRenewed) SetupText.FRESH_EXPORT_BODY else SetupText.EXPORT_BODY, SetupText.NOT_ENCRYPTED),
                export = state.export,
                footer = listOf(
                    if (page.isRenewed) secondary(SetupText.CANCEL, isIdle && !isExporting, setup::cancel)
                    else secondary(SetupText.SKIP, isIdle && !isExporting, setup::askToSkip),
                    if (isExporting) primary(AccountText.CANCEL_EXPORT, onClick = setup::cancelExport)
                    else primary(SetupText.EXPORT, onClick = setup::export),
                ),
            )
        }
    }
}

/** The lines of "Skip the backup?". */
internal fun skipLines(page: SetupPage?): List<String> = listOfNotNull(
    SetupText.SKIP_BODY, SetupText.SKIP_REPLACES.takeIf { (page as? SetupPage.Export)?.replaces == true }, SetupText.SKIP_KEEPS_COPY,
)

/** The open page of "Set up sync" (V3-17, dev only), built like the account pages. */
@Composable
internal fun SetupPages(setup: SetupViewModel, email: String?, snackbarHostState: SnackbarHostState, backHandler: PlatformBackHandler) {
    val shown = setupPageOf(setup, email) ?: return
    backHandler(true, setup::close)
    val scroll = rememberScrollState()
    val start = remember { FocusRequester() }
    LaunchedEffect(shown.heading, shown.problem) {
        withFrameNanos { }
        runCatching { start.requestFocus() }
        if (shown.problem != null) scroll.animateScrollTo(0)
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag(SetupTestTags.PAGE)) {
        val isShort by rememberIsShort(maxHeight)
        @Composable
        fun bar(sides: WindowInsetsSides) =
            CompactTopBar(SetupText.TITLE, enabled = true, onBack = setup::close, insets = WindowInsets.safeDrawing.only(sides))
        Scaffold(
            topBar = { if (isShort) StatusBarStrip() else bar(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) },
            bottomBar = { PageFooter(shown.footer, isCompact = isShort) },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            Column(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).verticalScroll(scroll)) {
                if (isShort) bar(WindowInsetsSides.Horizontal)
                Column(
                    Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = ListMaxContentWidth).fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    shown.problem?.let { AccountNote(it, isError = true) }
                    shown.info?.let { AccountNote(it, isError = false) }
                    Heading(shown.heading, Modifier.focusRequester(start).focusable())
                    shown.lines.forEach { Body(it) }
                    shown.counts?.let { CountRows(SetupText.counts(it)) }
                    shown.afterCounts?.let { Body(it) }
                    shown.options.forEach { OptionCard(it) }
                    shown.progress?.let { AccountProgressNote(it) }
                    shown.export?.let { ExportNote(it) }
                }
            }
        }
    }
    if (setup.uiState.isAskingToSkip) {
        AlertDialog(
            onDismissRequest = setup::dismissSkip,
            title = { Text(SetupText.SKIP_TITLE) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { skipLines(setup.uiState.page).forEach { Text(it) } } },
            confirmButton = { Button(setup::skip, Modifier.testTag(SetupTestTags.SKIP_CONFIRM)) { Text(SetupText.SKIP) } },
            dismissButton = { TextButton(setup::dismissSkip) { Text(SetupText.CANCEL) } },
        )
    }
}

@Composable
private fun OptionCard(option: SetupOption) = Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.fillMaxWidth(),
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            option.title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.semantics { heading() },
        )
        Text(option.text, style = MaterialTheme.typography.bodyMedium)
        // Two buttons have the same label, so each also says what it chooses.
        PageButton(option.action, Modifier.semantics { contentDescription = "${option.action.label}: ${option.title}" })
    }
}
