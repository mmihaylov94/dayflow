package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItem
import app.dayflow.task.categoryColor
import app.dayflow.task.categoryIcon
import app.dayflow.task.categoryName
import app.dayflow.task.DeletedSubtask
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.LocalDayflowColors
import app.dayflow.task.TaskPriority
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate

/** The widest the details content grows; wider windows centre it (DESIGN.md "Adaptation"). */
private val DetailMaxWidth = 640.dp

/**
 * A task's details page (AC-TF13, prototype "Task details"), opened by tapping a row on Weekly, the due overview, Backlog
 * and History, and by a reminder tap: the compact top bar with Back, then the category icon and name, the title, "{week}
 * · Due …" (or "No week · Backlog"), the recurrence line ("Weekly · Mon, Wed, Fri · This occurrence: Mon"), the reminder
 * line, then the content: Subtasks (or "Task completed") with "n of m" and a progress meter and one check row per subtask
 * (a tick saves at once; strike-through when checked), or Notes. A pinned full-width "Edit task" opens the editor. Back
 * and system Back return to where the page was opened from. A task that no longer exists shows a notice and no Edit.
 * Dates and the reminder follow the device locale (F001 FU3); the planned day shows its year only outside [today]'s year.
 * A subtask row also toggles by a right swipe of at least 72 dp (AC-TF55), through the same [onTick] as a tap; each
 * stored tick is announced politely and acknowledged with [onTickAnnounced]. Stateless.
 */
