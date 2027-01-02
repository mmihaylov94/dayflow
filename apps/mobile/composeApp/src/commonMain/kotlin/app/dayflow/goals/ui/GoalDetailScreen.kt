package app.dayflow.goals.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.goals.Goal
import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PlannerText
import app.dayflow.planner.PriorityMarker
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.planner.rememberWeekdayNames
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** A description or plan longer than this is folded, so that the progress and the tasks stay near. */
private const val FOLDED_LINES = 8

/** What the details do with the goal's tasks. The boxes of [pendingCompletion] are off while storage answers. */
internal class GoalTaskActions(
    val pendingCompletion: Set<TaskId>,
    val onCreate: () -> Unit,
    val onLink: () -> Unit,
    val onOpen: (Task) -> Unit,
    val onSetCompleted: (Task, Boolean) -> Unit,
    val onUnlink: (Task) -> Unit,
)

/**
 * A goal's details, a page of its own. An outcome shows its name, status and time text, the dates that are set, the
 * description, the plan, the progress with Mark as achieved and the other status buttons, and its tasks; the other two types
 * show the name, kind and totals, then the same task rows. The toolbar title is "Goal"; the bottom button is "Edit goal", which
 * opens the full-screen editor, the only place with "Delete goal" (post-v2 smoke fixes AC6.6). The list's [listState] is held
 * by [GoalsDestination], so its position survives the editor.
 */
@Composable
internal fun GoalDetailScreen(
    state: GoalsUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onEditFocused: () -> Unit,
    onSetStatus: (GoalStatus) -> Unit,
    tasks: GoalTaskActions,
    today: LocalDate,
) {
    ListScreen(
        title = GoalsText.GOAL,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = {
            if (state.openGoal != null) EditGoalBar(onEdit, focusRequested = state.focusFormOpener, onFocused = onEditFocused)
        },
    ) {
        when (val loaded = state.detail) {
            GoalDetailState.Loading -> LoadingBody()
            GoalDetailState.Failed -> FailedBody(GoalsText.DETAIL_FAILED, onRetry)
            GoalDetailState.Missing -> Text(
                text = GoalsText.GOAL_MISSING,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(24.dp),
            )
            is GoalDetailState.Loaded -> GoalDetailList(loaded.detail, state, listState, onSetStatus, tasks, today)
        }
    }
}

@Composable
private fun GoalDetailList(
    detail: GoalDetail,
    state: GoalsUiState,
    listState: LazyListState,
    onSetStatus: (GoalStatus) -> Unit,
    actions: GoalTaskActions,
    today: LocalDate,
) {
    val summary = detail.summary
    val goal = summary.goal
    val scope = rememberCoroutineScope()
    val row = Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()
    val (completed, open) = detail.linkedTasks.partition { it.isCompleted }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().testTag(GoalsScreenTestTags.DETAIL_LIST),
    ) {
        item(key = "header") { GoalHeader(goal, today, row) }
        goal.description?.let { text ->
            item(key = "description") {
                // Folding takes the page back to where the text begins.
                FoldedText(text, GoalsText.DESCRIPTION, onFolded = { scope.launch { listState.scrollToItem(1) } }, row.padding(top = 12.dp))
            }
        }
        goal.plan?.let { text ->
            item(key = "plan") {
                Column(row) {
                    SectionHeading(GoalsText.PLAN)
                    val index = if (goal.description == null) 1 else 2
                    FoldedText(text, GoalsText.PLAN, onFolded = { scope.launch { listState.scrollToItem(index) } }, Modifier.padding(top = 8.dp))
                }
            }
        }
        item(key = "progress") { GoalProgressSection(summary, state.isStatusPending, onSetStatus, row) }
        if (detail.linkedTasks.isEmpty()) {
            item(key = "tasks-none") { NoTasks(goal.kind, actions, row) }
        } else {
            item(key = "tasks") {
                Column(row) {
                    SectionHeading(GoalsText.TASKS)
                    TaskButtons(actions)
                }
            }
            goalTasks(GoalsText.TO_DO, open, state.pendingLinks, actions, today, row)
            goalTasks(GoalsText.COMPLETED, completed, state.pendingLinks, actions, today, row)
        }
    }
}

