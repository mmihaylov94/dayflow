package app.dayflow.goals.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalProgress
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.planner.DueDatePickerDialog
import app.dayflow.planner.EditorConflictPrompt
import app.dayflow.planner.EditorKind
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.OpenSubtasksDialog
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PlannerText
import app.dayflow.planner.SubtaskChoicePrompt
import app.dayflow.planner.TaskSearchUiState
import app.dayflow.planner.goalConflictRows
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

private val CardShape = RoundedCornerShape(12.dp)

/** From this font scale on, a name has the whole width of its card and the status stands under it. */
private const val LARGE_TEXT = 1.5f

/** Bottom list padding, so the floating New goal button never covers the last card. */
private val ListBottomPadding = 96.dp

/** Test tags of the Goals screens (post-v2 smoke fixes): the full-screen goal editor and the details' list. */
object GoalsScreenTestTags {
    /** The Create goal / Edit goal editor page. Its Delete goal is [app.dayflow.planner.PlannerTestTags.EDITOR_DELETE]. */
    const val EDITOR = "goals-editor"

    /** The goal details' scrolling list, whose position survives the editor (AC6.8). */
    const val DETAIL_LIST = "goals-detail-list"
}

/**
 * Goals (V2 section 4), drawn for the planner's Goals destination from [viewModel]'s state: the goal list, one goal's
 * details, or (post-v2 smoke fixes) the full-screen Create goal / Edit goal editor ([GoalEditorScreen]) in their place
 * while [GoalsUiState.form] is set; "Discard changes?", the delete confirmation and the link sheet stay modal over them.
 * Back inside Goals closes, in order, the link sheet, the delete confirmation, the discard question, the editor and the
 * details ([GoalsViewModel.back]); Back on the list calls [onExit] (the planner's return to the Profile page). The
 * details' scroll position is kept here, so it survives the editor; the list's is [listState], hoisted by the caller.
 * When the editor closes, the list's New goal or the details' Edit goal takes focus ([GoalsUiState.focusFormOpener]).
 * [onOpenTask] opens a linked task's details page over Goals, [onCreateTask] the normal editor for a new task of the open
 * goal, and [onSetCompleted] completes or reopens a task as the planner does, whose waiting ones are [pendingCompletion].
 * The planner's question about open subtasks ([subtaskChoice]) shows here too. The link sheet ([GoalLinkSheet]) draws [linkSearch], the
 * root's second search state, and sends its search input to [linkSearchActions]; [linkListState], [currentWeek] and
 * [today] are for its results and filter sheet.
 */
