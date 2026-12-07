package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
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
 * The editor's Checklist mode (section 8), top to bottom:
 * - an existing task's "From “{template}”" line and its items: a checkbox that ticks a stored item at once (disabled for
 *   items added in this draft), the title (renamed in the draft) and Remove;
 * - "Add from template" for the source template's items not yet attached (hidden when the template is gone);
 * - the Template dropdown ("None" or a Checklist), its items each preselected, with Select all and Clear;
 * - the one-off items, then the "Add item for this task" field, whose rejected text stays with its error;
 * - "Will attach (N)" with the titles in the order Save stores them;
 * - the I3 or I5 notice.
 *
 * [target] focuses the first item with an error, or the add field.
 */
@Composable
internal fun ChecklistEditorSection(
    editor: TaskEditorState,
    templates: List<ChecklistTemplate>,
    enabled: Boolean,
    target: FieldTarget,
    onSelectTemplate: (ListId?) -> Unit,
    onToggleTemplateItem: (ChecklistItemId) -> Unit,
    onSelectAllTemplateItems: () -> Unit,
    onClearTemplateItems: () -> Unit,
    onNewItemChange: (String) -> Unit,
    onAddItem: () -> Unit,
    onRenameItem: (ChecklistItemId, String) -> Unit,
    onRemoveItem: (ChecklistItemId) -> Unit,
    onAddFromTemplate: (ListItemId) -> Unit,
    onTick: (ChecklistItemId, Boolean) -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A load failure shows above the Notes slot in both modes (ChecklistLoadFailedRow).
        if (editor.checklistLoadFailed) return@Column
        if (!editor.isChecklistLoaded) {
            Text(PlannerText.CHECKLIST_LOADING, style = MaterialTheme.typography.bodyMedium, color = secondary)
            return@Column
        }
        val fields = editor.fields
        val willAttach = fields.willAttach
        val firstError = willAttach.indices.firstOrNull { editor.checklistItemError(it) != null }

        editor.sourceTemplate(templates)?.let {
            Text(PlannerText.fromTemplate(it.name), style = MaterialTheme.typography.bodyMedium, color = secondary)
        }
        fields.checklist.forEachIndexed { index, item ->
            DraftItemRow(
                item = item,
                index = index,
                editor = editor,
                enabled = enabled,
                isFocusTarget = index == firstError,
                target = target,
                onTick = onTick,
                onRename = onRenameItem,
                onRemove = onRemoveItem,
            )
        }

        val toAdd = editor.templateItemsToAdd(templates)
        if (toAdd.isNotEmpty()) {
            Text(PlannerText.ADD_FROM_TEMPLATE, style = MaterialTheme.typography.titleSmall)
            toAdd.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onAddFromTemplate(item.id) }, enabled = enabled) {
                        Icon(PlannerIcons.Add, contentDescription = PlannerText.addFromTemplateLabel(item.title))
                    }
                }
            }
        }

        TemplateDropdown(fields.template, templates, enabled, onSelectTemplate)
        fields.template?.let { template ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onSelectAllTemplateItems,
                    enabled = enabled && template.choices.any { !it.isSelected },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(PlannerText.SELECT_ALL) }
                TextButton(
                    onClick = onClearTemplateItems,
                    enabled = enabled && template.choices.any { it.isSelected },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(PlannerText.CLEAR) }
            }
            template.choices.forEach { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = choice.isSelected,
                        onCheckedChange = { onToggleTemplateItem(choice.item.id) },
                        enabled = enabled,
                        colors = checkboxColors(),
                        modifier = Modifier.semantics { contentDescription = PlannerText.selectLabel(choice.item.title) },
                    )
                    Text(choice.item.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
        }

        val oneOffStart = fields.checklist.size + fields.template?.selectedItems.orEmpty().size
        fields.oneOffItems.forEachIndexed { offset, item ->
            val index = oneOffStart + offset
            DraftItemRow(
                item = item,
                index = index,
                editor = editor,
                enabled = enabled,
                isFocusTarget = index == firstError,
                target = target,
                onTick = onTick,
                onRename = onRenameItem,
                onRemove = onRemoveItem,
            )
        }

        val newItemError = editor.newItemError?.let { PlannerText.inputErrorMessage(it, LocalWeekRangeFormat.current) }
        OutlinedTextField(
            value = editor.newItemText,
            onValueChange = onNewItemChange,
            readOnly = !enabled,
            isError = newItemError != null,
            placeholder = { Text(PlannerText.ADD_ITEM_FOR_TASK) },
            supportingText = newItemError?.let { { Text(it) } },
            trailingIcon = {
                IconButton(onClick = onAddItem, enabled = enabled) {
                    Icon(PlannerIcons.Add, contentDescription = PlannerText.ADD_ITEM_LABEL)
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onAddItem() }),
            shape = ItemFieldShape,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (firstError == null) {
                        Modifier.focusRequester(target.focus).bringIntoViewRequester(target.view)
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    hintText = PlannerText.ADD_ITEM_FOR_TASK
                    if (newItemError != null) error(newItemError)
                },
        )

        Text(PlannerText.willAttach(willAttach.size), style = MaterialTheme.typography.titleSmall)
        if (willAttach.isNotEmpty()) {
            Text(
                text = willAttach.joinToString(", ") { it.title.trim() },
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
            )
        }
        if (editor.showsAllCheckedNotice) ChecklistNotice(PlannerText.ALL_CHECKED_NOTICE)
        if (editor.showsReopenNotice) ChecklistNotice(PlannerText.ADDING_REOPENS_NOTICE)
    }
}

