package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode

private val ItemFieldShape = RoundedCornerShape(8.dp)

/**
 * The Notes | Checklist segmented choice that takes the Notes slot (section 8); switching keeps both drafts (U-2). The
 * caller disables it while an existing task's checklist is loading or failed to load (F001 FU2).
 */
@Composable
internal fun ContentModeChoice(mode: TaskContentMode, enabled: Boolean, onSelect: (TaskContentMode) -> Unit) {
    val modes = listOf(
        TaskContentMode.NOTES to PlannerText.NOTES_MODE,
        TaskContentMode.CHECKLIST to PlannerText.CHECKLIST_MODE,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        modes.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = mode == value,
                onClick = { onSelect(value) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(label) }
        }
    }
}

/**
 * The stored checklist's load failure, under Notes | Checklist in both modes: "Couldn't load the checklist." and Try
 * again. Save stays blocked until the checklist loads (a save without it could drop its items), so Notes mode shows it
 * too. After a blocked Save ([saveBlocked]) it adds "Try again before saving." as the error, and [target] moves focus
 * to Try again.
 */
@Composable
internal fun ChecklistLoadFailedRow(saveBlocked: Boolean, enabled: Boolean, target: FieldTarget, onRetry: () -> Unit) {
    Column(Modifier.bringIntoViewRequester(target.view), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.CHECKLIST_LOAD_FAILED, style = MaterialTheme.typography.bodyMedium)
        if (saveBlocked) {
            Text(
                text = PlannerText.CHECKLIST_SAVE_BLOCKED,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .bringIntoViewRequester(target.error)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        error(PlannerText.CHECKLIST_SAVE_BLOCKED)
                    },
            )
        }
        TextButton(
            onClick = onRetry,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).touchFocusTarget(target),
        ) { Text(PlannerText.TRY_AGAIN) }
    }
}

/**
 * The editor's Subtasks mode (AC-TF18): one inline text field per subtask in order, then exactly one trailing empty
 * "Add subtask" row; typing into it turns it into a subtask (keeping its id, so the field and its IME composition stay)
 * and a new empty row follows. There is no plus button; Enter or Next moves to the next row. Clearing a row leaves it
 * blank, and Save drops blank rows. A new task with templates available shows "Use a checklist template" first. The I3
 * or I5 notice shows below. [target] focuses the first row with an error, otherwise the trailing row. While an existing
 * task's checklist is loading only "Loading the checklist…" shows, and after a failure nothing (Try again is above), so
 * no row can be edited while the rows are unknown (F001 FU2).
 *
 * Every row, the trailing one included, is emitted from one keyed loop, so a row that becomes a subtask moves within the
 * same group instead of being recreated.
 *
 * Every subtask row except the trailing one has a small trash button (48 dp target, "Remove subtask {title}" or
 * "Remove subtask {n}", AC-TF56) that calls [onRemoveSubtask]; it edits only the draft. Next on a subtask row moves to
 * the next row's text field (the last one's to the trailing field), never to a trash button; the trailing field keeps
 * the default Next (AC-TF60). Each row registers its field and trash focus targets in [focusRegistry], which the screen
 * uses to move focus after a removal or Undo.
 */