/** The name, and what an outcome says about itself at a glance: its status, the time left, and the dates that are set. */
@Composable
private fun GoalHeader(goal: Goal, today: LocalDate, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = goal.name,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.semantics { heading() },
        )
        if (goal.kind != GoalKind.OUTCOME) {
            Text(GoalsText.kindLine(goal.kind), style = MaterialTheme.typography.bodyMedium, color = muted)
            return@Column
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            GoalStatusChip(goal.status)
            goalTime(goal, today)?.let { GoalTimeText(it, MaterialTheme.typography.bodyMedium) }
        }
        val dates = LocalTaskDateFormat.current
        val shown = listOfNotNull(
            goal.startDate?.let { startName(it, today) to it },
            goal.targetDate?.let { GoalsText.TARGET_DATE to it },
        )
        if (shown.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                for ((name, date) in shown) {
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Text(name, style = MaterialTheme.typography.bodySmall, color = muted)
                        Text(dates.dayMonth(date, withYear = true), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    HorizontalDivider(Modifier.padding(top = 20.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp).semantics { heading() })
}

/**
 * [text] with its line breaks. What needs more than [FOLDED_LINES] starts folded with "Show more"; [name] tells a screen reader
 * what it unfolds.
 */
@Composable
private fun FoldedText(text: String, name: String, onFolded: () -> Unit, modifier: Modifier = Modifier) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    var isLong by remember(text) { mutableStateOf(false) }
    Column(modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = if (isOpen) Int.MAX_VALUE else FOLDED_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!isOpen) isLong = it.hasVisualOverflow },
        )
        if (isLong || isOpen) {
            val label = if (isOpen) GoalsText.SHOW_LESS else GoalsText.SHOW_MORE
            TextButton(
                onClick = {
                    isOpen = !isOpen
                    if (!isOpen) onFolded()
                },
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label, $name" },
            ) { Text(label) }
        }
    }
}