/**
 * One drafted item at [index] of [EditorFields.willAttach]: the tick (immediate, only for a stored item with no tick in
 * flight), the title field (a draft rename, with its Save error) and Remove.
 */
@Composable
private fun DraftItemRow(
    item: ChecklistDraftItem,
    index: Int,
    editor: TaskEditorState,
    enabled: Boolean,
    isFocusTarget: Boolean,
    target: FieldTarget,
    onTick: (ChecklistItemId, Boolean) -> Unit,
    onRename: (ChecklistItemId, String) -> Unit,
    onRemove: (ChecklistItemId) -> Unit,
) {
    val isChecked = editor.isItemChecked(item.id)
    val canTick = enabled && editor.isStoredItem(item.id) && item.id !in editor.pendingTicks
    val errorText = editor.checklistItemError(index)?.let { PlannerText.inputErrorMessage(it, LocalWeekRangeFormat.current) }
    Row(verticalAlignment = Alignment.Top) {
        Checkbox(
            checked = isChecked,
            onCheckedChange = { onTick(item.id, it) },
            enabled = canTick,
            colors = checkboxColors(),
            modifier = Modifier
                .padding(top = 4.dp)
                .semantics { contentDescription = PlannerText.tickLabel(item.title, isChecked) },
        )
        OutlinedTextField(
            value = item.title,
            onValueChange = { onRename(item.id, it) },
            readOnly = !enabled,
            isError = errorText != null,
            supportingText = errorText?.let { { Text(it, Modifier.bringIntoViewRequester(target.error)) } },
            maxLines = 3,
            shape = ItemFieldShape,
            modifier = Modifier
                .weight(1f)
                .then(
                    if (isFocusTarget) {
                        Modifier.focusRequester(target.focus).bringIntoViewRequester(target.view)
                    } else {
                        Modifier
                    },
                )
                .semantics {
                    hintText = PlannerText.ITEM
                    if (errorText != null) error(errorText)
                },
        )
        IconButton(onClick = { onRemove(item.id) }, enabled = enabled) {
            Icon(PlannerIcons.Close, contentDescription = PlannerText.removeItemLabel(item.title))
        }
    }
}

/** The read-only Template dropdown: "None", then every Checklist by name. */
@Composable
private fun TemplateDropdown(
    selected: TemplateDraft?,
    templates: List<ChecklistTemplate>,
    enabled: Boolean,
    onSelect: (ListId?) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val menuShown = expanded && enabled
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.TEMPLATE, style = MaterialTheme.typography.titleSmall)
        ExposedDropdownMenuBox(expanded = menuShown, onExpandedChange = { if (enabled) expanded = it }) {
            OutlinedTextField(
                value = selected?.name ?: PlannerText.NO_TEMPLATE,
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuShown) },
                shape = ItemFieldShape,
                modifier = Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)
                    .fillMaxWidth()
                    .semantics { hintText = PlannerText.TEMPLATE },
            )
            ExposedDropdownMenu(expanded = menuShown, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(PlannerText.NO_TEMPLATE) },
                    onClick = {
                        onSelect(null)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
                templates.forEach { template ->
                    DropdownMenuItem(
                        text = { Text(template.name) },
                        onClick = {
                            onSelect(template.listId)
                            expanded = false
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                    )
                }
            }
        }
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
private fun checkboxColors() = CheckboxDefaults.colors(
    checkedColor = MaterialTheme.colorScheme.primary,
    uncheckedColor = MaterialTheme.colorScheme.outline,
    checkmarkColor = MaterialTheme.colorScheme.onPrimary,
)
