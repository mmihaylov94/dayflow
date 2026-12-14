package app.dayflow.planner

import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.categoryIcon
import app.dayflow.task.categoryName
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.TASK_NOTES_MAX_CODE_POINTS
import app.dayflow.task.TASK_TITLE_MAX_CODE_POINTS
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskInputField
import app.dayflow.task.WeekStart
import app.dayflow.task.countCodePoints
import app.dayflow.theme.LocalDayflowColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.DayOfWeek
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.clickable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.launch

/** The time picker's starting time for a new reminder. */
private val DEFAULT_REMINDER_TIME = LocalTime(9, 0)

/** The time picker's starting time for a new planned time (the prototype's default). */
private val DEFAULT_PLANNED_TIME = LocalTime(9, 0)

/** Notes show a length counter only once they get close to the limit. */
private const val NOTES_COUNTER_THRESHOLD = 9_000

/** The widest the top bar content, form and action row grow; wider windows centre them (DESIGN.md "Adaptation"). */
private val MaxContentWidth = 640.dp

/**
 * Below this height between the status bar and the keyboard (or navigation bar), the editor is short (T-09): the top
 * bar scrolls with the form and the action row loses its vertical padding. It is the pinned layout's budget at default
 * text size: top bar 48 dp + action row 72 dp (12 + 48 + 12) + the Title group 100 dp (label 20, gap 4, field 56,
 * supporting text 4 + 16). It scales with larger text (R2-1), so 200% text turns short below 440 dp.
 */
private val ShortEditorHeight = 220.dp

/** Outlined fields use 8 dp corners (DESIGN.md "Shape and controls"). */
private val FieldShape = RoundedCornerShape(8.dp)

/**
 * Makes this control [target]'s focus target, focusable in touch mode too. Buttons and chips are focusable only with a
 * keyboard or D-pad by default, so a refused Save's request to focus Week, a weekday, Pick date, Reminder or Try again
 * would otherwise do nothing (D1).
 */
internal fun Modifier.touchFocusTarget(target: FieldTarget): Modifier =
    focusRequester(target.focus).focusProperties { canFocus = true }

/**
 * Where a focus request lands: the field's focus target, the area (label, field and supporting text) to show and the
 * field's error text, shown after the area so the complete error is visible even when the area does not fit, unless
 * the viewport shrinks afterwards, for example when the keyboard opens only after the scroll (P-16).
 */
internal class FieldTarget(
    val focus: FocusRequester,
    val view: BringIntoViewRequester,
    val error: BringIntoViewRequester,
)

/**
 * The full-screen task editor for creating and editing a task (AC-TF16): a compact plum top bar with Back and the screen
 * title, the scrolling form and a pinned full-width Cancel/Save row that stays above the navigation bar or the open
 * keyboard (A-11, AC-17). The form always shows Title, Category and the Notes | Subtasks slot (notes, or the inline
 * subtask rows with the I3 notice) and, below Category, the Priority pills (V2); More, collapsed by default, holds
 * Week (the week picker in editor mode), Planned day with its conflict notice and time row, Repeat with the Weekly
 * schedule, weekday chips and end controls, Reminder, and "Delete task" for a stored task. Back, Cancel and system Back all request closing.
 *
 * Focus: a new task focuses Title and opens the keyboard once ([TaskEditorState.requestsTitleFocus]); an edit opens with
 * no focus and the keyboard closed (AC-TF14). A failed save focuses its field; a field inside More is shown because the
 * state opens More with the request (AC-TF17).
 *
 * [today] is the planner's local date for the Today and Tomorrow choices. [reminderNotices] (see [reminderNotices]) show
 * under the Reminder row. [templates] fill a new task's template sheet. [weekPicker] is the open editor-mode week picker.
 * [categories] is the catalog the Category dropdown lists (V2 section 3). [goals] are the choices of the Goal row in More
 * (V2 section 4). Stateless.
 */
