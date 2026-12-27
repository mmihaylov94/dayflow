package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.dayflow.task.EditorConflict
import app.dayflow.task.Keep
import app.dayflow.task.UnitRef

/**
 * A dialog whose title, body and buttons scroll together, so at 200% text, in landscape or above the keyboard nothing is
 * out of reach. Back and a tap outside call [onDismiss].
 */
@Composable
private fun ScrollingDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier.widthIn(min = 280.dp, max = 560.dp).semantics { paneTitle = title },
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                content()
            }
        }
    }
}

private val FullWidthAction = Modifier.fillMaxWidth().heightIn(min = 48.dp)

/**
 * The question after a Save found units another device changed too (V3-13): each of [rows] with both values and nothing
 * preselected, the count of answers, and Save once every unit is answered. "Keep editing", Back and a tap outside call
 * [onDismiss] and write nothing. The answers live in [conflict], in the editor's ViewModel, so a rotation keeps them.
 */
@Composable
internal fun EditorConflictPrompt(
    kind: EditorKind,
    conflict: EditorConflict,
    rows: List<ConflictRow>,
    onAnswer: (UnitRef, Keep) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollingDialog(ConflictText.title(kind), onDismiss) {
        Text(ConflictText.body(conflict.rule, LocalWeekRangeFormat.current, LocalTaskDateFormat.current))
        rows.forEach { row ->
            Column {
                Text(row.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (row.ref in conflict.changedAgain && conflict.keepOf(row.ref) == null) {
                    Text(
                        ConflictText.CHANGED_AGAIN,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Column(Modifier.selectableGroup()) {
                    val keep = conflict.keepOf(row.ref)
                    ConflictOption(row.label, ConflictText.KEEP_MINE, row.mine, keep == Keep.MINE) { onAnswer(row.ref, Keep.MINE) }
                    ConflictOption(row.label, ConflictText.USE_OTHER, row.stored, keep == Keep.STORED) { onAnswer(row.ref, Keep.STORED) }
                }
            }
        }
        Text(
            ConflictText.chosen(conflict.answered, rows.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSave, enabled = conflict.isComplete, modifier = FullWidthAction) { Text(PlannerText.SAVE) }
            TextButton(onClick = onDismiss, modifier = FullWidthAction) { Text(PlannerText.KEEP_EDITING) }
        }
    }
}

/** One side of a unit as a radio choice; a long value starts cut off with "Show full text" under it. */
@Composable
private fun ConflictOption(unit: String, option: String, value: ConflictValue, selected: Boolean, onSelect: () -> Unit) {
    var showsAll by rememberSaveable(unit, option, value.text) { mutableStateOf(value.text.length <= ConflictText.LONG_VALUE) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(option, style = MaterialTheme.typography.bodyLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                value.glyph?.invoke()
                Text(
                    if (showsAll) value.text else value.text.take(ConflictText.LONG_VALUE).trimEnd() + "…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (!showsAll) {
        TextButton(
            onClick = { showsAll = true },
            modifier = Modifier.padding(start = 24.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = "${ConflictText.SHOW_FULL_TEXT}, $unit, $option" },
        ) { Text(ConflictText.SHOW_FULL_TEXT) }
    }
}

/**
 * The edited task was deleted on another device (V3-13): the kept draft can be saved as a new task or discarded, or the
 * editor stays open. The extra lines show only when they apply.
 */
@Composable
internal fun TaskDeletedPrompt(
    losesRepeat: Boolean,
    hasSubtasks: Boolean,
    onSaveAsNew: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollingDialog(ConflictText.DELETED_TITLE, onDismiss) {
        Text(ConflictText.DELETED_BODY)
        if (losesRepeat) Text(ConflictText.DELETED_NO_REPEAT)
        if (hasSubtasks) Text(ConflictText.DELETED_UNCHECKED)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSaveAsNew, modifier = FullWidthAction) { Text(ConflictText.SAVE_AS_NEW) }
            TextButton(onClick = onDiscard, modifier = FullWidthAction) { Text(PlannerText.DISCARD) }
            TextButton(onClick = onDismiss, modifier = FullWidthAction) { Text(PlannerText.KEEP_EDITING) }
        }
    }
}
