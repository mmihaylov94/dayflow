package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.UNKNOWN_CATEGORY_NAME
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskInputError
import app.dayflow.task.WeekStart
import app.dayflow.task.countCodePoints
import kotlin.math.absoluteValue
import kotlinx.datetime.LocalDate

/** Every user-visible planner string (English only; no localization infrastructure in v1). */
object PlannerText {
    // Week screen
    const val ADD_TASK = "Add task"
    const val EMPTY_WEEK = "Nothing planned for this week yet."
    const val LOADING = "Loading tasks…"
    const val LOAD_FAILED = "Couldn't load tasks for this week."
    const val TRY_AGAIN = "Try again"
    const val NOTES_INDICATOR = "Notes"
    const val DUE_TODAY = "Planned today"
    /** Collapses "Planned today" back to its three-row preview. */
    const val SHOW_FEWER = "Show fewer"
    const val DUE_LOAD_FAILED = "Couldn't load planned tasks."
    /** A compact row's second line for an unfinished task past its planned day (error colour). */
    const val OVERDUE = "Past planned day"

    // Week header relative label (AC-83)
    const val CURRENT_WEEK = "Current week"
    const val PREVIOUS_WEEK = "Previous week"

    // Week header button and week picker (AC-TF1, AC-TF2, AC-TF5 to AC-TF7)
    /** The end of the header range button's accessible name: "{range}, Current week, choose week". */
    const val CHOOSE_WEEK_ACTION = "choose week"
    /** The week picker's title and the header range button's click label. */
    const val CHOOSE_WEEK = "Choose week"
    /** The week picker's confirm button when browsing the planner. */
    const val SHOW_WEEK = "Show week"
    /** The week picker's confirm button in the editor (slice B2). */
    const val USE_WEEK = "Use week"
    /** The week picker's ISO week number column heading. */
    const val WEEK_NUMBER_COLUMN = "Wk"
    const val PREVIOUS_MONTH_LABEL = "Previous month"
    const val NEXT_MONTH_LABEL = "Next month"

    // Bottom bar (Backlog, Weekly and Profile). The Backlog keeps the internal Inbox identifiers (V2 section 1).
    const val INBOX = "Backlog"
    const val WEEKLY = "Weekly"

    /** The active Weekly tab's name on another week, whose tap returns to the current week (AC-TF49). */
    const val WEEKLY_RETURN_TO_CURRENT = "Weekly, return to current week"
    const val PROFILE = "Profile"

    // Profile page (no counts). Categories (V2 section 3) and Goals (V2 section 4) are enabled; Profile settings and
    // Log out are visible but disabled: no accounts.
    /** The Profile card's name: Dayflow has no accounts, so a fixed local name (owner decision Q1). */
    const val PROFILE_NAME_FALLBACK = "Dayflow user"
    const val MENU_LISTS = "Lists"
    const val MENU_HISTORY = "Completion history"
    const val MENU_REVIEW = "Review unfinished tasks"
    const val MENU_GOALS = "Goals"
    const val MENU_BACKUP = "Backup and restore"
    const val MENU_CATEGORIES = "Categories"

    /** The editor's Goal row support line while Save would move the task from its stored goal [name] (V2 section 4). */
    fun replacesGoal(name: String): String = "Replaces $name"

    // V2 section 3: header controls, the editor's stale category and the preference failure.

    /** The Weekly header's and the Backlog bar's Search button (AC-CS18). */
    const val SEARCH_TASKS = "Search tasks"

    /** The shared Show completed toggle's fixed name; its on/off state is spoken separately (decisions/003). */
    const val SHOW_COMPLETED_TASKS = "Show completed tasks"

    /** The editor's Category error when its category was deleted (AC-CS14). */
    const val CATEGORY_GONE = "This category no longer exists. Choose another."

    /** A Show completed or collapse write failed and was reverted (plan section 9). */
    const val SETTING_NOT_SAVED = "Couldn't save this setting."

    /** Owner-approved (backup integration task, owner answer Q3). */
    const val BACKUP_RESTORED = "Backup restored"

    /** The polite announcement after a completion hides its row (Show completed off, plan section 9). */
    fun completedHidden(title: String): String = "${shortTitle(title)} completed"

