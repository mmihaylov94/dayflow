package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskInputError
import app.dayflow.task.countCodePoints
import kotlin.math.absoluteValue

/** Every user-visible planner string (English only; no localization infrastructure in v1). */
object PlannerText {
    // Week screen
    const val ADD_TASK = "Add task"
    const val EMPTY_WEEK = "Nothing planned for this week yet."
    const val LOADING = "Loading tasks…"
    const val LOAD_FAILED = "Couldn't load tasks for this week."
    const val TRY_AGAIN = "Try again"
    const val NOTES_INDICATOR = "Notes"
    const val DUE_TODAY = "Due today"
    /** Collapses "Due today" back to its three-row preview. */
    const val SHOW_FEWER = "Show fewer"
    const val DUE_LOAD_FAILED = "Couldn't load due tasks."
    const val RETURN_TO_CURRENT_WEEK = "Return to current week"
    const val CURRENT_WEEK_SUFFIX = "current week"

    // Category chooser
    const val CHOOSE_CATEGORY = "Choose a category"

    // Editor
    const val NEW_TASK = "New task"
    const val EDIT_TASK = "Edit task"
    const val CANCEL = "Cancel"
    const val SAVE = "Save"
    const val SAVING = "Saving…"
    const val TITLE = "Title"
    const val CATEGORY = "Category"
    const val NOTES_OPTIONAL = "Notes (optional)"
    const val WEEK = "Week"
    const val CHANGE = "Change"
    const val DUE_DATE = "Due date"
    const val NO_DUE_DATE = "None"
    const val TODAY = "Today"
    const val TOMORROW = "Tomorrow"
    const val PICK_DATE = "Pick date"
    const val CLEAR = "Clear"
    const val REPEAT = "Repeat"
    const val CHOOSE_DUE_DATE = "Choose a due date"
    const val CHOOSE_FIRST_DUE_DATE = "Choose the first due date"
    const val OK = "OK"

    // Scope prompts for repeating tasks
    const val SAVE_SCOPE_MESSAGE = "This task repeats. Which occurrences should change?"
    const val SAVE_FOLLOWING_MESSAGE = "Changing the repeat changes this and the following occurrences."
    const val THIS_OCCURRENCE = "This occurrence"
    const val THIS_AND_FOLLOWING = "This and following"

    // Save failures
    const val SAVE_FAILED = "Couldn't save the task. Your changes are still here."
    const val RETRY = "Retry"
    const val SAVE_TASK_MISSING = "This task no longer exists, so it can't be saved."

    // Discard prompt
    const val DISCARD_TITLE = "Discard changes?"
    const val DISCARD_TEXT = "Your unsaved changes will be lost."
    const val KEEP_EDITING = "Keep editing"
    const val DISCARD = "Discard"

    // Delete
    const val DELETE_CONFIRM_MESSAGE = "Are you sure you want to delete?"
    const val DELETE = "Delete"
    const val DELETE_FAILED = "Couldn't delete the task. Your changes are still here."
    const val DELETE_THIS_OCCURRENCE = "Delete this occurrence"
    const val DELETE_THIS_AND_FOLLOWING = "Delete this and following"

    // Message actions
    const val SHOW = "Show"

    // Accessibility labels
    const val BACK = "Back"
    const val PREVIOUS_WEEK_LABEL = "Previous week"
    const val NEXT_WEEK_LABEL = "Next week"
    const val EDIT_LABEL = "Edit"
    const val MOVE_EARLIER_LABEL = "Move to previous week"
    const val MOVE_LATER_LABEL = "Move to next week"
    const val CHANGE_WEEK_LABEL = "Change week"
    const val DELETE_TASK_LABEL = "Delete task"
    const val EXPANDED = "Expanded"
    const val COLLAPSED = "Collapsed"
    const val EXPAND = "Expand"
    const val COLLAPSE = "Collapse"

    fun addToCategoryLabel(category: Category): String = "Add task to ${category.displayName}"

    /** The visible "Overdue (N)" section toggle. */
    fun overdueHeader(count: Int): String = "Overdue ($count)"

    /** The "Due today" section's spoken heading, for example "Due today, 2 tasks". */
    fun dueTodayHeaderLabel(count: Int): String = "$DUE_TODAY, ${taskCount(count)}"

    /** The "Overdue" toggle's spoken text, for example "Overdue, 4 tasks". */
    fun overdueHeaderLabel(count: Int): String = "Overdue, ${taskCount(count)}"