@Composable
fun GoalsDestination(
    viewModel: GoalsViewModel,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    listState: LazyListState,
    linkSearch: TaskSearchUiState,
    linkSearchActions: GoalLinkSearchActions,
    linkListState: LazyListState,
    currentWeek: WeekStart,
    today: LocalDate,
    onExit: () -> Unit,
    onOpenTask: (TaskId) -> Unit,
    onCreateTask: (GoalId) -> Unit = {},
    onSetCompleted: (Task, Boolean) -> Unit = { _, _ -> },
    pendingCompletion: Set<TaskId> = emptySet(),
    subtaskChoice: SubtaskChoicePrompt? = null,
    onChooseOpenSubtasks: (OpenSubtaskChoice) -> Unit = {},
    onCancelOpenSubtasks: () -> Unit = {},
) {
    val state = viewModel.uiState
    val onBack: () -> Unit = { if (!viewModel.back()) onExit() }
    val open = state.openGoalId
    // One per open goal, held above the details so their scroll position survives the editor (AC6.8).
    val detailListState = rememberSaveable(open, saver = LazyListState.Saver) { LazyListState() }
    val form = state.form
    when {
        form != null -> GoalEditorScreen(
            form = form,
            tasks = state.formTasks,
            today = today,
            isDeleting = state.isDeleting,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            actions = remember(viewModel) { GoalFormActions.of(viewModel) },
        )
        open == null -> GoalListScreen(
            state = state,
            listState = listState,
            today = today,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onRetry = viewModel::retryGoals,
            onOpenGoal = viewModel::openGoal,
            onNewGoal = viewModel::startNewGoal,
            onNewGoalFocused = viewModel::formOpenerFocused,
        )
        else -> GoalDetailScreen(
            state = state,
            listState = detailListState,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onRetry = viewModel::retryDetail,
            onEdit = viewModel::editOpenGoal,
            onEditFocused = viewModel::formOpenerFocused,
            onSetStatus = viewModel::setStatus,
            tasks = GoalTaskActions(
                pendingCompletion = pendingCompletion,
                onCreate = { onCreateTask(open) },
                onLink = viewModel::openPicker,
                onOpen = { onOpenTask(it.id) },
                onSetCompleted = onSetCompleted,
                onUnlink = viewModel::unlink,
            ),
            today = today,
        )
    }

    if (form?.confirmingDiscard == true) {
        // Over the editor, like the task editor's: Back or a tap outside keeps editing.
        AlertDialog(
            onDismissRequest = viewModel::keepEditing,
            title = { Text(PlannerText.DISCARD_TITLE) },
            text = { Text(PlannerText.DISCARD_TEXT) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDiscard, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(PlannerText.DISCARD)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::keepEditing, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(PlannerText.KEEP_EDITING)
                }
            },
        )
    }
    form?.conflict?.takeIf { it.question.isOpen }?.let { conflict ->
        EditorConflictPrompt(
            kind = EditorKind.GOAL,
            conflict = conflict.question,
            rows = goalConflictRows(conflict, LocalTaskDateFormat.current),
            onAnswer = viewModel::answerConflict,
            onSave = viewModel::saveWithAnswers,
            onDismiss = viewModel::dismissConflict,
        )
    }
    state.deleteConfirmation?.let { confirmation ->
        // Names the saved goal (AC6.6); Back or a tap outside cancels and keeps the editor's edits, except while it runs.
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text(GoalsText.deleteTitle(confirmation.name)) },
            text = { Text(GoalsText.DELETE_TEXT) },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmDelete,
                    enabled = !state.isDeleting,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(GoalsText.DELETE) }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissDelete,
                    enabled = !state.isDeleting,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(GoalsText.CANCEL) }
            },
        )
    }
    // Completing a task with open subtasks asks first, as everywhere else (D-91).
    subtaskChoice?.let { OpenSubtasksDialog(it.open, it.total, onChoose = onChooseOpenSubtasks, onCancel = onCancelOpenSubtasks) }
    form?.picking?.let { field ->
        DueDatePickerDialog(
            initial = form.dateOf(field) ?: maxOf(today, form.startDate ?: today),
            title = GoalsText.chooseDate(field),
            confirmText = PlannerText.USE_DATE,
            onPick = viewModel::pickDate,
            onDismiss = viewModel::dismissDatePicker,
        )
    }
    state.picker?.let { picker ->
        GoalLinkSheet(
            picker = picker,
            search = linkSearch,
            goalNames = (state.goals as? GoalListState.Loaded)?.goals?.associate { it.goal.id to it.goal.name }.orEmpty() +
                // A new goal is named as its form does, once it has a title.
                listOfNotNull(form?.takeIf { it.goalId == null && it.name.isNotBlank() }?.let { it.newGoalId to it.name.trim() }),
            pending = state.pendingLinks,
            currentWeek = currentWeek,
            today = today,
            listState = linkListState,
            actions = linkSearchActions,
            onLink = viewModel::requestLink,
            onConfirmReplace = viewModel::confirmReplace,
            onDismissReplace = viewModel::dismissReplace,
            onDismiss = viewModel::dismissPicker,
            onRetryNotice = viewModel::retrySheetWrite,
            onDismissNotice = viewModel::dismissSheetNotice,
            isLinkedHere = { task -> if (picker.inForm) form?.isLinked(task) == true else task.goalId == picker.goalId },
        )
    }
}

/**
 * The goal list: one card per goal of every type, oldest first, with its totals and capped bar; achieved outcomes are in a
 * group of their own at the end. The round "New goal" button.
 */
@Composable
private fun GoalListScreen(
    state: GoalsUiState,
    listState: LazyListState,
    today: LocalDate,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenGoal: (GoalId) -> Unit,
    onNewGoal: () -> Unit,
    onNewGoalFocused: () -> Unit,
) {
    ListScreen(
        title = GoalsText.GOALS,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNewGoal,
                modifier = Modifier.takesFocusWhen(state.focusFormOpener, onNewGoalFocused),
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(PlannerIcons.Add, contentDescription = GoalsText.NEW_GOAL)
            }
        },
    ) {
        when (val goals = state.goals) {
            GoalListState.Loading -> LoadingBody()
            GoalListState.Failed -> FailedBody(GoalsText.LOAD_FAILED, onRetry)
            is GoalListState.Loaded -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = ListBottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (goals.goals.isEmpty()) {
                    item(key = "goals-empty") {
                        Text(
                            text = GoalsText.EMPTY,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth().padding(vertical = 16.dp),
                        )
                    }
                }
                val (achieved, others) = goals.goals.partition { it.goal.status == GoalStatus.ACHIEVED }
                items(others, key = { it.goal.id.value }) { summary ->
                    GoalCard(summary, today, onClick = { onOpenGoal(summary.goal.id) })
                }
                if (achieved.isNotEmpty()) {
                    item(key = "goals-achieved") {
                        Text(
                            text = GoalsText.ACHIEVED_GROUP,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()
                                .padding(top = 12.dp).semantics { heading() },
                        )
                    }
                    items(achieved, key = { it.goal.id.value }) { summary ->
                        GoalCard(summary, today, onClick = { onOpenGoal(summary.goal.id) })
                    }
                }
            }
        }
    }
}

