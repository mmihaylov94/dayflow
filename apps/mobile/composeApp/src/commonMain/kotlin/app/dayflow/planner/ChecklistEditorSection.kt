package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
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

/** The Notes | Checklist segmented choice that takes the Notes slot (section 8); switching keeps both drafts (U-2). */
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
            modifier = Modifier.heightIn(min = 48.dp).focusRequester(target.focus),
        ) { Text(PlannerText.TRY_AGAIN) }
    }
}

/**
 * The editor's Subtasks mode (AC-TF18): one inline text field per subtask in order, then exactly one trailing empty
 * "Add subtask" row; typing into it turns it into a subtask (keeping its id, so the field and its IME composition stay)
 * and a new empty row follows. There is no plus button; Enter or Next moves to the next row. Clearing a row leaves it
 * blank, and Save drops blank rows. A new task with templates available shows "Use a checklist template" first. The I3
 * or I5 notice shows below. [target] focuses the first row with an error, otherwise the trailing row.
 *
 * Every row, the trailing one included, is emitted from one keyed loop, so a row that becomes a subtask moves within the
 * same group instead of being recreated.
 */
@Composable
internal fun SubtaskRows(
    editor: TaskEditorState,
    offersTemplates: Boolean,
    enabled: Boolean,
    target: FieldTarget,
    onOpenTemplates: () -> Unit,
    onSubtaskChange: (ChecklistItemId, String) -> Unit,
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
        rows.forEachIndexed { index, item ->
            key(item.id) {
                SubtaskRow(
                    item = item,
                    number = index + 1,
                    isTrailing = item.id == editor.trailingSubtaskId,
                    isChecked = editor.isItemChecked(item.id),
                    errorText = editor.subtaskError(item.id)?.let {
                        PlannerText.inputErrorMessage(it, LocalWeekRangeFormat.current)
                    },
                    enabled = enabled,
                    target = target.takeIf { item.id == focusId },
                    onChange = { onSubtaskChange(item.id, it) },
                )
            }
        }
        if (editor.showsAllCheckedNotice) ChecklistNotice(PlannerText.ALL_CHECKED_NOTICE)
        if (editor.showsReopenNotice) ChecklistNotice(PlannerText.ADDING_REOPENS_NOTICE)
    }
}

/**
 * One subtask row: a single-line field labelled "Subtask N" (its accessible hint), "Add subtask" as the trailing row's
 * placeholder, Next moving on. A checked stored subtask shows a check mark before its field (ticks are made on the
 * task's details page). [target] is set on the row Save focuses.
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
    onChange: (String) -> Unit,
) {
    val label = PlannerText.subtaskLabel(number)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (isChecked) {
            Icon(
                imageVector = PlannerIcons.Check,
                contentDescription = PlannerText.CHECKED,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        OutlinedTextField(
            value = item.title,
            onValueChange = onChange,
            readOnly = !enabled,
            isError = errorText != null,
            placeholder = if (isTrailing) {
                { Text(PlannerText.ADD_SUBTASK) }
            } else {
                null
            },
            supportingText = errorText?.let {
                { Text(it, if (target != null) Modifier.bringIntoViewRequester(target.error) else Modifier) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            shape = ItemFieldShape,
            modifier = Modifier
                .weight(1f)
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
        )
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