    // Search (V2 section 3, AC-CS18 to AC-CS33; the prototype's copy).
    const val CLEAR_SEARCH_TEXT = "Clear search text"
    const val FILTERS = "Filters"
    fun filtersLabel(active: Int): String = if (active == 0) FILTERS else "Filters, $active active"
    const val SEARCH_HINT = "Search titles, notes and subtasks, or use filters."
    const val SEARCH_EMPTY = "No tasks match your search."
    const val SEARCH_FAILED = "Couldn't search. Try again."
    const val CLEAR_FILTERS = "Clear filters"
    const val SEARCH_TRUNCATED = "Showing the first 300 matches. Refine your search."
    fun searchResultCount(count: Int): String = if (count == 0) SEARCH_EMPTY else "$count ${if (count == 1) "result" else "results"}"
    const val FILTER_CATEGORY = "Category"
    const val FILTER_PRIORITY = "Priority"
    const val FILTER_STATUS = "Status"
    const val STATUS_ALL = "All"
    const val STATUS_INCOMPLETE = "Incomplete"
    const val STATUS_COMPLETED = "Completed"
    const val FOLLOWING_SHOW_COMPLETED = "Following Show completed"
    const val FILTER_SCHEDULING = "Scheduling"
    const val SCHEDULING_ALL = "All"
    const val SCHEDULING_WEEK = "Week"
    const val SCHEDULING_BACKLOG = "Backlog"
    const val SCHEDULING_ALL_LABEL = "All weeks and Backlog"
    const val SCHEDULING_WEEK_LABEL = "A specific week"
    const val SCHEDULING_BACKLOG_LABEL = "Backlog only"
    const val CHANGE_WEEK = "Change week"
    const val CHOOSE = "Choose"
    const val FILTER_PLANNED_DAY = "Planned day"
    const val RANGE_START = "Start"
    const val RANGE_END = "End"
    const val RANGE_ANY = "Any"
    fun rangeBoundAction(isSet: Boolean, bound: String): String = "${if (isSet) "Change" else "Choose"} ${bound.lowercase()} date"
    fun clearRangeBound(bound: String): String = "Clear ${bound.lowercase()} date"
    const val NO_PLANNED_DAY = "No planned day"
    const val RANGE_INVALID = "End date must be on or after the start date."
    const val CLEAR_ALL = "Clear all"
    const val SHOW_RESULTS = "Show results"
    const val CHOOSE_WEEK_CONFIRM = "Choose week"

    // Categories (V2 section 3, AC-CS1 to AC-CS13; the prototype's copy).
    const val CATEGORIES = "Categories"
    const val ADD_CATEGORY = "Add category"
    const val CATEGORY_NAME = "Name"
    const val CATEGORY_NAME_BLANK = "Enter a name."
    const val CATEGORY_NAME_TOO_LONG = "Use 40 characters or fewer."
    fun categoryNameDuplicate(existing: String): String = "A category named “$existing” already exists."
    const val CATEGORY_SAVE_FAILED = "Couldn't save. Try again."
    fun categoryNameCounter(codePoints: Int, max: Int): String = "$codePoints/$max"
    fun reorderCategory(name: String): String = "Reorder $name"
    fun categoryActions(name: String): String = "Actions for $name"
    fun categoryMoved(name: String, position: Int, count: Int): String = "$name moved to position $position of $count"
    fun deleteCategoryTitle(name: String): String = "Delete “$name”?"
    const val KEEP_ONE_CATEGORY = "Keep at least one category."
    const val MOVE_AND_DELETE = "Move and delete"
    const val CATEGORY_DELETE_FAILED = "Couldn't delete. Try again."

    /** In the Delete dialog when what uses the category changed after it opened (F001); a new tap is needed. */
    const val CATEGORY_IMPACT_CHANGED = "The items using this category changed. Check and confirm again."
    const val CATEGORY_GONE_SHORT = "This category no longer exists."
    const val CATEGORIES_LOAD_FAILED = "Couldn't load categories."
    const val CREATE = "Create"
    fun categoryAdded(name: String, position: Int, count: Int): String = "Added $name, position $position of $count"
    const val CATEGORY_MOVE_FAILED = "Couldn't move. Try again."

    /**
     * What a delete would move (the prototype's `impactText`): "2 tasks (1 completed), 1 repeating series and an unsaved
     * draft use “Work”. Move them to:"; one thing reads "uses … Move it to:". "(c completed)" only when c > 0.
     */
    fun categoryImpact(usage: app.dayflow.task.CategoryUsage, name: String): String {
        val parts = buildList {
            if (usage.tasks > 0) {
                add(
                    "${usage.tasks} ${if (usage.tasks == 1) "task" else "tasks"}" +
                        if (usage.completedTasks > 0) " (${usage.completedTasks} completed)" else "",
                )
            }
            if (usage.series > 0) add("${usage.series} repeating series")
            if (usage.drafts > 0) add("an unsaved draft")
        }
        val one = parts.size == 1 && (usage.tasks == 1 || (usage.tasks == 0 && (usage.series == 1 || usage.series == 0)))
        val subject = if (parts.size > 1) parts.dropLast(1).joinToString(", ") + " and " + parts.last() else parts.firstOrNull().orEmpty()
        return "$subject ${if (one) "uses" else "use"} \u201C$name\u201D. Move ${if (one) "it" else "them"} to:"
    }

