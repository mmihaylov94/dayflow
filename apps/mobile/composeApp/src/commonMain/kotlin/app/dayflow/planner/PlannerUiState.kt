package app.dayflow.planner

import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.reminder.NotificationAccess
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditorConflict
import app.dayflow.task.Keep
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.MAX_REPEAT_COUNT
import app.dayflow.task.MIN_REPEAT_COUNT
import app.dayflow.task.Occurrence
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Resolution
import app.dayflow.task.Task
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.task.contains
import app.dayflow.task.movesBehind
import app.dayflow.task.validateTaskDraft
import app.dayflow.task.validateTaskInput
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.YearMonth

/**
 * Everything the weekly planner shows. Invariants: `content.week == selectedWeek` and
 * `currentWeek == WeekStart.containing(today)`.
 */
data class WeeklyPlannerUiState(
    val selectedWeek: WeekStart,
    val currentWeek: WeekStart,
    val content: WeekContent,
    val pendingCompletion: Set<TaskId>,
    /** Null while the weekly screen is shown. */
    val editor: TaskEditorState?,
    /** A one-shot snackbar message, cleared by its id. */
    val message: PlannerMessage?,
    /** Whether the Add task button's category chooser is showing. */
    val isCategoryChooserOpen: Boolean,
    /** A saved task the weekly list should scroll into view; cleared by its id, by selecting another week or by toggling a category. */
    val pendingReveal: RevealRequest?,
    /** The weekly list's delete confirmation (swipe right to left); null while hidden. */
    val deleteConfirmation: DeleteConfirmation? = null,
    /**
     * Tasks being deleted: from a list confirmation until storage answers and, after a successful delete from the list
     * or the editor, until the shown list no longer contains them. They stay listed until storage confirms.
     */
    val pendingDeletion: Set<TaskId> = emptySet(),
    /** The local date the planner treats as today; refreshed on navigation and whenever the date may have changed. */
    val today: LocalDate = currentWeek.date,
    /**
     * The overview of unfinished tasks planned through [today], whatever their week; shown only on the current week.
     */
    val dueOverview: DueOverviewState = DueOverviewState.Hidden,
    /**
     * Whether "Planned today" lists every task ("Show all"); reset to collapsed when the date changes and when an
     * applied overview list has [DUE_TODAY_PREVIEW] or fewer tasks planned today.
     */
    val isDueTodayExpanded: Boolean = false,
    /** Whether the "Past planned day" section is open; it starts collapsed and is reset when the date changes. */
    val isOverdueExpanded: Boolean = false,
    /**
     * The screen under the editor: the Weekly, Backlog or Profile tab, or the review, the history or Lists opened from the
     * Profile page. Kept for the ViewModel's lifetime, so it survives rotation; a fresh process opens on
     * [PlannerDestination.Week].
     */
    val destination: PlannerDestination = PlannerDestination.Week,
    /**
     * The bottom bar's selected tab: [destination]'s own tab, or [PlannerTab.Profile] while the review, the history or
     * Lists shows (they open from the Profile page). Not kept across process death (D-25).
     */
    val tab: PlannerTab = PlannerTab.Week,
    /**
     * The last of Weekly and Backlog that showed ([PlannerTab.Week] or [PlannerTab.Inbox], never Profile): Back from the
     * Profile page returns there.
     */
    val listTab: PlannerTab = PlannerTab.Week,
    /** The Weekly header's week picker; null while hidden. */
    val weekPicker: WeekPickerState? = null,
    /** The Backlog (tasks with no week, finished or not, in Backlog order); observed for the ViewModel's lifetime. */
    val inbox: TaskListState = TaskListState.Loading,
    /** Whether the Backlog's "Completed (N)" section is open; it starts collapsed. */
    val isInboxCompletedExpanded: Boolean = false,
    /** Unfinished tasks in weeks before [currentWeek] (never the Backlog), oldest week first; observed throughout. */
    val review: TaskListState = TaskListState.Loading,
    /** The review's selected tasks; nothing is preselected and tasks that leave the review leave the selection. */
    val reviewSelection: Set<TaskId> = emptySet(),
    /** Completed tasks, newest first; observed only while the history shows. */
    val history: HistoryState = HistoryState.Loading,
    /** The week chooser sheet ("Move to week"); null while hidden. */
    val weekChooser: WeekChooserState? = null,
    /** A one-shot request for the platform to ask for notification permission; cleared by its id. */
    val notificationRequest: NotificationRequest? = null,
    /**
     * The local wall-clock time the rows' reminder bells are judged against ([showsReminderBell]), from the
     * ViewModel's injected clock and time zone. Refreshed with every list emission, navigation and date check.
     */
    val reminderNow: LocalDateTime = LocalDateTime(today, kotlinx.datetime.LocalTime(0, 0)),
    /** Every Checklist template, for a new task's template sheet; observed for the ViewModel's lifetime. */
    val checklistTemplates: List<ChecklistTemplate> = emptyList(),
    /**
     * The task details page (AC-TF15), shown over [destination] (its origin) and under the editor it opens; null while
     * hidden. Back returns to [destination] on the same week.
     */
    val detail: TaskDetailState? = null,
    /**
     * A one-shot request for Lists to open a list, from a restored editor draft whose return was a list's detail; the
     * root opens it only when the list still exists (else Lists shows its overview). Cleared by its id.
     */
    val listOpenRequest: ListOpenRequest? = null,
    /**
     * The "Complete open subtasks too?" dialog (D-91, AC-TA37): a manual completion found open checklist items and asks
     * what to do with them; null while hidden. While it shows, completion, delete and clone requests are ignored and the
     * week does not change (AC-TA44); it clears when its task is no longer shown.
     */
    val subtaskChoice: SubtaskChoicePrompt? = null,
    /**
     * Whether "Planned today" is collapsed to its header (AC-TA54, AC-TA56): kept for the ViewModel's lifetime, not reset
     * by a date change and never stored, so a new process shows it expanded.
     */
    val isDueTodayCollapsed: Boolean = false,
    /**
     * The category catalog in position order (V2 section 3), observed for the ViewModel's lifetime: Weekly's groups, the
     * chooser, the editor's dropdown and every category name and icon come from it; an id not in it shows as
     * "Unknown category" (AC-CS14). Empty until the first emission.
     */
    val categories: List<Category> = emptyList(),
    /**
     * The shared Show completed preference (V2 section 3, AC-CS34 to AC-CS36): stored, true when nothing is stored.
     * While false, Weekly's category groups and the Backlog draw no completed rows (counts, the overview, History and
     * Review are unchanged).
     */
    val showCompleted: Boolean = true,
    /**
     * The collapsed categories by id (AC-CS40): stored, shared by every week, default expanded; independent of the
     * overview's own toggles (AC-CS43).
     */
    val collapsedCategories: Set<CategoryId> = emptySet(),
    val hiddenCompletion: HiddenCompletionAnnouncement? = null,
    val isCatalogLoaded: Boolean = true,
    /**
     * The goals the editor's Goal row offers (V2 section 4), oldest first; observed for the ViewModel's lifetime when
     * the ViewModel has goal storage, else empty (the row then says no goal exists).
     */
    val goalChoices: List<GoalChoice> = emptyList(),
) {
    /** Whether [task]'s row shows the small bell: an unfinished task whose reminder is after [reminderNow]. */
    fun showsReminderBell(task: Task): Boolean = task.hasUpcomingReminder(reminderNow)

    /**
     * Whether tapping the active Weekly tab returns to the current week (AC-TF49): the Weekly tab shows a week other than
     * [currentWeek]. Also names the tab "Weekly, return to current week".
     */
    val weeklyTabReturnsToCurrentWeek: Boolean
        get() = destination == PlannerDestination.Week && selectedWeek != currentWeek

    /** Whether [id] has a completion or delete in flight; its checkbox and swipes are off meanwhile. */
    fun isTaskPending(id: TaskId): Boolean = id in pendingCompletion || id in pendingDeletion

    /** The stored choice for [category]: false while it is collapsed, null while it is expanded (the default). */
    fun recordedExpansion(category: CategoryId): Boolean? = if (category in collapsedCategories) false else null

    /** Whether [category]'s tasks are shown, on every week (AC-CS40): expanded unless collapsed. */
    fun isExpanded(category: CategoryId): Boolean = category !in collapsedCategories
}

