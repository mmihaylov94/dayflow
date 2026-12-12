package app.dayflow.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.task.OpenSubtaskChoice

/**
 * "Complete open subtasks too?" (D-91, AC-TA37 to AC-TA40): "{open} of {total} subtasks are still open.", then three
 * stacked full-width buttons, a filled "Complete all", an outlined "Keep subtasks open" and a Cancel text button. Cancel,
 * Back and a tap outside call [onCancel] and change nothing. Drawn by Weekly (the overview included), the Backlog and
 * Lists; nothing is applied before the answer, so a swiped row is already back at rest.
 */
@Composable
internal fun OpenSubtasksDialog(open: Int, total: Int, onChoose: (OpenSubtaskChoice) -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(PlannerTestTags.OPEN_SUBTASKS_DIALOG),
        title = { Text(PlannerText.COMPLETE_OPEN_SUBTASKS_TITLE) },
        text = { Text(PlannerText.openSubtasksBody(open, total)) },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val fullWidth = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                Button(onClick = { onChoose(OpenSubtaskChoice.COMPLETE_ALL) }, modifier = fullWidth) {
                    Text(PlannerText.COMPLETE_ALL, textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { onChoose(OpenSubtaskChoice.KEEP_OPEN) },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = fullWidth,
                ) { Text(PlannerText.KEEP_SUBTASKS_OPEN, textAlign = TextAlign.Center) }
                TextButton(onClick = onCancel, modifier = fullWidth) { Text(PlannerText.CANCEL) }
            }
        },
    )
}
