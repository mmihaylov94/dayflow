package app.dayflow.lists.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListTextError
import app.dayflow.planner.PlannerText

/** The outlined fields' corners (DESIGN.md "Shape and controls"). */
internal val ListFieldShape = RoundedCornerShape(8.dp)

/**
 * "New list": a name field and the three kinds as radio buttons, each with one line of help (U-1; the kind cannot be
 * changed later). Create reads "Creating…" and everything is read-only while it saves; Back and tapping outside cancel
 * (the ViewModel ignores that while saving).
 */
@Composable
internal fun CreateListDialog(
    dialog: NewListDialog,
    onNameChange: (String) -> Unit,
    onSelectKind: (ListKind) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val enabled = !dialog.isSaving
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ListsText.NEW_LIST) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NameField(
                    label = ListsText.NAME,
                    value = dialog.name,
                    problem = dialog.problem,
                    errorText = ListsText::nameError,
                    enabled = enabled,
                    onValueChange = onNameChange,
                    onDone = onCreate,
                )
                Text(
                    text = ListsText.KIND,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
                )
                Column(Modifier.selectableGroup()) {
                    ListKind.entries.forEach { kind ->
                        KindOption(
                            kind = kind,
                            selected = dialog.kind == kind,
                            enabled = enabled,
                            onSelect = { onSelectKind(kind) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onCreate, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (dialog.isSaving) ListsText.CREATING else ListsText.CREATE)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(PlannerText.CANCEL)
            }
        },
    )
}

/** One kind choice: the whole row selects it, at least 48 dp high, with its help line under the name. */
@Composable
private fun KindOption(kind: ListKind, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(ListsText.kindName(kind), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = ListsText.kindHelp(kind),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Rename list": the name field, Save and Cancel; a rejected name stays with its error. */
@Composable
internal fun RenameListDialogView(
    dialog: RenameListDialog,
    onNameChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    TextDialog(
        title = ListsText.RENAME_LIST,
        label = ListsText.NAME,
        value = dialog.name,
        problem = dialog.problem,
        errorText = ListsText::nameError,
        isSaving = dialog.isSaving,
        onValueChange = onNameChange,
        onSave = onSave,
        onDismiss = onDismiss,
    )
}

/** "Edit item": the title field, Save and Cancel; a rejected title stays with its error. */
@Composable
internal fun EditItemDialog(
    dialog: ItemEditDialog,
    onTitleChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    TextDialog(
        title = ListsText.EDIT_ITEM,
        label = ListsText.TITLE,
        value = dialog.title,
        problem = dialog.problem,
        errorText = ListsText::titleError,
        isSaving = dialog.isSaving,
        onValueChange = onTitleChange,
        onSave = onSave,
        onDismiss = onDismiss,
    )
}

@Composable
private fun TextDialog(
    title: String,
    label: String,
    value: String,
    problem: EntryProblem?,
    errorText: (ListTextError) -> String,
    isSaving: Boolean,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val enabled = !isSaving
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NameField(label, value, problem, errorText, enabled, onValueChange, onDone = onSave)
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (isSaving) PlannerText.SAVING else PlannerText.SAVE)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(PlannerText.CANCEL)
            }
        },
    )
}

/**
 * A dialog's single text field, focused when the dialog opens. A text rejection shows under it; a storage failure
 * shows "Couldn't save. Try again." there instead, and Save tries again. The keyboard's Done saves.
 */
@Composable
private fun NameField(
    label: String,
    value: String,
    problem: EntryProblem?,
    errorText: (ListTextError) -> String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val message = when (problem) {
        is EntryProblem.Rejected -> errorText(problem.error)
        EntryProblem.Failed -> ListsText.SAVE_FAILED
        null -> null
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        readOnly = !enabled,
        label = { Text(label) },
        isError = message != null,
        supportingText = message?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        shape = ListFieldShape,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .semantics {
                hintText = label
                if (message != null) error(message)
            },
    )
}

/**
 * The item delete question: the D-30 message, plus "The scheduled task stays in your planner." for a linked item
 * (U-4). Filled Delete and a Cancel text button; Back and tapping outside cancel.
 */
@Composable
internal fun DeleteItemDialog(confirm: DeleteItemConfirmation, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        message = if (confirm.isLinked) {
            "${PlannerText.DELETE_CONFIRM_MESSAGE} ${ListsText.DELETE_ITEM_LINKED_NOTE}"
        } else {
            PlannerText.DELETE_CONFIRM_MESSAGE
        },
        confirmText = PlannerText.DELETE,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/** The list delete question: its items go, a List's scheduled tasks stay, a trip in progress is discarded (U-4). */
@Composable
internal fun DeleteListDialog(confirm: DeleteListConfirmation, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        message = ListsText.deleteListMessage(confirm.name, confirm.hasTrip, confirm.kind),
        confirmText = PlannerText.DELETE,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * The finish question while chosen items are not bought: "1 item not bought." with "Finish trip" (Checklist: "1 item
 * not done." with "Finish").
 */
@Composable
internal fun FinishTripDialog(confirm: FinishTripConfirmation, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        message = ListsText.unboughtMessage(confirm.kind, confirm.unboughtCount),
        confirmText = ListsText.finishTrip(confirm.kind),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
private fun ConfirmDialog(message: String, confirmText: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.CANCEL) }
        },
    )
}