    /** The delete snackbar: "Deleted Work. Moved 3 tasks to Home." or, with no task moved, "Deleted Work." */
    fun categoryDeleted(name: String, movedTasks: Int, replacement: String?): String =
        if (replacement != null && movedTasks > 0) {
            "Deleted $name. Moved $movedTasks ${if (movedTasks == 1) "task" else "tasks"} to $replacement."
        } else {
            "Deleted $name."
        }
    const val MENU_PROFILE_SETTINGS = "Profile settings"
    const val LOG_OUT = "Log out"

    // Backlog (the Inbox screen)
    const val ADD_TO_INBOX = "Add to Backlog"
    const val INBOX_EMPTY = "Nothing in your Backlog. Tasks without a week appear here."
    const val INBOX_LOAD_FAILED = "Couldn't load the Backlog."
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

    /** What a task whose category is no longer in the catalog shows instead of a name (AC-CS14). */
    const val UNKNOWN_CATEGORY = UNKNOWN_CATEGORY_NAME
    const val NOTES_OPTIONAL = "Notes (optional)"
    const val WEEK = "Week"
    const val CHANGE = "Change"
    const val DUE_DATE = "Planned day"
    const val NO_DUE_DATE = "None"
    const val TODAY = "Today"
    const val TOMORROW = "Tomorrow"
    const val PICK_DATE = "Pick date"
    const val CLEAR = "Clear"
    const val REPEAT = "Repeat"
    const val CHOOSE_DUE_DATE = "Choose a planned day"
    const val OK = "OK"

    /** The date calendar's confirm button for the planned day, a conflict's date and the repeat end (AC-TF61). */
    const val USE_DATE = "Use date"

    /** The date calendar's confirm button for the reminder date; the time picker follows (AC-TF61). */
    const val NEXT = "Next"
    const val NO_WEEK_INBOX = "No week · Backlog"
    const val MOVE_TO_INBOX = "Move to Backlog"
    const val REMINDER = "Reminder"
    const val NO_REMINDER = "None"
    const val SET_REMINDER = "Set reminder"
    const val REMOVE = "Remove"
    const val CHOOSE_REMINDER_DATE = "Choose the reminder date"
    const val CHOOSE_REMINDER_TIME = "Choose the reminder time"
    const val REMINDER_IN_PAST = "Choose a time in the future."
    const val REMINDER_OUTSIDE_WINDOW = "For a repeating task, choose a reminder within 6 days of the planned day."
    const val REMINDER_OUTSIDE_OCCURRENCE_WINDOW =
        "For a repeating task without a planned day, choose a reminder within 6 days of the day it is scheduled."
    const val NOTIFICATIONS_OFF = "Notifications are off for Dayflow, so reminders won't appear."
    const val SETTINGS = "Settings"
    const val REMINDERS_MAY_BE_LATE = "Reminders may arrive up to an hour late."
    const val ALLOW_EXACT_TIMING = "Allow exact timing"

    // More (Week, Planned day, Repeat, Reminder, Delete; AC-TF16)
    const val MORE = "More"
    const val DELETE_TASK = "Delete task"

    // Repeat (AC-TF27, AC-TF27a, AC-TF27b)
    const val WEEKLY_SCHEDULE = "Weekly schedule"
    const val ONCE_PER_WEEK = "Once per week"
    const val CHOOSE_DAYS = "Choose days"
    const val REPEAT_WEEKDAYS_GROUP = "Repeat on weekdays"
    const val EVERY_DAY = "Every day"
    const val DAILY_HELP = "One task for each day of the week."
    const val ONCE_PER_WEEK_HELP = "One task in the week, on any day."
    const val CHOOSE_DAYS_HELP = "Select the days this task repeats."

    // Notes | Subtasks (the Notes slot, U-2)
    const val NOTES_MODE = "Notes"
    const val CHECKLIST_MODE = "Subtasks"
    const val TEMPLATE = "Template"
    const val USE_CHECKLIST_TEMPLATE = "Use a checklist template"
    const val ADD_SUBTASK = "Add subtask"
    const val CHECKED = "Checked"
    const val CHECKLIST_LOADING = "Loading the checklist…"
    const val CHECKLIST_LOAD_FAILED = "Couldn't load the checklist."
    const val CHECKLIST_SAVE_BLOCKED = "Try again before saving."
    const val ALL_CHECKED_NOTICE = "Every remaining item is checked. You can complete this task after saving."
    const val REMOVE_NOTES = "Remove the notes?"
    const val REMOVE_AND_SAVE = "Remove and save"

