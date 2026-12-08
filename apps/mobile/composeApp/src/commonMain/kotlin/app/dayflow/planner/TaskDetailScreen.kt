package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import kotlinx.datetime.LocalDate

/** The widest the details content grows; wider windows centre it (DESIGN.md "Adaptation"). */
private val DetailMaxWidth = 640.dp

/**
 * A task's details page (AC-TF13, prototype "Task details"), opened by tapping a row on Weekly, the due overview, Inbox
 * and History, and by a reminder tap: the compact top bar with Back, then the category icon and name, the title, "{week}
 * · Due …" (or "No week · Inbox"), the recurrence line ("Weekly · Mon, Wed, Fri · This occurrence: Mon"), the reminder
 * line, then the content: Subtasks (or "Task completed") with "n of m" and a progress meter and one check row per subtask
 * (a tick saves at once; strike-through when checked), or Notes. A pinned full-width "Edit task" opens the editor. Back
 * and system Back return to where the page was opened from. A task that no longer exists shows a notice and no Edit.
 * Dates and the reminder follow the device locale (F001 FU3); the due date shows its year only outside [today]'s year.
 * Stateless.
 */
@Composable
fun TaskDetailScreen(
    detail: TaskDetailState,
    today: LocalDate,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onRetryChecklist: () -> Unit,
) {
    backHandler(true, onBack)
    val task = detail.task
    Scaffold(
        topBar = {
            CompactTopBar(
                title = PlannerText.TASK_DETAILS,
                enabled = true,
                onBack = onBack,
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
        },
        bottomBar = {
            if (task != null && !detail.isMissing) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                            )
                            .wrapContentWidth()
                            .widthIn(max = DetailMaxWidth)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Button(onClick = onEdit, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text(PlannerText.EDIT_TASK, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth()
                    .widthIn(max = DetailMaxWidth)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    detail.isMissing -> Text(PlannerText.DETAIL_MISSING, style = MaterialTheme.typography.bodyLarge)
                    task == null -> Text(PlannerText.DETAIL_LOADING, style = MaterialTheme.typography.bodyLarge)
                    else -> DetailContent(detail, task, today, onTick, onRetryChecklist)
                }
            }
        }
    }
}

@Composable
private fun DetailContent(
    detail: TaskDetailState,
    task: Task,
    today: LocalDate,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onRetryChecklist: () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val ranges = LocalWeekRangeFormat.current
    val names = rememberWeekdayNames()
    val dates = LocalTaskDateFormat.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = PlannerIcons.forCategory(task.category),
            contentDescription = null,
            tint = secondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = task.category.displayName,
            style = MaterialTheme.typography.labelLarge,
            color = secondary,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    Text(
        text = task.title,
        style = MaterialTheme.typography.headlineSmall,
        textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
        modifier = Modifier.semantics { heading() },
    )
    val place = task.weekStart?.let { ranges.formatForDisplay(it) } ?: PlannerText.NO_WEEK_INBOX
    val spokenPlace = task.weekStart?.let { ranges.describe(it) } ?: PlannerText.NO_WEEK_INBOX
    val due = task.dueDate?.let { dates.weekdayDayMonth(it, withYear = it.year != today.year) }
    val spokenDue = task.dueDate?.let { dates.spokenDate(it, withYear = it.year != today.year) }
    Text(
        text = PlannerText.detailWhen(place, due),
        style = MaterialTheme.typography.bodyMedium,
        color = secondary,
        modifier = Modifier.semantics { contentDescription = PlannerText.detailWhen(spokenPlace, spokenDue) },
    )
    describeTaskRepeat(task, names)?.let { line ->
        Text(
            text = line,
            style = MaterialTheme.typography.bodyMedium,
            color = secondary,
        )
    }
    val is24Hour = rememberIs24HourFormat()
    task.reminderAt?.let {
        Text(
            text = PlannerText.reminderLine(formatReminder(it, dates, is24Hour)),
            style = MaterialTheme.typography.bodyMedium,
            color = secondary,
        )
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    if (task.contentMode == TaskContentMode.CHECKLIST) {
        SubtaskProgress(detail, task, onTick, onRetryChecklist)
    } else {
        val notes = task.notes?.takeUnless { it.isBlank() }
        if (notes != null) {
            Text(PlannerText.NOTES_HEADING, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(notes, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The Subtasks block: heading with "n of m" and a meter, then one check row per subtask, or "No subtasks yet.". */
@Composable
private fun SubtaskProgress(
    detail: TaskDetailState,
    task: Task,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onRetryChecklist: () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    if (detail.checklistLoadFailed) {
        Text(PlannerText.CHECKLIST_LOAD_FAILED, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onRetryChecklist, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.TRY_AGAIN) }
        return
    }
    val items = detail.items
    val done = items.count { it.checkedAt != null }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (task.isCompleted) PlannerText.TASK_COMPLETED else PlannerText.SUBTASKS,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (items.isNotEmpty()) {
            Text(
                text = PlannerText.subtaskProgress(done, items.size),
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
                modifier = Modifier.semantics { contentDescription = PlannerText.subtaskProgressLabel(done, items.size) },
            )
        }
    }
    if (detail.checklist == null) {
        Text(PlannerText.CHECKLIST_LOADING, style = MaterialTheme.typography.bodyMedium, color = secondary)
        return
    }
    if (items.isEmpty()) {
        Text(PlannerText.NO_SUBTASKS, style = MaterialTheme.typography.bodyMedium, color = secondary)
        return
    }
    LinearProgressIndicator(
        progress = { done.toFloat() / items.size },
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    )
    Column {
        items.forEach { item ->
            val isChecked = item.checkedAt != null
            val isPending = item.id in detail.pendingTicks
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = isChecked,
                        enabled = !isPending,
                        role = Role.Checkbox,
                        onValueChange = { onTick(item.id, it) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = isChecked, onCheckedChange = null, enabled = !isPending, colors = checkboxColors())
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isChecked) secondary else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (isChecked) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
            }
        }
    }
}
