package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId

/**
 * A new task's template sheet (AC-TF18, prototype "Use a checklist template"): the Template dropdown listing every
 * Checklist by name, Select all and Clear, one checkbox row per item of the chosen template (all preselected), then
 * Cancel and "Use N items", which copies the chosen items into subtask rows with new ids. Dismissing changes nothing.
 * Stateless apart from the dropdown's open state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplatePickerSheet(
    picker: TemplatePickerState,
    templates: List<ChecklistTemplate>,
    onSelectTemplate: (ListId) -> Unit,
    onToggleItem: (ListItemId) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val template = templates.firstOrNull { it.listId == picker.listId }
    val chosen = template?.items.orEmpty().count { it.id in picker.selected }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = PlannerText.USE_CHECKLIST_TEMPLATE,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            TemplateDropdown(template, templates, onSelectTemplate)
            if (template != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onSelectAll,
                        enabled = template.items.any { it.id !in picker.selected },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(PlannerText.SELECT_ALL) }
                    TextButton(
                        onClick = onClear,
                        enabled = chosen > 0,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(PlannerText.CLEAR) }
                }
                template.items.forEach { item ->
                    val isSelected = item.id in picker.selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggleItem(item.id) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = isSelected, onCheckedChange = null, colors = checkboxColors())
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(PlannerText.CANCEL)
                }
                Button(
                    onClick = onConfirm,
                    enabled = chosen > 0,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(PlannerText.useItems(chosen)) }
            }
        }
    }
}

/** The read-only Template dropdown listing every Checklist by name. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplateDropdown(
    selected: ChecklistTemplate?,
    templates: List<ChecklistTemplate>,
    onSelect: (ListId) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.TEMPLATE, style = MaterialTheme.typography.titleSmall)
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = selected?.name.orEmpty(),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true)
                    .fillMaxWidth()
                    .semantics { hintText = PlannerText.TEMPLATE },
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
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