    /** The editor's state-driven bar after a subtask removal, with [UNDO] (AC-TF57). */
    const val SUBTASK_REMOVED = "Subtask removed"
    const val UNDO = "Undo"

    // Task details (AC-TF15)
    const val TASK_DETAILS = "Task"
    const val SUBTASKS = "Subtasks"
    const val TASK_COMPLETED = "Task completed"
    const val NOTES_HEADING = "Notes"
    const val NO_SUBTASKS = "No subtasks yet."
    const val DETAIL_MISSING = "This task no longer exists."
    const val DETAIL_LOADING = "Loading the task…"
    const val OPEN_LABEL = "Open"

    /** The hint revealed while a subtask row is dragged right (AC-TF55): it checks an open item, reopens a checked one. */
    const val SWIPE_CHECK = "Check"
    const val SWIPE_REOPEN = "Reopen"

    // Task and subtask actions (V2 section 2; agent-default copy from the prototype, pending owner review)
    /** The task and subtask menus' Clone item. */
    const val CLONE = "Clone"
    /** The subtask menu's Convert item, also its accessibility action. */
    const val CONVERT_TO_TASK = "Convert to task"
    /** A task row's custom accessibility actions (AC-TA5); "Delete task" is [DELETE_TASK]. */
    const val CLONE_TASK = "Clone task"
    /** A task row's long-click label (AC-TA5). */
    const val SHOW_TASK_ACTIONS = "Show task actions"
    /** A details subtask row's custom accessibility actions (AC-TA21); Convert is [CONVERT_TO_TASK]. */
    const val CLONE_SUBTASK = "Clone subtask"
    const val DELETE_SUBTASK = "Delete subtask"
    /** A details subtask row's long-click label (AC-TA21). */
    const val SHOW_SUBTASK_ACTIONS = "Show subtask actions"
    /** The details page's state-driven bar after a subtask Delete, with [UNDO] (AC-TA16). */
    const val SUBTASK_DELETED = "Subtask deleted"
    /** The editor's reorder accessibility actions (AC-TA35). */
    const val MOVE_UP = "Move up"
    const val MOVE_DOWN = "Move down"

    // Completion with open subtasks (D-91, AC-TA37)
    const val COMPLETE_OPEN_SUBTASKS_TITLE = "Complete open subtasks too?"
    const val COMPLETE_ALL = "Complete all"
    const val KEEP_SUBTASKS_OPEN = "Keep subtasks open"

    /** A conversion whose source subtask was gone (AC-TA27). */
    const val CONVERTED_SOURCE_GONE = "The original subtask no longer exists. Saved as a new task."

    // Planned-day conflicts (section 9)
    const val CHOOSE_DATE = "Choose date"
    const val CLEAR_DEADLINE = "Clear planned day"
    const val CLEAR_DEADLINES = "Clear planned days"
    const val REMINDERS_MOVE = "Reminders move with their planned days."

    // Priority (V2 section 1; agent-default copy pending owner review)
    const val PRIORITY = "Priority"
    const val PRIORITY_HIGH = "High"
    const val PRIORITY_MEDIUM = "Medium"
    const val PRIORITY_LOW = "Low"
    /** The spoken priority marker of a High row. Medium shows and says nothing. */
    const val HIGH_PRIORITY_LABEL = "High priority"
    /** The spoken priority marker of a Low row. */
    const val LOW_PRIORITY_LABEL = "Low priority"
    /** The details page's priority line of a Medium task (F001 F3); High and Low use the row labels. */
    const val MEDIUM_PRIORITY_LABEL = "Medium priority"

    // Planned time (V2 section 1)
    const val ADD_TIME = "Add time"
    const val REMOVE_TIME = "Remove time"
    const val CHOOSE_TIME = "Choose a time"
    const val USE_TIME = "Use time"
    const val CHANGE_TIME_LABEL = "Change time"

    // Repeat end (V2 section 1)
    const val ENDS = "Ends"
    const val ENDS_NEVER = "Never"
    const val ENDS_ON_DATE = "On date"
    const val ENDS_AFTER = "After"
    const val OCCURRENCES = "occurrences"
    const val OCCURRENCE_COUNT_LABEL = "Number of occurrences"
    const val CHANGE_END_DATE_LABEL = "Change end date"
    const val CHOOSE_END_DATE = "Choose end date"
    const val END_DATE_HELP = "Includes the end date."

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
    const val EDIT_LABEL = "Edit"
    const val PREVIOUS_WEEK_LABEL = "Previous week"
    const val NEXT_WEEK_LABEL = "Next week"
    const val CHANGE_WEEK_LABEL = "Change week"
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

    fun addToCategoryLabel(category: Category): String = "Add task to ${category.name}"

