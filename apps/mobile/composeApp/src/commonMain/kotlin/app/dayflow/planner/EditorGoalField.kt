package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.goals.ui.GoalsText

/**
 * The editor's Goal row (More, after Reminder; V2 section 4): "Goal", the chosen goal's name or "None", and Choose or
 * Change. With no goals stored it says where to create one. On a recurring task it notes that the goal applies to this
 * occurrence only (P-43). A goal deleted since it was chosen shows as None; Save then stores no goal. [replaces] is the
 * stored goal's name while another goal is chosen ([TaskEditorState.replacedGoal]): "Replaces {goal}" shows under the
 * chosen name, since Save moves the task to the chosen goal with no dialog.
 */
@Composable
internal fun EditorGoalField(
    goalId: GoalId?,
    goals: List<GoalChoice>,
    isRecurring: Boolean,
    enabled: Boolean,
    onChoose: () -> Unit,
    replaces: String? = null,
) {
    val chosen = goals.firstOrNull { it.id == goalId }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(GoalsText.GOAL, style = MaterialTheme.typography.titleSmall)
        Text(chosen?.name ?: GoalsText.NONE, style = MaterialTheme.typography.bodyLarge)
        if (replaces != null) {
            Text(
                text = PlannerText.replacesGoal(replaces),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (goals.isEmpty()) {
            Text(
                text = GoalsText.NO_GOALS_HELP,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            TextButton(
                onClick = onChoose,
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    contentDescription = if (chosen == null) GoalsText.CHOOSE_GOAL_LABEL else GoalsText.CHANGE_GOAL_LABEL
                },
            ) { Text(if (chosen == null) GoalsText.CHOOSE else GoalsText.CHANGE) }
            if (isRecurring) {
                Text(
                    text = GoalsText.OCCURRENCE_ONLY,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Above the title of a new task that was started from a goal: "For {name}", which goes when the goal is taken off again. */
@Composable
internal fun EditorGoalHeading(name: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            PlannerIcons.Goals,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = GoalsText.taskFor(name),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** "Choose a goal": "No goal" and then every goal, oldest first, as one radio group; a choice closes the sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GoalChooserSheet(
    selected: GoalId?,
    goals: List<GoalChoice>,
    onSelect: (GoalId?) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                text = GoalsText.CHOOSE_A_GOAL,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
            )
            val known = goals.any { it.id == selected }
            Column(Modifier.selectableGroup()) {
                GoalChoiceRow(GoalsText.NO_GOAL, selected == null || !known) { onSelect(null) }
                goals.forEach { goal -> GoalChoiceRow(goal.name, goal.id == selected) { onSelect(goal.id) } }
            }
        }
    }
}

@Composable
private fun GoalChoiceRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
    }
}