@Composable
internal fun SubtaskRows(
    editor: TaskEditorState,
    offersTemplates: Boolean,
    enabled: Boolean,
    target: FieldTarget,
    focusRegistry: SubtaskFocusRegistry,
    onOpenTemplates: () -> Unit,
    onSubtaskChange: (ChecklistItemId, String) -> Unit,
    onRemoveSubtask: (ChecklistItemId) -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A load failure shows above the Notes slot in both modes (ChecklistLoadFailedRow).
        if (editor.checklistLoadFailed) return@Column
        if (!editor.isChecklistLoaded) {
            Text(PlannerText.CHECKLIST_LOADING, style = MaterialTheme.typography.bodyMedium, color = secondary)
            return@Column
        }
        if (offersTemplates) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onOpenTemplates),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = PlannerText.USE_CHECKLIST_TEMPLATE,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        val subtasks = editor.fields.subtasks
        val rows = subtasks + ChecklistDraftItem(editor.trailingSubtaskId, editor.trailingSubtaskText)
        val firstError = subtasks.firstOrNull { editor.subtaskError(it.id) != null }?.id
        val focusId = firstError ?: editor.trailingSubtaskId
        // Stacked with no gap: each row draws its own divider (prototype `.subinput`).
        Column {
            rows.forEachIndexed { index, item ->
                key(item.id) {
                    val fieldFocus = remember { FocusRequester() }
                    val removeFocus = remember { FocusRequester() }
                    DisposableEffect(focusRegistry) {
                        focusRegistry.fields[item.id] = fieldFocus
                        focusRegistry.removeButtons[item.id] = removeFocus
                        onDispose {
                            // A later registration under the same id (a recreated row) is left in place.
                            focusRegistry.fields.removeIfSame(item.id, fieldFocus)
                            focusRegistry.removeButtons.removeIfSame(item.id, removeFocus)
                        }
                    }
                    val isTrailing = item.id == editor.trailingSubtaskId
                    val nextId = rows.getOrNull(index + 1)?.id
                    SubtaskRow(
                        item = item,
                        number = index + 1,
                        isTrailing = isTrailing,
                        isChecked = editor.isItemChecked(item.id),
                        errorText = editor.subtaskError(item.id)?.let {
                            PlannerText.inputErrorMessage(it, LocalWeekRangeFormat.current, LocalTaskDateFormat.current)
                        },
                        enabled = enabled,
                        target = target.takeIf { item.id == focusId },
                        fieldFocus = fieldFocus,
                        removeFocus = removeFocus,
                        removeTouchFocusable = focusRegistry.touchFocusableRemove == item.id,
                        onRemoveFocusChanged = { focused -> focusRegistry.onRemoveFocusChanged(item.id, focused) },
                        onNext = if (isTrailing || nextId == null) {
                            null
                        } else {
                            { focusRegistry.fields[nextId]?.requestFocusSafely() }
                        },
                        onChange = { onSubtaskChange(item.id, it) },
                        onRemove = { onRemoveSubtask(item.id) },
                    )
                }
            }
        }
        if (editor.showsAllCheckedNotice) ChecklistNotice(PlannerText.ALL_CHECKED_NOTICE)
        if (editor.showsReopenNotice) ChecklistNotice(PlannerText.ADDING_REOPENS_NOTICE)
    }
}

/**
 * One compact inline subtask row (prototype `.subinput`, F2): a borderless single-line field at least 48 dp high with a
 * leading marker (a small ring, or a check mark for a checked stored subtask, whose ticks are made on the details
 * page). A subtask row has a hairline divider under it (red with an error, focused or not) and a light tint while
 * focused; the trailing row is a filled, rounded "Add subtask" field. The field carries "Subtask N" as its accessible
 * hint and Next moves on: [onNext] (a subtask row) or the default (the trailing row, [onNext] null). [target] is set on
 * the row Save focuses. A subtask row ends with its trash button ([onRemove]). It takes focus in touch mode only while
 * [removeTouchFocusable] (focus is being moved to it after a removal or Undo, [removeFocus]) and until focus leaves it
 * ([onRemoveFocusChanged]), so the trailing field's default Next never lands on it; keyboard, D-pad and TalkBack reach
 * it as any button. [fieldFocus] is the field's own focus target.
 */
