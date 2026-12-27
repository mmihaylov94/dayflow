package app.dayflow.goals.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputField
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalProgress
import app.dayflow.goals.GoalSummary
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.EditorActions
import app.dayflow.planner.EditorConflictPrompt
import app.dayflow.planner.EditorKind
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PlannerText
import app.dayflow.planner.TaskSearchUiState
import app.dayflow.planner.TopBarDeleteAction
import app.dayflow.planner.goalConflictRows
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.planner.rememberWeekdayNames
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

private val CardShape = RoundedCornerShape(12.dp)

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
 * [onOpenTask] opens a linked task's details page over Goals. The link sheet ([GoalLinkSheet]) draws [linkSearch], the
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
            isDeleting = state.isDeleting,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onNameChange = viewModel::updateName,
            onSelectKind = viewModel::selectKind,
            onTargetChange = viewModel::updateTarget,
            onUnitChange = viewModel::updateUnit,
            onCurrentChange = viewModel::updateCurrent,
            onSave = viewModel::saveForm,
            onRequestClose = viewModel::requestCloseForm,
            onDelete = viewModel::requestDelete,
            onFocusHandled = viewModel::formFocusHandled,
        )
        open == null -> GoalListScreen(
            state = state,
            listState = listState,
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
            onLinkTask = viewModel::openPicker,
            onUnlink = viewModel::unlink,
            onOpenTask = onOpenTask,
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
            rows = goalConflictRows(conflict),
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
    state.picker?.let { picker ->
        GoalLinkSheet(
            picker = picker,
            search = linkSearch,
            goalNames = (state.goals as? GoalListState.Loaded)?.goals?.associate { it.goal.id to it.goal.name }.orEmpty(),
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
        )
    }
}

/** The goal list: one card per goal, oldest first, with its totals and capped bar; the round "New goal" button. */
@Composable
private fun GoalListScreen(
    state: GoalsUiState,
    listState: LazyListState,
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
                items(goals.goals, key = { it.goal.id.value }) { summary ->
                    GoalCard(summary, onClick = { onOpenGoal(summary.goal.id) })
                }
            }
        }
    }
}

/** One goal card, a single button read as "{name}, {totals}", with the decorative capped bar. */
@Composable
private fun GoalCard(summary: GoalSummary, onClick: () -> Unit) {
    val label = GoalsText.cardLabel(summary)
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
            Text(
                text = summary.goal.name,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
            Text(
                text = GoalsText.progressText(summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GoalBar(summary.progress, label = null)
        }
    }
}

/**
 * The progress bar, filled to [GoalProgress.fraction] (capped at 100%). With a [label] it is announced as a progress
 * bar with its capped percentage; without one it is decorative and has no semantics at all ([clearAndSetSemantics]),
 * so a goal card is read only by its label, which carries the actual totals.
 */
@Composable
private fun GoalBar(progress: GoalProgress, label: String?) {
    val modifier = Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp)
    LinearProgressIndicator(
        progress = { progress.fraction },
        modifier = if (label == null) {
            modifier.clearAndSetSemantics { }
        } else {
            modifier.semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(progress.fraction, 0f..1f)
            }
        },
        drawStopIndicator = {},
    )
}

/**
 * A goal's details: name, kind, the actual totals and the capped bar, a note for a numeric goal, then the linked tasks
 * (each opens its task details, with Unlink) under "Link task". The toolbar title is "Goal"; the bottom button is
 * "Edit goal", which opens the full-screen editor, the only place with "Delete goal" (post-v2 smoke fixes AC6.6). The
 * list's [listState] is held by [GoalsDestination], so its position survives the editor.
 */
