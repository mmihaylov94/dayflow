package app.dayflow.goals.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.goals.GoalInputField
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.EditorActions
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.TopBarDeleteAction
import app.dayflow.task.Task
import kotlinx.datetime.LocalDate

/** So many tasks the form lists at first; the page has no lazy list, as its text fields must stay. */
private const val FIRST_TASKS = 50

/** The goal editor's callbacks, all on [GoalsViewModel]; see [of]. */
internal class GoalFormActions(
    val onName: (String) -> Unit,
    val onKind: (GoalKind) -> Unit,
    val onTarget: (String) -> Unit,
    val onUnit: (String) -> Unit,
    val onCurrent: (String) -> Unit,
    val onDescription: (String) -> Unit,
    val onPlan: (String) -> Unit,
    val onStatus: (GoalStatus) -> Unit,
    val onPickDate: (GoalDateField) -> Unit,
    val onClearDate: (GoalDateField) -> Unit,
    val onLinkTask: () -> Unit,
    val onUnlink: (Task) -> Unit,
    val onSave: () -> Unit,
    val onRequestClose: () -> Unit,
    val onDelete: () -> Unit,
    val onFocusHandled: () -> Unit,
) {
    companion object {
        fun of(viewModel: GoalsViewModel) = GoalFormActions(
            onName = viewModel::updateName,
            onKind = viewModel::selectKind,
            onTarget = viewModel::updateTarget,
            onUnit = viewModel::updateUnit,
            onCurrent = viewModel::updateCurrent,
            onDescription = viewModel::updateDescription,
            onPlan = viewModel::updatePlan,
            onStatus = viewModel::updateStatus,
            onPickDate = viewModel::openDatePicker,
            onClearDate = viewModel::clearDate,
            onLinkTask = viewModel::openPickerInForm,
            onUnlink = viewModel::unlinkInForm,
            onSave = viewModel::saveForm,
            onRequestClose = viewModel::requestCloseForm,
            onDelete = viewModel::requestDelete,
            onFocusHandled = viewModel::formFocusHandled,
        )
    }
}

/**
 * The full-screen Create goal / Edit goal editor (post-v2 smoke fixes AC6.4), built like the task editor: the plum
 * [CompactTopBar] with Back and the title, for Edit goal the light-red [TopBarDeleteAction] "Delete goal" at its top right,
 * the scrolling fields, and Cancel with Create or Save ([EditorActions]) pinned at the bottom above the navigation bar or the
 * keyboard. Type is one row per kind with a line of help; a saved outcome has none, as it stays one (D-218). A numeric or
 * completed-tasks goal then has its target, unit and current value, and an outcome its description, dates, plan, status and
 * [tasks], which are stored with Save.
 *
 * Errors show under their fields after the first Save, which also moves to the first one. Create (or Save) reads "Saving…" while
 * it writes; while it writes or a delete runs ([isDeleting]) every control is disabled and Back does nothing. Cancel and Back
 * close an unchanged form at once and ask "Discard changes?" for a changed one ([GoalsViewModel.requestCloseForm]). A failed
 * save keeps the values, adds the failure line (announced politely) and moves focus to Save. Snackbar messages (a failed
 * delete's Retry) show here too.
 */