@Composable
fun TaskEditorScreen(
    editor: TaskEditorState,
    today: LocalDate,
    weekPicker: WeekPickerState?,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    actions: TaskEditorActions,
    reminderNotices: List<ReminderNotice>,
    templates: List<ChecklistTemplate>,
    categories: List<Category>,
    goals: List<GoalChoice> = emptyList(),
) {
    backHandler(true, actions.onRequestClose)
    val fields = editor.fields
    val editable = !(editor.isSaving || editor.isDeleting)
    val weekdayNames = rememberWeekdayNames()
    val ranges = LocalWeekRangeFormat.current
    val dates = LocalTaskDateFormat.current

    val title = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val category = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val notes = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val checklist = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val week = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val weekdays = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val dueDate = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val plannedTime = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val repeatEnd = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }
    val reminder = remember { FieldTarget(FocusRequester(), BringIntoViewRequester(), BringIntoViewRequester()) }

    // Keyboard rules (section D, point 6): a new-task entry focuses Title with the keyboard open, once; an edit opens
    // with nothing focused and the keyboard closed.
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(editor.target, editor.newTaskId, editor.requestsTitleFocus) {
        if (editor.requestsTitleFocus) {
            withFrameNanos { }
            title.focus.requestFocus()
            keyboard?.show()
            currentActions.onTitleFocusHandled()
        } else if (editor.target is EditorTarget.Existing) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    val focusRequest = editor.focusRequest
    LaunchedEffect(focusRequest) {
        if (focusRequest == null) return@LaunchedEffect
        val target = when (focusRequest.field) {
            TaskInputField.TITLE -> title
            TaskInputField.CATEGORY -> category
            TaskInputField.NOTES -> notes
            TaskInputField.CHECKLIST -> checklist
            TaskInputField.WEEK -> week
            TaskInputField.WEEKDAYS -> weekdays
            TaskInputField.DUE_DATE -> dueDate
            TaskInputField.TIME -> plannedTime
            TaskInputField.REPEAT_END -> repeatEnd
            TaskInputField.REMINDER -> reminder
        }
        withFrameNanos { } // Let More (opened with the request) compose and lay out first.
        // Focusing the read-only category field does not open its menu.
        target.focus.requestFocus()
        withFrameNanos { } // Let focus and keyboard padding settle before scrolling.
        try {
            target.view.bringIntoView()
            // Then the error text: when the area does not fit, this shows the complete error and the top of the field
            // may scroll out of view (the field stays focused and partly visible). Otherwise nothing moves. Skipped if
            // the first scroll is cancelled.
            target.error.bringIntoView()
        } catch (e: CancellationException) {
            // Leaving the editor cancels this effect; keep the request so it runs when the editor shows again.
            ensureActive()
            // Otherwise only a scroll was cancelled, by the user scrolling or another field asking to be shown. The
            // request is still done, so a later recomposition does not take focus back.
        }
        // Acknowledged only once both scrolls have ended: clearing the request restarts this effect, which would cancel
        // them.
        currentActions.onFocusRequestHandled(focusRequest.id)
    }

    // Subtask removal and Undo (AC-TF57, AC-TF58): one frame after the change, focus moves to the requested trash
    // button or to Undo, which may take focus in touch mode only for this move (so IME Next never reaches them); each
    // removal announces "Subtask removed" and each Undo "{title} restored", cleared for a frame first so a repeat is
    // spoken again. Acknowledged once done.
    val subtaskFocus = remember { SubtaskFocusRegistry() }
    val undoFocus = remember { FocusRequester() }
    var subtaskAnnouncement by remember { mutableStateOf<String?>(null) }
    val currentSubtasks by rememberUpdatedState(fields.subtasks)
    val subtaskFocusRequest = editor.subtaskFocusRequest
    LaunchedEffect(subtaskFocusRequest?.id) {
        val request = subtaskFocusRequest ?: return@LaunchedEffect
        val focusTarget = request.target
        when (focusTarget) {
            is SubtaskFocusTarget.RemoveButton -> subtaskFocus.touchFocusableRemove = focusTarget.itemId
            SubtaskFocusTarget.Undo -> subtaskFocus.undoTouchFocusable = true
        }
        subtaskAnnouncement = null
        withFrameNanos { } // Let the changed rows, the Undo bar and the focus properties compose first.
        when (focusTarget) {
            is SubtaskFocusTarget.RemoveButton -> subtaskFocus.removeButtons[focusTarget.itemId]?.requestFocusSafely()
            SubtaskFocusTarget.Undo -> undoFocus.requestFocusSafely()
        }
        val restored = request.restoredTitle
        subtaskAnnouncement = if (restored == null) {
            PlannerText.SUBTASK_REMOVED
        } else {
            val restoredId = (focusTarget as? SubtaskFocusTarget.RemoveButton)?.itemId
            val number = currentSubtasks.indexOfFirst { it.id == restoredId } + 1
            PlannerText.subtaskRestored(restored, number.coerceAtLeast(1))
        }
        withFrameNanos { } // Let focus settle; a target that did not take it stops being touch-focusable.
        when (focusTarget) {
            is SubtaskFocusTarget.RemoveButton ->
                if (subtaskFocus.focusedRemove != focusTarget.itemId &&
                    subtaskFocus.touchFocusableRemove == focusTarget.itemId
                ) {
                    subtaskFocus.touchFocusableRemove = null
                }
            SubtaskFocusTarget.Undo -> if (!subtaskFocus.undoFocused) subtaskFocus.undoTouchFocusable = false
        }
        currentActions.onSubtaskFocusHandled(request.id)
    }
    // Subtask reordering (AC-TA30 to AC-TA35): the form's scroll state and its viewport in the root, for the drag's
    // auto-scroll near the edges; each finished move is announced, cleared for a frame first so a repeat is spoken.
    val formScroll = rememberScrollState()
    var formViewport by remember { mutableStateOf<Rect?>(null) }
    val announcementScope = rememberCoroutineScope()
    val announceSubtaskMove: (String) -> Unit = { text ->
        announcementScope.launch {
            subtaskAnnouncement = null
            withFrameNanos { }
            subtaskAnnouncement = text
        }
    }

    val screenTitle = if (editor.target == EditorTarget.New) PlannerText.NEW_TASK else PlannerText.EDIT_TASK
    // Short editor (T-09): when the height left between the status bar and the keyboard (or navigation bar) cannot hold
    // the pinned top bar, the pinned action row and the Title label, field and supporting text, the top bar scrolls
    // with the form instead and a focused field shows without its label (R1-D1). Read through derivedStateOf so the
    // keyboard animation recomposes only when this flips.
    val density = LocalDensity.current
    val safeInsets = WindowInsets.safeDrawing
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val windowHeight = maxHeight
        val isShort by remember(windowHeight, density, safeInsets) {
            derivedStateOf {
                val insetsPx = safeInsets.getTop(density) + safeInsets.getBottom(density)
                val threshold = ShortEditorHeight * density.fontScale.coerceAtLeast(1f)
                windowHeight - with(density) { insetsPx.toDp() } < threshold
            }
        }
        Scaffold(
            topBar = {
                if (isShort) {
                    // Keeps a header-coloured strip behind the status bar while the top bar scrolls away.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(LocalDayflowColors.current.header)
                            .windowInsetsTopHeight(WindowInsets.safeDrawing),
                    )
                } else {
                    CompactTopBar(
                        title = screenTitle,
                        enabled = editable,
                        onBack = actions.onRequestClose,
                        insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                }
            },
            bottomBar = {
                Column {
                    PoliteAnnouncement(subtaskAnnouncement)
                    if (editor.showsSubtaskUndo) {
                        SubtaskUndoBar(
                            enabled = editable,
                            focus = undoFocus,
                            touchFocusable = subtaskFocus.undoTouchFocusable,
                            onFocusChanged = subtaskFocus::onUndoFocusChanged,
                            onUndo = actions.onUndoSubtaskRemoval,
                        )
                    }
                    EditorActions(
                        isSaving = editor.isSaving,
                        enabled = editable,
                        isCompact = isShort,
                        onCancel = actions.onRequestClose,
                        onSave = actions.onSave,
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            // The bottom bar carries the keyboard inset, so the form ends right above it with no doubled gap. The
            // whole width scrolls; the fields are centred within the content width.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .onGloballyPositioned { formViewport = it.boundsInRoot() }
                    .verticalScroll(formScroll),
            ) {
                if (isShort) {
                    CompactTopBar(
                        title = screenTitle,
                        enabled = editable,
                        onBack = actions.onRequestClose,
                        insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .widthIn(max = MaxContentWidth)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    editor.failure?.let { failure ->
                        when (failure) {
                            SaveFailure.STORAGE_ERROR -> FailureBanner(PlannerText.SAVE_FAILED, onRetry = actions.onSave)
                            SaveFailure.TASK_MISSING -> FailureBanner(PlannerText.SAVE_TASK_MISSING, onRetry = null)
                        }
                    }
                    if (editor.deleteFailed) FailureBanner(PlannerText.DELETE_FAILED, onRetry = actions.onRetryDelete)

                    val titleError = editor.errorFor(TaskInputField.TITLE)?.let { PlannerText.inputErrorMessage(it, ranges, dates) }
                    LabeledField(
                        label = PlannerText.TITLE,
                        isError = titleError != null,
                        target = title,
                        showLabelOnFocus = !isShort,
                    ) {
                        OutlinedTextField(
                            value = fields.title,
                            onValueChange = actions.onTitleChange,
                            readOnly = !editable,
                            isError = titleError != null,
                            supportingText = {
                                val counter = "${countCodePoints(fields.title.trim())} / $TASK_TITLE_MAX_CODE_POINTS"
                                Text(titleError ?: counter, Modifier.bringIntoViewRequester(title.error))
                            },
                            maxLines = 4,
                            shape = FieldShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(title.focus)
                                .semantics {
                                    hintText = PlannerText.TITLE
                                    if (titleError != null) error(titleError)
                                },
                        )
                    }

                    CategoryDropdown(
                        selected = fields.category,
                        categories = categories,
                        errorText = editor.errorFor(TaskInputField.CATEGORY)?.let { PlannerText.inputErrorMessage(it, ranges, dates) },
                        enabled = editable,
                        target = category,
                        showLabelOnFocus = !isShort,
                        onSelect = actions.onCategorySelect,
                    )

                    PriorityField(fields.priority, editable, actions.onSelectPriority)

                    ContentModeChoice(fields.contentMode, editable && editor.isChecklistLoaded, actions.onSelectContentMode)
                    if (editor.checklistLoadFailed) {
                        ChecklistLoadFailedRow(
                            saveBlocked = editor.showValidation,
                            enabled = editable,
                            target = checklist,
                            onRetry = actions.onRetryChecklist,
                        )
                    }
                    if (fields.contentMode == TaskContentMode.CHECKLIST) {
                        SubtaskRows(
                            editor = editor,
                            offersTemplates = editor.offersTemplates(templates),
                            enabled = editable,
                            target = checklist,
                            focusRegistry = subtaskFocus,
                            scrollState = formScroll,
                            viewportInRoot = { formViewport },
                            onOpenTemplates = actions.onOpenTemplatePicker,
                            onSubtaskChange = actions.onSubtaskChange,
                            onRemoveSubtask = actions.onRemoveSubtask,
                            onMoveSubtask = actions.onMoveSubtask,
                            onAnnounce = announceSubtaskMove,
                        )
                    } else {
                        NotesField(
                            notes = fields.notes,
                            errorText = editor.errorFor(TaskInputField.NOTES)?.let { PlannerText.inputErrorMessage(it, ranges, dates) },
                            enabled = editable,
                            target = notes,
                            showLabelOnFocus = !isShort,
                            onChange = actions.onNotesChange,
                        )
                    }

                    MoreToggle(expanded = editor.moreExpanded, enabled = editable, onToggle = actions.onToggleMore)
                    if (editor.moreExpanded) {
                        WeekField(
                            week = fields.week,
                            isError = editor.errorFor(TaskInputField.WEEK) != null,
                            errorText = editor.errorFor(TaskInputField.WEEK)?.let { PlannerText.inputErrorMessage(it, ranges, dates) },
                            target = week,
                            enabled = editable,
                            onOpenPicker = actions.onOpenWeekPicker,
                        )
                        HorizontalDivider()
                        DueDateField(
                            dueDate = fields.dueDate,
                            plannedTime = fields.plannedTime,
                            week = fields.week,
                            today = today,
                            conflict = editor.deadlineConflict,
                            conflictBlocks = editor.showValidation,
                            target = dueDate,
                            timeTarget = plannedTime,
                            enabled = editable,
                            onToday = actions.onSetDueToday,
                            onTomorrow = actions.onSetDueTomorrow,
                            onPick = actions.onOpenDuePicker,
                            onClear = actions.onClearDueDate,
                            onAddOrChangeTime = actions.onOpenPlannedTimePicker,
                            onRemoveTime = actions.onRemovePlannedTime,
                        )
                        HorizontalDivider()
                        RepeatField(
                            repeat = fields.repeat,
                            weekdays = fields.weekdays,
                            ruleDate = repeatRuleDate(editor.occurrence, editor.initial, fields),
                            names = weekdayNames,
                            errorText = editor.errorFor(TaskInputField.WEEKDAYS)?.let { PlannerText.inputErrorMessage(it, ranges, dates) },
                            target = weekdays,
                            enabled = editable,
                            onSelect = actions.onSelectRepeat,
                            onSelectWeeklySchedule = actions.onSelectWeeklySchedule,
                            onToggleWeekday = actions.onToggleWeekday,
                        )
                        if (fields.repeat != null) {
                            RepeatEndControls(
                                kind = fields.repeatEndKind,
                                until = fields.repeatUntil,
                                countText = fields.repeatCountText,
                                errorText = editor.errorFor(TaskInputField.REPEAT_END)
                                    ?.let { PlannerText.inputErrorMessage(it, ranges, dates) },
                                target = repeatEnd,
                                enabled = editable,
                                onSelect = actions.onSelectRepeatEnd,
                                onChangeDate = actions.onOpenRepeatEndPicker,
                                onCountChange = actions.onRepeatCountChange,
                            )
                        }
                        HorizontalDivider()
                        ReminderField(
                            reminderAt = fields.reminderAt,
                            isPassed = editor.isReminderPassed,
                            errorText = editor.reminderError?.let(PlannerText::reminderErrorMessage),
                            notices = reminderNotices,
                            target = reminder,
                            enabled = editable,
                            onSetOrChange = actions.onOpenReminderPicker,
                            onRemove = actions.onRemoveReminder,
                            onOpenNotificationSettings = actions.onOpenNotificationSettings,
                            onAllowExactTiming = actions.onAllowExactTiming,
                        )
                        HorizontalDivider()
                        EditorGoalField(
                            goalId = fields.goalId,
                            goals = goals,
                            isRecurring = fields.repeat != null,
                            enabled = editable,
                            onChoose = actions.onOpenGoalChooser,
                            replaces = editor.replacedGoal(goals)?.name,
                        )
                        if (editor.canDelete) {
                            // The button's content colour is the error colour and dims while disabled.
                            TextButton(
                                onClick = actions.onRequestDelete,
                                enabled = editable,
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(PlannerIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(PlannerText.DELETE_TASK, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (weekPicker != null && weekPicker.purpose == WeekPickerPurpose.Editor) {
        WeekPickerDialog(
            selected = weekPicker.selected,
            month = weekPicker.month,
            confirmText = PlannerText.USE_WEEK,
            onPreviousMonth = actions.onPickerPreviousMonth,
            onNextMonth = actions.onPickerNextMonth,
            onSelectWeek = actions.onPickerSelectWeek,
            onThisWeek = actions.onPickerThisWeek,
            onNextWeek = actions.onPickerNextWeek,
            onConfirm = actions.onConfirmWeekPicker,
            onDismiss = actions.onDismissWeekPicker,
            extraContent = if (editor.canMoveToInbox) {
                {
                    TextButton(onClick = actions.onMoveToInbox, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(PlannerText.MOVE_TO_INBOX)
                    }
                }
            } else {
                null
            },
        )
    }

    editor.templatePicker?.let { picker ->
        TemplatePickerSheet(
            picker = picker,
            templates = templates,
            onSelectTemplate = actions.onSelectPickerTemplate,
            onToggleItem = actions.onToggleTemplatePickerItem,
            onSelectAll = actions.onSelectAllTemplatePickerItems,
            onClear = actions.onClearTemplatePickerItems,
            onConfirm = actions.onConfirmTemplatePicker,
            onDismiss = actions.onDismissTemplatePicker,
        )
    }

    if (editor.isConfirmingDelete) {
        DeleteConfirmationDialog(
            onConfirm = actions.onConfirmDelete,
            onDismiss = actions.onDismissDelete,
            isRecurring = editor.isRecurring,
        )
    }

    editor.datePicker?.let { purpose ->
        // The planned-day picker of a task with a week allows only that week (section 9); the end date is unbounded.
        val bounds = if (purpose == DatePickerPurpose.Due) fields.week else null
        DueDatePickerDialog(
            initial = when (purpose) {
                DatePickerPurpose.Reminder -> fields.reminderAt?.date ?: fields.dueDate ?: today
                DatePickerPurpose.Due -> boundedPickerStart(fields.dueDate, bounds, today)
                DatePickerPurpose.RepeatEnd -> repeatEndPickerStart(editor, today)
            },
            bounds = bounds,
            title = when (purpose) {
                DatePickerPurpose.Due -> PlannerText.CHOOSE_DUE_DATE
                DatePickerPurpose.Reminder -> PlannerText.CHOOSE_REMINDER_DATE
                DatePickerPurpose.RepeatEnd -> PlannerText.CHOOSE_END_DATE
            },
            confirmText = when (purpose) {
                DatePickerPurpose.Due, DatePickerPurpose.RepeatEnd -> PlannerText.USE_DATE
                DatePickerPurpose.Reminder -> PlannerText.NEXT
            },
            onPick = actions.onPickDate,
            onDismiss = actions.onDismissDatePicker,
        )
    }

    if (editor.reminderTimeDate != null) {
        ReminderTimePickerDialog(
            initial = fields.reminderAt?.time ?: DEFAULT_REMINDER_TIME,
            onConfirm = actions.onPickReminderTime,
            onDismiss = actions.onDismissReminderTimePicker,
        )
    }

    if (editor.isChoosingGoal) {
        GoalChooserSheet(
            selected = fields.goalId,
            goals = goals,
            onSelect = actions.onSelectGoal,
            onDismiss = actions.onDismissGoalChooser,
        )
    }

    if (editor.isPickingPlannedTime) {
        ReminderTimePickerDialog(
            initial = fields.plannedTime ?: DEFAULT_PLANNED_TIME,
            onConfirm = actions.onPickPlannedTime,
            onDismiss = actions.onDismissPlannedTimePicker,
            title = PlannerText.CHOOSE_TIME,
            confirmText = PlannerText.USE_TIME,
        )
    }

    editor.scopePrompt?.let { prompt ->
        SaveScopeDialog(
            allowThisOccurrence = prompt.allowThisOccurrence,
            onChoose = actions.onChooseSaveScope,
            onDismiss = actions.onDismissScopePrompt,
        )
    }

    editor.contentRemovalPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = actions.onDismissContentRemoval,
            text = {
                Text(
                    when (prompt) {
                        ContentRemovalPrompt.Notes -> PlannerText.REMOVE_NOTES
                        is ContentRemovalPrompt.Checklist -> PlannerText.removeChecklist(prompt.checked, prompt.total)
                    },
                )
            },
            confirmButton = { TextButton(onClick = actions.onConfirmContentRemoval) { Text(PlannerText.REMOVE_AND_SAVE) } },
            dismissButton = { TextButton(onClick = actions.onDismissContentRemoval) { Text(PlannerText.KEEP_EDITING) } },
        )
    }

    if (editor.isConfirmingDiscard) {
        AlertDialog(
            onDismissRequest = actions.onDismissDiscard,
            title = { Text(PlannerText.DISCARD_TITLE) },
            text = { Text(PlannerText.DISCARD_TEXT) },
            confirmButton = { TextButton(onClick = actions.onConfirmDiscard) { Text(PlannerText.DISCARD) } },
            dismissButton = { TextButton(onClick = actions.onDismissDiscard) { Text(PlannerText.KEEP_EDITING) } },
        )
    }
}

/**
 * Every action of [TaskEditorScreen], bundled so the screen's signature stays readable. The root wires each to the
 * planner ViewModel (and the reminder access for the two notice actions).
 */
class TaskEditorActions(
    val onTitleChange: (String) -> Unit,
    val onCategorySelect: (CategoryId) -> Unit,
    val onNotesChange: (String) -> Unit,
    val onTitleFocusHandled: () -> Unit,
    val onToggleMore: () -> Unit,
    val onOpenWeekPicker: () -> Unit,
    val onPickerPreviousMonth: () -> Unit,
    val onPickerNextMonth: () -> Unit,
    val onPickerSelectWeek: (WeekStart) -> Unit,
    val onPickerThisWeek: () -> Unit,
    val onPickerNextWeek: () -> Unit,
    val onConfirmWeekPicker: () -> Unit,
    val onDismissWeekPicker: () -> Unit,
    val onMoveToInbox: () -> Unit,
    val onSave: () -> Unit,
    val onFocusRequestHandled: (Long) -> Unit,
    val onRequestClose: () -> Unit,
    val onConfirmDiscard: () -> Unit,
    val onDismissDiscard: () -> Unit,
    val onRequestDelete: () -> Unit,
    val onDismissDelete: () -> Unit,
    val onConfirmDelete: (ChangeScope) -> Unit,
    val onRetryDelete: () -> Unit,
    val onSetDueToday: () -> Unit,
    val onSetDueTomorrow: () -> Unit,
    val onOpenDuePicker: () -> Unit,
    val onPickDate: (LocalDate) -> Unit,
    val onDismissDatePicker: () -> Unit,
    val onClearDueDate: () -> Unit,
    val onSelectRepeat: (RepeatRule?) -> Unit,
    val onSelectWeeklySchedule: (Boolean) -> Unit,
    val onToggleWeekday: (DayOfWeek) -> Unit,
    val onChooseSaveScope: (ChangeScope) -> Unit,
    val onDismissScopePrompt: () -> Unit,
    val onOpenReminderPicker: () -> Unit,
    val onPickReminderTime: (LocalTime) -> Unit,
    val onDismissReminderTimePicker: () -> Unit,
    val onRemoveReminder: () -> Unit,
    val onOpenNotificationSettings: () -> Unit,
    val onAllowExactTiming: () -> Unit,
    val onSelectContentMode: (TaskContentMode) -> Unit,
    val onSubtaskChange: (ChecklistItemId, String) -> Unit,
    val onRemoveSubtask: (ChecklistItemId) -> Unit,
    val onUndoSubtaskRemoval: () -> Unit,
    val onSubtaskFocusHandled: (Long) -> Unit,
    val onOpenTemplatePicker: () -> Unit,
    val onSelectPickerTemplate: (ListId) -> Unit,
    val onToggleTemplatePickerItem: (ListItemId) -> Unit,
    val onSelectAllTemplatePickerItems: () -> Unit,
    val onClearTemplatePickerItems: () -> Unit,
    val onConfirmTemplatePicker: () -> Unit,
    val onDismissTemplatePicker: () -> Unit,
    val onRetryChecklist: () -> Unit,
    val onConfirmContentRemoval: () -> Unit,
    val onDismissContentRemoval: () -> Unit,
    val onSelectPriority: (TaskPriority) -> Unit,
    val onOpenPlannedTimePicker: () -> Unit,
    val onPickPlannedTime: (LocalTime) -> Unit,
    val onDismissPlannedTimePicker: () -> Unit,
    val onRemovePlannedTime: () -> Unit,
    val onSelectRepeatEnd: (RepeatEndKind) -> Unit,
    val onOpenRepeatEndPicker: () -> Unit,
    val onRepeatCountChange: (String) -> Unit,
    /** Moves a subtask to a new place in the draft (the reorder drag and the Move up and Move down actions). */
    val onMoveSubtask: (ChecklistItemId, Int) -> Unit = { _, _ -> },
    /** The Goal row (V2 section 4): Choose or Change, a chooser choice (null for no goal) and closing the chooser. */
    val onOpenGoalChooser: () -> Unit = {},
    val onSelectGoal: (GoalId?) -> Unit = {},
    val onDismissGoalChooser: () -> Unit = {},
)

/** The Notes field with its persistent label; the counter shows only near the limit. */
@Composable
private fun NotesField(
    notes: String,
    errorText: String?,
    enabled: Boolean,
    target: FieldTarget,
    showLabelOnFocus: Boolean,
    onChange: (String) -> Unit,
) {
    val count = countCodePoints(notes)
    LabeledField(label = PlannerText.NOTES_OPTIONAL, isError = errorText != null, target = target, showLabelOnFocus = showLabelOnFocus) {
        OutlinedTextField(
            value = notes,
            onValueChange = onChange,
            readOnly = !enabled,
            isError = errorText != null,
            supportingText = when {
                errorText != null -> {
                    { Text(errorText, Modifier.bringIntoViewRequester(target.error)) }
                }
                count > NOTES_COUNTER_THRESHOLD -> {
                    { Text("${PlannerText.groupThousands(count)} / ${PlannerText.groupThousands(TASK_NOTES_MAX_CODE_POINTS)}") }
                }
                else -> null
            },
            minLines = 4,
            shape = FieldShape,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(target.focus)
                .semantics {
                    hintText = PlannerText.NOTES_OPTIONAL
                    if (errorText != null) error(errorText)
                },
        )
    }
}

/**
 * The More toggle (prototype `moretoggle`): a full-width 48 dp row with a top rule, "More" and a chevron (right while
 * collapsed, down while open), exposing its expanded state.
 */
@Composable
private fun MoreToggle(expanded: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Column {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
                .semantics {
                    stateDescription = if (expanded) PlannerText.EXPANDED else PlannerText.COLLAPSED
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(PlannerText.MORE, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(
                imageVector = if (expanded) PlannerIcons.ExpandMore else PlannerIcons.ChevronRight,
                contentDescription = null,
            )
        }
    }
}

/**
 * The compact top bar of the editor and the Backlog, review and history screens: a full-width plum header with Back and
 * the screen title (a heading) on one line at the start of the content width. At least 48 dp high below [insets],
 * growing with large text. Pinned, it draws behind the status bar; in a short editor it scrolls with the form below a
 * separate status-bar strip. Back is disabled while a save or delete runs.
 */
@Composable
internal fun CompactTopBar(title: String, enabled: Boolean, onBack: () -> Unit, insets: WindowInsets) {
    val colors = LocalDayflowColors.current
    Surface(color = colors.header, contentColor = colors.onHeader) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = enabled) {
                Icon(PlannerIcons.ArrowBack, contentDescription = PlannerText.BACK)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 4.dp, end = 12.dp).semantics { heading() },
            )
        }
    }
}

/**
 * The pinned action row: an outlined Cancel and a primary-filled Save sharing the content width after 16 dp gutters and
 * an 8 dp gap, above the navigation bar or the open keyboard (whichever is taller). Its vertical padding drops from 12
 * to 0 dp in a short editor ([isCompact]), keeping the 48 dp buttons. Both are disabled while a save or delete runs;
 * Save then reads "Saving…".
 */
@Composable
private fun EditorActions(
    isSaving: Boolean,
    enabled: Boolean,
    isCompact: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (isCompact) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The default outlined border uses the divider role; the control outline keeps the boundary visible.
            OutlinedButton(
                onClick = onCancel,
                enabled = enabled,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                    },
                ),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(PlannerText.CANCEL, textAlign = TextAlign.Center) }
            Button(
                onClick = onSave,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(if (isSaving) PlannerText.SAVING else PlannerText.SAVE, textAlign = TextAlign.Center) }
        }
    }
}

/**
 * The "Subtask removed" bar with Undo (AC-TF57), above the Cancel/Save row while
 * [TaskEditorState.showsSubtaskUndo]: driven by state, not a timer, on the inverse surface like a snackbar. Each removal
 * is announced by the screen's polite announcement, so a second one is spoken too. Undo takes focus in touch mode only
 * while [touchFocusable] (focus is being moved to it, [focus]) and until it leaves ([onFocusChanged]), so the trailing
 * field's IME Next never lands on it.
 */
@Composable
private fun SubtaskUndoBar(
    enabled: Boolean,
    focus: FocusRequester,
    touchFocusable: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onUndo: () -> Unit,
) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        modifier = Modifier.fillMaxWidth().testTag(PlannerTestTags.SUBTASK_UNDO),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = PlannerText.SUBTASK_REMOVED,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onUndo,
                enabled = enabled,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .focusRequester(focus)
                    .then(if (touchFocusable) Modifier.focusProperties { canFocus = true } else Modifier)
                    .onFocusChanged { onFocusChanged(it.isFocused) },
            ) { Text(PlannerText.UNDO) }
        }
    }
}

