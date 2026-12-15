package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.countCodePoints
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.categoryTint
import app.dayflow.theme.isDayflowDark
import app.dayflow.theme.swatchCheckColor
import kotlinx.coroutines.delay

/** The words of [error] under the name field. */
internal fun categoryNameErrorText(error: CategoryNameError): String = when (error) {
    CategoryNameError.Blank -> PlannerText.CATEGORY_NAME_BLANK
    CategoryNameError.TooLong -> PlannerText.CATEGORY_NAME_TOO_LONG
    is CategoryNameError.Duplicate -> PlannerText.categoryNameDuplicate(error.existingName)
    CategoryNameError.SaveFailed -> PlannerText.CATEGORY_SAVE_FAILED
}

/**
 * The Create and Edit dialog (AC-CS3, AC-CS4, AC3.1, prototype `cat-edit`): "New category" or "Edit category"; a live
 * preview (the icon in its color and the trimmed name, decorative because the choices below are announced); the
 * focused "Name" field whose supporting text is the "n/40" counter or the error (too long while typing; blank,
 * duplicate and failure on Save); "Icon", the seven icons as a single-select radio group drawn in the chosen color; and
 * "Color", the eight named swatches as a single-select radio group with a check and a ring on the selected one and its
 * name beside the heading. A stored color key that is not one of the eight selects no swatch, shows "None selected" and
 * a help line, and previews as Plum (AC3.10). Cancel with Create or Save; IME Done saves. The supporting text is a
 * polite live region, so an error is spoken.
 *
 * [onSelectIcon] and [onSelectColor] default to no-ops so a caller that does not wire them yet still compiles.
 */
@Composable
internal fun CategoryEditDialog(
    dialog: CategoryDialog.Edit,
    onNameChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    onSelectIcon: (CategoryIcon) -> Unit = {},
    onSelectColor: (CategoryColor) -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(1)
        runCatching { focus.requestFocus() }
    }
    val error = dialog.liveError()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (dialog.id == null) CategoryText.NEW_CATEGORY else CategoryText.EDIT_CATEGORY) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                CategoryPreview(dialog)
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
                IconChoices(dialog, onSelectIcon)
                ColorChoices(dialog, onSelectColor)
            }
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

/** The live preview: the chosen icon in the shown color beside the trimmed name (or a placeholder). Decorative. */
@Composable
private fun CategoryPreview(dialog: CategoryDialog.Edit) {
    val trimmed = dialog.name.trim()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .heightIn(min = 56.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryGlyph(dialog.shownIcon, dialog.shownColor)
        Text(
            text = trimmed.ifEmpty { CategoryText.PREVIEW_PLACEHOLDER },
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (trimmed.isEmpty()) FontWeight.Normal else FontWeight.Medium,
            color = if (trimmed.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/** A choice heading ("Icon", "Color"), with an optional [detail] beside it that is not announced. */
@Composable
private fun ChoiceHeading(text: String, detail: String? = null) {
    Row(Modifier.padding(top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics {},
            )
        }
    }
}

/** The seven icons, single select, each a 48 dp radio named by [CategoryText.iconName] and drawn in the shown color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconChoices(dialog: CategoryDialog.Edit, onSelect: (CategoryIcon) -> Unit) {
    ChoiceHeading(CategoryText.ICON)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CategoryIcon.entries.forEach { icon ->
            val selected = dialog.icon == icon
            val shape = RoundedCornerShape(12.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(shape)
                    .then(
                        if (selected) {
                            Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, shape)
                                .border(2.dp, MaterialTheme.colorScheme.onSurface, shape)
                        } else {
                            Modifier
                        },
                    )
                    .selectable(
                        selected = selected,
                        enabled = !dialog.isSaving,
                        role = Role.RadioButton,
                        onClick = { onSelect(icon) },
                    )
                    .semantics { contentDescription = CategoryText.iconName(icon) },
            ) {
                CategoryGlyph(icon, dialog.shownColor)
            }
        }
    }
}

/**
 * The eight swatches, single select, four per row: each a 48 dp radio named by [CategoryText.colorName], a 32 dp dot
 * in its tint, with a check and a ring when selected. None is selected while [CategoryDialog.Edit.color] is null.
 */
@Composable
private fun ColorChoices(dialog: CategoryDialog.Edit, onSelect: (CategoryColor) -> Unit) {
    val dark = isDayflowDark()
    ChoiceHeading(CategoryText.COLOR, dialog.color?.let(CategoryText::colorName) ?: CategoryText.NO_COLOR_SELECTED)
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CategoryColor.entries.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { color ->
                    val selected = dialog.color == color
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = selected,
                                enabled = !dialog.isSaving,
                                role = Role.RadioButton,
                                onClick = { onSelect(color) },
                            )
                            .semantics { contentDescription = CategoryText.colorName(color) },
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .then(
                                    if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier,
                                ),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(32.dp).background(categoryTint(color, dark), CircleShape),
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = PlannerIcons.Check,
                                        contentDescription = null,
                                        tint = swatchCheckColor(dark),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (dialog.id != null && dialog.color == null) {
        Text(
            text = CategoryText.UNKNOWN_COLOR_HELP,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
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