@Composable
internal fun GoalEditorScreen(
    form: GoalFormState,
    tasks: List<Task>,
    today: LocalDate,
    isDeleting: Boolean,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    actions: GoalFormActions,
) {
    // System Back goes through GoalsViewModel.back: the delete confirmation, the discard question, then the form.
    backHandler(true, onBack)
    val enabled = !form.isSaving && !isDeleting
    Scaffold(
        modifier = Modifier.testTag(GoalsScreenTestTags.EDITOR),
        topBar = {
            CompactTopBar(
                title = if (form.goalId == null) GoalsText.CREATE_GOAL else GoalsText.EDIT_GOAL,
                enabled = enabled,
                onBack = actions.onRequestClose,
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                trailing = if (form.goalId != null) {
                    { TopBarDeleteAction(GoalsText.DELETE_GOAL, enabled = enabled, onClick = actions.onDelete) }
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
                onCancel = actions.onRequestClose,
                onSave = actions.onSave,
                cancelLabel = GoalsText.CANCEL,
                saveModifier = Modifier.takesFocusWhen(form.focus == GoalFormFocus.SAVE, actions.onFocusHandled),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(rememberScrollState())
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (form.isFromDeletedGoal) {
                Text(
                    text = GoalsText.FROM_DELETED_GOAL,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            val isOutcome = form.kind == GoalKind.OUTCOME
            GoalTextField(form, GoalInputField.NAME, if (isOutcome) GoalsText.TITLE else GoalsText.NAME, form.name, enabled, actions.onName, actions)
            if (form.goalId == null || !isOutcome) {
                val kinds = if (form.goalId == null) GoalKind.entries else GoalKind.entries - GoalKind.OUTCOME
                GoalKindChoice(kinds, selected = form.kind, enabled = enabled, onSelect = actions.onKind)
            }
            if (isOutcome) OutcomeFields(form, tasks, today, enabled, actions) else AmountFields(form, enabled, actions)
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

/** What a goal that counts has: a target, and a numeric one its unit and current value. */
@Composable
private fun AmountFields(form: GoalFormState, enabled: Boolean, actions: GoalFormActions) {
    val numeric = form.kind == GoalKind.NUMERIC
    GoalTextField(
        form, GoalInputField.TARGET, if (numeric) GoalsText.TARGET else GoalsText.TARGET_TASKS, form.targetText, enabled, actions.onTarget, actions,
        keyboard = if (numeric) KeyboardType.Decimal else KeyboardType.Number,
    )
    if (!numeric) return
    GoalTextField(
        form, GoalInputField.UNIT, GoalsText.UNIT, form.unit, enabled, actions.onUnit, actions,
        placeholder = GoalsText.UNIT_HINT,
    )
    GoalTextField(
        form, GoalInputField.CURRENT, GoalsText.CURRENT, form.currentText, enabled, actions.onCurrent, actions,
        keyboard = KeyboardType.Decimal,
        placeholder = "0",
    )
}

/** What an outcome has instead (D-218): a description, two dates, a plan, a status and its tasks. */
@Composable
private fun OutcomeFields(form: GoalFormState, tasks: List<Task>, today: LocalDate, enabled: Boolean, actions: GoalFormActions) {
    GoalTextField(
        form, GoalInputField.DESCRIPTION, GoalsText.DESCRIPTION, form.description, enabled, actions.onDescription, actions,
        placeholder = GoalsText.DESCRIPTION_HINT,
        lines = 3..8,
    )
    val datesError = form.errorFor(GoalInputField.DATES)?.let { GoalsText.inputError(it, form.kind) }
    Column {
        HorizontalDivider()
        GoalDateField.entries.forEach { field ->
            val takesFocus = field == GoalDateField.START && form.movesTo(GoalInputField.DATES)
            GoalDateRow(field, form.dateOf(field), enabled, actions, Modifier.takesFocusWhen(takesFocus, actions.onFocusHandled))
            HorizontalDivider()
        }
        if (datesError != null) {
            Text(
                text = datesError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp).semantics {
                    liveRegion = LiveRegionMode.Polite
                    error(datesError)
                },
            )
        }
    }
    GoalTextField(
        form, GoalInputField.PLAN, GoalsText.PLAN, form.plan, enabled, actions.onPlan, actions,
        placeholder = GoalsText.PLAN_HINT,
        lines = 6..12,
    )
    FieldHeading(GoalsText.STATUS)
    GoalStatusChoice(form.status, enabled, actions.onStatus)
    FormTasks(form, tasks, today, enabled, actions)
}

@Composable
private fun FieldHeading(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = modifier.padding(top = 8.dp).semantics { heading() })

/** One date: what it is, or "Not set", with Set or Change and, once it is set, its own Clear. */
@Composable
private fun GoalDateRow(field: GoalDateField, date: LocalDate?, enabled: Boolean, actions: GoalFormActions, changeModifier: Modifier) {
    FlowRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(
                text = GoalsText.dateName(field),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = date?.let { LocalTaskDateFormat.current.dayMonth(it, withYear = true) } ?: GoalsText.NOT_SET,
                style = if (date == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
            )
        }
        Row {
            val change = if (date == null) GoalsText.SET else GoalsText.CHANGE
            DateButton(change, field, enabled, changeModifier) { actions.onPickDate(field) }
            if (date != null) DateButton(GoalsText.CLEAR, field, enabled) { actions.onClearDate(field) }
        }
    }
}

@Composable
private fun DateButton(text: String, field: GoalDateField, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = GoalsText.dateAction(text, field) },
    ) { Text(text) }
}

/** The outcome's tasks as Save would leave them, with Unlink, and "Link task" over them. */
@Composable
private fun FormTasks(form: GoalFormState, tasks: List<Task>, today: LocalDate, enabled: Boolean, actions: GoalFormActions) {
    FlowRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        FieldHeading(if (tasks.isEmpty()) GoalsText.TASKS else "${GoalsText.TASKS} · ${tasks.size}", Modifier.padding(bottom = 8.dp))
        TextButton(onClick = actions.onLinkTask, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text(GoalsText.LINK_TASK) }
    }
    if (tasks.isEmpty()) {
        Text(
            text = if (form.goalId == null) GoalsText.NO_TASKS_IN_NEW_FORM else GoalsText.NO_TASKS_IN_FORM,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val shown = if (showsAll) tasks else tasks.take(FIRST_TASKS)
    Column {
        HorizontalDivider()
        shown.forEach { task ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                GoalTaskText(task, today, Modifier.weight(1f).heightIn(min = 52.dp).padding(vertical = 8.dp))
                UnlinkButton(task, enabled = enabled, onClick = { actions.onUnlink(task) })
            }
            HorizontalDivider()
        }
        if (shown.size < tasks.size) {
            TextButton(onClick = { showsAll = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(GoalsText.showAllTasks(tasks.size)) }
        }
    }
}

/** The form's Type choice: one radio row per kind, each at least 48 dp high, with what it is for. */
@Composable
private fun GoalKindChoice(kinds: List<GoalKind>, selected: GoalKind, enabled: Boolean, onSelect: (GoalKind) -> Unit) {
    FieldHeading(GoalsText.TYPE)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        kinds.forEach { kind ->
            ChoiceRow(GoalsText.kindName(kind), GoalsText.kindHelp(kind), selected == kind, enabled) { onSelect(kind) }
            HorizontalDivider()
        }
    }
}

@Composable
private fun ChoiceRow(name: String, help: String?, isSelected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        RadioButton(selected = isSelected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (help != null) {
                Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** What a segment adds around its label: 12 dp padding each side and the borders, rounded up. It has no check. */
private val SegmentChrome = 28.dp

/**
 * The outcome's status: three segmented buttons when every word of every label fits its share of the width at the current
 * font scale; otherwise (a narrow window or large text) three full-width radio rows. Both are single-choice groups whose
 * options are announced as radio buttons with their selected state.
 */
@Composable
private fun GoalStatusChoice(selected: GoalStatus, enabled: Boolean, onSelect: (GoalStatus) -> Unit) {
    val statuses = GoalStatus.entries
    val labelStyle = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val segmentPx = with(density) { (maxWidth / statuses.size - SegmentChrome).toPx() }
        val fits = segmentLabelsFit(statuses.map(GoalsText::statusName), segmentPx) { word ->
            measurer.measure(word, labelStyle, softWrap = false, maxLines = 1).size.width.toFloat()
        }
        if (fits) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                statuses.forEachIndexed { index, status ->
                    SegmentedButton(
                        selected = selected == status,
                        onClick = { onSelect(status) },
                        enabled = enabled,
                        shape = SegmentedButtonDefaults.itemShape(index, statuses.size),
                        // A strong fill instead of the check, which three labels have no room for on a small phone.
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = MaterialTheme.colorScheme.primary,
                            activeContentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        icon = {},
                        modifier = Modifier.heightIn(min = 48.dp),
                        label = { Text(GoalsText.statusName(status)) },
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                statuses.forEach { status ->
                    ChoiceRow(GoalsText.statusName(status), help = null, selected == status, enabled) { onSelect(status) }
                }
            }
        }
    }
}

/**
 * Whether every word of every label fits [segmentWidth] (pixels), each word measured by [measure]: then a segmented
 * choice wraps its labels only between words. False when there is no room at all. Pure.
 */
internal fun segmentLabelsFit(labels: List<String>, segmentWidth: Float, measure: (String) -> Float): Boolean =
    segmentWidth > 0f && labels.all { label -> label.split(' ').filter { it.isNotEmpty() }.all { measure(it) <= segmentWidth } }

/** A refused Save moves to [field], the first one with an error. */
private fun GoalFormState.movesTo(field: GoalInputField): Boolean =
    focus == GoalFormFocus.ERROR && !confirmingDiscard && errors.firstOrNull()?.field == field

/** A field of the form with its error. [lines] is null for one line; a longer text scrolls inside its field. */
@Composable
private fun GoalTextField(
    form: GoalFormState,
    field: GoalInputField,
    label: String,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    actions: GoalFormActions,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String? = null,
    lines: IntRange? = null,
) {
    val errorText = form.errorFor(field)?.let { GoalsText.inputError(it, form.kind) }
    val takesFocus = form.movesTo(field) || (field == GoalInputField.NAME && form.focus == GoalFormFocus.NAME && !form.confirmingDiscard)
    // Sentences only for what is written in sentences (V2.1 AC3.1); Target, Unit and Current keep None.
    val isSentence = field == GoalInputField.NAME || lines != null
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = errorText != null,
        supportingText = errorText?.let { { Text(it) } },
        singleLine = lines == null,
        minLines = lines?.first ?: 1,
        maxLines = lines?.last ?: 1,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            capitalization = if (isSentence) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            keyboardType = keyboard,
        ),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .takesFocusWhen(takesFocus, actions.onFocusHandled)
            .fillMaxWidth()
            .semantics { if (errorText != null) error(errorText) },
    )
}