/**
 * The screens the planner shows under the editor. [Week], [Inbox] and [Profile] are the bottom bar's tabs; [Review],
 * [History], [Lists], [Categories], [Goals] and [Backup] open from the Profile page and Back returns to it (prototype
 * `closePage`). [Lists], [Goals] (V2 section 4) and [Backup] (v2 section 5) are drawn from their own ViewModels' state;
 * the planner only records that they show. [Search] (V2 section 3) opens from Weekly or the Backlog, the last list tab
 * ([WeeklyPlannerUiState.listTab]), and Back returns there.
 */
enum class PlannerDestination { Week, Inbox, Profile, Review, History, Lists, Search, Categories, Goals, Backup }

/** The bottom bar's tabs, in bar order: Backlog, Weekly, Profile (AC-TF9). Weekly is home. */
enum class PlannerTab(val destination: PlannerDestination) {
    Inbox(PlannerDestination.Inbox),
    Week(PlannerDestination.Week),
    Profile(PlannerDestination.Profile),
}

/**
 * The tab [this] destination belongs to: its own; Profile for the screens opened from the Profile page; and for Search,
 * which opens only from Weekly or the Backlog, [listTab] (its origin, [WeeklyPlannerUiState.listTab]).
 */
fun PlannerDestination.tab(listTab: PlannerTab): PlannerTab = when (this) {
    PlannerDestination.Week -> PlannerTab.Week
    PlannerDestination.Inbox -> PlannerTab.Inbox
    PlannerDestination.Search -> listTab
    PlannerDestination.Profile, PlannerDestination.Review, PlannerDestination.History, PlannerDestination.Lists,
    PlannerDestination.Categories, PlannerDestination.Goals, PlannerDestination.Backup,
    -> PlannerTab.Profile
}

/** What the week picker's confirm button does; it also names the button ([PlannerText.SHOW_WEEK] or "Use week"). */
enum class WeekPickerPurpose {
    /** From the Weekly header: Show week navigates the planner to the chosen week. */
    Browse,

    /** From the editor's Week row: Use week sets only the draft's week; Move to Backlog shows when allowed. */
    Editor,
}

/**
 * The task details page (AC-TF15, AC-TF24): [task] as last read, saved or listed (null until the first read; [isMissing]
 * once it no longer exists), and its stored [checklist], observed while the page shows. A subtask tick is written at
 * once; [pendingTicks] are the items whose tick waits for storage.
 */
data class TaskDetailState(
    val taskId: TaskId,
    val task: Task?,
    val checklist: TaskChecklist? = null,
    val checklistLoadFailed: Boolean = false,
    val isMissing: Boolean = false,
    val pendingTicks: Set<ChecklistItemId> = emptySet(),
    /** The polite announcement of the last subtask tick that storage applied (AC-TF55); cleared by its id. */
    val tickAnnouncement: TickAnnouncement? = null,
    /**
     * The latest subtask deleted on this page, which the "Subtask deleted" bar's Undo restores (AC-TA16); null while the
     * bar is hidden. Held in memory only: it goes when the page closes or the process dies.
     */
    val deletedSubtask: DeletedSubtask? = null,
    /** The polite announcement of the last Undo that storage answered with the subtask (AC-TA17); cleared by its id. */
    val restoreAnnouncement: RestoreAnnouncement? = null,
    /** Items whose Clone, Delete or Undo waits for storage; their menu, tick and swipe are off meanwhile (AC-TA14). */
    val pendingSubtaskActions: Set<ChecklistItemId> = emptySet(),
) {
    /** The checklist items in position order, or empty while none is loaded. */
    val items get() = checklist?.items?.sortedBy { it.position }.orEmpty()
}

/**
 * A one-shot announcement after a subtask tick was stored (AC-TF55): "{[title]} checked" or "unchecked", plus
 * ". Task completed" or ". Task reopened" when [parentCompleted] is non-null (the parent's state changed; null means
 * it did not). [id] is unique per announcement.
 */
/**
 * A one-shot polite "{title} completed" after a completion stored while Show completed is off on Weekly or the Backlog,
 * where the row then leaves the list (plan section 9, repair round 1 Minor 1). [id] is unique per announcement.
 */
data class HiddenCompletionAnnouncement(val id: Long, val text: String)

data class TickAnnouncement(val id: Long, val title: String, val checked: Boolean, val parentCompleted: Boolean?)

/**
 * A one-shot "{[title]} restored" after Undo brought a deleted subtask back, as subtask [number] of the task. It follows the
 * answer of the storage and not an item ID, which synchronization may still change. [id] is unique per announcement.
 */
