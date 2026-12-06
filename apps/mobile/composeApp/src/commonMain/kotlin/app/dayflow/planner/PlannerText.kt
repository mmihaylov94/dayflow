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

    // Shortcut row (top of the weekly list)
    const val INBOX = "Inbox"
    const val REVIEW = "Review"
    const val HISTORY = "History"
    const val LISTS = "Lists"

    // Inbox
    const val ADD_TO_INBOX = "Add to Inbox"
    const val INBOX_EMPTY = "Nothing in your Inbox. Tasks without a week appear here."
    const val INBOX_LOAD_FAILED = "Couldn't load the Inbox."
    const val SCHEDULE = "Schedule"

    // Review
    const val REVIEW_TITLE = "Unfinished from earlier weeks"
    const val REVIEW_EMPTY = "No unfinished tasks in earlier weeks."
    const val REVIEW_LOAD_FAILED = "Couldn't load unfinished tasks."
    const val SELECT_ALL = "Select all"
    const val MOVE_TO = "Move to…"

    // History
    const val HISTORY_TITLE = "Completed"
    const val HISTORY_EMPTY = "No completed tasks yet."
    const val HISTORY_LOAD_FAILED = "Couldn't load completed tasks."
    const val YESTERDAY = "Yesterday"

    // Week chooser
    const val MOVE_TO_WEEK = "Move to week"
    const val THIS_WEEK = "This week"
    const val NEXT_WEEK = "Next week"
    const val MOVE = "Move"
    const val MOVING = "Moving…"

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
    const val NO_WEEK_INBOX = "No week · Inbox"
    const val MOVE_TO_INBOX = "Move to Inbox"
    const val REMINDER = "Reminder"
    const val NO_REMINDER = "None"
    const val SET_REMINDER = "Set reminder"
    const val REMOVE = "Remove"
    const val CHOOSE_REMINDER_DATE = "Choose the reminder date"
    const val CHOOSE_REMINDER_TIME = "Choose the reminder time"
    const val REMINDER_IN_PAST = "Choose a time in the future."
    const val REMINDER_OUTSIDE_WINDOW = "For a repeating task, choose a reminder within 6 days of the due date."
    const val NOTIFICATIONS_OFF = "Notifications are off for Dayflow, so reminders won't appear."
    const val SETTINGS = "Settings"
    const val REMINDERS_MAY_BE_LATE = "Reminders may arrive up to an hour late."
    const val ALLOW_EXACT_TIMING = "Allow exact timing"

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
    const val SCHEDULE_WEEK_LABEL = "Schedule in a week"
    const val CHANGE_REMINDER_LABEL = "Change reminder"
    const val REMOVE_REMINDER_LABEL = "Remove reminder"
    const val REMINDER_SET_LABEL = "Reminder set"
    const val SELECT_LABEL = "Select"
    const val CLEAR_SELECTION_LABEL = "Clear selection"

    fun addToCategoryLabel(category: Category): String = "Add task to ${category.displayName}"

    /** A shortcut's visible text: "Inbox 3", "Review 2", "History" or "Lists"; the Inbox shows no count until it loads. */
    fun shortcutText(shortcut: PlannerShortcut): String = when (shortcut) {
        is PlannerShortcut.Inbox -> shortcut.count?.let { "$INBOX $it" } ?: INBOX
        is PlannerShortcut.Review -> "$REVIEW ${shortcut.count}"
        PlannerShortcut.History -> HISTORY
        PlannerShortcut.Lists -> LISTS
    }

    /** A shortcut's spoken name, for example "Inbox, 3 tasks" or "Review, 1 task". */
    fun shortcutLabel(shortcut: PlannerShortcut): String = when (shortcut) {
        is PlannerShortcut.Inbox -> shortcut.count?.let { "$INBOX, ${taskCount(it)}" } ?: INBOX
        is PlannerShortcut.Review -> "$REVIEW, ${taskCount(shortcut.count)}"
        PlannerShortcut.History -> HISTORY
        PlannerShortcut.Lists -> LISTS
    }

    /** The Inbox's "Completed (N)" section toggle. */
    fun completedHeader(count: Int): String = "Completed ($count)"

    /** The "Completed" toggle's spoken text, for example "Completed, 2 tasks". */
    fun completedHeaderLabel(count: Int): String = "Completed, ${taskCount(count)}"

    /** The review's pinned button: "Move 3 to…", or "Move to…" while nothing is selected. */
    fun moveSelected(count: Int): String = if (count == 0) MOVE_TO else "Move $count to…"

    /** A review row's selection checkbox name (never a completion control). */
    fun selectLabel(title: String): String = "Select “$title”"

    /** A review week heading's spoken text, for example "30 November to 6 December 2026, 2 tasks". */
    fun reviewWeekLabel(spokenRange: String, count: Int): String = "$spokenRange, ${taskCount(count)}"

    /** The label of an occurrence of a repeating task in the review: "Repeats daily" or "Repeats weekly". */
    fun repeatsLabel(rule: RepeatRule): String = when (rule) {
        RepeatRule.DAILY -> "Repeats daily"
        RepeatRule.WEEKLY -> "Repeats weekly"
    }

    /** A history row's detail line, for example "Work Tasks · 14:32" (U+00B7, ordinary spaces). */
    fun historyDetail(category: Category, time: String): String = "${category.displayName} · $time"

    /** The editor's reminder value, with " (passed)" for an unchanged reminder that has already passed. */
    fun reminderValue(formatted: String, isPassed: Boolean): String = if (isPassed) "$formatted (passed)" else formatted

    fun reminderErrorMessage(error: ReminderError): String = when (error) {
        ReminderError.PAST -> REMINDER_IN_PAST
        ReminderError.OUTSIDE_WINDOW -> REMINDER_OUTSIDE_WINDOW
    }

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
        is PlannerMessage.SavedToInbox -> "Saved to Inbox."
        is PlannerMessage.MovedTasks -> when (message.count) {
            0 -> "Those tasks no longer exist."
            1 -> "Moved 1 task to ${formatWeekRange(message.week)}"
            else -> "Moved ${message.count} tasks to ${formatWeekRange(message.week)}"
        }
        is PlannerMessage.MoveFailed ->
            if (message.taskIds.size == 1) "Couldn't move the task." else "Couldn't move the tasks."
        is PlannerMessage.OpenedTaskMissing -> "This task no longer exists."
        is PlannerMessage.OpenTaskFailed -> "Couldn't open the task."
    }

    fun messageAction(message: PlannerMessage): String? = when (message) {
        is PlannerMessage.CompletionFailed -> RETRY
        is PlannerMessage.TaskMissing -> null
        is PlannerMessage.DeletionFailed -> RETRY
        is PlannerMessage.SavedToWeek -> SHOW
        is PlannerMessage.SavedToInbox -> SHOW
        is PlannerMessage.MovedTasks -> if (message.count > 0) SHOW else null
        is PlannerMessage.MoveFailed -> RETRY
        is PlannerMessage.OpenedTaskMissing -> null
        is PlannerMessage.OpenTaskFailed -> RETRY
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
