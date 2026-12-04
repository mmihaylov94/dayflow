package app.dayflow.planner

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * The one delete confirmation, used by the editor and the weekly list: only the message, a filled Delete button and a
 * Cancel text button. Back and tapping outside do the same as Cancel.
 */
@Composable
internal fun DeleteConfirmationDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(PlannerText.DELETE_CONFIRM_MESSAGE) },
        confirmButton = { Button(onClick = onConfirm) { Text(PlannerText.DELETE) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(PlannerText.CANCEL) } },
    )
}