data class RestoreAnnouncement(val id: Long, val title: String, val number: Int)

/**
 * A one-shot request to move focus after a subtask removal or Undo (AC-TF57, AC-TF58), cleared by its [id]. When
 * [restoredTitle] is non-null the move follows an Undo: it is the restored row's title as drafted (possibly blank), and
 * the screen announces "{title} restored", or "Subtask n restored" for a blank title ([PlannerText.subtaskRestored]).
 */
data class SubtaskFocusRequest(val id: Long, val target: SubtaskFocusTarget, val restoredTitle: String? = null)

/** Where a [SubtaskFocusRequest] moves focus. */
sealed interface SubtaskFocusTarget {
    /** The trash button of the subtask row [itemId]. */
    data class RemoveButton(val itemId: ChecklistItemId) : SubtaskFocusTarget

    /** The "Subtask removed" bar's Undo button. */
    data object Undo : SubtaskFocusTarget
}

/** Asks Lists to open [listId]; [id] is unique per request. */
data class ListOpenRequest(val id: Long, val listId: ListId)

/**
 * The "Complete open subtasks too?" question for task [taskId] titled [title] (AC-TA37): [open] of [total] checklist
 * items are open. Answered by [WeeklyPlannerViewModel.chooseOpenSubtasks] or [WeeklyPlannerViewModel.cancelOpenSubtasks].
 */
data class SubtaskChoicePrompt(val taskId: TaskId, val title: String, val open: Int, val total: Int)

/** A details-page subtask action whose failure a [PlannerMessage.SubtaskActionFailed] Retry repeats. */
enum class SubtaskAction { CLONE, DELETE, RESTORE }

/**
 * The open week picker (AC-TF5, AC-TF6): [selected] is the chosen week, [month] the month whose Monday-first grid shows.
 * It opens on the viewed week and its month; the month arrows change only [month]; a row, This week or Next week change
 * [selected] (This week and Next week also show that week's month). Cancel or Back closes it and keeps the original
 * week; only the confirm button acts on [selected].
 */
data class WeekPickerState(val purpose: WeekPickerPurpose, val selected: WeekStart, val month: YearMonth)

/** A list observed outside the selected week: the Backlog or the review. */
sealed interface TaskListState {
    data object Loading : TaskListState

    data class Loaded(val tasks: List<Task>) : TaskListState

    /** The query failed; the screen offers Try again. */
    data object Failed : TaskListState
}

/** The tasks of a [TaskListState], or empty while it is loading or failed. */
val TaskListState.loadedTasks: List<Task> get() = (this as? TaskListState.Loaded)?.tasks.orEmpty()

/** A completed task with its completion time in the local time zone, as the history lists it. */
data class HistoryEntry(val task: Task, val completedAt: LocalDateTime)

/** The history's list: completed tasks newest first. */
sealed interface HistoryState {
    data object Loading : HistoryState

    data class Loaded(val entries: List<HistoryEntry>) : HistoryState

    data object Failed : HistoryState
}

/**
 * The open week chooser: moving [taskIds] (a Backlog task's Schedule, or the review's selection) to [week], which starts
 * on the current week. [isMoving] is set while the move waits for storage; the chooser then ignores further input.
 * [conflict] is the deadline dialog shown over it after the move returned conflicts (section 9); [isPickingDate] shows
 * the bounded date picker of the single-task dialog's "Choose date".
 */
data class WeekChooserState(
    val taskIds: Set<TaskId>,
    val week: WeekStart,
    val isMoving: Boolean = false,
    val conflict: MoveConflict? = null,
    val isPickingDate: Boolean = false,
    /** The deadline choices confirmed so far for this move; a conflict found later adds to them. */
    val deadlines: Map<TaskId, DeadlineChoice> = emptyMap(),
)

/**
 * Tasks whose deadlines fall outside the chooser's week, as storage reported them. A single-task move ([isBulk] false)
 * offers Choose date, Clear planned day and Cancel; a bulk move (U-3) offers the same weekday, Clear planned days and
 * Cancel.
 */
data class MoveConflict(val tasks: List<Task>, val isBulk: Boolean) {
    /** Clear is offered only when no conflicting task belongs to a series (an occurrence needs a date). */
    val canClear: Boolean get() = tasks.none { it.occurrence != null }

    /** Whether the dialog adds "Reminders move with their planned days." */
    val hasReminder: Boolean get() = tasks.any { it.reminderAt != null }
}

/** A one-shot request to ask for notification permission. [id] is unique per request. */
data class NotificationRequest(val id: Long)

/** The selected week's list. Every state carries the week it belongs to. */
sealed interface WeekContent {
    val week: WeekStart

    data class Loading(override val week: WeekStart) : WeekContent

    data class Loaded(override val week: WeekStart, val groups: List<CategoryGroup>) : WeekContent {
        val isEmpty: Boolean get() = groups.all { it.tasks.isEmpty() }
    }

    data class Failed(override val week: WeekStart) : WeekContent
}

/**
 * One Weekly group: a catalog [category] and its tasks, or the trailing "Unknown category" group
 * ([UnknownCategoryGroup], [isUnknown]) of tasks whose category id is not in the catalog (AC-CS14).
 */
data class CategoryGroup(val category: Category, val tasks: List<Task>) {
    /** Whether this is the trailing group of tasks whose category is not in the catalog. */
    val isUnknown: Boolean get() = category.id == UnknownCategoryGroup.id
}

/** The due overview's data, independent of the selected week. */
sealed interface DueOverviewState {
    /** Not loaded yet for the current [WeeklyPlannerUiState.today]; nothing is shown. */
    data object Hidden : DueOverviewState

    /** Unfinished tasks planned today and past their planned day, each in plan order (day, priority, time, id). */
    data class Loaded(val dueToday: List<Task>, val overdue: List<Task>) : DueOverviewState

    /** The due query failed; one inline row offers Try again. */
    data object Failed : DueOverviewState
}

/** The task the weekly list's delete dialog asks about. [isRecurring] tasks offer both delete scopes. */
data class DeleteConfirmation(val taskId: TaskId, val title: String, val isRecurring: Boolean = false)

/** A one-shot request to scroll [taskId]'s row fully into view (U-04). [id] is unique per request. */
data class RevealRequest(val id: Long, val taskId: TaskId)

/** A one-shot request to bring [field] into view and focus it. Every failed save issues a new [id]. */
data class FieldFocusRequest(val id: Long, val field: TaskInputField)

