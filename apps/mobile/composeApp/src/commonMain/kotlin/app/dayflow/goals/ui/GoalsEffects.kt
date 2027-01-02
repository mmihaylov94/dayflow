package app.dayflow.goals.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import app.dayflow.planner.PlannerDestination
import app.dayflow.planner.WeeklyPlannerViewModel

/**
 * What Goals and the [planner] tell each other, wherever the planner is: a form kept from an earlier process opens, under a
 * kept task (OG11); the goal a restored task editor came from opens again; the tasks of the open goal count as shown, so that
 * completing one asks about its open subtasks; and a form with changes stays where it is.
 */
@Composable
internal fun GoalsEffects(goals: GoalsViewModel, planner: WeeklyPlannerViewModel) {
    SideEffect { planner.hasGoalFormBehind = goals.hasChangedForm }

    val restored = goals.restoredForm
    LaunchedEffect(restored) {
        if (restored == null) return@LaunchedEffect
        planner.showGoalForm()
        goals.openRestoredForm()
    }

    val goalToOpen = planner.goalToOpen
    LaunchedEffect(goalToOpen) {
        if (goalToOpen == null) return@LaunchedEffect
        val isFree = goals.uiState.openGoalId == null && goals.uiState.form == null
        if (isFree && planner.uiState.destination == PlannerDestination.Goals) goals.openGoal(goalToOpen)
        planner.onGoalOpened()
    }

    val tasks = (goals.uiState.detail as? GoalDetailState.Loaded)?.detail?.linkedTasks.orEmpty()
    LaunchedEffect(tasks) { planner.showGoalTasks(tasks) }
}