@Composable
private fun GoalDetailScreen(
    state: GoalsUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onEditFocused: () -> Unit,
    onLinkTask: () -> Unit,
    onUnlink: (Task) -> Unit,
    onOpenTask: (TaskId) -> Unit,
    today: LocalDate,
) {
    val detail = (state.detail as? GoalDetailState.Loaded)?.detail
    val names = rememberWeekdayNames()
    val dates = LocalTaskDateFormat.current
    val is24Hour = rememberIs24HourFormat()
    ListScreen(
        title = GoalsText.GOAL,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = { if (detail != null) EditGoalBar(onEdit, focusRequested = state.focusFormOpener, onFocused = onEditFocused) },
    ) {
        when (val loaded = state.detail) {
            GoalDetailState.Loading -> LoadingBody()
            GoalDetailState.Failed -> FailedBody(GoalsText.DETAIL_FAILED, onRetry)
            GoalDetailState.Missing -> Text(
                text = GoalsText.GOAL_MISSING,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(24.dp),
            )
            is GoalDetailState.Loaded -> {
                val summary = loaded.detail.summary
                val goal = summary.goal
                val ranges = LocalWeekRangeFormat.current
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                    modifier = Modifier.fillMaxSize().testTag(GoalsScreenTestTags.DETAIL_LIST),
                ) {
                    item(key = "header") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = goal.name,
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                text = GoalsText.kindLine(goal.kind),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = GoalsText.progressText(summary),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            GoalBar(summary.progress, label = GoalsText.PROGRESS)
                            if (goal.kind == GoalKind.NUMERIC) {
                                Text(
                                    text = GoalsText.NUMERIC_NOTE,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(Modifier.padding(top = 16.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                                Text(
                                    text = GoalsText.LINKED_TASKS_HEADING,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f).semantics { heading() },
                                )
                                Text(
                                    text = loaded.detail.linkedTasks.size.toString(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = onLinkTask, modifier = Modifier.heightIn(min = 48.dp)) {
                                Icon(PlannerIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(GoalsText.LINK_TASK, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                    if (loaded.detail.linkedTasks.isEmpty()) {
                        item(key = "linked-empty") {
                            Text(
                                text = GoalsText.NO_LINKED_TASKS,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    items(loaded.detail.linkedTasks, key = { it.id.value }) { task ->
                        val meta = linkedTaskParts(
                            weekShown = task.weekStart?.let { ranges.formatForDisplay(it) },
                            weekSpoken = task.weekStart?.let { ranges.format(it) },
                            day = goalRowDayParts(task, today, names, dates, is24Hour),
                            completed = task.isCompleted,
                        )
                        LinkedTaskRow(
                            task = task,
                            meta = meta,
                            pending = task.id in state.pendingLinks,
                            onOpen = { onOpenTask(task.id) },
                            onUnlink = { onUnlink(task) },
                        )
                    }
                }
            }
        }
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

/**
 * A linked task: its title (struck through when completed) and "{week or Backlog} · {day} · Completed" ([linkedTaskParts];
 * the day tells occurrences of one week apart), with Unlink.
 */
@Composable
private fun LinkedTaskRow(task: Task, meta: List<GoalRowPart>, pending: Boolean, onOpen: () -> Unit, onUnlink: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClick = onOpen)
                    .padding(vertical = 8.dp)
                    .semantics(mergeDescendants = true) {},
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                    ),
                    color = if (task.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                GoalRowMeta(meta, MaterialTheme.typography.bodySmall)
            }
            TextButton(
                onClick = onUnlink,
                enabled = !pending,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = GoalsText.unlinkLabel(task.title) },
            ) { Text(GoalsText.UNLINK) }
        }
        HorizontalDivider()
    }
}

/**
 * The full-screen Create goal / Edit goal editor (post-v2 smoke fixes AC6.4), built like the task editor: the plum
 * [CompactTopBar] with Back and the title, for Edit goal the light-red [TopBarDeleteAction] "Delete goal" at its top
 * right ([onDelete]), the scrolling fields, and Cancel with Create or Save ([EditorActions]) pinned at the bottom above
 * the navigation bar or the keyboard. The fields: Name, Type (Numeric target | Completed tasks) with one help line,
 * Target, and for a numeric goal Unit (optional) and Current value; errors show under their fields after the first Save.
 * Create (or Save) reads "Saving…" while it writes; while it writes or a delete runs ([isDeleting]) every control is
 * disabled and Back does nothing. Cancel and Back close an unchanged form at once and ask "Discard changes?" for a
 * changed one ([GoalsViewModel.requestCloseForm]). A failed save keeps the values, adds the failure line (announced
 * politely) and moves focus to Save. Snackbar messages (a failed delete's Retry) show here too.
 */
@Composable
private fun GoalEditorScreen(
    form: GoalFormState,
    isDeleting: Boolean,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onSelectKind: (GoalKind) -> Unit,
    onTargetChange: (String) -> Unit,
    onUnitChange: (String) -> Unit,
    onCurrentChange: (String) -> Unit,
    onSave: () -> Unit,
    onRequestClose: () -> Unit,
    onDelete: () -> Unit,
    onFocusHandled: () -> Unit,
) {
    // System Back goes through GoalsViewModel.back: the delete confirmation, the discard question, then the form.
    backHandler(true, onBack)
    val enabled = !form.isSaving && !isDeleting
    val numeric = form.kind == GoalKind.NUMERIC
    Scaffold(
        modifier = Modifier.testTag(GoalsScreenTestTags.EDITOR),
        topBar = {
            CompactTopBar(
                title = if (form.goalId == null) GoalsText.CREATE_GOAL else GoalsText.EDIT_GOAL,
                enabled = enabled,
                onBack = onRequestClose,
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                trailing = if (form.goalId != null) {
                    { TopBarDeleteAction(GoalsText.DELETE_GOAL, enabled = enabled, onClick = onDelete) }
                } else {
                    null
                },
            )
        },
        bottomBar = {
            EditorActions(
                saveLabel = when {
                    form.isSaving -> GoalsText.SAVING
                    form.goalId == null -> GoalsText.CREATE
                    else -> GoalsText.SAVE
                },
                enabled = enabled,
                isCompact = false,
                onCancel = onRequestClose,
                onSave = onSave,
                cancelLabel = GoalsText.CANCEL,
                saveModifier = Modifier.takesFocusWhen(form.focus == GoalFormFocus.SAVE, onFocusHandled),
            )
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
                    .widthIn(max = ListMaxContentWidth)
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GoalTextField(
                    label = GoalsText.NAME,
                    value = form.name,
                    errorText = form.errorFor(GoalInputField.NAME)?.let(GoalsText::inputError),
                    enabled = enabled,
                    onValueChange = onNameChange,
                    capitalization = KeyboardCapitalization.Sentences,
                    modifier = Modifier.takesFocusWhen(form.focus == GoalFormFocus.NAME && !form.confirmingDiscard, onFocusHandled),
                )
                Text(GoalsText.TYPE, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                GoalKindChoice(selected = form.kind, enabled = enabled, onSelect = onSelectKind)
                Text(
                    text = if (numeric) GoalsText.NUMERIC_HELP else GoalsText.LINKED_TASKS_HELP,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GoalTextField(
                    label = if (numeric) GoalsText.TARGET else GoalsText.TARGET_TASKS,
                    value = form.targetText,
                    errorText = form.errorFor(GoalInputField.TARGET)?.let(GoalsText::inputError),
                    enabled = enabled,
                    onValueChange = onTargetChange,
                    keyboard = if (numeric) KeyboardType.Decimal else KeyboardType.Number,
                )
                if (numeric) {
                    GoalTextField(
                        label = GoalsText.UNIT,
                        value = form.unit,
                        errorText = form.errorFor(GoalInputField.UNIT)?.let(GoalsText::inputError),
                        enabled = enabled,
                        onValueChange = onUnitChange,
                        placeholder = GoalsText.UNIT_HINT,
                    )
                    GoalTextField(
                        label = GoalsText.CURRENT,
                        value = form.currentText,
                        errorText = form.errorFor(GoalInputField.CURRENT)?.let(GoalsText::inputError),
                        enabled = enabled,
                        onValueChange = onCurrentChange,
                        keyboard = KeyboardType.Decimal,
                        placeholder = "0",
                    )
                }
                if (form.failed) {
                    Text(
                        text = GoalsText.SAVE_FAILED,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}

/** A goal kind's choice label: "Numeric target" or "Completed tasks". */
private fun kindChoiceLabel(kind: GoalKind): String = if (kind == GoalKind.NUMERIC) GoalsText.NUMERIC else GoalsText.LINKED_TASKS

/**
 * What a segment adds around its label: 12 dp padding each side, the 18 dp check and its 8 dp gap when selected, and
 * the borders, rounded up.
 */
private val SegmentChrome = 56.dp

/**
 * The form's Type choice: the two segmented buttons when every word of both labels fits its half of the width at the
 * current font scale, so a label wraps only between words; otherwise (a narrow window or large text) two full-width
 * radio rows, one per kind, each at least 48 dp high. Both are single-choice groups whose options are announced as
 * radio buttons with their selected state.
 */
@Composable
private fun GoalKindChoice(selected: GoalKind, enabled: Boolean, onSelect: (GoalKind) -> Unit) {
    val kinds = GoalKind.entries
    val labelStyle = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val segmentPx = with(density) { (maxWidth / kinds.size - SegmentChrome).toPx() }
        val fits = goalKindLabelsFit(kinds.map(::kindChoiceLabel), segmentPx) { word ->
            measurer.measure(word, labelStyle, softWrap = false, maxLines = 1).size.width.toFloat()
        }
        if (fits) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                kinds.forEachIndexed { index, kind ->
                    SegmentedButton(
                        selected = selected == kind,
                        onClick = { onSelect(kind) },
                        enabled = enabled,
                        shape = SegmentedButtonDefaults.itemShape(index, kinds.size),
                        label = { Text(kindChoiceLabel(kind)) },
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                kinds.forEach { kind ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = selected == kind, enabled = enabled, role = Role.RadioButton) { onSelect(kind) }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        RadioButton(selected = selected == kind, onClick = null, enabled = enabled)
                        Text(kindChoiceLabel(kind), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
}

/**
 * Whether every word of every label fits [segmentWidth] (pixels), each word measured by [measure]: then the segmented
 * Type choice wraps its labels only between words. False when there is no room at all. Pure.
 */
internal fun goalKindLabelsFit(labels: List<String>, segmentWidth: Float, measure: (String) -> Float): Boolean =
    segmentWidth > 0f && labels.all { label -> label.split(' ').filter { it.isNotEmpty() }.all { measure(it) <= segmentWidth } }

@Composable
private fun GoalTextField(
    label: String,
    value: String,
    errorText: String?,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String? = null,
    // Sentences only for the natural-language Name (V2.1 AC3.1); Target, Unit and Current keep None.
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = errorText != null,
        supportingText = errorText?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(capitalization = capitalization, keyboardType = keyboard),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.fillMaxWidth().semantics { if (errorText != null) error(errorText) },
    )
}

/** How often, and how many times, a one-shot focus move is tried while a page or dialog window appears (about 1 s). */
private const val FORM_FOCUS_RETRY_MS = 50L
private const val FORM_FOCUS_ATTEMPTS = 20

/**
 * Moves focus to this control once [requested] turns true, then calls [onHandled]. The request is retried while a
 * dialog window opens or closes, until the control reports focus. Buttons take focus only with a keyboard by default,
 * so the control is focusable in touch mode from the request until focus leaves it (the task editor's pattern).
 */
@Composable
private fun Modifier.takesFocusWhen(requested: Boolean, onHandled: () -> Unit): Modifier {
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