    /** The week header's relative label under the range: "Current week", "Next week" or "Previous week". */
    fun relativeWeekLabel(relative: RelativeWeek): String = when (relative) {
        RelativeWeek.CURRENT -> CURRENT_WEEK
        RelativeWeek.NEXT -> NEXT_WEEK
        RelativeWeek.PREVIOUS -> PREVIOUS_WEEK
    }

    /** The week picker's selected-week line, for example "Selected week: Dec 7–13, 2026". */
    fun selectedWeek(range: String): String = "Selected week: $range"

    /**
     * A week picker row's accessible name, for example "Week 53, 28 December 2026 to 3 January 2027". The week that holds
     * today passes its full date as [today], which adds ", today is Wednesday 30 December 2026".
     */
    fun weekRowLabel(weekNumber: Int, spokenRange: String, today: String? = null): String =
        "Week $weekNumber, $spokenRange" + if (today != null) ", today is $today" else ""

    /** A subtask row's accessible name: "Subtask 2" (1-based, rows in order). */
    fun subtaskLabel(number: Int): String = "Subtask $number"

    /**
     * A subtask row's trash button name (AC-TF56): "Remove subtask Milk", or "Remove subtask 2" (its 1-based row
     * [number]) when the title is blank.
     */
    fun removeSubtaskLabel(title: String, number: Int): String =
        "Remove subtask ${title.trim().ifEmpty { number.toString() }}"

    /** The announcement after Undo (AC-TF58): "Milk restored", or "Subtask 2 restored" when the title is blank. */
    fun subtaskRestored(title: String, number: Int): String =
        "${title.trim().ifEmpty { subtaskLabel(number) }} restored"

    /**
     * The announcement after a subtask tick was stored (AC-TF55): "Milk checked" or "Milk unchecked", plus ". Task
     * completed" or ". Task reopened" when the parent's state changed ([parentCompleted] non-null).
     */
    fun tickAnnouncement(title: String, checked: Boolean, parentCompleted: Boolean?): String {
        val tick = if (checked) "$title checked" else "$title unchecked"
        return when (parentCompleted) {
            null -> tick
            true -> "$tick. $TASK_COMPLETED"
            false -> "$tick. Task reopened"
        }
    }

    /** The task menu's accessible name: "Task actions for Groceries". */
    fun taskActionsLabel(title: String): String = "Task actions for $title"

    /** The subtask menu's accessible name: "Subtask actions for Milk". */
    fun subtaskActionsLabel(title: String): String = "Subtask actions for $title"

    /** The completion dialog's body (AC-TA37): "2 of 3 subtasks are still open." */
    fun openSubtasksBody(open: Int, total: Int): String =
        if (total == 1) "$open of 1 subtask is still open." else "$open of $total subtasks are still open."

    /**
     * An editor subtask row's drag handle name (AC-TA35): "Reorder Milk", or "Reorder Subtask 2" (its 1-based row
     * [number]) when the title is blank.
     */
    fun reorderSubtaskLabel(title: String, number: Int): String =
        "Reorder ${title.trim().ifEmpty { subtaskLabel(number) }}"

    /**
     * The polite announcement after a reorder (AC-TA35): "Milk moved to position 2 of 4", with "Subtask n" (its new
     * 1-based [position]) for a blank title.
     */
    fun subtaskMoved(title: String, position: Int, count: Int): String =
        "${title.trim().ifEmpty { subtaskLabel(position) }} moved to position $position of $count"

    /**
     * The polite announcement when a held subtask handle lifts its row (post-v2 smoke fixes AC5.3, prototype flow 5):
     * "Milk lifted. Drag up or down to move it.", with "Subtask n" (its 1-based [number]) for a blank title.
     */
    fun subtaskLifted(title: String, number: Int): String =
        "${title.trim().ifEmpty { subtaskLabel(number) }} lifted. Drag up or down to move it."

    /** The polite announcement after a details-page subtask Delete: "Milk deleted". */
    fun subtaskDeleted(title: String): String = "$title deleted"

    /** The template sheet's confirm button: "Use 4 items", "Use 1 item". */
    fun useItems(count: Int): String = if (count == 1) "Use 1 item" else "Use $count items"

    /** The details page's subtask progress: "1 of 3". */
    fun subtaskProgress(done: Int, total: Int): String = "$done of $total"

    /** The details page's spoken subtask progress, for example "1 of 3 subtasks checked". */
    fun subtaskProgressLabel(done: Int, total: Int): String =
        if (total == 1) "$done of 1 subtask checked" else "$done of $total subtasks checked"

    /** "Weekly · Mon, Wed, Fri" (U+00B7, ordinary spaces). */
    fun weeklyOn(days: List<String>): String = "Weekly · ${days.joinToString(", ")}"