/**
 * A persistent label above an outlined field, 4 dp apart (T-06). The label is visual only: the field carries the same
 * text as its hint text, the edit box's accessible label, so it is announced once, with the edit box and its value
 * (the floating label slot is no longer used). [target]'s view area covers the label, the field and its supporting or
 * error text, so bringing it into view shows all three. Without [showLabelOnFocus] (a short editor, where all three
 * cannot fit) it covers only the field and its supporting or error text (R1-D1). [LabeledField] does not attach
 * [FieldTarget.error]: callers attach it to the field's error (or supporting) text, which is shown after the area, so
 * when even the field and its error do not fit, the complete error is visible and the top of the field may scroll out
 * of view.
 */
@Composable
private fun LabeledField(
    label: String,
    isError: Boolean,
    target: FieldTarget,
    showLabelOnFocus: Boolean,
    field: @Composable () -> Unit,
) {
    val labelArea = if (showLabelOnFocus) Modifier.bringIntoViewRequester(target.view) else Modifier
    val fieldArea = if (showLabelOnFocus) Modifier else Modifier.bringIntoViewRequester(target.view)
    Column(
        modifier = Modifier.fillMaxWidth().then(labelArea),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = if (isError) MaterialTheme.colorScheme.error else Color.Unspecified,
            modifier = Modifier.clearAndSetSemantics {},
        )
        // Always present, so switching modes changes only the modifier and keeps the field (and its focus).
        Box(fieldArea) { field() }
    }
}