/**
 * The editor's values. A new task always starts with a category (category-first creation, D-27, superseding D-24).
 * [category] is a stable category id (V2 section 3); null means none is chosen, which validation reports as missing.
 * A non-null [repeat] needs a [week] (the deadline is optional, D-67); [RepeatRule.WEEKLY] is "Once per week" and
 * [RepeatRule.WEEKDAYS] "Choose days" with [weekdays], which are kept while another repeat is chosen so switching back
 * restores them. A [dueDate] must fall inside a non-null [week] (section 9, except a grandfathered stored mismatch). A
 * null [week] is the Backlog ("No week").
 *
 * The Notes slot holds both modes' content in the draft (U-2); only [contentMode] is stored. [subtasks] are the inline
 * rows in order, the trailing empty row excluded; a cleared row stays until Save, which stores only [savedSubtasks].
 * Row ids are generated once, so a retried save never duplicates items and retained ids keep their ticks.
 *
 * V2 section 1: [dueDate] is the planned day; [plannedTime] its optional wall-clock time, kept only with a day (clearing
 * the day clears it). [priority] defaults to Medium. The repeat end is [repeatEndKind] with its [repeatUntil] date and
 * [repeatCountText] (digits as typed, validated on Save); like [weekdays], the inactive kind's value is kept while
 * another kind or no repeat is chosen, so switching back restores it within the running process. The recoverable draft
 * does not keep that: with Repeat None it stores the end kind as Never (a non-null kind marks a v10 draft, B17), so
 * after a restore from process death switching a repeat back on starts from Never.
 *
 * V2 section 4: [goalId] is the goal chosen in the Goal row (More), or null. It applies to this task only: a clone
 * starts without it, and a recurring save never copies it to other occurrences. A goal change alone never asks the save
 * scope ([saveScopeChoice] ignores it).
 *
 * [movedSubtasks] are all rows the user moved, latest last ([app.dayflow.task.recordMove]): how [subtasks] came to their
 * order, not a value of its own, so it never counts as a change. [TaskEditorState.toDraft] keeps those that still matter.
 */
data class EditorFields(
    val title: String,
    val category: CategoryId?,
    val notes: String,
    val week: WeekStart?,
    val dueDate: LocalDate? = null,
    val repeat: RepeatRule? = null,
    val reminderAt: LocalDateTime? = null,
    val contentMode: TaskContentMode = TaskContentMode.NOTES,
    val subtasks: List<ChecklistDraftItem> = emptyList(),
    val weekdays: Set<DayOfWeek> = emptySet(),
    val priority: TaskPriority = TaskPriority.MEDIUM,
    val plannedTime: LocalTime? = null,
    val repeatEndKind: RepeatEndKind = RepeatEndKind.NEVER,
    val repeatUntil: LocalDate? = null,
    val repeatCountText: String = "",
    val goalId: GoalId? = null,
    val movedSubtasks: List<ChecklistItemId> = emptyList(),
) {
    /**
     * The "After N" count typed, or null while it is empty. The editor keeps at most [MAX_COUNT_DIGITS] digits, so it
     * always fits in a Long; parsed without overflow (F001 F1).
     */
    val repeatCount: Long?
        get() = repeatCountText.trim().takeIf { it.isNotEmpty() && it.length <= MAX_COUNT_DIGITS }?.toLongOrNull()

    /**
     * How the repeat Save stores ends: [RepeatEnd.Never] without a repeat. An "After" count that is empty is sent as 0
     * and one beyond an Int as [Int.MAX_VALUE], both of which validation refuses ([TaskInputError.RepeatCountOutOfRange]),
     * so no typed value ever becomes a different valid count; "On date" without a date (never
     * shown: choosing it opens the calendar first) is Never.
     */
    val repeatEnd: RepeatEnd
        get() = when {
            repeat == null -> RepeatEnd.Never
            repeatEndKind == RepeatEndKind.UNTIL -> repeatUntil?.let { RepeatEnd.OnDate(it) } ?: RepeatEnd.Never
            repeatEndKind == RepeatEndKind.COUNT -> RepeatEnd.AfterCount(repeatCountForDraft(repeatCount))
            else -> RepeatEnd.Never
        }

    /** The subtasks Save stores: the nonblank rows in order, titles trimmed. */
    val savedSubtasks: List<ChecklistDraftItem>
        get() = subtasks.filter { it.title.isNotBlank() }.map { it.copy(title = it.title.trim()) }

    /** The repeat Save stores, or null for none and for "Choose days" with no day selected (refused by validation). */
    val schedule: RepeatSchedule?
        get() = when (val rule = repeat) {
            null -> null
            RepeatRule.WEEKDAYS -> if (weekdays.isEmpty()) null else RepeatSchedule(rule, weekdays)
            else -> RepeatSchedule(rule)
        }

    /**
     * These values as they count for unsaved changes: cleared rows are dropped and the kept [weekdays] count only while
     * "Choose days" is selected.
     */
    internal fun comparable(): EditorFields {
        val kind = if (repeat == null) RepeatEndKind.NEVER else repeatEndKind
        return copy(
            subtasks = subtasks.filter { it.title.isNotBlank() },
            weekdays = if (repeat == RepeatRule.WEEKDAYS) weekdays else emptySet(),
            plannedTime = plannedTime.takeIf { dueDate != null },
            repeatEndKind = kind,
            repeatUntil = repeatUntil.takeIf { kind == RepeatEndKind.UNTIL },
            repeatCountText = if (kind == RepeatEndKind.COUNT) repeatCountText.trim() else "",
            movedSubtasks = emptyList(),
        )
    }
}

/**
 * A new task's template sheet ("Use a checklist template", AC-TF18): [listId] is the chosen template and [selected] its
 * chosen items, all preselected when a template is chosen. Confirming copies them into rows with new ids.
 */
data class TemplatePickerState(val listId: ListId, val selected: Set<ListItemId>)

/** The U-2 question Save asks when the mode not being saved holds content. */
sealed interface ContentRemovalPrompt {
    /** "Remove the notes?" */
    data object Notes : ContentRemovalPrompt

    /** "Remove the checklist? [checked] of [total] items are checked." */
    data class Checklist(val checked: Int, val total: Int) : ContentRemovalPrompt
}

/**
 * The editor's deadline outside its week (section 9): [due] is not in [week]. A [isGrandfathered] mismatch is a stored
 * one (C-1) whose week and due date are unchanged; it is shown but does not block Save.
 */
data class DeadlineConflictNotice(val due: LocalDate, val week: WeekStart, val isGrandfathered: Boolean)

