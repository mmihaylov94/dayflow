package app.dayflow.planner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.datetime.LocalTime

/**
 * The reminder's Material 3 time picker in a dialog, opened on [initial], with a [title], OK ([confirmText]) and Cancel;
 * the planned time (V2) reuses it with "Choose a time" and "Use time". It shows a 12- or
 * 24-hour dial as the device is set ([rememberIs24HourFormat], the only source of that setting, C-11). The selection
 * survives rotation. Back and tapping outside cancel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderTimePickerDialog(
    initial: LocalTime,
    onConfirm: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
    title: String = PlannerText.CHOOSE_REMINDER_TIME,
    confirmText: String = PlannerText.OK,
) {
    val is24Hour = rememberIs24HourFormat()
    val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = is24Hour)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleSmall) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime(state.hour, state.minute)) }) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(PlannerText.CANCEL) } },
    )
}
