package app.dayflow.goals.ui

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalAmount
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalProgress
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.planner.PlannerText
import app.dayflow.planner.TaskDateFormat
import kotlinx.datetime.LocalDate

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
    const val OUTCOME = "Outcome"
    const val OUTCOME_HELP = "Something to achieve, with a plan and tasks."
    const val TITLE = "Title"
    const val DESCRIPTION = "Description"
    const val DESCRIPTION_HINT = "What do you want to achieve?"
    const val PLAN = "Plan"
    const val PLAN_HINT = "How will you get there?"
    const val STATUS = "Status"
    const val ACHIEVED_GROUP = "Achieved"
    const val MARK_ACHIEVED = "Mark as achieved"
    const val PAUSE = "Pause"
    const val RESUME = "Resume"
    const val REOPEN = "Reopen goal"
    const val ALL_DONE = "Every task is done. Mark the goal as achieved when you’ve reached it."
    const val PROGRESS_LATER = "Progress shows here once the goal has tasks."
    const val SHOW_MORE = "Show more"
    const val SHOW_LESS = "Show less"
    const val STARTS = "Starts"
    const val STARTED = "Started"
    const val SET = "Set"
    const val CLEAR = "Clear"
    const val START_DATE = "Start date"
    const val TARGET_DATE = "Target date"
    const val NOT_SET = "Not set"
    const val NUMERIC_NOTE = "Update the current value with Edit goal. Completing linked tasks doesn’t change it."
    const val TASKS = "Tasks"
    const val TO_DO = "To do"
    const val CREATE_TASK = "Create task"
    const val LINK_TASK = "Link task"
    const val UNLINK = "Unlink"
    const val NO_TASKS = "No tasks yet"
    const val NO_TASKS_OUTCOME = "Add the steps that will get you there."
    const val NO_TASKS_OTHER = "Add the tasks that belong to this goal."
    const val NO_TASKS_IN_NEW_FORM = "Link tasks you already have, or create new ones once the goal is saved."
    const val NO_TASKS_IN_FORM = "No tasks yet."
    const val FROM_DELETED_GOAL = "This goal was deleted on another device. Create saves your text as a new goal."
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

    /** Above the title of a new task that was started from goal [name]. */
    fun taskFor(name: String) = "For $name"

    /** "Set start date", "Change target date" or "Clear start date": which date [action] is about. */
    fun dateAction(action: String, field: GoalDateField) = "$action ${dateName(field).lowercase()}"

    fun showAllTasks(count: Int) = "Show all $count tasks"

    fun dateName(field: GoalDateField) = if (field == GoalDateField.START) START_DATE else TARGET_DATE

    fun chooseDate(field: GoalDateField) = "Choose ${dateName(field).lowercase()}"

    fun statusChanged(status: GoalStatus) = when (status) {
        GoalStatus.ACTIVE -> "Goal is active again"
        GoalStatus.PAUSED -> "Goal paused. Its tasks stay as they are."
        GoalStatus.ACHIEVED -> "Goal achieved"
    }

    fun kindName(kind: GoalKind) = when (kind) {
        GoalKind.NUMERIC -> NUMERIC
        GoalKind.LINKED_TASKS -> LINKED_TASKS
        GoalKind.OUTCOME -> OUTCOME
    }

    fun kindHelp(kind: GoalKind) = when (kind) {
        GoalKind.NUMERIC -> NUMERIC_HELP
        GoalKind.LINKED_TASKS -> LINKED_TASKS_HELP
        GoalKind.OUTCOME -> OUTCOME_HELP
    }

    fun kindLine(kind: GoalKind) = when (kind) {
        GoalKind.NUMERIC -> KIND_NUMERIC_LINE
        GoalKind.LINKED_TASKS -> KIND_LINKED_LINE
        GoalKind.OUTCOME -> OUTCOME
    }

    fun statusName(status: GoalStatus) = when (status) {
        GoalStatus.ACTIVE -> "Active"
        GoalStatus.PAUSED -> "Paused"
        GoalStatus.ACHIEVED -> "Achieved"
    }

    /**
     * The actual totals, never capped: "12.5 / 50 km", "4 / 3 tasks completed", and for an outcome "4 of 10 tasks completed"
     * or "No tasks yet". The bar beside it is capped at 100%.
     */
    fun progressText(goal: Goal, progress: GoalProgress): String {
        val value = "${progress.current.format()} / ${progress.target.format()}"
        return when (goal.kind) {
            GoalKind.LINKED_TASKS -> "$value tasks completed"
            GoalKind.OUTCOME ->
                if (progress.target.hundredths == 0L) "No tasks yet"
                else "${progress.current.format()} of ${progress.target.format()} ${if (progress.target == GoalAmount.whole(1)) "task" else "tasks"} completed"
            GoalKind.NUMERIC -> goal.unit?.let { "$value $it" } ?: value
        }
    }

    fun progressText(summary: GoalSummary): String = progressText(summary.goal, summary.progress)

    /** "40%", for an outcome that has tasks; null for every other goal. */
    fun percentText(summary: GoalSummary): String? =
        if (summary.goal.kind == GoalKind.OUTCOME && summary.linkedCount > 0) "${summary.progress.percent}%" else null

    /** An outcome card's target date: "Target May 21, 2027", or null without one. */
    fun cardTarget(goal: Goal, dates: TaskDateFormat): String? = goal.targetDate?.let { "Target ${dates.dayMonth(it, withYear = true)}" }

    /**
     * A goal card's spoken label: name, then the actual totals. An outcome's status, target date and time text stand between
     * them, and its percentage at the end. The card's bar is decorative and is not read.
     */
    fun cardLabel(summary: GoalSummary, today: LocalDate, dates: TaskDateFormat): String {
        val goal = summary.goal
        val details = if (goal.kind != GoalKind.OUTCOME) {
            emptyList()
        } else {
            listOfNotNull(statusName(goal.status), cardTarget(goal, dates), goalTime(goal, today)?.text)
        }
        return (listOf(goal.name) + details + listOfNotNull(progressText(summary), percentText(summary))).joinToString(", ")
    }

    /**
     * A link sheet row's spoken label: "Link {title}" (just "{title}" when it is already linked to this goal), then
     * [details] (priority, category, week or Backlog, Completed, the link status), comma-separated.
     */
    fun linkRowLabel(title: String, linkedHere: Boolean, details: List<String>) =
        (listOf(if (linkedHere) title else "Link $title") + details).joinToString(", ")

    /** The move confirmation's title: "Move “{title}” to {goal}?" ("this goal" while the name is not loaded). */
    fun replaceTitle(title: String, goal: String?) = "Move “$title” to ${goal ?: "this goal"}?"

    /** The move confirmation's text: "It will be removed from {other}." [onSave]: in the goal editor, only when it saves. */
    fun replaceText(other: String?, onSave: Boolean = false) =
        "It will be removed from ${other ?: "its current goal"}${if (onSave) " when you save" else ""}."

    fun unlinkLabel(title: String) = "Unlink $title"

    fun linkedTo(name: String) = "Linked to $name"

    /** A failed link to another goal than the open sheet's (m-1); "this goal" while no name is known. */
    fun linkFailedTo(title: String, goal: String?): String = "Couldn't link “$title” to ${goal ?: "this goal"}."

    fun writeFailed(write: GoalWrite): String = when (write) {
        is GoalWrite.Delete -> "Couldn't delete “${write.name}”."
        is GoalWrite.Link -> "Couldn't link “${write.title}”."
        is GoalWrite.Unlink -> "Couldn't unlink “${write.title}”."
        is GoalWrite.Status -> "Couldn't change “${write.name}”."
    }

    fun messageText(message: GoalsMessage): String = when (message) {
        is GoalsMessage.WriteFailed -> writeFailed(message.write)
        is GoalsMessage.GoalDeleted -> GOAL_DELETED
        is GoalsMessage.StatusChanged -> statusChanged(message.status)
        is GoalsMessage.LinkTargetMissing -> LINK_TARGET_MISSING
        is GoalsMessage.LinkFailedElsewhere -> linkFailedTo(message.title, message.goalName)
    }

    /**
     * The snackbar action: Retry for a failed delete or status, or a failed unlink while its goal's details are open. A failed link
     * has none there: it can only be retried from the link sheet, which re-checks the task first (G2).
     */
    fun messageAction(message: GoalsMessage): String? =
        if (message is GoalsMessage.WriteFailed && message.retryable && message.write !is GoalWrite.Link) RETRY else null

    fun inputError(error: GoalInputError, kind: GoalKind? = null): String = when (error) {
        GoalInputError.NameBlank -> if (kind == GoalKind.OUTCOME) "Enter a title." else "Enter a goal name."
        is GoalInputError.NameTooLong -> "Use ${error.maxCodePoints} characters or fewer."
        GoalInputError.KindFixed -> "A saved goal can't change to or from Outcome."
        GoalInputError.NotAnOutcome -> "Only an outcome has a status."
        is GoalInputError.DescriptionTooLong -> "Use ${PlannerText.groupThousands(error.maxCodePoints)} characters or fewer."
        is GoalInputError.PlanTooLong -> "Use ${PlannerText.groupThousands(error.maxCodePoints)} characters or fewer."
        GoalInputError.StartAfterTarget -> "The start date can't be after the target date."
        GoalInputError.TargetNotPositive -> "Enter a target greater than 0."
        GoalInputError.TargetNotWhole -> "Use a whole number of tasks."
        is GoalInputError.UnitTooLong -> "Use ${error.maxCodePoints} characters or fewer."
        GoalInputError.CurrentNegative -> "Enter a current value of 0 or more."
        is GoalInputError.NotANumber -> "Enter a number with up to 2 decimal places."
    }
}
