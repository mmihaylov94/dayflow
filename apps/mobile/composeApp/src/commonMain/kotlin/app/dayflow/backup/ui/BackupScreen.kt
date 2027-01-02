package app.dayflow.backup.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.ScrollingDialog
import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ReminderSync
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.reminder.NotificationAccess
import app.dayflow.reminder.ReminderAccessController
import app.dayflow.sync.restore.ui.RestoreTestTags
import app.dayflow.sync.restore.ui.RestoreText
import app.dayflow.theme.LocalDayflowColors
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

private val CardShape = RoundedCornerShape(16.dp)
private val StatusShape = RoundedCornerShape(12.dp)

/** Test tags for the Backup screen's controls. */
object BackupTestTags {
    const val EXPORT = "backup_export"
    const val RESTORE = "backup_restore"
    const val PRIMARY = "backup_primary_action"
    const val CANCEL = "backup_cancel"
    const val SAVED_COPY = "backup_saved_copy"
}

/** The Backup screen's callbacks (see [BackupViewModel]). */
class BackupScreenActions(
    val onShown: () -> Unit,
    val onBack: () -> Unit,
    val onExport: () -> Unit,
    val onChooseFile: () -> Unit,
    val onRequestReplace: () -> Unit,
    val onDismissConfirmation: () -> Unit,
    val onConfirmReplace: () -> Unit,
    val onRetryRestore: () -> Unit,
    val onCancel: () -> Unit,
    val onDone: () -> Unit,
    val onExportSavedCopy: () -> Unit = {},
    val onConfirmAccountRestore: () -> Unit = {},
)

/**
 * Profile → Backup and restore (v2 section 5), from the prototype's `backupPage()`: the compact plum top bar with Back
 * and "Backup and restore", then the page for [state]'s phase, with the step's actions pinned at the bottom. Back is
 * disabled while restoring (the toolbar arrow greys out; system Back does nothing). Progress text is a polite live
 * region and every target is at least 48 dp. [access] drives the Restored notification notice live, so allowing
 * notifications removes its line. Dates use the locale formatter ([LocalTaskDateFormat]) in [timeZone]. [savedCopy] is how
 * the export of the copy goes that Dayflow made before the device joined an account; null: there is none.
 * [status] is what there is to know about the account's data, above everything else: first the restore into the account while
 * one [isRestoring], then the results. [isBound]: a restore is one into the account.
 * [isExportRunning]: also an export that this page no longer shows.
 */