/**
 * One goal card, a single button read as [GoalsText.cardLabel], with the decorative capped bar. An outcome adds its status,
 * and its target date with the time text when it has one; without tasks it has neither percentage nor bar.
 */
@Composable
private fun GoalCard(summary: GoalSummary, today: LocalDate, onClick: () -> Unit) {
    val goal = summary.goal
    val dates = LocalTaskDateFormat.current
    val label = GoalsText.cardLabel(summary, today, dates)
    val isOutcome = goal.kind == GoalKind.OUTCOME
    Surface(
        shape = CardShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier
            .widthIn(max = ListMaxContentWidth)
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val name: @Composable (Modifier) -> Unit = {
                Text(goal.name, it, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            }
            if (isOutcome && LocalDensity.current.fontScale < LARGE_TEXT) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    name(Modifier.weight(1f))
                    GoalStatusChip(goal.status)
                }
            } else {
                name(Modifier)
                if (isOutcome) GoalStatusChip(goal.status)
            }
            val small = MaterialTheme.typography.bodyMedium
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            GoalsText.cardTarget(goal, dates)?.let { target ->
                EndsRow {
                    Text(target, style = small, color = muted)
                    goalTime(goal, today)?.let { GoalTimeText(it, small) }
                }
            }
            EndsRow {
                Text(GoalsText.progressText(summary), style = small, color = muted)
                GoalsText.percentText(summary)?.let { Text(it, style = small, color = muted) }
            }
            if (!isOutcome || summary.linkedCount > 0) GoalBar(summary.progress)
        }
    }
}

/** Its two children at both ends of one line, or the second under the first when they don't fit beside each other. */
@Composable
internal fun EndsRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) { content() }
}

/** An outcome's status as an icon and a word, so its color is never the only sign. */
@Composable
internal fun GoalStatusChip(status: GoalStatus) {
    val colors = MaterialTheme.colorScheme
    val (icon, container, content) = when (status) {
        GoalStatus.ACTIVE -> Triple(PlannerIcons.Goals, colors.surfaceVariant, colors.primary)
        GoalStatus.PAUSED -> Triple(PlannerIcons.Pause, colors.surfaceVariant, colors.onSurfaceVariant)
        GoalStatus.ACHIEVED -> Triple(PlannerIcons.Check, colors.primary, colors.onPrimary)
    }
    Surface(color = container, contentColor = content, shape = CircleShape) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 8.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(GoalsText.statusName(status), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The time text; overdue has an icon and says so in words, besides the error color. */
@Composable
internal fun GoalTimeText(time: GoalTime, style: TextStyle) {
    val color = if (time.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (time.isOverdue) Icon(PlannerIcons.ErrorOutline, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(time.text, style = style, color = color, fontWeight = if (time.isOverdue) FontWeight.SemiBold else null)
    }
}

/**
 * The progress bar, filled to [GoalProgress.fraction] (capped at 100%). Decorative: the text beside it says the same, so it
 * has no semantics at all.
 */
@Composable
internal fun GoalBar(progress: GoalProgress) = LinearProgressIndicator(
    progress = { progress.fraction },
    modifier = Modifier.padding(top = 2.dp).fillMaxWidth().height(6.dp).clearAndSetSemantics { },
    trackColor = MaterialTheme.colorScheme.surfaceVariant,
    gapSize = 0.dp,
    drawStopIndicator = {},
)

/** How often, and how many times, a one-shot focus move is tried while a page or dialog window appears (about 1 s). */
private const val FORM_FOCUS_RETRY_MS = 50L
private const val FORM_FOCUS_ATTEMPTS = 20

/**
 * Moves focus to this control once [requested] turns true, then calls [onHandled]. The request is retried while a
 * dialog window opens or closes, until the control reports focus. Buttons take focus only with a keyboard by default,
 * so the control is focusable in touch mode from the request until focus leaves it (the task editor's pattern).
 */
@Composable
internal fun Modifier.takesFocusWhen(requested: Boolean, onHandled: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    var touchFocusable by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val handled by rememberUpdatedState(onHandled)
    LaunchedEffect(requested) {
        if (!requested) return@LaunchedEffect
        touchFocusable = true
        for (attempt in 1..FORM_FOCUS_ATTEMPTS) {
            if (focused) break
            try {
                focus.requestFocus()
            } catch (e: IllegalStateException) {
                // Not attached yet: tried again after the delay.
            }
            delay(FORM_FOCUS_RETRY_MS)
        }
        handled()
    }
    return this
        .focusRequester(focus)
        .then(if (touchFocusable) Modifier.focusProperties { canFocus = true } else Modifier)
        .onFocusChanged { state ->
            if (state.isFocused) {
                focused = true
            } else if (focused) {
                focused = false
                touchFocusable = false
            }
        }
}