/** A save or delete failure, announced politely; Retry shows only when [onRetry] is given. */
@Composable
private fun FailureBanner(text: String, onRetry: (() -> Unit)?) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(text)
            if (onRetry != null) {
                TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) { Text(PlannerText.RETRY) }
            }
        }
    }
}

/**
 * A read-only exposed dropdown labelled "Category" that shows the current value (empty while none is chosen,
 * "Unknown category" for an id not in the catalog); its menu lists every catalog category in [categories] in position
 * order and marks the current one. An unpredicted repository rejection of the category shows as the field's error.
 */
@Composable
private fun CategoryDropdown(
    selected: CategoryId?,
    categories: List<Category>,
    errorText: String?,
    enabled: Boolean,
    target: FieldTarget,
    showLabelOnFocus: Boolean,
    onSelect: (CategoryId) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val menuShown = expanded && enabled
    LabeledField(
        label = PlannerText.CATEGORY,
        isError = errorText != null,
        target = target,
        showLabelOnFocus = showLabelOnFocus,
    ) {
        ExposedDropdownMenuBox(expanded = menuShown, onExpandedChange = { if (enabled) expanded = it }) {
            OutlinedTextField(
                value = selected?.let { categories.categoryName(it) }.orEmpty(),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                leadingIcon = {
                    Icon(
                        PlannerIcons.forCategory(selected?.let { categories.categoryIcon(it) } ?: CategoryIcon.DEFAULT),
                        contentDescription = null,
                    )
                },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuShown) },
                isError = errorText != null,
                supportingText = errorText?.let { { Text(it, Modifier.bringIntoViewRequester(target.error)) } },
                shape = FieldShape,
                modifier = Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)
                    .fillMaxWidth()
                    .focusRequester(target.focus)
                    .semantics {
                        hintText = PlannerText.CATEGORY
                        if (errorText != null) error(errorText)
                    },
            )
            ExposedDropdownMenu(expanded = menuShown, onDismissRequest = { expanded = false }) {
                categories.sortedBy { it.position }.forEach { category ->
                    // The current category is marked in bold primary text and spoken as selected.
                    val isCurrent = category.id == selected
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = category.name,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                fontWeight = if (isCurrent) FontWeight.Bold else null,
                            )
                        },
                        leadingIcon = { Icon(PlannerIcons.forCategory(category.icon), contentDescription = null) },
                        onClick = {
                            onSelect(category.id)
                            expanded = false
                        },
                        modifier = Modifier.semantics { this.selected = isCurrent },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    )
                }
            }
        }
    }
}