    /** The editor's Choose days help line: "Repeats on Mon, Wed, Fri." */
    fun repeatsOn(days: List<String>): String = "Repeats on ${days.joinToString(", ")}."

    /** The editor's dated Once per week help line: "Repeats every Saturday." */
    fun repeatsEvery(weekday: String): String = "Repeats every $weekday."

    /** The details page's repeat line: "Weekly · Mon, Wed, Fri · This occurrence: Mon" (the suffix only with a day). */
    fun repeatLine(description: String, occurrenceDay: String?): String =
        if (occurrenceDay == null) description else "$description · This occurrence: $occurrenceDay"

    /** A compact row's undated Daily or Choose-days occurrence: "Scheduled Mon". */
    fun scheduledOn(day: String): String = "Scheduled $day"

    /**
     * The details page's week line, [due] (the planned day) already formatted and [time] the planned time when set:
     * "Dec 7–13, 2026 · Planned Thu, Dec 10 · 9:00 AM" (en-US), "No week · Backlog" or "No week · Backlog · Planned Thu
     * 10 Dec" (en-GB).
     */
    fun detailWhen(place: String, due: String?, time: String? = null): String = when {
        due == null -> place
        time == null -> "$place · ${dueOn(due)}"
        else -> "$place · ${dueOn(due)} · $time"
    }

    /** The details page's repeat line end suffix: "Every day · ends Mon, Dec 21" ([date] already formatted). */
    fun withRepeatEnd(line: String, date: String?): String = if (date == null) line else "$line · ends $date"

    /** A planned label with its time: "Planned Fri 11 Dec · 9:00 AM" (the notification's text, B18). */
    fun withTime(label: String, time: String?): String = if (time == null) label else "$label · $time"

    /** The priority marker's spoken text, or null for [app.dayflow.task.TaskPriority.MEDIUM]. */
    /**
     * The details page's priority line, shown and spoken for every value (F001 F3): "High priority", "Medium priority"
     * or "Low priority".
     */
    fun priorityDetail(priority: app.dayflow.task.TaskPriority): String = priorityLabel(priority) ?: MEDIUM_PRIORITY_LABEL

    fun priorityLabel(priority: app.dayflow.task.TaskPriority): String? = when (priority) {
        app.dayflow.task.TaskPriority.HIGH -> HIGH_PRIORITY_LABEL
        app.dayflow.task.TaskPriority.MEDIUM -> null
        app.dayflow.task.TaskPriority.LOW -> LOW_PRIORITY_LABEL
    }

    /** The priority pill names: High, Medium and Low. */
    fun priorityName(priority: app.dayflow.task.TaskPriority): String = when (priority) {
        app.dayflow.task.TaskPriority.HIGH -> PRIORITY_HIGH
        app.dayflow.task.TaskPriority.MEDIUM -> PRIORITY_MEDIUM
        app.dayflow.task.TaskPriority.LOW -> PRIORITY_LOW
    }

    /** The repeat end pill names: Never, On date and After. */
    fun repeatEndName(kind: app.dayflow.task.RepeatEndKind): String = when (kind) {
        app.dayflow.task.RepeatEndKind.NEVER -> ENDS_NEVER
        app.dayflow.task.RepeatEndKind.UNTIL -> ENDS_ON_DATE
        app.dayflow.task.RepeatEndKind.COUNT -> ENDS_AFTER
    }

    /** The editor's planned time value: "Time · 9:00 AM" ([time] already formatted). */
    fun timeValue(time: String): String = "Time · $time"

    /** The details page's reminder line, [formatted] by the locale: en-GB "Reminder · 11/12/2026, 09:00". */
    fun reminderLine(formatted: String): String = "Reminder · $formatted"

    /** The U-2 question for the checklist: "Remove the checklist? 2 of 5 items are checked." */
    fun removeChecklist(checked: Int, total: Int): String =
        if (total == 1) {
            "Remove the checklist? $checked of 1 item is checked."
        } else {
            "Remove the checklist? $checked of $total items are checked."
        }

    /**
     * The conflict notice and single-task dialog text, the planned day without its year in [dates] and the week in
     * [ranges]: en-GB "Planned day Fri 11 Dec is outside 14–20 Dec 2026.".
     */
    fun deadlineOutsideWeek(due: LocalDate, week: WeekStart, ranges: WeekRangeFormat, dates: TaskDateFormat): String =
        "Planned day ${dates.weekdayDayMonth(due, withYear = false)} is outside ${ranges.format(week)}."