@Composable
fun TaskDetailScreen(
    detail: TaskDetailState,
    today: LocalDate,
    categories: List<Category>,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onTickAnnounced: (Long) -> Unit,
    onRetryChecklist: () -> Unit,
    onCloneSubtask: (ChecklistItemId) -> Unit,
    onConvertSubtask: (ChecklistItemId) -> Unit,
    onDeleteSubtask: (ChecklistItemId) -> Unit,
    onUndoSubtaskDelete: () -> Unit,
) {
    backHandler(true, onBack)
    val task = detail.task
    var announcement by remember { mutableStateOf<String?>(null) }
    val tick = detail.tickAnnouncement
    LaunchedEffect(tick?.id) {
        if (tick != null) {
            // Cleared for a frame first, so the same words after another tick are spoken again.
            announcement = null
            withFrameNanos { }
            announcement = PlannerText.tickAnnouncement(tick.title, tick.checked, tick.parentCompleted)
            onTickAnnounced(tick.id)
        }
    }
    // A subtask Delete is announced ("Milk deleted") when its Undo bar appears; an Undo ("Milk restored") once the item
    // is listed again (AC-TA16, AC-TA17).
    val deleted = detail.deletedSubtask
    var restoring by remember { mutableStateOf<DeletedSubtask?>(null) }
    LaunchedEffect(deleted) {
        if (deleted != null) {
            announcement = null
            withFrameNanos { }
            announcement = PlannerText.subtaskDeleted(deleted.item.title)
        }
    }
    val items = detail.items
    LaunchedEffect(restoring, items) {
        val pending = restoring ?: return@LaunchedEffect
        // The restored item may have a new ID; the pending action is still kept under the deleted one.
        val index = items.indexOfFirst { it.id == pending.restoredId }
        if (index >= 0) {
            announcement = null
            withFrameNanos { }
            announcement = PlannerText.subtaskRestored(pending.item.title, index + 1)
            restoring = null // Last: it is this effect's key, so clearing it earlier would cancel the announcement.
        } else if (detail.deletedSubtask == null && pending.item.id !in detail.pendingSubtaskActions) {
            restoring = null // The restore did not happen (the task is gone); its failure has its own message.
        }
    }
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
                Column {
                    if (deleted != null) {
                        SubtaskDeletedBar(
                            enabled = deleted.item.id !in detail.pendingSubtaskActions,
                            onUndo = {
                                restoring = deleted
                                onUndoSubtaskDelete()
                            },
                        )
                    }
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
            PoliteAnnouncement(announcement)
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
                    else -> DetailContent(
                        detail,
                        task,
                        today,
                        categories,
                        onTick,
                        onRetryChecklist,
                        SubtaskMenuActions(onCloneSubtask, onConvertSubtask, onDeleteSubtask),
                    )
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
    categories: List<Category>,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onRetryChecklist: () -> Unit,
    subtaskActions: SubtaskMenuActions,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val ranges = LocalWeekRangeFormat.current
    val names = rememberWeekdayNames()
    val dates = LocalTaskDateFormat.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The category icon in its colour (AC3.4); decorative, the name follows.
        val color = categories.categoryColor(task.categoryId)
        CategoryGlyph(
            icon = categories.categoryIcon(task.categoryId),
            color = color,
            size = 18.dp,
            modifier = Modifier.semantics { categoryColorKey = color.key },
        )
        Text(
            text = categories.categoryName(task.categoryId),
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
    val is24Hour = rememberIs24HourFormat()
    // V2: the planned time follows the planned day.
    val time = task.plannedTime?.takeIf { task.dueDate != null }?.let { dates.time(it, is24Hour) }
    Text(
        text = PlannerText.detailWhen(place, due, time),
        style = MaterialTheme.typography.bodyMedium,
        color = secondary,
        modifier = Modifier.semantics { contentDescription = PlannerText.detailWhen(spokenPlace, spokenDue, time) },
    )
    PriorityLine(task.priority, secondary)
    describeTaskRepeat(task, names)?.let { line ->
        Text(
            text = PlannerText.withRepeatEnd(line, repeatEndDate(task, today, dates)),
            style = MaterialTheme.typography.bodyMedium,
            color = secondary,
        )
    }
    task.reminderAt?.let {
        Text(
            text = PlannerText.reminderLine(formatReminder(it, dates, is24Hour)),
            style = MaterialTheme.typography.bodyMedium,
            color = secondary,
        )
    }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    if (task.contentMode == TaskContentMode.CHECKLIST) {
        SubtaskProgress(detail, task, onTick, onRetryChecklist, subtaskActions)
    } else {
        val notes = task.notes?.takeUnless { it.isBlank() }
        if (notes != null) {
            Text(PlannerText.NOTES_HEADING, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(notes, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * The priority line (F001 F3): "High priority", "Medium priority" or "Low priority" in the metadata lines' style and
 * colour, High and Low led by the rows' glyph ([priorityMarkerIcon]) in the rows' priority colour ([priorityTint]). The
 * glyph is decorative and the line is one merged node, so TalkBack reads the text once; the merged node carries the
 * test-only [priorityGlyphKey]. The glyph is sized from the text style, so it grows with the font scale, and the text
 * wraps beside it like the other lines.
 */
@Composable
private fun PriorityLine(priority: TaskPriority, color: Color) {
    val style = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    val iconSize = with(density) { (style.fontSize * 1.2f).toDp() }
    val lineHeight = with(density) { style.lineHeight.toDp() }
    Row(
        modifier = Modifier.testTag(PlannerTestTags.DETAIL_PRIORITY).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        priorityMarkerIcon(priority)?.let { icon ->
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = priorityTint(priority, LocalDayflowColors.current),
                modifier = Modifier
                    .padding(top = ((lineHeight - iconSize) / 2).coerceAtLeast(0.dp), end = 4.dp)
                    .size(iconSize)
                    .semantics { priorityGlyphKey = priority.id },
            )
        }
        Text(text = PlannerText.priorityDetail(priority), style = style, color = color)
    }
}

/** The Subtasks block: heading with "n of m" and a meter, then one check row per subtask, or "No subtasks yet.". */
@Composable
private fun SubtaskProgress(
    detail: TaskDetailState,
    task: Task,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onRetryChecklist: () -> Unit,
    subtaskActions: SubtaskMenuActions,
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
            key(item.id.value) {
                SubtaskRow(
                    item = item,
                    isPending = item.id in detail.pendingTicks || item.id in detail.pendingSubtaskActions,
                    onToggle = { checked -> onTick(item.id, checked) },
                    actions = subtaskActions,
                )
            }
        }
    }
}

/** The details subtask menu's callbacks (AC-TA14): Clone, Convert to task and Delete of an item. */
internal class SubtaskMenuActions(
    val onClone: (ChecklistItemId) -> Unit,
    val onConvert: (ChecklistItemId) -> Unit,
    val onDelete: (ChecklistItemId) -> Unit,
)

/**
 * One subtask check row, at least 48 dp high: a tap or a right swipe of at least [SubtaskSwipeThreshold] calls [onToggle]
 * with the opposite of its checked state (AC-TF55). While dragging right the row slides (at most [HintRevealWidth]) over
 * a decorative "Check" or "Reopen" hint. A long press (or the "Show subtask actions" long click) opens the subtask menu
 * (Clone, Convert to task, Delete), which are also custom accessibility actions (AC-TA14, AC-TA21). The row keeps its
 * checkbox role, toggle state and tap/keyboard activation (M4): `combinedClickable` with [Role.Checkbox] and the
 * toggleable state, plus the [longPressArbiter]. A row with a pending tick or action ignores all of them.
 */
@Composable
private fun SubtaskRow(item: ChecklistItem, isPending: Boolean, onToggle: (Boolean) -> Unit, actions: SubtaskMenuActions) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val isChecked = item.checkedAt != null
    val menu = remember { RowMenuState() }
    LaunchedEffect(isPending) { if (isPending) menu.close() }
    var offset by remember { mutableFloatStateOf(0f) }
    val maxSlide = with(LocalDensity.current) { HintRevealWidth.toPx() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(PlannerTestTags.subtaskSwipe(item.id))
            .subtaskSwipe(
                enabled = !isPending,
                onOffset = { offset = it },
                onToggle = { onToggle(!isChecked) },
            ),
    ) {
        if (offset > 0f) {
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 8.dp)
                    .clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val tint = MaterialTheme.colorScheme.primary
                Icon(
                    imageVector = if (isChecked) PlannerIcons.Reopen else PlannerIcons.Check,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (isChecked) PlannerText.SWIPE_REOPEN else PlannerText.SWIPE_CHECK,
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                )
            }
        }
        Row(
            modifier = Modifier
                .absoluteOffset { IntOffset(offset.coerceIn(0f, maxSlide).roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.surface)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(PlannerTestTags.subtaskToggle(item.id))
                .longPressMenuTarget(
                    menu = menu,
                    enabled = !isPending,
                    onClickLabel = null,
                    onLongClickLabel = PlannerText.SHOW_SUBTASK_ACTIONS,
                    hasMenu = true,
                    customActions = listOf(
                        PlannerText.CLONE_SUBTASK to { actions.onClone(item.id) },
                        PlannerText.CONVERT_TO_TASK to { actions.onConvert(item.id) },
                        PlannerText.DELETE_SUBTASK to { actions.onDelete(item.id) },
                    ),
                    role = Role.Checkbox,
                    onClick = { onToggle(!isChecked) },
                )
                .semantics { toggleableState = ToggleableState(isChecked) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowActionMenu(
                state = menu,
                label = PlannerText.subtaskActionsLabel(item.title),
                testTag = PlannerTestTags.SUBTASK_MENU,
                entries = subtaskMenuEntries(
                    onClone = { actions.onClone(item.id) },
                    onConvert = { actions.onConvert(item.id) },
                    onDelete = { actions.onDelete(item.id) },
                ),
            )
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

/**
 * The details page's "Subtask deleted" bar with Undo (AC-TA16), above Edit task while
 * [TaskDetailState.deletedSubtask] is set: driven by state, on the inverse surface like the editor's "Subtask removed".
 * Undo is off while the restore waits for storage.
 */
@Composable
private fun SubtaskDeletedBar(enabled: Boolean, onUndo: () -> Unit) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        modifier = Modifier.fillMaxWidth().testTag(PlannerTestTags.SUBTASK_DELETED_UNDO),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = DetailMaxWidth)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = PlannerText.SUBTASK_DELETED, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(
                onClick = onUndo,
                enabled = enabled,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(PlannerText.UNDO) }
        }
    }
}

/** How far a dragged subtask row slides over its hint (prototype: 86 px). */
private val HintRevealWidth = 86.dp

/**
 * A 1 dp polite live region that speaks [text] each time it changes (a stored tick, a removed or restored subtask);
 * silent while null. Always present, so a change is announced rather than a new node appearing. Callers clear it for a
 * frame before repeating the same words. Tagged [PlannerTestTags.ANNOUNCEMENT].
 */
@Composable
internal fun PoliteAnnouncement(text: String?) {
    Box(
        Modifier.size(1.dp).testTag(PlannerTestTags.ANNOUNCEMENT).semantics {
            liveRegion = LiveRegionMode.Polite
            if (text != null) contentDescription = text
        },
    )
}