sealed interface EditorTarget {
    data object New : EditorTarget
    data class Existing(val id: TaskId) : EditorTarget
}

/** What the editor's open date picker sets. */
sealed interface DatePickerPurpose {
    /** The planned day (Pick date). */
    data object Due : DatePickerPurpose

    /** The repeat's "On date" end; picking one selects "On date", cancelling leaves the end unchanged. */
    data object RepeatEnd : DatePickerPurpose

    /** The reminder's date; picking one opens the time picker, cancelling leaves the reminder unchanged. */
    data object Reminder : DatePickerPurpose
}

/** Why the editor's reminder cannot be saved. */
enum class ReminderError {
    /** A new or changed reminder is not in the future. */
    PAST,

    /** The save takes a repeating series' reminder template, and the reminder is more than 6 days from the due date. */
    OUTSIDE_WINDOW,

    /**
     * The save takes the reminder template of a repeat without a due date, and the reminder is more than 6 days from the
     * day the task is scheduled on (its occurrence date).
     */
    OUTSIDE_OCCURRENCE_WINDOW,
}

/** A notice under the editor's Reminder row about how reminders will be delivered. */
enum class ReminderNotice {
    /** Notification permission is refused: "Notifications are off…" with Settings. */
    NOTIFICATIONS_OFF,

    /** Exact alarms are not allowed: "Reminders may arrive up to an hour late." with "Allow exact timing". */
    MAY_ARRIVE_LATE,
}

/**
 * The notices the Reminder row shows while a reminder is set ([reminderAt] non-null): notifications refused
 * ([NotificationAccess.Denied]; never asked is not a refusal) and no exact timing. None without a reminder.
 */
fun reminderNotices(
    reminderAt: LocalDateTime?,
    notifications: NotificationAccess,
    exactTiming: Boolean,
): List<ReminderNotice> = buildList {
    if (reminderAt == null) return@buildList
    if (notifications == NotificationAccess.Denied) add(ReminderNotice.NOTIFICATIONS_OFF)
    if (!exactTiming) add(ReminderNotice.MAY_ARRIVE_LATE)
}

/** The save-scope question for a recurring task. Without [allowThisOccurrence] only "This and following" is offered. */
data class ScopePrompt(val allowThisOccurrence: Boolean)

enum class SaveFailure {
    /** Storage threw; retrying may succeed. */
    STORAGE_ERROR,

    /** The edited task no longer exists; retrying cannot succeed. */
    TASK_MISSING,
}

/** The task editor's conflict question with both sides, for showing their values. [storedRepeats]: the task repeats now. */
data class TaskConflict(
    val question: EditorConflict,
    val mine: TaskBaseline,
    val stored: TaskBaseline,
    val storedRepeats: Boolean,
)