@Composable
fun BackupScreen(
    state: BackupUiState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    access: ReminderAccessController,
    timeZone: TimeZone,
    actions: BackupScreenActions,
    savedCopy: BackupPhase? = null,
    status: @Composable ColumnScope.() -> Unit = {},
    isRestoring: Boolean = false,
    isBound: Boolean = false,
    isExportRunning: Boolean = false,
) {
    LaunchedEffect(Unit) { actions.onShown() }
    backHandler(true, actions.onBack)
    val phase = state.phase
    val scroll = rememberScrollState()
    // The page goes on where the steps of the restore were, but what comes now is at its top.
    LaunchedEffect(isRestoring) { if (isRestoring) scroll.scrollTo(0) }
    Scaffold(
        containerColor = LocalDayflowColors.current.header,
        topBar = {
            CompactTopBar(
                title = BackupText.TITLE,
                enabled = state.isBackEnabled,
                onBack = actions.onBack,
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        bottomBar = { BackupFooter(phase, actions) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding()),
        ) {
            val sides = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .windowInsetsPadding(sides),
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(scroll)
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .widthIn(max = ListMaxContentWidth)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (phase) {
                        BackupPhase.Idle, BackupPhase.Exporting, is BackupPhase.ExportSaved, is BackupPhase.ExportFailed ->
                            BackupPage(state, actions, savedCopy, status, isRestoring, isBound)
                        BackupPhase.Preparing -> StatusRow(RestoreText.PREPARING, RestoreText.PREPARING_BODY, takeFocus = true)
                        is BackupPhase.NotNow -> {
                            StepHeading(RestoreText.NOT_NOW, focusKey = phase)
                            Text(phase.reason, style = MaterialTheme.typography.bodyLarge)
                            Text(BackupText.NOTHING_CHANGED, style = MaterialTheme.typography.bodyLarge)
                        }
                        is BackupPhase.AccountPreview -> AccountPreviewPage(phase, timeZone)
                        BackupPhase.Validating -> StatusRow(BackupText.VALIDATING, body = null, takeFocus = true)
                        is BackupPhase.Invalid -> {
                            StepHeading(BackupText.INVALID_TITLE, focusKey = phase)
                            Text(BackupText.problem(phase.problem), style = MaterialTheme.typography.bodyLarge)
                            BackupText.problemDetail(phase.problem)?.let { MutedText(it) }
                            Text(BackupText.NOTHING_CHANGED, style = MaterialTheme.typography.bodyLarge)
                        }
                        is BackupPhase.Preview -> PreviewPage(phase, timeZone)
                        BackupPhase.Restoring -> StatusRow(BackupText.RESTORING, BackupText.RESTORING_BODY, takeFocus = true)
                        is BackupPhase.Restored -> RestoredPage(phase, access, timeZone)
                        is BackupPhase.RestoreFailed -> {
                            StepHeading(BackupText.RESTORE_FAILED_TITLE, focusKey = phase.restoreId)
                            Text(BackupText.RESTORE_FAILED_BODY, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
    if (phase is BackupPhase.AccountPreview && phase.isConfirming) AccountRestoreDialog(phase, isExportRunning, actions)
    if (phase is BackupPhase.Preview && phase.isConfirming) {
        AlertDialog(
            onDismissRequest = actions.onDismissConfirmation,
            title = { Text(BackupText.CONFIRM_TITLE) },
            text = {
                Text(BackupText.confirmBody(phase.loaded.currentCounts, shortDate(phase.loaded.summary.metadata.createdAt, timeZone)))
            },
            confirmButton = { Button(onClick = actions.onConfirmReplace) { Text(BackupText.CONFIRM_ACTION) } },
            dismissButton = { TextButton(onClick = actions.onDismissConfirmation) { Text(BackupText.CANCEL) } },
        )
    }
}

/** Idle, exporting and the export results: the [status], the sensitivity card, then Export and Restore. */
@Composable
private fun ColumnScope.BackupPage(
    state: BackupUiState,
    actions: BackupScreenActions,
    savedCopy: BackupPhase?,
    status: @Composable ColumnScope.() -> Unit,
    isRestoring: Boolean,
    isBound: Boolean,
) {
    val phase = state.phase
    val canStart = state.canStart
    status()
    InfoCard(BackupText.PRIVACY_TITLE) {
        Text(BackupText.PRIVACY_BODY, style = MaterialTheme.typography.bodyMedium)
        Text(BackupText.PERMISSIONS_NOT_INCLUDED, style = MaterialTheme.typography.bodyMedium)
    }
    Section(BackupText.EXPORT_HEADING, BackupText.EXPORT_BODY) {
        Button(
            onClick = actions.onExport,
            enabled = canStart,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BackupTestTags.EXPORT),
        ) { Text(BackupText.EXPORT_ACTION, textAlign = TextAlign.Center) }
        when (phase) {
            BackupPhase.Exporting -> StatusRow(BackupText.EXPORTING, body = null)
            is BackupPhase.ExportSaved -> ExportSaved(phase.counts)
            is BackupPhase.ExportFailed -> ExportFailed(phase, onRetry = actions.onExport)
            else -> Unit
        }
    }
    if (savedCopy != null) {
        Section(BackupText.SAVED_COPY_HEADING, BackupText.SAVED_COPY_BODY) {
            OutlinedButton(
                onClick = actions.onExportSavedCopy,
                enabled = canStart && savedCopy != BackupPhase.Exporting,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BackupTestTags.SAVED_COPY),
            ) { Text(BackupText.SAVED_COPY_ACTION, textAlign = TextAlign.Center) }
            when (savedCopy) {
                BackupPhase.Exporting -> StatusRow(BackupText.EXPORTING, body = null)
                is BackupPhase.ExportSaved -> ExportSaved(savedCopy.counts)
                is BackupPhase.ExportFailed -> ExportFailed(savedCopy, onRetry = actions.onExportSavedCopy)
                else -> Unit
            }
        }
    }
    Section(BackupText.RESTORE_HEADING, if (isBound) RestoreText.SECTION else BackupText.RESTORE_BODY) {
        OutlinedButton(
            onClick = actions.onChooseFile,
            enabled = canStart && !isRestoring,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BackupTestTags.RESTORE),
        ) { Text(BackupText.RESTORE_ACTION, textAlign = TextAlign.Center) }
    }
}

/** The checked copy, and that it replaces the whole account and not only this device. */
@Composable
private fun AccountPreviewPage(phase: BackupPhase.AccountPreview, timeZone: TimeZone) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BackupContents(phase.ready.summary, phase.ready.id, timeZone)
        WarningCard(RestoreText.REPLACES_TITLE) {
            Text(RestoreText.replaces(phase.ready.email), style = MaterialTheme.typography.bodyMedium)
            Text(RestoreText.REPLACES_HERE, style = MaterialTheme.typography.bodyMedium)
        }
        if (phase.isStarting) StatusRow(RestoreText.STARTING, body = null, takeFocus = true)
        phase.problem?.let(RestoreText::problem)?.let { problem ->
            val focus = remember { FocusRequester() }
            LaunchedEffect(phase) { runCatching { focus.requestFocus() } }
            StatusSurface(error = true) { Text(problem, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.focusRequester(focus).focusable()) }
        }
    }
}

/** The last question before the account is replaced, with the way to keep what would go. */
@Composable
private fun AccountRestoreDialog(phase: BackupPhase.AccountPreview, isExportRunning: Boolean, actions: BackupScreenActions) {
    // One that was started before this preview may still run. The next one and the restore wait for it.
    val export = if (isExportRunning) BackupPhase.Exporting else phase.export
    val isExporting = export == BackupPhase.Exporting
    ScrollingDialog(
        title = RestoreText.CONFIRM_TITLE,
        onDismissRequest = actions.onDismissConfirmation,
        buttons = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val button = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                OutlinedButton(actions.onExport, button.testTag(RestoreTestTags.EXPORT), enabled = !isExporting) { Text(BackupText.EXPORT_ACTION, textAlign = TextAlign.Center) }
                Button(actions.onConfirmAccountRestore, button.testTag(RestoreTestTags.CONFIRM), enabled = !isExporting) { Text(RestoreText.RESTORE, textAlign = TextAlign.Center) }
                TextButton(actions.onDismissConfirmation, button) { Text(BackupText.CANCEL, textAlign = TextAlign.Center) }
            }
        },
    ) {
        Text(RestoreText.confirmBody(phase.ready.email))
        RestoreText.pending(phase.ready.pending)?.let { Text(it) }
        Text(RestoreText.LATER_CHANGES)
        AccountText.export(export)?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

@Composable
private fun PreviewPage(phase: BackupPhase.Preview, timeZone: TimeZone) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BackupContents(phase.loaded.summary, phase.loaded, timeZone)
        // The current-device card: the same rows from this device's data now, without Display settings.
        InfoCard(BackupText.DEVICE_HEADING) { Counts(phase.loaded.currentCounts, displaySettings = null) }
        WarningCard(BackupText.REPLACES_TITLE) {
            Text(BackupText.REPLACES_BODY, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The preview's title, when and with what the backup was made, and what is in it. */
@Composable
private fun BackupContents(summary: BackupSummary, focusKey: Any, timeZone: TimeZone) {
    val created = summary.metadata.createdAt.toLocalDateTime(timeZone)
    val dates = LocalTaskDateFormat.current
    val time = dates.time(created.time, rememberIs24HourFormat())
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StepHeading(BackupText.PREVIEW_TITLE, focusKey = focusKey)
        MutedText(
            BackupText.backupFrom(dates.fullDate(created.date), time) + "\n" +
                BackupText.madeWith(summary.metadata.appVersion.name),
        )
        Column {
            Text(
                BackupText.CONTENTS_HEADING,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.semantics { heading() },
            )
            Counts(summary.counts, displaySettings = BackupText.displaySettings(summary.metadata.formatVersion))
        }
    }
}

@Composable
private fun Counts(c: BackupCounts, displaySettings: String?) {
    val rows = listOfNotNull(
        BackupText.COUNT_TASKS to BackupText.taskCount(c),
        BackupText.COUNT_SERIES to c.repeatingSeries.toString(),
        BackupText.COUNT_SUBTASKS to c.subtasks.toString(),
        BackupText.COUNT_LISTS to c.lists.toString(),
        BackupText.COUNT_LIST_ITEMS to c.listItems.toString(),
        BackupText.COUNT_CATEGORIES to c.categories.toString(),
        BackupText.COUNT_GOALS to c.goals.toString(),
        BackupText.COUNT_REMINDERS to c.tasksWithReminders.toString(),
        BackupText.COUNT_DRAFT to if (c.hasDraft) BackupText.YES else BackupText.NO,
        displaySettings?.let { BackupText.COUNT_DISPLAY_SETTINGS to it },
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.bodyLarge
    val valueStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    rows.forEach { (label, value) ->
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
            contentAlignment = Alignment.CenterStart,
        ) {
            // Side by side only while the label keeps its widest word on a line next to the whole value; otherwise
            // (narrow screens, large text) the value goes under its label instead of squeezing it (DEV-1).
            val labelWord = label.split(' ').maxOf { measurer.measure(it, labelStyle).size.width }
            val valueWidth = measurer.measure(value, valueStyle).size.width
            val sideBySide = with(density) { labelWord.toDp() + valueWidth.toDp() } + 12.dp <= maxWidth
            val labelText: @Composable (Modifier) -> Unit = { modifier ->
                Text(label, style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
            }
            if (sideBySide) {
                // Only the label is weighted: it takes all the width the value leaves, which the check above
                // guarantees holds its widest word (two weights would cap the label at half the row).
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    labelText(Modifier.weight(1f))
                    Text(
                        value,
                        style = valueStyle,
                        textAlign = TextAlign.End,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    labelText(Modifier)
                    Text(value, style = valueStyle)
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun RestoredPage(phase: BackupPhase.Restored, access: ReminderAccessController, timeZone: TimeZone) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StepHeading(BackupText.RESTORED_TITLE, focusKey = phase.restoreId)
        phase.summary?.let { Text(BackupText.restoredBody(shortDate(it.metadata.createdAt, timeZone)), style = MaterialTheme.typography.bodyLarge) }
        if (phase.summary?.counts?.hasDraft == true) Text(BackupText.DRAFT_REOPENS, style = MaterialTheme.typography.bodyLarge)
        // The reminder lines, in this order: pending (owner-approved), notifications, exact timing. The access lines were
        // decided at the commit and then follow the live access, so granting one removes its line at once.
        val pending = phase.reminderSync == ReminderSync.Pending
        val notificationsOff = phase.notificationsUnavailable && access.notifications != NotificationAccess.Allowed
        val late = phase.exactTimingUnavailable && !access.exactTiming
        if (pending || notificationsOff || late) {
            InfoCard(title = null) {
                if (pending) Text(BackupText.REMINDERS_PENDING, style = MaterialTheme.typography.bodyMedium)
                if (notificationsOff) {
                    val notAsked = access.notifications == NotificationAccess.NotRequested
                    Text(
                        if (notAsked) BackupText.NOTIFICATIONS_NOT_ASKED else BackupText.NOTIFICATIONS_OFF,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(
                        onClick = if (notAsked) access.requestNotifications else access.openNotificationSettings,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(if (notAsked) BackupText.ALLOW_NOTIFICATIONS else BackupText.OPEN_SETTINGS) }
                }
                if (late) {
                    Text(BackupText.REMINDERS_MAY_BE_LATE, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = access.openExactAlarmSettings, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(BackupText.ALLOW_EXACT_TIMING)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportSaved(counts: BackupCounts) {
    StatusSurface(error = false) {
        Icon(PlannerIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Column(Modifier.padding(start = 12.dp)) {
            Text(BackupText.EXPORT_SAVED, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
            MutedText(BackupText.exportCounts(counts))
        }
    }
}

@Composable
private fun ExportFailed(phase: BackupPhase.ExportFailed, onRetry: () -> Unit) {
    val focus = remember { FocusRequester() }
    // The failure takes focus, so it is read and in view (AC-BR20).
    LaunchedEffect(phase) { runCatching { focus.requestFocus() } }
    StatusSurface(error = true) {
        Column {
            Text(
                BackupText.EXPORT_FAILED_TITLE,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.focusRequester(focus).focusable(),
            )
            MutedText(BackupText.exportFailedBody(phase.reason))
            if (phase.canRetry) {
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(BackupText.TRY_AGAIN) }
            }
        }
    }
}

/** A progress line with a spinner, announced politely; [takeFocus] moves focus to its title (checking, restoring). */
@Composable
private fun StatusRow(title: String, body: String?, takeFocus: Boolean = false) {
    val focus = remember { FocusRequester() }
    if (takeFocus) LaunchedEffect(title) { runCatching { focus.requestFocus() } }
    StatusSurface(error = false) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = if (takeFocus) Modifier.focusRequester(focus).focusable() else Modifier,
            )
            body?.let { MutedText(it) }
        }
    }
}

/** The bordered status card, announced politely; also used by the account pages. */
@Composable
internal fun StatusSurface(error: Boolean, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = StatusShape,
        color = if (error) scheme.errorContainer.copy(alpha = 0.35f) else scheme.surface,
        border = BorderStroke(1.dp, if (error) scheme.error.copy(alpha = 0.4f) else scheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) { content() }
    }
}

@Composable
private fun Section(heading: String, body: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            heading,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.semantics { heading() },
        )
        MutedText(body, Modifier.padding(top = 3.dp, bottom = 10.dp))
        content()
    }
}

@Composable
private fun InfoCard(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Card(title, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.outlineVariant, null, content)
}

@Composable
private fun WarningCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(title, scheme.errorContainer.copy(alpha = 0.35f), scheme.error.copy(alpha = 0.4f), scheme.error, content)
}

@Composable
private fun Card(
    title: String?,
    background: Color,
    border: Color,
    titleColor: Color?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = CardShape,
        color = background,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (title != null) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = titleColor ?: Color.Unspecified,
                    modifier = Modifier.semantics { heading() },
                )
            }
            content()
        }
    }
}

/** A step's large heading, announced when the step appears; focus moves to it once per [focusKey] (AC-BR20). */
@Composable
private fun StepHeading(text: String, focusKey: Any?) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusKey) { runCatching { focus.requestFocus() } }
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier
            .semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            }
            .focusRequester(focus)
            .focusable(),
    )
}

