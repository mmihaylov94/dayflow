package app.dayflow.goals.ui

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalProgress
import app.dayflow.goals.GoalSummary
import app.dayflow.planner.ConflictText
import app.dayflow.planner.EditorKind

/**
 * The Goals screen's English copy (V2 section 4, from the prototype). All of it is an agent default pending owner review
 * (P-43).
 */
object GoalsText {
    const val GOALS = "Goals"
    const val GOAL = "Goal"
    const val NEW_GOAL = "New goal"

    /** The full-screen editor's title for a new goal (post-v2 smoke fixes, Q3); the list's button stays "New goal". */
    const val CREATE_GOAL = "Create goal"
    const val EDIT_GOAL = "Edit goal"
    const val DELETE_GOAL = "Delete goal"
    const val EMPTY = "No goals yet. Create one to track progress."
    const val LOAD_FAILED = "Couldn't load goals."
    const val DETAIL_FAILED = "Couldn't load this goal."
    const val GOAL_MISSING = "This goal no longer exists."
    const val TRY_AGAIN = "Try again"
    const val NAME = "Name"
    const val TYPE = "Type"
    const val NUMERIC = "Numeric target"
    const val LINKED_TASKS = "Completed tasks"
    const val NUMERIC_HELP = "A number you update yourself, such as a distance."
    const val LINKED_TASKS_HELP = "Counts the linked tasks you complete."
    const val TARGET = "Target"
    const val TARGET_TASKS = "Target (tasks)"
    const val UNIT = "Unit (optional)"
    const val UNIT_HINT = "km"
    const val CURRENT = "Current value"
    const val CREATE = "Create"
    const val SAVE = "Save"
    const val SAVING = "Saving…"
    const val CANCEL = "Cancel"
    const val DELETE = "Delete"
    const val DONE = "Done"
    const val SAVE_FAILED = "Couldn't save the goal. Try again."
    const val KIND_NUMERIC_LINE = "Numeric target"
    const val KIND_LINKED_LINE = "Completed linked tasks"
    const val NUMERIC_NOTE = "Update the current value with Edit goal. Completing linked tasks doesn’t change it."
    const val LINKED_TASKS_HEADING = "Linked tasks"
    const val LINK_TASK = "Link task"
    const val UNLINK = "Unlink"
    const val NO_LINKED_TASKS = "No linked tasks yet. Link tasks from any week or the Backlog."
    const val LINK_A_TASK = "Link a task"
    const val LINK_SHEET_HELP = "A task counts toward one goal."
    const val LINKED_TO_THIS_GOAL = "Linked to this goal"
    const val LINKED_TO_ANOTHER_GOAL = "Linked to another goal"
    const val MOVE = "Move"
    const val BACKLOG = "Backlog"
    const val COMPLETED = "Completed"
    const val DELETE_TEXT = "Its linked tasks stay in your planner. Only the links are removed."
    const val GOAL_DELETED = "Goal deleted."
    const val LINK_TARGET_MISSING = "That task or goal no longer exists."
    const val RETRY = "Retry"
    const val DISMISS = "Dismiss"
    const val SEARCH_TO_RETRY = "Search for it again to retry."
    const val PROGRESS = "Progress"

    // The task editor's Goal row.
    const val NO_GOAL = "No goal"
    const val NONE = "None"
    const val CHOOSE = "Choose"
    const val CHANGE = "Change"
    const val CHOOSE_A_GOAL = "Choose a goal"
    const val NO_GOALS_HELP = "Create goals in Profile, Goals."
    const val OCCURRENCE_ONLY = "Applies to this occurrence only."
    const val CHOOSE_GOAL_LABEL = "Choose goal"
    const val CHANGE_GOAL_LABEL = "Change goal"

    fun deleteTitle(name: String) = "Delete “$name”?"