data class TaskEditorState(
    val target: EditorTarget,
    /** The values the editor opened with. */
    val initial: EditorFields,
    val fields: EditorFields,
    /** False until the first Save attempt; errors stay hidden until then. */
    val showValidation: Boolean,
    val isSaving: Boolean,
    val failure: SaveFailure?,
    val isConfirmingDiscard: Boolean,
    /** Errors from a repository rejection; emptied when the next save starts. */
    val rejectedErrors: List<TaskInputError>,
    /** The field to bring into view and focus after a failed save; cleared by its id. */
    val focusRequest: FieldFocusRequest?,
    /** Whether the delete confirmation dialog is showing. */
    val isConfirmingDelete: Boolean,
    /** A confirmed delete is waiting for storage; the editor is read-only meanwhile. */
    val isDeleting: Boolean,
    /** The last delete threw; the banner offers Retry. Cleared when a delete or save starts. */
    val deleteFailed: Boolean,
    /** The edited task's series position when it opened; null for a new task or one that never repeated. */
    val occurrence: Occurrence? = null,
    /** Whether the edited task repeated after itself when it opened; its delete then offers both scopes. */
    val isRecurring: Boolean = false,
    /** The open date picker; null while none shows. */
    val datePicker: DatePickerPurpose? = null,
    /** The open save-scope question; null while none shows. */
    val scopePrompt: ScopePrompt? = null,
    /** The scope of the last confirmed delete, reused by its Retry. */
    val deleteScope: ChangeScope = ChangeScope.THIS_OCCURRENCE,
    /** The stored task as it was when the editor opened; null for a new task. */
    val task: Task? = null,
    /** Whether the planned time's picker ("Add time" or "Change") shows. */
    val isPickingPlannedTime: Boolean = false,
    /** The reminder date picked in the date picker while its time picker shows; null while none shows. */
    val reminderTimeDate: LocalDate? = null,
    /** The reminder's inline error; set by Save and by picking a reminder time, cleared when it no longer applies. */
    val reminderError: ReminderError? = null,
    /** Whether the reminder the editor opened with had already passed; shown with "(passed)" while unchanged. */
    val initialReminderPassed: Boolean = false,
    /**
     * The stored checklist of an existing task, observed while the editor shows (its ticks decide I3 and U-2). A row keeps
     * the ID the editor knows it by, also after synchronization gave the subtask another one ([namedAsHere]).
     */
    val storedChecklist: TaskChecklist? = null,
    /**
     * False until an existing task's stored checklist has loaded into the draft (also while it failed to load,
     * [checklistLoadFailed]); subtask edits, the Notes | Subtasks choice and Save wait for it.
     */
    val isChecklistLoaded: Boolean = true,
    /** The open U-2 question; null while none shows. */
    val contentRemovalPrompt: ContentRemovalPrompt? = null,
    /** The stored checklist could not be read; Save waits and the section offers Try again. */
    val checklistLoadFailed: Boolean = false,
    /**
     * The ID generated when a new-task editor opened, passed to every create attempt of this editor (so a retried save
     * reuses it) and kept in its recoverable draft; null for an existing task.
     */
    val newTaskId: TaskId? = null,
    /** Whether More (Week, Planned day, Repeat, Reminder and Delete) is open. Not an unsaved change. */
    val moreExpanded: Boolean = false,
    /** Opened by the details page's Edit task: Save and closing return to the details page. */
    val fromDetail: Boolean = false,
    /** The id the trailing empty subtask row gets when typing makes it a row; pre-generated so its key never changes. */
    val trailingSubtaskId: ChecklistItemId = ChecklistItemId.random(),
    /** Blank text typed into the trailing row (only nonblank text makes it a row). Not an unsaved change. */
    val trailingSubtaskText: String = "",
    /** A new task's open template sheet; null while hidden. */
    val templatePicker: TemplatePickerState? = null,
    /**
     * Whether the screen should focus Title and open the keyboard once (every new-task entry, AC-TF14a); cleared when
     * done. An edit opens with no focus and the keyboard closed.
     */
    val requestsTitleFocus: Boolean = false,
    /** Restored from a recoverable draft after the app restarted (a reminder tap then asks before discarding it). */
    val isRestored: Boolean = false,
    /**
     * The subtask rows came from a restored draft that held them, so the stored checklist's load keeps them and only
     * brings the ticks. False for every other editor, including one restored from a draft whose checklist was unknown
     * ([app.dayflow.data.EditorDraft.checklistPending]): its rows come from the load.
     */
    val subtasksFromDraft: Boolean = false,
    /**
     * The subtask rows removed in this editor and not yet saved, oldest first: the last is the one Undo restores next
     * (AC-TF57 to AC-TF59). Kept in the recoverable draft; every way of closing the editor drops them.
     */
    val removedSubtasks: List<RemovedSubtask> = emptyList(),
    /** Where focus moves after a removal or Undo; cleared by its id. */
    val subtaskFocusRequest: SubtaskFocusRequest? = null,
    /**
     * Set for a new-task editor opened by a subtask's "Convert to task" (AC-TA22): Save creates the task and deletes that
     * subtask in one write ([app.dayflow.data.TaskOperations.convertSubtaskToTask]). Kept in the recoverable draft and
     * across a failed Save, so Retry converts.
     */
    val conversion: ConversionSource? = null,
    /**
     * The unknown category id cleared from [fields] (AC-CS14). The recoverable draft keeps storing it while no category
     * is chosen, so edits made meanwhile survive process death; the restore clears it again (repair round 1, Minor 4).
     */
    val clearedCategory: CategoryId? = null,
    /** Whether the Goal row's chooser sheet shows (V2 section 4). Not an unsaved change and not kept in the draft. */
    val isChoosingGoal: Boolean = false,
    /**
     * What the edited task held when the editor opened, kept in the recoverable draft: Save writes only the units that
     * differ from it. Null for a new task. Its subtasks are null until the stored checklist has loaded.
     */
    val baseline: TaskBaseline? = null,
    /** The question about units another device changed too; kept while closed, so its answers come back. */
    val conflict: TaskConflict? = null,
    /**
     * The user's confirmed answer about the repeat, sent with every save until the editor closes and kept in the
     * recoverable draft: without it, a save refused for another field would let the next one take the stored repeat
     * unseen. Voided ([Resolution.voided]) once the repeat is asked again. Other answers count for one save only.
     */
    val repeatAnswer: Resolution? = null,
    /** The scope of the last save, used again once its question is answered. */
    val saveScope: ChangeScope = ChangeScope.THIS_OCCURRENCE,
    /** Whether "This task was deleted on another device" shows. */
    val showsDeletedPrompt: Boolean = false,
) {
    /** The last save, or the restore, found the edited task gone. */
    val isTaskGone: Boolean get() = failure == SaveFailure.TASK_MISSING

    /**
     * Whether the "Subtask removed" bar with Undo shows (AC-TF57): something was removed, the checklist has loaded and the
     * editor shows Subtasks. Driven by state, not a timer.
     */
    val showsSubtaskUndo: Boolean
        get() = removedSubtasks.isNotEmpty() && isChecklistLoaded && fields.contentMode == TaskContentMode.CHECKLIST

    /**
     * Whether the subtask rows are unknown: an existing task's stored checklist is loading or failed to load, and no
     * restored draft supplied them (F001 FU2). A draft written now records the checklist as pending, never as empty.
     */
    val isChecklistUnknown: Boolean
        get() = target is EditorTarget.Existing && !isChecklistLoaded && !subtasksFromDraft

    /** The subtasks the editor opened with, in order: what a move is measured against. None for a new task. */
    val openedSubtasks: List<ChecklistItemId> get() = baseline?.items.orEmpty().map { it.id }

    /**
     * Whether a save keeps the user's own repeat over the one stored now, as confirmed before ([repeatAnswer], not
     * voided). It can then only apply to this and the following occurrences.
     */
    val replacesStoredRepeat: Boolean
        get() = repeatAnswer?.let { it.keep == Keep.MINE && !it.isVoided && it.storedSeen != null } == true

    /** Unsaved changes: the fields differ from those the editor opened with, cleared rows aside. */
    val hasUnsavedChanges: Boolean get() = fields.comparable() != initial.comparable()

    /**
     * [stored] with each subtask that this editor knows under an earlier ID under that one; [movedTo] has the present ID of
     * an earlier one. So the rows keep their keys, and with them focus and typed text, and storage takes the earlier ID too.
     */
    fun namedAsHere(stored: TaskChecklist?, movedTo: (ChecklistItemId) -> ChecklistItemId?): TaskChecklist? {
        val here = (fields.subtasks + removedSubtasks.map { it.item }).map { it.id } + openedSubtasks
        val listed = stored?.items.orEmpty().map { it.id }
        val names = (here - listed.toSet()).mapNotNull { id -> movedTo(id)?.let { it to id } }.toMap() - here.toSet()
        if (names.isEmpty()) return stored
        return stored?.copy(items = stored.items.map { item -> names[item.id]?.let { item.copy(id = it) } ?: item })
    }

    /** Whether [id] is a stored item of the task (not one added in this draft). */
    fun isStoredItem(id: ChecklistItemId): Boolean = storedChecklist?.items?.any { it.id == id } == true

    /** Whether the stored item [id] is ticked; draft-only items are never ticked. */
    fun isItemChecked(id: ChecklistItemId): Boolean =
        storedChecklist?.items?.firstOrNull { it.id == id }?.isChecked == true

    /** The stored task's goal (V2 section 4), held with the stored [task]; null for a new task or a task with no goal. */
    val storedGoalId: GoalId?
        get() = task?.goalId

    /**
     * The goal a Save would replace, for the Goal row's "Replaces {goal}" line (V2 section 4): the stored goal while
     * another goal is chosen. Null for a new task, a task with no stored goal, an unchanged choice, a choice of no goal
     * (that removes the link rather than replacing it), or when the stored or chosen goal is not among [goals] (deleted).
     */
    fun replacedGoal(goals: List<GoalChoice>): GoalChoice? {
        val stored = storedGoalId ?: return null
        val chosen = fields.goalId ?: return null
        if (chosen == stored || goals.none { it.id == chosen }) return null
        return goals.firstOrNull { it.id == stored }
    }

    /** Whether "Use a checklist template" is offered: only a new task, and only when a template exists (AC-TF18/19). */
    fun offersTemplates(templates: List<ChecklistTemplate>): Boolean =
        target == EditorTarget.New && templates.isNotEmpty()

    /** The draft as Save sends it: only the selected mode's content (U-2), the nonblank subtasks trimmed. */
    fun toDraft(): TaskDraft {
        val isChecklist = fields.contentMode == TaskContentMode.CHECKLIST
        val subtasks = if (isChecklist) fields.savedSubtasks else emptyList()
        return TaskDraft(
            title = fields.title,
            categoryId = fields.category,
            notes = if (isChecklist) null else fields.notes,
            weekStart = fields.week,
            dueDate = fields.dueDate,
            repeat = fields.schedule,
            reminderAt = fields.reminderAt,
            contentMode = fields.contentMode,
            checklist = subtasks,
            priority = fields.priority,
            plannedTime = fields.plannedTime.takeIf { fields.dueDate != null },
            repeatEnd = fields.repeatEnd,
            goalId = fields.goalId,
            movedItems = if (isChecklist) movesBehind(openedSubtasks, subtasks.map { it.id }, fields.movedSubtasks) else emptyList(),
        )
    }

    /**
     * The deadline outside its week, shown under Planned day whenever there is one; null when the deadline fits (or there is
     * no week or no deadline). Grandfathered when an existing task keeps its stored week and due date (C-1).
     */
    val deadlineConflict: DeadlineConflictNotice?
        get() {
            val week = fields.week ?: return null
            val due = fields.dueDate ?: return null
            if (week.contains(due)) return null
            val stored = task
            val grandfathered = stored != null && stored.weekStart == week && stored.dueDate == due
            return DeadlineConflictNotice(due, week, grandfathered)
        }

    /** I3: an unfinished existing task whose draft keeps only ticked items (at least one) shows the notice. */
    val showsAllCheckedNotice: Boolean
        get() {
            val stored = task ?: return false
            if (stored.isCompleted || fields.contentMode != TaskContentMode.CHECKLIST) return false
            val items = fields.savedSubtasks
            return items.isNotEmpty() && items.all { isItemChecked(it.id) }
        }

    /**
     * Whether "Move to Backlog" is offered: the task has a week, no repeat is set and the task was never part of a series
     * (AC-38).
     */
    val canMoveToInbox: Boolean get() = fields.week != null && fields.repeat == null && occurrence == null

    /** Whether the reminder shows "(passed)": it is the unchanged reminder the editor opened with, already past. */
    val isReminderPassed: Boolean get() = initialReminderPassed && fields.reminderAt == initial.reminderAt

    /** Only a stored task can be deleted. */
    val canDelete: Boolean get() = target is EditorTarget.Existing

    /**
     * Empty until [showValidation]; then the shared validation of the current [fields], or [rejectedErrors] when the
     * local check finds nothing, so an unpredicted repository rejection is still shown beside its fields.
     */
    val errors: List<TaskInputError>
        get() {
            if (!showValidation) return emptyList()
            val local = localErrors()
            // AC-CS14: a category cleared because it no longer exists says so instead of "Choose a category."
            val unknown = rejectedErrors.firstOrNull { it is TaskInputError.CategoryUnknown }
            val shown = if (unknown == null) local else local.map { if (it == TaskInputError.CategoryMissing) unknown else it }
            return shown.ifEmpty { rejectedErrors }
        }

    /**
     * The checks of the draft Save would send, in the order of AC-TF17 once sorted by field: [validateTaskInput] (notes
     * only in Notes mode), a repeat without a week ([TaskInputError.RepeatNeedsWeek]), "Choose days" without a day
     * ([TaskInputError.NoWeekdays], checked here because no schedule can be built without one), then
     * [validateTaskDraft] (subtask titles, the week-bounded deadline with grandfathering).
     */
    fun localErrors(): List<TaskInputError> {
        val draft = toDraft()
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> result.errors
            is TaskInputValidationResult.Valid -> emptyList()
        }
        val repeat = buildList {
            if (fields.repeat != null && fields.week == null) add(TaskInputError.RepeatNeedsWeek)
            if (fields.repeat == RepeatRule.WEEKDAYS && fields.weekdays.isEmpty()) add(TaskInputError.NoWeekdays)
            // V2: "After N" must be 1 to 999; an end before the first slot is refused by storage (it knows the slot).
            val end = draft.repeatEnd
            if (end is RepeatEnd.AfterCount && end.count !in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT) {
                add(TaskInputError.RepeatCountOutOfRange(end.count))
            }
        }
        return (input + repeat + validateTaskDraft(draft, task)).distinct()
    }

    /** The error of the subtask row [id] (its index among [EditorFields.savedSubtasks]), or null. */
    fun subtaskError(id: ChecklistItemId): TaskInputError? {
        val index = fields.savedSubtasks.indexOfFirst { it.id == id }
        if (index < 0) return null
        return errors.firstOrNull {
            (it is TaskInputError.ChecklistItemBlank && it.index == index) ||
                (it is TaskInputError.ChecklistItemTooLong && it.index == index)
        }
    }

    fun errorFor(field: TaskInputField): TaskInputError? = errors.firstOrNull { it.field == field }
}