@Composable
private fun MutedText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/**
 * The step's pinned actions (prototype `backupFooter()`), built like the Goals "Edit goal" bar: inside the navigation,
 * keyboard and side insets, the list's maximum width, 16/12 dp padding and buttons at least 48 dp tall. Two actions share
 * a row while each label's longest word fits its half; otherwise they stack full width (Cancel first). Nothing on the
 * Backup page.
 */
@Composable
private fun BackupFooter(phase: BackupPhase, actions: BackupScreenActions) {
    val (secondary, primary) = when (phase) {
        is BackupPhase.Invalid -> (BackupText.CANCEL to actions.onCancel) to (BackupText.CHOOSE_ANOTHER_FILE to actions.onChooseFile)
        is BackupPhase.NotNow -> (BackupText.CANCEL to actions.onCancel) to (BackupText.CHOOSE_ANOTHER_FILE to actions.onChooseFile)
        BackupPhase.Preparing -> null to (BackupText.CANCEL to actions.onCancel)
        is BackupPhase.AccountPreview ->
            if (phase.isStarting) return else (BackupText.CANCEL to actions.onCancel) to (RestoreText.RESTORE_ACTION to actions.onRequestReplace)
        is BackupPhase.Preview -> (BackupText.CANCEL to actions.onCancel) to (BackupText.REPLACE_ACTION to actions.onRequestReplace)
        is BackupPhase.Restored -> null to (BackupText.DONE to actions.onDone)
        is BackupPhase.RestoreFailed ->
            (BackupText.CANCEL to actions.onCancel) to (BackupText.TRY_AGAIN to actions.onRetryRestore).takeIf { phase.loaded != null }
        else -> return
    }
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    Surface(color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            val labels = listOfNotNull(secondary?.first, primary?.first)
            // A button's text has 24 dp of padding on each side; a word wider than its half would break mid-word.
            val half = (maxWidth - 8.dp) / 2
            val sideBySide = labels.size < 2 || labels.all { label ->
                val widest = label.split(' ').maxOf { word -> measurer.measure(word, labelStyle).size.width }
                with(density) { widest.toDp() } + 48.dp <= half
            }
            val cancel: @Composable (Modifier) -> Unit = { modifier ->
                if (secondary != null) {
                    OutlinedButton(
                        onClick = secondary.second,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = modifier.heightIn(min = 48.dp).testTag(BackupTestTags.CANCEL),
                    ) { Text(secondary.first, textAlign = TextAlign.Center) }
                }
            }
            val main: @Composable (Modifier) -> Unit = { modifier ->
                if (primary != null) {
                    Button(
                        onClick = primary.second,
                        modifier = modifier.heightIn(min = 48.dp).testTag(BackupTestTags.PRIMARY),
                    ) { Text(primary.first, textAlign = TextAlign.Center) }
                }
            }
            if (sideBySide) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    cancel(Modifier.weight(1f))
                    main(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    cancel(Modifier.fillMaxWidth())
                    main(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** A backup's date in the locale's short form with its year ("Dec 10, 2026"). */
@Composable
private fun shortDate(instant: Instant, timeZone: TimeZone): String =
    LocalTaskDateFormat.current.dayMonth(instant.toLocalDateTime(timeZone).date, withYear = true)
