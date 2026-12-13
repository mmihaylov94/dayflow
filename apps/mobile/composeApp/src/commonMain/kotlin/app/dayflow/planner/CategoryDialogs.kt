package app.dayflow.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.countCodePoints
import kotlinx.coroutines.delay

/** The words of [error] under the name field. */
internal fun categoryNameErrorText(error: CategoryNameError): String = when (error) {
    CategoryNameError.Blank -> PlannerText.CATEGORY_NAME_BLANK
    CategoryNameError.TooLong -> PlannerText.CATEGORY_NAME_TOO_LONG
    is CategoryNameError.Duplicate -> PlannerText.categoryNameDuplicate(error.existingName)
    CategoryNameError.SaveFailed -> PlannerText.CATEGORY_SAVE_FAILED
}

/**
 * The create and rename dialog (AC-CS3, AC-CS4): "New category" or "Rename category", the focused "Name" field whose
 * supporting text is the "n/40" counter or the error (too long while typing; blank, duplicate and failure on Save), and
 * Cancel with Create or Save; IME Done saves. The supporting text is a polite live region, so an error is spoken.
 */
@Composable
internal fun CategoryEditDialog(
    dialog: CategoryDialog.Edit,
    onNameChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(1)
        runCatching { focus.requestFocus() }
    }
    val error = dialog.liveError()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (dialog.id == null) PlannerText.NEW_CATEGORY else PlannerText.RENAME_CATEGORY) },
        text = {
            OutlinedTextField(
                value = dialog.name,
                onValueChange = onNameChange,
                label = { Text(PlannerText.CATEGORY_NAME) },
                singleLine = true,
                enabled = !dialog.isSaving,
                isError = error != null,
                supportingText = {
                    Text(
                        text = error?.let(::categoryNameErrorText)
                            ?: PlannerText.categoryNameCounter(countCodePoints(dialog.name.trim()), CATEGORY_NAME_MAX_CODE_POINTS),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = onSave, enabled = !dialog.isSaving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (dialog.id == null) PlannerText.CREATE else PlannerText.SAVE)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !dialog.isSaving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(PlannerText.CANCEL)
            }
        },
    )
}

/** "Keep at least one category." with OK (AC-CS7). */
@Composable
internal fun LastCategoryDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(PlannerText.KEEP_ONE_CATEGORY) },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.OK) }
        },
    )
}

/**
 * The delete dialog (AC-CS6, AC-CS8, AC-CS10): "Delete “X”?"; unused, Cancel and Delete; used, the impact ("… use “X”. Move
 * them to:") above a radio group of the other categories in order with none preselected, and "Move and delete" disabled
 * until one is chosen. A failure shows "Couldn't delete. Try again." as an assertive live region. When the impact changed
 * after the dialog opened ([CategoryDialog.Delete.impactChanged], F001), a polite notice asks to check and confirm again.
 */
@Composable
internal fun CategoryDeleteDialog(
    dialog: CategoryDialog.Delete,
    categories: List<Category>,
    onSelectReplacement: (CategoryId) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val used = dialog.usage.isUsed
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(PlannerText.deleteCategoryTitle(dialog.category.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (dialog.impactChanged) {
                    Text(
                        text = PlannerText.CATEGORY_IMPACT_CHANGED,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .padding(bottom = 8.dp)
                            .testTag(PlannerTestTags.CATEGORY_IMPACT_CHANGED)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (used) {
                    Text(PlannerText.categoryImpact(dialog.usage, dialog.category.name), style = MaterialTheme.typography.bodyMedium)
                    Column(Modifier.padding(top = 8.dp).selectableGroup()) {
                        for (other in categories.filter { it.id != dialog.category.id }) {
                            val selected = dialog.replacement == other.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = selected,
                                        enabled = !dialog.isDeleting,
                                        role = Role.RadioButton,
                                        onClick = { onSelectReplacement(other.id) },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected, onClick = null, enabled = !dialog.isDeleting)
                                Icon(
                                    imageVector = PlannerIcons.forCategory(other.icon),
                                    contentDescription = null,
                                    modifier = Modifier.padding(start = 12.dp),
                                )
                                Text(other.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
                if (dialog.failed) {
                    Text(
                        text = PlannerText.CATEGORY_DELETE_FAILED,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
            }
        },
        confirmButton = {
            if (used) {
                Button(
                    onClick = onConfirm,
                    enabled = dialog.replacement != null && !dialog.isDeleting,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(PlannerText.MOVE_AND_DELETE) }
            } else {
                TextButton(onClick = onConfirm, enabled = !dialog.isDeleting, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(PlannerText.DELETE, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !dialog.isDeleting, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(PlannerText.CANCEL)
            }
        },
    )
}