@Composable
private fun SubtaskRow(
    item: ChecklistDraftItem,
    number: Int,
    isTrailing: Boolean,
    isChecked: Boolean,
    errorText: String?,
    enabled: Boolean,
    target: FieldTarget?,
    fieldFocus: FocusRequester,
    removeFocus: FocusRequester,
    removeTouchFocusable: Boolean,
    onRemoveFocusChanged: (Boolean) -> Unit,
    onNext: (() -> Unit)?,
    onChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val label = PlannerText.subtaskLabel(number)
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val divider = if (errorText != null) colors.error else colors.outlineVariant
    // A subtask row always keeps its divider, so an error's red line stays while the row is focused (R5); the focus
    // tint is drawn under it.
    val rowStyle = if (isTrailing) {
        Modifier.padding(top = 4.dp).background(colors.surfaceVariant.copy(alpha = 0.6f), ItemFieldShape)
    } else {
        Modifier
            .then(if (isFocused) Modifier.background(colors.primary.copy(alpha = 0.06f), ItemFieldShape) else Modifier)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawLine(divider, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), stroke)
            }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(rowStyle)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isChecked) {
                Icon(
                    imageVector = PlannerIcons.Check,
                    contentDescription = PlannerText.CHECKED,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Box(
                    Modifier
                        .padding(horizontal = 5.dp)
                        .size(8.dp)
                        .border(1.5.dp, if (isTrailing) colors.outlineVariant else colors.outline, CircleShape),
                )
            }
            // The value overload, as the OutlinedTextField it replaces uses: the shared ViewModel owns each title as a
            // String, and a TextFieldState mirror would need a two-way sync that could race the IME (Compose 1.13
            // deprecates this overload in favour of TextFieldState).
            @Suppress("DEPRECATION")
            BasicTextField(
                value = item.title,
                onValueChange = onChange,
                readOnly = !enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = if (onNext != null) KeyboardActions(onNext = { onNext() }) else KeyboardActions.Default,
                interactionSource = interaction,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
                    .focusRequester(fieldFocus)
                    .then(
                        if (target != null) {
                            Modifier.focusRequester(target.focus).bringIntoViewRequester(target.view)
                        } else {
                            Modifier
                        },
                    )
                    .semantics {
                        hintText = label
                        if (errorText != null) error(errorText)
                    },
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        if (isTrailing && item.title.isEmpty()) {
                            Text(PlannerText.ADD_SUBTASK, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        }
                        field()
                    }
                },
            )
            if (!isTrailing) {
                IconButton(
                    onClick = onRemove,
                    enabled = enabled,
                    modifier = Modifier
                        .size(48.dp)
                        .focusRequester(removeFocus)
                        .then(if (removeTouchFocusable) Modifier.focusProperties { canFocus = true } else Modifier)
                        .onFocusChanged { onRemoveFocusChanged(it.isFocused) }
                        .testTag(PlannerTestTags.subtaskRemove(item.id)),
                ) {
                    Icon(
                        imageVector = PlannerIcons.Delete,
                        contentDescription = PlannerText.removeSubtaskLabel(item.title, number),
                        tint = if (enabled) colors.error else colors.onSurface.copy(alpha = 0.38f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier
                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
                    .then(if (target != null) Modifier.bringIntoViewRequester(target.error) else Modifier),
            )
        }
    }
}

/**
 * The focus targets of the editor's subtask rows, by row id: each row's text field and trash button. Rows register
 * while composed; the screen reads them to move focus after a removal or Undo (AC-TF57, AC-TF58), and a row's Next
 * reads the next row's field.
 */
internal class SubtaskFocusRegistry {
    val fields: MutableMap<ChecklistItemId, FocusRequester> = mutableMapOf()
    val removeButtons: MutableMap<ChecklistItemId, FocusRequester> = mutableMapOf()

    /**
     * The one trash button that may take focus in touch mode: set while focus is moved to it and kept until focus
     * leaves it, so IME Next (which only reaches touch-focusable targets) never lands on a trash button otherwise.
     */
    var touchFocusableRemove: ChecklistItemId? by mutableStateOf(null)

    /** Like [touchFocusableRemove], for the "Subtask removed" bar's Undo. */
    var undoTouchFocusable: Boolean by mutableStateOf(false)

    /** The trash button that has focus now, or null. */
    var focusedRemove: ChecklistItemId? = null
        private set

    /** Whether Undo has focus now. */
    var undoFocused: Boolean = false
        private set

    /** Records trash button [id]'s focus; leaving it ends its touch focusability. */
    fun onRemoveFocusChanged(id: ChecklistItemId, focused: Boolean) {
        if (focused) {
            focusedRemove = id
        } else if (focusedRemove == id) {
            focusedRemove = null
            if (touchFocusableRemove == id) touchFocusableRemove = null
        }
    }

    /** Records Undo's focus; leaving it ends its touch focusability. */
    fun onUndoFocusChanged(focused: Boolean) {
        if (undoFocused && !focused) undoTouchFocusable = false
        undoFocused = focused
    }
}

/** Removes [key] only while it still maps to [value]. */
private fun MutableMap<ChecklistItemId, FocusRequester>.removeIfSame(key: ChecklistItemId, value: FocusRequester) {
    if (this[key] === value) remove(key)
}

/** Requests focus, ignoring a target that is no longer attached (its row left the composition meanwhile). */
internal fun FocusRequester.requestFocusSafely() {
    try {
        requestFocus()
    } catch (e: IllegalStateException) {
        // Not attached: nothing to focus.
    }
}

/** An editor notice (I3, I5) on the neutral surface, announced politely. */
@Composable
private fun ChecklistNotice(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
    }
}

@Composable
internal fun checkboxColors() = CheckboxDefaults.colors(
    checkedColor = MaterialTheme.colorScheme.primary,
    uncheckedColor = MaterialTheme.colorScheme.outline,
    checkmarkColor = MaterialTheme.colorScheme.onPrimary,
)
