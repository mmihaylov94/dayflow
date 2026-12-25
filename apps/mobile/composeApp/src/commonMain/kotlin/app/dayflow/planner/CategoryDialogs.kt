package app.dayflow.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.theme.CategoryGlyph

/** The words of [error] under the name field. */
internal fun categoryNameErrorText(error: CategoryNameError): String = when (error) {
    CategoryNameError.Blank -> PlannerText.CATEGORY_NAME_BLANK
    CategoryNameError.TooLong -> PlannerText.CATEGORY_NAME_TOO_LONG
    is CategoryNameError.Duplicate -> PlannerText.categoryNameDuplicate(error.existingName)
    CategoryNameError.SaveFailed -> PlannerText.CATEGORY_SAVE_FAILED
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
                                CategoryGlyph(other.icon, other.color, modifier = Modifier.padding(start = 12.dp))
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