/**
 * The assigned week inside More: the "Week" label, the range (or "No week · Backlog") and Change (or Schedule), which
 * opens the week picker in editor mode ("Use week", and Move to Backlog when allowed). A repeat without a week shows the
 * RepeatNeedsWeek error here; [target] is where Save's focus lands.
 */
@Composable
private fun WeekField(
    week: WeekStart?,
    isError: Boolean,
    errorText: String?,
    target: FieldTarget,
    enabled: Boolean,
    onOpenPicker: () -> Unit,
) {
    val ranges = LocalWeekRangeFormat.current
    Column(Modifier.bringIntoViewRequester(target.view), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = PlannerText.WEEK,
            style = MaterialTheme.typography.titleSmall,
            color = if (isError) MaterialTheme.colorScheme.error else Color.Unspecified,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (week == null) {
                Text(text = PlannerText.NO_WEEK_INBOX, style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(
                    text = ranges.formatForDisplay(week),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.semantics { contentDescription = ranges.describe(week) },
                )
            }
            TextButton(
                onClick = onOpenPicker,
                enabled = enabled,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .touchFocusTarget(target)
                    .semantics {
                        contentDescription = if (week == null) PlannerText.SCHEDULE_WEEK_LABEL else PlannerText.CHANGE_WEEK_LABEL
                        if (errorText != null) error(errorText)
                    },
            ) { Text(if (week == null) PlannerText.SCHEDULE else PlannerText.CHANGE) }
        }
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .bringIntoViewRequester(target.error)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/**
 * The planned day (V2): the "Planned day" label, the chosen date with its year or "None", the [conflict] notice
 * ("Planned day Fri 11 Dec is outside 14 – 20 Dec 2026.") while the day is outside [week], then a wrapping row of the
 * shortcuts the editor shows ([plannedDayShortcuts]: hidden, not disabled, B8), Pick date (selected when a day is set
 * and no shown shortcut names it, [pickDateSelected]) and a Clear text button. Changing the week never changes the day.
 * Pick date opens the picker bounded to [week], preselected on the same weekday. Clear is enabled whenever a day is set
 * and also clears the time.
 *
 * With a day, a time row follows: "Add time", or "Time · 09:00" with Change ("Change time") and "Remove time" (B3). It
 * is absent without a day, so a time cannot be set alone. After a Save attempt ([conflictBlocks]) a conflict that is not
 * grandfathered is shown as the row's error; [target] (DUE_DATE) is Pick date and [timeTarget] (TIME) Add time or
 * Change.
 */
@Composable
private fun DueDateField(
    dueDate: LocalDate?,
    plannedTime: LocalTime?,
    week: WeekStart?,
    today: LocalDate,
    conflict: DeadlineConflictNotice?,
    conflictBlocks: Boolean,
    target: FieldTarget,
    timeTarget: FieldTarget,
    enabled: Boolean,
    onToday: () -> Unit,
    onTomorrow: () -> Unit,
    onPick: () -> Unit,
    onClear: () -> Unit,
    onAddOrChangeTime: () -> Unit,
    onRemoveTime: () -> Unit,
) {
    val shortcuts = plannedDayShortcuts(week, today)
    Column(Modifier.bringIntoViewRequester(target.view), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.DUE_DATE, style = MaterialTheme.typography.titleSmall)
        Text(
            text = dueDate?.let { formatEditorDate(it, LocalTaskDateFormat.current) } ?: PlannerText.NO_DUE_DATE,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (conflict != null) {
            val text = PlannerText.deadlineOutsideWeek(
                conflict.due,
                conflict.week,
                LocalWeekRangeFormat.current,
                LocalTaskDateFormat.current,
            )
            val isError = conflictBlocks && !conflict.isGrandfathered
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .bringIntoViewRequester(target.error)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (isError) error(text)
                    },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (DayShortcut.TODAY in shortcuts) {
                FilterChip(
                    selected = dueDate == DayShortcut.TODAY.date(today),
                    onClick = onToday,
                    label = { Text(PlannerText.TODAY) },
                    enabled = enabled,
                )
            }
            if (DayShortcut.TOMORROW in shortcuts) {
                FilterChip(
                    selected = dueDate == DayShortcut.TOMORROW.date(today),
                    onClick = onTomorrow,
                    label = { Text(PlannerText.TOMORROW) },
                    enabled = enabled,
                )
            }
            FilterChip(
                selected = pickDateSelected(dueDate, shortcuts, today),
                onClick = onPick,
                label = { Text(PlannerText.PICK_DATE) },
                enabled = enabled,
                modifier = Modifier.touchFocusTarget(target),
            )
            TextButton(onClick = onClear, enabled = enabled && dueDate != null) {
                Text(PlannerText.CLEAR)
            }
        }
        if (dueDate != null) {
            FlowRow(
                modifier = Modifier.bringIntoViewRequester(timeTarget.view),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (plannedTime == null) {
                    TextButton(
                        onClick = onAddOrChangeTime,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).touchFocusTarget(timeTarget),
                    ) { Text(PlannerText.ADD_TIME) }
                } else {
                    val time = LocalTaskDateFormat.current.time(plannedTime, rememberIs24HourFormat())
                    Text(PlannerText.timeValue(time), style = MaterialTheme.typography.bodyLarge)
                    TextButton(
                        onClick = onAddOrChangeTime,
                        enabled = enabled,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .touchFocusTarget(timeTarget)
                            .semantics { contentDescription = PlannerText.CHANGE_TIME_LABEL },
                    ) { Text(PlannerText.CHANGE) }
                    TextButton(
                        onClick = onRemoveTime,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(PlannerText.REMOVE_TIME) }
                }
            }
        }
    }
}