/** A snackbar message. [id] is unique per message, so identical failures are still reported separately. */
sealed interface PlannerMessage {
    val id: Long

    /**
     * Action: Retry, which repeats the request with the same [choice] for open subtasks without asking again (M2); a
     * request made without a choice ([choice] null) asks if open items exist by then.
     */
    data class CompletionFailed(
        override val id: Long,
        val taskId: TaskId,
        val title: String,
        val completed: Boolean,
        val choice: OpenSubtaskChoice? = null,
    ) : PlannerMessage

    /**
     * "Couldn't clone/delete/restore “{title}”." for a details-page subtask [action] on item [itemId]. Action: Retry,
     * which repeats it on the same details page (it closes with the page). For a Clone, [newItemId] is the id the failed
     * write generated for the copy; Retry reuses it, so a write that did land is not copied twice (storage's
     * "id already exists" no-op). Null for Delete and Restore.
     */
    data class SubtaskActionFailed(
        override val id: Long,
        val itemId: ChecklistItemId,
        val title: String,
        val action: SubtaskAction,
        val newItemId: ChecklistItemId? = null,
    ) : PlannerMessage

    /** A conversion saved its task but the source subtask was already gone or moved (AC-TA27). */
    data class ConvertedSourceGone(override val id: Long) : PlannerMessage

