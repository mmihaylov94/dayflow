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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.task.ChangeScope

/**
 * The one delete confirmation, used by the editor and the weekly list. For a task that does not repeat: only the
 * message, a filled Delete button and a Cancel text button (D-30). For a repeating task ([isRecurring]): the same message
 * with stacked full-width buttons naming the scope, a filled "Delete this occurrence", an outlined "Delete this and
 * following" and a Cancel text button. Back and tapping outside do the same as Cancel.
 */
@Composable
internal fun DeleteConfirmationDialog(
    onConfirm: (ChangeScope) -> Unit,
    onDismiss: () -> Unit,
    isRecurring: Boolean = false,
) {
    if (!isRecurring) {
        AlertDialog(
            onDismissRequest = onDismiss,
            text = { Text(PlannerText.DELETE_CONFIRM_MESSAGE) },
            confirmButton = { Button(onClick = { onConfirm(ChangeScope.THIS_OCCURRENCE) }) { Text(PlannerText.DELETE) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(PlannerText.CANCEL) } },
        )
        return
    }
    ScopeDialog(
        message = PlannerText.DELETE_CONFIRM_MESSAGE,
        thisOccurrenceLabel = PlannerText.DELETE_THIS_OCCURRENCE,
        followingLabel = PlannerText.DELETE_THIS_AND_FOLLOWING,
        onChoose = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * The save-scope question for a repeating task: "This occurrence" (filled, only when [allowThisOccurrence]), "This and
 * following" (outlined, or filled when it is the only choice) and Cancel. Back and tapping outside cancel.
 */
@Composable
internal fun SaveScopeDialog(allowThisOccurrence: Boolean, onChoose: (ChangeScope) -> Unit, onDismiss: () -> Unit) {
    ScopeDialog(
        message = if (allowThisOccurrence) PlannerText.SAVE_SCOPE_MESSAGE else PlannerText.SAVE_FOLLOWING_MESSAGE,
        thisOccurrenceLabel = PlannerText.THIS_OCCURRENCE.takeIf { allowThisOccurrence },
        followingLabel = PlannerText.THIS_AND_FOLLOWING,
        onChoose = onChoose,
        onDismiss = onDismiss,
    )
}

/**
 * A confirmation whose actions name their scope, stacked full width because the labels are long: the "this occurrence"
 * action filled (omitted when [thisOccurrenceLabel] is null, which makes the "following" action the filled one), the
 * "following" action outlined with the control outline, then a Cancel text button.
 */
@Composable
private fun ScopeDialog(
    message: String,
    thisOccurrenceLabel: String?,
    followingLabel: String,
    onChoose: (ChangeScope) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val fullWidth = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                if (thisOccurrenceLabel != null) {
                    Button(onClick = { onChoose(ChangeScope.THIS_OCCURRENCE) }, modifier = fullWidth) {
                        Text(thisOccurrenceLabel, textAlign = TextAlign.Center)
                    }
                    OutlinedButton(
                        onClick = { onChoose(ChangeScope.THIS_AND_FOLLOWING) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = fullWidth,
                    ) { Text(followingLabel, textAlign = TextAlign.Center) }
                } else {
                    Button(onClick = { onChoose(ChangeScope.THIS_AND_FOLLOWING) }, modifier = fullWidth) {
                        Text(followingLabel, textAlign = TextAlign.Center)
                    }
                }
                TextButton(onClick = onDismiss, modifier = fullWidth) { Text(PlannerText.CANCEL) }
            }
        },
    )
}