    /** Expands "Due today" inline. */
    fun showAllDue(count: Int): String = "Show all $count"

    private fun taskCount(count: Int): String = if (count == 1) "1 task" else "$count tasks"

    /** The Repeat choice names. */
    fun repeatName(rule: RepeatRule?): String = when (rule) {
        null -> "None"
        RepeatRule.DAILY -> "Daily"
        RepeatRule.WEEKLY -> "Weekly"
    }

    /** The rule in plain words before Save: "Repeats daily" or "Repeats every Saturday" ([weekday] of the due date). */
    fun repeatRuleText(rule: RepeatRule, weekday: String): String = when (rule) {
        RepeatRule.DAILY -> "Repeats daily"
        RepeatRule.WEEKLY -> "Repeats every $weekday"
    }

    /** A due label for a date other than today, for example "Due Fri 11 Dec". */
    fun dueOn(date: String): String = "Due $date"

    /** The label of an unfinished task past its due date, for example "Overdue · 4 Dec" (U+00B7, ordinary spaces). */
    fun overdueSince(date: String): String = "Overdue · $date"

    /** The visible header count: "3/6" means three of six tasks completed. */
    fun countText(completed: Int, total: Int): String = "$completed/$total"

    /** The spoken header text, for example "Work Tasks, 3 of 6 completed" or "Fitness, no tasks" (A-10). */
    fun categoryHeaderLabel(category: Category, completed: Int, total: Int): String =
        if (total == 0) "${category.displayName}, no tasks" else "${category.displayName}, $completed of $total completed"

    /** The header's spoken state. */
    fun expansionState(isExpanded: Boolean): String = if (isExpanded) EXPANDED else COLLAPSED

    /** The header's spoken action: what a tap does. */
    fun expansionAction(isExpanded: Boolean): String = if (isExpanded) COLLAPSE else EXPAND

    fun completionLabel(title: String, isCompleted: Boolean): String =
        if (isCompleted) "Reopen “$title”" else "Mark “$title” complete"

    fun inputErrorMessage(error: TaskInputError): String = when (error) {
        TaskInputError.TitleBlank -> "Enter a title."
        is TaskInputError.TitleTooLong ->
            "Title is too long: ${groupThousands(error.codePoints)} of ${groupThousands(error.maxCodePoints)} characters."
        TaskInputError.CategoryMissing, is TaskInputError.CategoryUnknown -> "Choose a category."
        is TaskInputError.NotesTooLong ->
            "Notes are too long: ${groupThousands(error.codePoints)} of ${groupThousands(error.maxCodePoints)} characters."
    }

    fun messageText(message: PlannerMessage): String = when (message) {
        is PlannerMessage.CompletionFailed ->
            if (message.completed) {
                "Couldn't mark “${shortTitle(message.title)}” complete."
            } else {
                "Couldn't reopen “${shortTitle(message.title)}”."
            }
        is PlannerMessage.TaskMissing -> "“${shortTitle(message.title)}” no longer exists."
        is PlannerMessage.DeletionFailed -> "Couldn't delete “${shortTitle(message.title)}”."
        is PlannerMessage.SavedToWeek -> "Saved to ${formatWeekRange(message.week)}."
    }

    fun messageAction(message: PlannerMessage): String? = when (message) {
        is PlannerMessage.CompletionFailed -> RETRY
        is PlannerMessage.TaskMissing -> null
        is PlannerMessage.DeletionFailed -> RETRY
        is PlannerMessage.SavedToWeek -> SHOW
    }

    /** "10,234" for 10234. */
    fun groupThousands(n: Int): String {
        val digits = n.toLong().absoluteValue.toString()
        val grouped = digits.reversed().chunked(3).joinToString(",").reversed()
        return if (n < 0) "-$grouped" else grouped
    }

    /** [title] cut to [maxCodePoints] code points plus "…", never splitting a surrogate pair. */
    fun shortTitle(title: String, maxCodePoints: Int = 40): String {
        if (countCodePoints(title) <= maxCodePoints) return title
        var end = 0
        repeat(maxCodePoints) {
            val isPair = title[end].isHighSurrogate() && end + 1 < title.length && title[end + 1].isLowSurrogate()
            end += if (isPair) 2 else 1
        }
        return title.substring(0, end) + "…"
    }
}
