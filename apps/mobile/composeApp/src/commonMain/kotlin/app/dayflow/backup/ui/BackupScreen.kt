package app.dayflow.backup.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.dayflow.backup.BackupCounts
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.reminder.NotificationAccess
import app.dayflow.reminder.ReminderAccessController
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
)

/**
 * Profile → Backup and restore (v2 section 5), from the prototype's `backupPage()`: the compact plum top bar with Back
 * and "Backup and restore", then the page for [state]'s phase, with the step's actions pinned at the bottom. Back is
 * disabled while restoring (the toolbar arrow greys out; system Back does nothing). Progress text is a polite live
 * region and every target is at least 48 dp. [access] drives the Restored notification notice live, so allowing
 * notifications removes its line. Dates use the locale formatter ([LocalTaskDateFormat]) in [timeZone].
 */
@Composable
fun BackupScreen(
    state: BackupUiState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    access: ReminderAccessController,
    timeZone: TimeZone,
    actions: BackupScreenActions,
) {
    LaunchedEffect(Unit) { actions.onShown() }
    backHandler(true, actions.onBack)
    val phase = state.phase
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
                        .verticalScroll(rememberScrollState())
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .widthIn(max = ListMaxContentWidth)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (phase) {
                        BackupPhase.Idle, BackupPhase.Exporting, is BackupPhase.ExportSaved, is BackupPhase.ExportFailed ->
                            BackupPage(state, actions)
                        BackupPhase.Validating -> StatusRow(BackupText.VALIDATING, body = null)
                        is BackupPhase.Invalid -> {
                            StepHeading(BackupText.INVALID_TITLE)
                            Text(BackupText.problem(phase.problem), style = MaterialTheme.typography.bodyLarge)
                            BackupText.problemDetail(phase.problem)?.let { MutedText(it) }
                            Text(BackupText.NOTHING_CHANGED, style = MaterialTheme.typography.bodyLarge)
                        }
                        is BackupPhase.Preview -> PreviewPage(phase, timeZone)
                        BackupPhase.Restoring -> StatusRow(BackupText.RESTORING, BackupText.RESTORING_BODY)
                        is BackupPhase.Restored -> RestoredPage(phase, access, timeZone)
                        is BackupPhase.RestoreFailed -> {
                            StepHeading(BackupText.RESTORE_FAILED_TITLE)
                            Text(BackupText.RESTORE_FAILED_BODY, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
    if (phase is BackupPhase.Preview && phase.isConfirming) {
        AlertDialog(
            onDismissRequest = actions.onDismissConfirmation,
            title = { Text(BackupText.CONFIRM_TITLE) },
            text = {
                Text(BackupText.confirmBody(phase.loaded.currentTasks, shortDate(phase.loaded.summary.metadata.createdAt, timeZone)))
            },
            confirmButton = { Button(onClick = actions.onConfirmReplace) { Text(BackupText.CONFIRM_ACTION) } },
            dismissButton = { TextButton(onClick = actions.onDismissConfirmation) { Text(BackupText.CANCEL) } },
        )
    }
}

/** Idle, exporting and the export results: the sensitivity card, then Export and Restore. */
@Composable
private fun ColumnScope.BackupPage(state: BackupUiState, actions: BackupScreenActions) {
    val phase = state.phase
    val canStart = state.canStart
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
    Section(BackupText.RESTORE_HEADING, BackupText.RESTORE_BODY) {
        OutlinedButton(
            onClick = actions.onChooseFile,
            enabled = canStart,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(BackupTestTags.RESTORE),
        ) { Text(BackupText.RESTORE_ACTION, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun PreviewPage(phase: BackupPhase.Preview, timeZone: TimeZone) {
    val summary = phase.loaded.summary
    val created = summary.metadata.createdAt.toLocalDateTime(timeZone)
    val dates = LocalTaskDateFormat.current
    val time = dates.time(created.time, rememberIs24HourFormat())
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StepHeading(BackupText.PREVIEW_TITLE)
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
            Counts(summary.counts)
        }
        WarningCard(BackupText.REPLACES_TITLE) {
            Text(BackupText.REPLACES_BODY, style = MaterialTheme.typography.bodyMedium)
            Text(BackupText.deviceTasks(phase.loaded.currentTasks), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Counts(c: BackupCounts) {
    val rows = listOf(
        BackupText.COUNT_TASKS to BackupText.taskCount(c),
        BackupText.COUNT_SERIES to c.repeatingSeries.toString(),
        BackupText.COUNT_SUBTASKS to c.subtasks.toString(),
        BackupText.COUNT_LISTS to c.lists.toString(),
        BackupText.COUNT_LIST_ITEMS to c.listItems.toString(),
        BackupText.COUNT_REMINDERS to c.tasksWithReminders.toString(),
        BackupText.COUNT_DRAFT to if (c.hasDraft) BackupText.YES else BackupText.NO,
    )
    rows.forEach { (label, value) ->
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                textAlign = TextAlign.End,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun RestoredPage(phase: BackupPhase.Restored, access: ReminderAccessController, timeZone: TimeZone) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StepHeading(BackupText.RESTORED_TITLE)
        Text(
            BackupText.restoredBody(shortDate(phase.summary.metadata.createdAt, timeZone)),
            style = MaterialTheme.typography.bodyLarge,
        )
        if (phase.summary.counts.hasDraft) Text(BackupText.DRAFT_REOPENS, style = MaterialTheme.typography.bodyLarge)
        // "Restored, notifications unavailable": the lines follow the live access, so granting removes them.
        val notificationsOff = access.notifications != NotificationAccess.Allowed
        val late = !access.exactTiming
        if (phase.notificationsUnavailable && (notificationsOff || late)) {
            InfoCard(title = null) {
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
    StatusSurface(error = true) {
        Column {
            Text(
                BackupText.EXPORT_FAILED_TITLE,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.error,
            )
            MutedText(BackupText.exportFailedBody(phase.reason))
            if (phase.canRetry) {
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(BackupText.TRY_AGAIN) }
            }
        }
    }
}

/** A progress line with a spinner, announced politely. */
@Composable
private fun StatusRow(title: String, body: String?) {
    StatusSurface(error = false) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
            body?.let { MutedText(it) }
        }
    }
}

@Composable
private fun StatusSurface(error: Boolean, content: @Composable () -> Unit) {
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

/** A step's large heading, announced when the step appears. */
@Composable
private fun StepHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
    )
}

@Composable
private fun MutedText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** The step's pinned actions (prototype `backupFooter()`), above the navigation bar; nothing on the Backup page. */
@Composable
private fun BackupFooter(phase: BackupPhase, actions: BackupScreenActions) {
    val (secondary, primary) = when (phase) {
        is BackupPhase.Invalid -> (BackupText.CANCEL to actions.onCancel) to (BackupText.CHOOSE_ANOTHER_FILE to actions.onChooseFile)
        is BackupPhase.Preview -> (BackupText.CANCEL to actions.onCancel) to (BackupText.REPLACE_ACTION to actions.onRequestReplace)
        is BackupPhase.Restored -> null to (BackupText.DONE to actions.onDone)
        is BackupPhase.RestoreFailed ->
            (BackupText.CANCEL to actions.onCancel) to (BackupText.TRY_AGAIN to actions.onRetryRestore).takeIf { phase.loaded != null }
        else -> return
    }
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (secondary != null) {
                OutlinedButton(
                    onClick = secondary.second,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(BackupTestTags.CANCEL),
                ) { Text(secondary.first, textAlign = TextAlign.Center) }
            }
            if (primary != null) {
                Button(
                    onClick = primary.second,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(BackupTestTags.PRIMARY),
                ) { Text(primary.first, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** A backup's date in the locale's short form with its year ("Dec 10, 2026"). */
@Composable
private fun shortDate(instant: Instant, timeZone: TimeZone): String =
    LocalTaskDateFormat.current.dayMonth(instant.toLocalDateTime(timeZone).date, withYear = true)
