package app.dayflow.goals.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputField
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalProgress
import app.dayflow.goals.GoalSummary
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.TaskSearchUiState
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.planner.rememberWeekdayNames
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlinx.datetime.LocalDate

private val CardShape = RoundedCornerShape(12.dp)

/** Bottom list padding, so the floating New goal button never covers the last card. */
private val ListBottomPadding = 96.dp

/**
 * Goals (V2 section 4), drawn for the planner's Goals destination from [viewModel]'s state: the goal list or one goal's
 * details, with the goal form, the delete confirmation and the link sheet over them. Back inside Goals closes the
 * details ([GoalsViewModel.back]); Back on the list calls [onExit] (the planner's return to the Profile page).
 * [onOpenTask] opens a linked task's details page over Goals. [listState] is hoisted by the caller. The link sheet
 * ([GoalLinkSheet]) draws [linkSearch], the root's second search state, and sends its search input to
 * [linkSearchActions]; [linkListState], [currentWeek] and [today] are for its results and filter sheet.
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
    if (open == null) {
        GoalListScreen(
            state = state,
            listState = listState,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onRetry = viewModel::retryGoals,
            onOpenGoal = viewModel::openGoal,
            onNewGoal = viewModel::startNewGoal,
        )
    } else {
        GoalDetailScreen(
            state = state,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onRetry = viewModel::retryDetail,
            onEdit = viewModel::editOpenGoal,
            onDelete = viewModel::requestDelete,
            onLinkTask = viewModel::openPicker,
            onUnlink = viewModel::unlink,
            onOpenTask = onOpenTask,
            today = today,
        )
    }

    state.form?.let { form ->
        GoalFormDialog(
            form = form,
            onNameChange = viewModel::updateName,
            onSelectKind = viewModel::selectKind,
            onTargetChange = viewModel::updateTarget,
            onUnitChange = viewModel::updateUnit,
            onCurrentChange = viewModel::updateCurrent,
            onSave = viewModel::saveForm,
            onDismiss = viewModel::dismissForm,
        )
    }
    state.deleteConfirmation?.let { confirmation ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDelete,
            title = { Text(GoalsText.deleteTitle(confirmation.name)) },
            text = { Text(GoalsText.DELETE_TEXT) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete, enabled = !state.isDeleting) { Text(GoalsText.DELETE) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDelete, enabled = !state.isDeleting) { Text(GoalsText.CANCEL) }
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
) {
    ListScreen(
        title = GoalsText.GOALS,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNewGoal,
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
 * (each opens its task details, with Unlink) under "Link task", and "Delete goal". The toolbar title is "Goal"; the
 * bottom button is "Edit goal".
 */
@Composable
private fun GoalDetailScreen(
    state: GoalsUiState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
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
        bottomBar = {
            if (detail != null) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Button(
                        onClick = onEdit,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
                    ) { Text(GoalsText.EDIT_GOAL) }
                }
            }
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
            is GoalDetailState.Loaded -> {
                val summary = loaded.detail.summary
                val goal = summary.goal
                val ranges = LocalWeekRangeFormat.current
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                    modifier = Modifier.fillMaxSize(),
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
                    item(key = "delete") {
                        TextButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp),
                        ) {
                            Icon(PlannerIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(GoalsText.DELETE_GOAL, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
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
 * The New goal or Edit goal form: Name, Type (Numeric target | Completed tasks) with one help line, Target, and for a
 * numeric goal Unit (optional) and Current value. Errors show under their fields after the first Save. Create (or
 * Save) reads "Saving…" while it writes; Back and tapping outside cancel.
 */
@Composable
private fun GoalFormDialog(
    form: GoalFormState,
    onNameChange: (String) -> Unit,
    onSelectKind: (GoalKind) -> Unit,
    onTargetChange: (String) -> Unit,
    onUnitChange: (String) -> Unit,
    onCurrentChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val enabled = !form.isSaving
    val numeric = form.kind == GoalKind.NUMERIC
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (form.goalId == null) GoalsText.NEW_GOAL else GoalsText.EDIT_GOAL) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GoalTextField(GoalsText.NAME, form.name, form.errorFor(GoalInputField.NAME)?.let(GoalsText::inputError), enabled, onNameChange)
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
                    Text(GoalsText.SAVE_FAILED, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    when {
                        form.isSaving -> GoalsText.SAVING
                        form.goalId == null -> GoalsText.CREATE
                        else -> GoalsText.SAVE
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(GoalsText.CANCEL)
            }
        },
    )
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
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().semantics { if (errorText != null) error(errorText) },
    )
}