/** How far the goal is, read as one sentence, and for an outcome the buttons for its status. */
@Composable
private fun GoalProgressSection(summary: GoalSummary, isPending: Boolean, onSetStatus: (GoalStatus) -> Unit, modifier: Modifier) {
    val goal = summary.goal
    val isOutcome = goal.kind == GoalKind.OUTCOME
    Column(modifier) {
        if (isOutcome) SectionHeading(GoalsText.PROGRESS)
        if (isOutcome && summary.linkedCount == 0) {
            Note(GoalsText.PROGRESS_LATER)
        } else {
            Column(Modifier.padding(top = 10.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EndsRow {
                    Text(GoalsText.progressText(summary), style = MaterialTheme.typography.titleMedium)
                    GoalsText.percentText(summary)?.let {
                        Text(it, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
                GoalBar(summary.progress)
            }
        }
        if (goal.kind == GoalKind.NUMERIC) Note(GoalsText.NUMERIC_NOTE)
        if (!isOutcome) return@Column
        val isAllDone = summary.linkedCount > 0 && summary.completedCount == summary.linkedCount
        if (isAllDone && goal.status == GoalStatus.ACTIVE) Note(GoalsText.ALL_DONE)
        Buttons {
            if (goal.status == GoalStatus.ACHIEVED) {
                ActionButton(GoalsText.REOPEN, { onSetStatus(GoalStatus.ACTIVE) }, enabled = !isPending)
            } else {
                ActionButton(GoalsText.MARK_ACHIEVED, { onSetStatus(GoalStatus.ACHIEVED) }, enabled = !isPending, isFilled = isAllDone)
                if (goal.status == GoalStatus.PAUSED) {
                    ActionButton(GoalsText.RESUME, { onSetStatus(GoalStatus.ACTIVE) }, enabled = !isPending)
                } else {
                    ActionButton(GoalsText.PAUSE, { onSetStatus(GoalStatus.PAUSED) }, enabled = !isPending)
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text = text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 8.dp),
)

/** Buttons side by side that fill the width, each from the width of its own text; when they don't fit, one under the other. */
@Composable
private fun Buttons(content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxWidth().padding(top = 12.dp)) { buttons, limits ->
    val gap = 8.dp.roundToPx()
    val widths = buttons.map { it.maxIntrinsicWidth(Constraints.Infinity) }
    val spare = limits.maxWidth - widths.sum() - gap * (buttons.size - 1)
    val isRow = spare >= 0
    val placed = buttons.mapIndexed { index, button ->
        button.measure(Constraints.fixedWidth(if (isRow) widths[index] + spare / buttons.size else limits.maxWidth))
    }
    val height = if (isRow) placed.maxOf { it.height } else placed.sumOf { it.height } + gap * (placed.size - 1)
    layout(limits.maxWidth, height) {
        var at = 0
        placed.forEach { button ->
            if (isRow) button.placeRelative(at, 0) else button.placeRelative(0, at)
            at += gap + if (isRow) button.width else button.height
        }
    }
}

@Composable
private fun ActionButton(text: String, onClick: () -> Unit, enabled: Boolean = true, isFilled: Boolean = false, icon: ImageVector? = null) {
    val modifier = Modifier.heightIn(min = 48.dp)
    val label: @Composable () -> Unit = {
        if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
        Text(text, textAlign = TextAlign.Center)
    }
    if (isFilled) {
        Button(onClick, modifier, enabled) { label() }
    } else {
        OutlinedButton(onClick, modifier, enabled, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) { label() }
    }
}

@Composable
private fun TaskButtons(actions: GoalTaskActions) = Buttons {
    ActionButton(GoalsText.CREATE_TASK, actions.onCreate, icon = PlannerIcons.Add)
    ActionButton(GoalsText.LINK_TASK, actions.onLink)
}

/** A goal without tasks offers both ways to get one, instead of a progress of nothing (D-229). */
@Composable
private fun NoTasks(kind: GoalKind, actions: GoalTaskActions, modifier: Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.padding(top = 20.dp),
    ) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(GoalsText.NO_TASKS, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Note(if (kind == GoalKind.OUTCOME) GoalsText.NO_TASKS_OUTCOME else GoalsText.NO_TASKS_OTHER)
            TaskButtons(actions)
        }
    }
}

private fun LazyListScope.goalTasks(
    title: String,
    tasks: List<Task>,
    pendingLinks: Set<TaskId>,
    actions: GoalTaskActions,
    today: LocalDate,
    modifier: Modifier,
) {
    if (tasks.isEmpty()) return
    item(key = "heading-$title") {
        Column(modifier.padding(top = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { heading() }) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    text = tasks.size.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(Modifier.padding(top = 8.dp))
        }
    }
    items(tasks, key = { "task-${it.id.value}" }) { task ->
        GoalTaskRow(task, today, isLinkPending = task.id in pendingLinks, actions, modifier)
    }
}

/**
 * A task of the goal: its checkbox, its title with the priority (struck through once completed) over "{week or Backlog} ·
 * {day}" ([linkedTaskParts]; the day tells occurrences of one week apart), and Unlink, which keeps the task. Every control
 * names the task.
 */
@Composable
private fun GoalTaskRow(task: Task, today: LocalDate, isLinkPending: Boolean, actions: GoalTaskActions, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = task.isCompleted,
                onCheckedChange = { actions.onSetCompleted(task, it) },
                enabled = task.id !in actions.pendingCompletion,
                colors = CheckboxDefaults.colors(
                    checkedColor = MaterialTheme.colorScheme.primary,
                    uncheckedColor = MaterialTheme.colorScheme.outline,
                    checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier.semantics { contentDescription = PlannerText.completionLabel(task.title, task.isCompleted) },
            )
            GoalTaskText(
                task = task,
                today = today,
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClickLabel = PlannerText.OPEN_LABEL, role = Role.Button) { actions.onOpen(task) }
                    .heightIn(min = 52.dp)
                    .padding(vertical = 8.dp),
            )
            UnlinkButton(task, enabled = !isLinkPending, onClick = { actions.onUnlink(task) })
        }
        HorizontalDivider()
    }
}

@Composable
internal fun GoalTaskText(task: Task, today: LocalDate, modifier: Modifier = Modifier) {
    val ranges = LocalWeekRangeFormat.current
    val meta = linkedTaskParts(
        weekShown = task.weekStart?.let { ranges.formatForDisplay(it) },
        weekSpoken = task.weekStart?.let { ranges.format(it) },
        day = goalRowDayParts(task, today, rememberWeekdayNames(), LocalTaskDateFormat.current, rememberIs24HourFormat()),
        completed = task.isCompleted,
    )
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.Center) {
        Row {
            Text(
                text = task.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                ),
                color = if (task.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false),
            )
            PriorityMarker(task.priority)
        }
        GoalRowMeta(meta, MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun UnlinkButton(task: Task, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(
            PlannerIcons.LinkOff,
            contentDescription = GoalsText.unlinkLabel(task.title),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The pinned "Edit goal" button, full width above the navigation bar (G1): like the review's Move bar, it pads by the
 * safe-drawing insets at the bottom and sides (gesture handle, 3-button bar, landscape cut-outs), keeps to the list's
 * content width, and has 16/12 dp padding around a button at least 48 dp tall.
 */
@Composable
private fun EditGoalBar(onEdit: () -> Unit, focusRequested: Boolean, onFocused: () -> Unit) {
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
        ) {
            Button(
                onClick = onEdit,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).takesFocusWhen(focusRequested, onFocused),
            ) {
                Text(GoalsText.EDIT_GOAL, textAlign = TextAlign.Center)
            }
        }
    }
}