    /** The bulk conflict dialog text (U-3): "3 tasks have planned days outside 14–20 Dec 2026." */
    fun bulkDeadlineConflict(count: Int, week: WeekStart, ranges: WeekRangeFormat): String =
        if (count == 1) {
            "1 task has a planned day outside ${ranges.format(week)}."
        } else {
            "$count tasks have planned days outside ${ranges.format(week)}."
        }

    /** The bulk dialog's resolution: "Use the same weekday in 14–20 Dec 2026". */
    fun useSameWeekday(week: WeekStart, ranges: WeekRangeFormat): String =
        "Use the same weekday in ${ranges.format(week)}"

    /** A compact row's checklist progress: "Checklist · 1/3" (U+00B7, ordinary spaces). */
    fun checklistProgress(done: Int, total: Int): String = "Checklist · $done/$total"

    /** The spoken checklist progress, for example "Checklist, 1 of 3 items checked". */
    fun checklistProgressLabel(done: Int, total: Int): String =
        if (total == 1) "Checklist, $done of 1 item checked" else "Checklist, $done of $total items checked"

    /** A grandfathered planned day outside its task's week (C-1), spoken "Planned Monday 7 December, outside this week". */
    fun dueOutsideWeekLabel(spokenDate: String): String = "Planned $spokenDate, outside this week"