/**
 * Priority (V2 U3), always shown below Category: the "Priority" label and one row of single-select High, Medium and Low
 * pills ([ChoicePillRow]), Medium by default.
 */
@Composable
private fun PriorityField(priority: TaskPriority, enabled: Boolean, onSelect: (TaskPriority) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.PRIORITY, style = MaterialTheme.typography.titleSmall)
        ChoicePillRow(
            options = listOf(TaskPriority.HIGH, TaskPriority.MEDIUM, TaskPriority.LOW),
            label = PlannerText::priorityName,
            isSelected = { it == priority },
            enabled = enabled,
            onSelect = onSelect,
        )
    }
}

/**
 * Repeat (AC-TF20): the "Repeat" label and one row of single-select None, Daily and Weekly pills. Weekly adds the
 * "Weekly schedule" choice of Once per week or Choose days; Choose days adds one toggleable pill per weekday, Monday
 * first, each exposing its on/off state and the full weekday name. The pills follow the prototype (F001 FU4, see
 * [ChoicePillRow] and [WeekdayPillRows]). A help line below says what the choice makes (see [describeRepeatChoice]);
 * with Choose days and no day chosen it asks to select days, and after a Save attempt that is the NoWeekdays error.
 * [target] (WEEKDAYS) focuses the first weekday pill.
 */
