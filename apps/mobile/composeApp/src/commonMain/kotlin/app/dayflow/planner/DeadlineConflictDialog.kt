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
import app.dayflow.task.WeekStart
import app.dayflow.task.contains
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

/** The day in [week] with [date]'s weekday: the preselection of a bounded picker and "Use the same weekday". */
fun sameWeekdayIn(date: LocalDate, week: WeekStart): LocalDate =
    week.date.plus(date.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)

/**
 * Where a bounded due-date picker opens for [week] (section 9): [due] when it is in the week, else the same weekday in
 * the week, else [today] when it is in the week, else the week's Monday. Without a week: [due], else [today].
 */
fun boundedPickerStart(due: LocalDate?, week: WeekStart?, today: LocalDate): LocalDate = when {
    week == null -> due ?: today
    due != null && week.contains(due) -> due
    due != null -> sameWeekdayIn(due, week)
    week.contains(today) -> today
    else -> week.date
}

/**
 * The planned-day conflict dialog over the week chooser (section 9, V2 wording). For one task ([MoveConflict.isBulk]
 * false): "Planned day {Fri 11 Dec} is outside {range}." with "Choose date" (filled), "Clear planned day" (outlined, not
 * for a task in a series) and Cancel. For several (U-3): "{N} tasks have planned days outside {range}." with "Use the
 * same weekday in {range}", "Clear planned days" (only when no conflicting task belongs to a series) and Cancel. Either
 * adds "Reminders move with their planned days." when a conflicting task has a reminder. Clearing the planned day also
 * clears its time (storage). Cancel, Back and a tap outside return to the chooser and write nothing.
 */
@Composable
internal fun MoveConflictDialog(
    conflict: MoveConflict,
    week: WeekStart,
    onChooseDate: () -> Unit,
    onUseSameWeekday: () -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
) {
    val ranges = LocalWeekRangeFormat.current
    val single = conflict.tasks.singleOrNull()?.takeIf { !conflict.isBulk }
    val due = single?.dueDate
    val message = if (single != null && due != null) {
        PlannerText.deadlineOutsideWeek(due, week, ranges, LocalTaskDateFormat.current)
    } else {
        PlannerText.bulkDeadlineConflict(conflict.tasks.size, week, ranges)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                if (conflict.hasReminder) Text(PlannerText.REMINDERS_MOVE)
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val fullWidth = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                if (single != null) {
                    Button(onClick = onChooseDate, modifier = fullWidth) { Text(PlannerText.CHOOSE_DATE) }
                } else {
                    Button(onClick = onUseSameWeekday, modifier = fullWidth) {
                        Text(PlannerText.useSameWeekday(week, ranges), textAlign = TextAlign.Center)
                    }
                }
                if (conflict.canClear) {
                    OutlinedButton(
                        onClick = onClear,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = fullWidth,
                    ) { Text(if (single != null) PlannerText.CLEAR_DEADLINE else PlannerText.CLEAR_DEADLINES) }
                }
                TextButton(onClick = onCancel, modifier = fullWidth) { Text(PlannerText.CANCEL) }
            }
        },
    )
}

/**
 * The week chooser of the Backlog and the review with its deadline conflict flow: the "Move to week" sheet, the conflict
 * dialog over it when the move returned conflicts, and the single-task dialog's bounded date picker.
 */
@Composable
internal fun MoveChooser(
    chooser: WeekChooserState,
    currentWeek: WeekStart,
    today: LocalDate,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSelectWeek: (WeekStart) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onChooseConflictDate: () -> Unit,
    onPickConflictDate: (LocalDate) -> Unit,
    onDismissConflictDatePicker: () -> Unit,
    onUseSameWeekday: () -> Unit,
    onClearConflictDeadlines: () -> Unit,
    onCancelConflict: () -> Unit,
) {
    WeekChooserSheet(
        week = chooser.week,
        isBusy = chooser.isMoving,
        title = PlannerText.MOVE_TO_WEEK,
        confirmText = if (chooser.isMoving) PlannerText.MOVING else PlannerText.MOVE,
        currentWeek = currentWeek,
        onPreviousWeek = onPreviousWeek,
        onNextWeek = onNextWeek,
        onSelectWeek = onSelectWeek,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
    val conflict = chooser.conflict ?: return
    if (chooser.isPickingDate) {
        DueDatePickerDialog(
            initial = boundedPickerStart(conflict.tasks.firstOrNull()?.dueDate, chooser.week, today),
            title = PlannerText.CHOOSE_DUE_DATE,
            confirmText = PlannerText.USE_DATE,
            bounds = chooser.week,
            onPick = onPickConflictDate,
            onDismiss = onDismissConflictDatePicker,
        )
    } else if (!chooser.isMoving) {
        MoveConflictDialog(
            conflict = conflict,
            week = chooser.week,
            onChooseDate = onChooseConflictDate,
            onUseSameWeekday = onUseSameWeekday,
            onClear = onClearConflictDeadlines,
            onCancel = onCancelConflict,
        )
    }
}