    /** The Backlog's "Completed (N)" section toggle. */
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
        RepeatRule.WEEKLY, RepeatRule.WEEKDAYS -> "Repeats weekly"
    }

    /** A history row's detail line, for example "Work Tasks · 14:32" (U+00B7, ordinary spaces). */
    fun historyDetail(categoryName: String, time: String): String = "$categoryName · $time"

    /** The editor's reminder value, with " (passed)" for an unchanged reminder that has already passed. */
    fun reminderValue(formatted: String, isPassed: Boolean): String = if (isPassed) "$formatted (passed)" else formatted

    fun reminderErrorMessage(error: ReminderError): String = when (error) {
        ReminderError.PAST -> REMINDER_IN_PAST
        ReminderError.OUTSIDE_WINDOW -> REMINDER_OUTSIDE_WINDOW
        ReminderError.OUTSIDE_OCCURRENCE_WINDOW -> REMINDER_OUTSIDE_OCCURRENCE_WINDOW
    }

    /** The visible "Past planned day (N)" section toggle. */
    fun overdueHeader(count: Int): String = "Past planned day ($count)"

    /** The "Planned today" section's spoken heading, for example "Planned today, 2 tasks". */
    fun dueTodayHeaderLabel(count: Int): String = "$DUE_TODAY, ${taskCount(count)}"

    /** The "Past planned day" toggle's spoken text, for example "Past planned day, 4 tasks". */
    fun overdueHeaderLabel(count: Int): String = "Past planned day, ${taskCount(count)}"

    /** Expands "Planned today" inline. */
    fun showAllDue(count: Int): String = "Show all $count"

    private fun taskCount(count: Int): String = if (count == 1) "1 task" else "$count tasks"

    /** The Repeat choice names: None, Daily and Weekly (Weekly covers Once per week and Choose days). */
    fun repeatName(rule: RepeatRule?): String = when (rule) {
        null -> "None"
        RepeatRule.DAILY -> "Daily"
        RepeatRule.WEEKLY, RepeatRule.WEEKDAYS -> "Weekly"
    }

    /** A planned label for a date other than today, for example "Planned Fri 11 Dec". */
    fun dueOn(date: String): String = "Planned $date"

    /** The label of an unfinished task past its planned day: "Past planned day · 4 Dec" (U+00B7, ordinary spaces). */
    fun overdueSince(date: String): String = "Past planned day · $date"

    /** The visible header count: "3/6" means three of six tasks completed. */
    fun countText(completed: Int, total: Int): String = "$completed/$total"

    /** The spoken header text, for example "Work Tasks, 3 of 6 completed" or "Fitness, no tasks" (A-10). */
    fun categoryHeaderLabel(category: Category, completed: Int, total: Int): String =
        if (total == 0) "${category.name}, no tasks" else "${category.name}, $completed of $total completed"

    /** The header's spoken state. */
    fun expansionState(isExpanded: Boolean): String = if (isExpanded) EXPANDED else COLLAPSED

    /** The header's spoken action: what a tap does. */
    fun expansionAction(isExpanded: Boolean): String = if (isExpanded) COLLAPSE else EXPAND

    fun completionLabel(title: String, isCompleted: Boolean): String =
        if (isCompleted) "Reopen “$title”" else "Mark “$title” complete"

    /** [error]'s message; a planned day outside its week names the day with [dates] and the week with [ranges]. */
    fun inputErrorMessage(error: TaskInputError, ranges: WeekRangeFormat, dates: TaskDateFormat): String = when (error) {
        TaskInputError.TitleBlank -> "Enter a title."
        is TaskInputError.TitleTooLong ->
            "Title is too long: ${groupThousands(error.codePoints)} of ${groupThousands(error.maxCodePoints)} characters."
        TaskInputError.CategoryMissing -> "Choose a category."
        is TaskInputError.CategoryUnknown -> CATEGORY_GONE
        is TaskInputError.NotesTooLong ->
            "Notes are too long: ${groupThousands(error.codePoints)} of ${groupThousands(error.maxCodePoints)} characters."
        is TaskInputError.ChecklistItemBlank -> "Enter a title."
        is TaskInputError.ChecklistItemTooLong ->
            "Title is too long: ${groupThousands(error.codePoints)} of ${groupThousands(error.maxCodePoints)} characters."
        // Prototype copy.
        TaskInputError.RepeatNeedsWeek -> "Choose a week for this repeating task."
        TaskInputError.NoWeekdays -> "Choose at least one weekday."
        is TaskInputError.DueOutsideWeek -> deadlineOutsideWeek(error.due, error.week, ranges, dates)
        // Agent-default copy (prototype), pending owner review.
        is TaskInputError.RepeatEndBeforeFirst -> "Choose an end on or after ${dates.fullDate(error.first)}."
        is TaskInputError.RepeatCountOutOfRange -> "Enter a number from ${error.min} to ${error.max}."
    }

    /** [message]'s snackbar text; weeks are named with [ranges]. */
    fun messageText(message: PlannerMessage, ranges: WeekRangeFormat): String = when (message) {
        is PlannerMessage.CompletionFailed ->
            if (message.completed) {
                "Couldn't mark “${shortTitle(message.title)}” complete."
            } else {
                "Couldn't reopen “${shortTitle(message.title)}”."
            }
        is PlannerMessage.TaskMissing -> "“${shortTitle(message.title)}” no longer exists."
        is PlannerMessage.DeletionFailed -> "Couldn't delete “${shortTitle(message.title)}”."
        is PlannerMessage.SavedToWeek -> "Saved to ${ranges.format(message.week)}."
        is PlannerMessage.SavedToInbox -> "Saved to Backlog."
        is PlannerMessage.SavedToCategory -> "Saved to ${message.categoryName}."
        is PlannerMessage.SettingNotSaved -> SETTING_NOT_SAVED
        is PlannerMessage.BackupRestored -> BACKUP_RESTORED
        is PlannerMessage.MovedTasks -> when (message.count) {
            0 -> "Those tasks no longer exist."
            1 -> "Moved 1 task to ${ranges.format(message.week)}"
            else -> "Moved ${message.count} tasks to ${ranges.format(message.week)}"
        }
        is PlannerMessage.MoveFailed ->
            if (message.taskIds.size == 1) "Couldn't move the task." else "Couldn't move the tasks."
        is PlannerMessage.OpenedTaskMissing -> "This task no longer exists."
        is PlannerMessage.OpenTaskFailed -> "Couldn't open the task."
        is PlannerMessage.ChecklistTickFailed -> "Couldn't update “${shortTitle(message.title)}”."
        is PlannerMessage.SubtaskActionFailed -> when (message.action) {
            SubtaskAction.CLONE -> "Couldn't clone “${shortTitle(message.title)}”."
            SubtaskAction.DELETE -> "Couldn't delete “${shortTitle(message.title)}”."
            SubtaskAction.RESTORE -> "Couldn't restore “${shortTitle(message.title)}”."
        }
        is PlannerMessage.ConvertedSourceGone -> CONVERTED_SOURCE_GONE
        is PlannerMessage.CloneFailed -> "Couldn't clone “${shortTitle(message.title)}”."
    }

    fun messageAction(message: PlannerMessage): String? = when (message) {
        is PlannerMessage.CompletionFailed -> RETRY
        is PlannerMessage.TaskMissing -> null
        is PlannerMessage.DeletionFailed -> RETRY
        is PlannerMessage.SavedToWeek -> SHOW
        is PlannerMessage.SavedToInbox -> SHOW
        is PlannerMessage.SavedToCategory -> SHOW
        is PlannerMessage.SettingNotSaved -> null
        is PlannerMessage.BackupRestored -> null
        is PlannerMessage.MovedTasks -> if (message.count > 0) SHOW else null
        is PlannerMessage.MoveFailed -> RETRY
        is PlannerMessage.OpenedTaskMissing -> null
        is PlannerMessage.OpenTaskFailed -> RETRY
        is PlannerMessage.ChecklistTickFailed -> RETRY
        is PlannerMessage.SubtaskActionFailed -> RETRY
        is PlannerMessage.ConvertedSourceGone -> null
        is PlannerMessage.CloneFailed -> RETRY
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