@Composable
private fun RepeatField(
    repeat: RepeatRule?,
    weekdays: Set<DayOfWeek>,
    ruleDate: LocalDate?,
    names: WeekdayNames,
    errorText: String?,
    target: FieldTarget,
    enabled: Boolean,
    onSelect: (RepeatRule?) -> Unit,
    onSelectWeeklySchedule: (Boolean) -> Unit,
    onToggleWeekday: (DayOfWeek) -> Unit,
) {
    val isWeekly = repeat == RepeatRule.WEEKLY || repeat == RepeatRule.WEEKDAYS
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.REPEAT, style = MaterialTheme.typography.titleSmall)
        ChoicePillRow(
            options = listOf(null, RepeatRule.DAILY, RepeatRule.WEEKLY),
            label = PlannerText::repeatName,
            isSelected = { rule -> if (rule == RepeatRule.WEEKLY) isWeekly else repeat == rule },
            enabled = enabled,
            onSelect = onSelect,
        )
        if (isWeekly) {
            Text(
                text = PlannerText.WEEKLY_SCHEDULE,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp),
            )
            ChoicePillRow(
                options = listOf(false, true),
                label = { chooseDays -> if (chooseDays) PlannerText.CHOOSE_DAYS else PlannerText.ONCE_PER_WEEK },
                isSelected = { chooseDays -> repeat == if (chooseDays) RepeatRule.WEEKDAYS else RepeatRule.WEEKLY },
                enabled = enabled,
                onSelect = onSelectWeeklySchedule,
            )
        }
        if (repeat == RepeatRule.WEEKDAYS) {
            WeekdayPillRows(
                days = DayOfWeek.entries,
                names = names,
                isSelected = { it in weekdays },
                enabled = enabled,
                onToggle = onToggleWeekday,
                modifier = Modifier
                    .bringIntoViewRequester(target.view)
                    .semantics { contentDescription = PlannerText.REPEAT_WEEKDAYS_GROUP },
                firstModifier = Modifier.touchFocusTarget(target),
            )
        }
        if (repeat != null) {
            val help = errorText ?: describeRepeatChoice(repeat, weekdays, ruleDate, names)
            Text(
                text = help,
                style = MaterialTheme.typography.bodyMedium,
                color = if (errorText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .bringIntoViewRequester(target.error)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        if (errorText != null) error(errorText)
                    },
            )
        }
    }
}