    /** Reading task [taskId]'s checklist for Clone failed; nothing opened. Action: Retry, which clones it again. */
    data class CloneFailed(override val id: Long, val taskId: TaskId, val title: String) : PlannerMessage

    /** "“{title}” no longer exists.": a task, or a subtask when Retry on the details page found it gone. */
    data class TaskMissing(override val id: Long, val title: String) : PlannerMessage

    /** Action: Retry, which deletes again with the same [scope] without asking again. */
    data class DeletionFailed(
        override val id: Long,
        val taskId: TaskId,
        val title: String,
        val scope: ChangeScope = ChangeScope.THIS_OCCURRENCE,
    ) : PlannerMessage

    /** Action: Show, which selects [week], expands [category] there and reveals [taskId]. */
    data class SavedToWeek(override val id: Long, val week: WeekStart, val taskId: TaskId, val category: CategoryId) :
        PlannerMessage

    /**
     * "Saved to {categoryName}." (AC-CS42): a save into a collapsed category on the viewed week, which stays collapsed.
     * Action: Show, which expands [category] (a stored choice) and reveals [taskId].
     */
    data class SavedToCategory(
        override val id: Long,
        val week: WeekStart,
        val taskId: TaskId,
        val category: CategoryId,
        val categoryName: String,
    ) : PlannerMessage

    /** "Couldn't save this setting." A Show completed or collapse write failed and was reverted. No action. */
    data class SettingNotSaved(override val id: Long) : PlannerMessage

    /** "Backup restored": once after a relaunch finished a restore's reminder update (v2 section 5, owner answer Q3). */
    data class BackupRestored(override val id: Long) : PlannerMessage

    /** "Saved to Backlog." Action: Show, which opens the Backlog. */
    data class SavedToInbox(override val id: Long, val taskId: TaskId) : PlannerMessage

    /** "Task created": a new task for a goal was saved, and the goal shows again with it (D-228). */
    data class TaskCreated(override val id: Long) : PlannerMessage

    /** "Moved N tasks to {range}"; with [count] 0 every task was gone. Action (only when [count] > 0): Show [week]. */
    data class MovedTasks(override val id: Long, val count: Int, val week: WeekStart) : PlannerMessage

    /** A move failed. Action: Retry, which moves [taskIds] to [week] again with the same [deadlines] choices. */
    data class MoveFailed(
        override val id: Long,
        val taskIds: Set<TaskId>,
        val week: WeekStart,
        val deadlines: Map<TaskId, DeadlineChoice> = emptyMap(),
    ) : PlannerMessage

    /** "Couldn't update “{title}”." for a failed immediate tick. Action: Retry, which sets [checked] again. */
    data class ChecklistTickFailed(
        override val id: Long,
        val itemId: ChecklistItemId,
        val title: String,
        val checked: Boolean,
    ) : PlannerMessage

    /** A reminder's task could not be opened because it no longer exists. */
    data class OpenedTaskMissing(override val id: Long) : PlannerMessage

    /**
     * Reading a task to open failed. Action: Retry, which tries to open [taskId] again: from a reminder, or over the
     * current screen when [inPlace] (a list item's linked task).
     */
    data class OpenTaskFailed(override val id: Long, val taskId: TaskId, val inPlace: Boolean = false) : PlannerMessage
}

/** The most digits the "After N" field keeps: every such number fits in a Long (F001 F1, agent default). */
internal const val MAX_COUNT_DIGITS = 18

/**
 * The "After N" field's new text for a typed or pasted [text], or null when the edit is refused as a whole and the field
 * keeps its previous text (F001 F1, D028 and D031, agent default pending owner review). Only leading and trailing
 * whitespace is trimmed; the rest is accepted when it is:
 * - empty;
 * - only digits, kept as typed ("0005" is the number 5);
 * - digits grouped in threes after a first group of one to three digits that starts with 1-9, separated throughout by
 *   one kind of separator: `,`, `.`, or exactly one whitespace character (a space, a no-break space) between groups.
 *   The separators are dropped: " 1,000 ", "1.000", "1 000" and "12 345 678" give "1000", "1000", "1000" and
 *   "12345678". A grouped value is therefore always 1000 or more, so Save refuses it and no in-range count comes from
 *   a grouped form.
 *
 * Anything else is refused, so a value never changes silently: a sign ("-5", "+5"), a decimal ("0.5", "1.5", "1,5"),
 * a zero first group ("0.500", "0,005", "0 500"), inner spaces that are not thousands ("1 5", "12 34", "1  000"), a
 * short group ("1,00"), mixed separators ("1.000,000"), letters, a lone separator, and more than [MAX_COUNT_DIGITS]
 * digits.
 */
internal fun acceptedRepeatCountText(text: String): String? {
    val trimmed = text.trim()
    val digits = if (trimmed.all { it in '0'..'9' }) trimmed else groupedCountDigits(trimmed) ?: return null
    return digits.takeIf { it.length <= MAX_COUNT_DIGITS }
}

/** The digits of [text] grouped in threes as [acceptedRepeatCountText] allows, or null when it is not such a number. */
private fun groupedCountDigits(text: String): String? {
    if (text.isEmpty() || text[0] !in '1'..'9') return null
    val firstSeparator = text.indexOfFirst { it !in '0'..'9' }
    if (firstSeparator !in 1..3) return null
    val kind = text[firstSeparator]
    val isSeparator: (Char) -> Boolean = when {
        kind == ',' || kind == '.' -> { c -> c == kind }
        kind.isWhitespace() -> { c -> c.isWhitespace() }
        else -> return null
    }
    var at = firstSeparator
    while (at < text.length) {
        if (!isSeparator(text[at]) || at + 4 > text.length) return null
        if ((at + 1..at + 3).any { text[it] !in '0'..'9' }) return null
        at += 4
    }
    return text.filter { it in '0'..'9' }
}

/**
 * The draft's "After N" count for the typed [count]: 0 while empty and [Int.MAX_VALUE] beyond an Int. Both are outside
 * 1..999, so a count that does not fit is refused, never wrapped or clamped into a valid one.
 */
internal fun repeatCountForDraft(count: Long?): Int = when {
    count == null -> 0
    count > Int.MAX_VALUE -> Int.MAX_VALUE
    else -> count.toInt()
}