    fun kindLine(kind: GoalKind) = when (kind) {
        GoalKind.NUMERIC -> KIND_NUMERIC_LINE
        GoalKind.LINKED_TASKS -> KIND_LINKED_LINE
    }

    /**
     * The actual totals, never capped: "12.5 / 50 km", "4 / 3 tasks completed". The bar beside it is capped at 100%.
     */
    fun progressText(goal: Goal, progress: GoalProgress): String {
        val value = "${progress.current.format()} / ${progress.target.format()}"
        return when (goal.kind) {
            GoalKind.LINKED_TASKS -> "$value tasks completed"
            GoalKind.NUMERIC -> goal.unit?.let { "$value $it" } ?: value
        }
    }

    fun progressText(summary: GoalSummary): String = progressText(summary.goal, summary.progress)

    /** A goal card's spoken label: name, then the actual totals. The card's bar is decorative and is not read. */
    fun cardLabel(summary: GoalSummary): String = "${summary.goal.name}, ${progressText(summary)}"

    /**
     * A link sheet row's spoken label: "Link {title}" (just "{title}" when it is already linked to this goal), then
     * [details] (priority, category, week or Backlog, Completed, the link status), comma-separated.
     */
    fun linkRowLabel(title: String, linkedHere: Boolean, details: List<String>) =
        (listOf(if (linkedHere) title else "Link $title") + details).joinToString(", ")

    /** The move confirmation's title: "Move “{title}” to {goal}?" ("this goal" while the name is not loaded). */
    fun replaceTitle(title: String, goal: String?) = "Move “$title” to ${goal ?: "this goal"}?"

    /** The move confirmation's text: "It will be removed from {other}." */
    fun replaceText(other: String?) = if (other == null) "It will be removed from its current goal." else "It will be removed from $other."

    fun unlinkLabel(title: String) = "Unlink $title"

    fun linkedTo(name: String) = "Linked to $name"

    /** A failed link to another goal than the open sheet's (m-1); "this goal" while no name is known. */
    fun linkFailedTo(title: String, goal: String?): String = "Couldn't link “$title” to ${goal ?: "this goal"}."

    fun writeFailed(write: GoalWrite): String = when (write) {
        is GoalWrite.Delete -> "Couldn't delete “${write.name}”."
        is GoalWrite.Link -> "Couldn't link “${write.title}”."
        is GoalWrite.Unlink -> "Couldn't unlink “${write.title}”."
    }

    fun messageText(message: GoalsMessage): String = when (message) {
        is GoalsMessage.WriteFailed -> writeFailed(message.write)
        is GoalsMessage.GoalDeleted -> GOAL_DELETED
        is GoalsMessage.EditedGoalGone -> ConflictText.goneWhileEditing(EditorKind.GOAL)
        is GoalsMessage.LinkTargetMissing -> LINK_TARGET_MISSING
        is GoalsMessage.LinkFailedElsewhere -> linkFailedTo(message.title, message.goalName)
    }

    /**
     * The snackbar action: Retry for a failed delete, or a failed unlink while its goal's details are open. A failed link
     * has none there: it can only be retried from the link sheet, which re-checks the task first (G2).
     */
    fun messageAction(message: GoalsMessage): String? =
        if (message is GoalsMessage.WriteFailed && message.retryable && message.write !is GoalWrite.Link) RETRY else null

    fun inputError(error: GoalInputError): String = when (error) {
        GoalInputError.NameBlank -> "Enter a goal name."
        is GoalInputError.NameTooLong -> "Use ${error.maxCodePoints} characters or fewer."
        GoalInputError.TargetNotPositive -> "Enter a target greater than 0."
        GoalInputError.TargetNotWhole -> "Use a whole number of tasks."
        is GoalInputError.UnitTooLong -> "Use ${error.maxCodePoints} characters or fewer."
        GoalInputError.CurrentNegative -> "Enter a current value of 0 or more."
        is GoalInputError.NotANumber -> "Enter a number with up to 2 decimal places."
    }
}