/**
 * The reminder, compact like the planned day: the "Reminder" label, the value ("Fri 11 Dec 2026, 09:00", with "(passed)"
 * for an unchanged reminder that has passed, or "None"), then "Set reminder" (or "Change") and "Remove". An error shows
 * underneath in the error colour, then the delivery [notices], each with its action (Settings, Allow exact timing).
 * [target] focuses Set reminder or Change.
 */
@Composable
private fun ReminderField(
    reminderAt: LocalDateTime?,
    isPassed: Boolean,
    errorText: String?,
    notices: List<ReminderNotice>,
    target: FieldTarget,
    enabled: Boolean,
    onSetOrChange: () -> Unit,
    onRemove: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onAllowExactTiming: () -> Unit,
) {
    Column(Modifier.bringIntoViewRequester(target.view), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.REMINDER, style = MaterialTheme.typography.titleSmall)
        Text(
            text = reminderAt?.let {
                PlannerText.reminderValue(formatReminder(it, LocalTaskDateFormat.current, rememberIs24HourFormat()), isPassed)
            } ?: PlannerText.NO_REMINDER,
            style = MaterialTheme.typography.bodyLarge,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (reminderAt == null) {
                TextButton(
                    onClick = onSetOrChange,
                    enabled = enabled,
                    modifier = Modifier.touchFocusTarget(target),
                ) { Text(PlannerText.SET_REMINDER) }
            } else {
                TextButton(
                    onClick = onSetOrChange,
                    enabled = enabled,
                    modifier = Modifier
                        .touchFocusTarget(target)
                        .semantics { contentDescription = PlannerText.CHANGE_REMINDER_LABEL },
                ) { Text(PlannerText.CHANGE) }
                TextButton(
                    onClick = onRemove,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = PlannerText.REMOVE_REMINDER_LABEL },
                ) { Text(PlannerText.REMOVE) }
            }
        }
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .bringIntoViewRequester(target.error)
                    .semantics {
                        error(errorText)
                        liveRegion = LiveRegionMode.Polite
                    },
            )
        }
        notices.forEach { notice ->
            when (notice) {
                ReminderNotice.NOTIFICATIONS_OFF ->
                    ReminderNoticeCard(PlannerText.NOTIFICATIONS_OFF, PlannerText.SETTINGS, onOpenNotificationSettings)
                ReminderNotice.MAY_ARRIVE_LATE ->
                    ReminderNoticeCard(PlannerText.REMINDERS_MAY_BE_LATE, PlannerText.ALLOW_EXACT_TIMING, onAllowExactTiming)
            }
        }
    }
}

/** A delivery notice under the Reminder row: the text and one action that opens a system setting. */
@Composable
private fun ReminderNoticeCard(text: String, action: String, onAction: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
                Text(action)
            }
        }
    }
}
