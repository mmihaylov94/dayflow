package app.dayflow.planner

import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.TemplateItem
import app.dayflow.reminder.NotificationAccess
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.WeekStart
import app.dayflow.task.contains
import app.dayflow.task.validateTaskDraft
import app.dayflow.task.validateTaskInput
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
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
    /**
     * Expansion choices the user made with a category header's toggle, per week, for the ViewModel's lifetime (A-01).
     * A category without an entry follows the default rule; see [isExpanded].
     */
    val expansionChoices: Map<WeekStart, Map<Category, Boolean>>,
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
    /** The due overview of unfinished tasks due through [today], whatever their week; shown only on the current week. */
    val dueOverview: DueOverviewState = DueOverviewState.Hidden,
    /**
     * Whether "Due today" lists every task ("Show all"); reset to collapsed when the date changes and when an applied
     * due list has [DUE_TODAY_PREVIEW] or fewer tasks due today.
     */
    val isDueTodayExpanded: Boolean = false,
    /** Whether the "Overdue" section is open; it starts collapsed and is reset when the date changes. */
    val isOverdueExpanded: Boolean = false,
    /**
     * The screen under the editor: the Weekly, Inbox or Profile tab, or the review, the history or Lists opened from the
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
     * The last of Weekly and Inbox that showed ([PlannerTab.Week] or [PlannerTab.Inbox], never Profile): Back from the
     * Profile page returns there.
     */
    val listTab: PlannerTab = PlannerTab.Week,
    /** The Weekly header's week picker; null while hidden. */
    val weekPicker: WeekPickerState? = null,
    /** The Inbox (tasks with no week, finished or not, in Inbox order); observed for the ViewModel's lifetime. */
    val inbox: TaskListState = TaskListState.Loading,
    /** Whether the Inbox's "Completed (N)" section is open; it starts collapsed. */
    val isInboxCompletedExpanded: Boolean = false,
    /** Unfinished tasks in weeks before [currentWeek] (never the Inbox), oldest week first; observed throughout. */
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
    /** Every Checklist template, for the editor's template dropdown; observed for the ViewModel's lifetime. */
    val checklistTemplates: List<ChecklistTemplate> = emptyList(),
) {
    /** Whether [task]'s row shows the small bell: an unfinished task whose reminder is after [reminderNow]. */
    fun showsReminderBell(task: Task): Boolean = task.hasUpcomingReminder(reminderNow)

    /** Whether [id] has a completion or delete in flight; its checkbox and swipes are off meanwhile. */
    fun isTaskPending(id: TaskId): Boolean = id in pendingCompletion || id in pendingDeletion

    /** The choice recorded for [category] in the selected week, or null when it follows the default rule. */
    fun recordedExpansion(category: Category): Boolean? = expansionChoices[selectedWeek]?.get(category)

    /** Whether [category]'s tasks are shown in the selected week (U-06): the recorded choice, else "has tasks". */
    fun isExpanded(category: Category): Boolean {
        val group = (content as? WeekContent.Loaded)?.groups?.firstOrNull { it.category == category }
        return recordedExpansion(category) ?: (group?.tasks?.isNotEmpty() == true)
    }
}

/**
 * The screens the planner shows under the editor. [Week], [Inbox] and [Profile] are the bottom bar's tabs; [Review],
 * [History] and [Lists] open from the Profile page and Back returns to it (prototype `closePage`). [Lists] is drawn from
 * the lists ViewModel's own state; the planner only records that it shows.
 */
enum class PlannerDestination { Week, Inbox, Profile, Review, History, Lists }

/** The bottom bar's tabs, in bar order: Inbox, Weekly, Profile (AC-TF9). Weekly is home. */
enum class PlannerTab(val destination: PlannerDestination) {
    Inbox(PlannerDestination.Inbox),
    Week(PlannerDestination.Week),
    Profile(PlannerDestination.Profile),
}

/** The tab [this] destination belongs to: its own, or Profile for the screens opened from the Profile page. */
val PlannerDestination.tab: PlannerTab
    get() = when (this) {
        PlannerDestination.Week -> PlannerTab.Week
        PlannerDestination.Inbox -> PlannerTab.Inbox
        PlannerDestination.Profile, PlannerDestination.Review, PlannerDestination.History, PlannerDestination.Lists ->
            PlannerTab.Profile
    }

/** What the week picker's confirm button does; it also names the button ([PlannerText.SHOW_WEEK] or "Use week"). */
enum class WeekPickerPurpose {
    /** From the Weekly header: Show week navigates the planner to the chosen week. */
    Browse,
}

/**
 * The open week picker (AC-TF5, AC-TF6): [selected] is the chosen week, [month] the month whose Monday-first grid shows.
 * It opens on the viewed week and its month; the month arrows change only [month]; a row, This week or Next week change
 * [selected] (This week and Next week also show that week's month). Cancel or Back closes it and keeps the original
 * week; only the confirm button acts on [selected].
 */
data class WeekPickerState(val purpose: WeekPickerPurpose, val selected: WeekStart, val month: YearMonth)

/** A list observed outside the selected week: the Inbox or the review. */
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
 * The open week chooser: moving [taskIds] (an Inbox task's Schedule, or the review's selection) to [week], which starts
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
 * offers Choose date, Clear deadline and Cancel; a bulk move (U-3) offers the same weekday, Clear deadlines and Cancel.
 */
data class MoveConflict(val tasks: List<Task>, val isBulk: Boolean) {
    /** Clear is offered only when no conflicting task belongs to a series (an occurrence needs a date). */
    val canClear: Boolean get() = tasks.none { it.occurrence != null }

    /** Whether the dialog adds "Reminders move with their deadlines." */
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

data class CategoryGroup(val category: Category, val tasks: List<Task>)

/** The due overview's data, independent of the selected week. */
sealed interface DueOverviewState {
    /** Not loaded yet for the current [WeeklyPlannerUiState.today]; nothing is shown. */
    data object Hidden : DueOverviewState

    /** Unfinished tasks due today and overdue, each in due order (dueDate, createdAt, id). */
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
 * A non-null [repeat] needs a [dueDate] and a [week]; a [dueDate] must fall inside a non-null [week] (section 9, except a
 * grandfathered stored mismatch). A null [week] is the Inbox ("No week").
 *
 * The Notes slot holds both modes' content in the draft (U-2); only [contentMode] is stored. The checklist Save stores is
 * [willAttach]: [checklist] (an existing task's items, renamed or removed in the draft, and items added from its
 * template), then [template]'s selected items, then [oneOffItems]. Item ids are generated once, so a retried save never
 * duplicates items.
 */
data class EditorFields(
    val title: String,
    val category: Category,
    val notes: String,
    val week: WeekStart?,
    val dueDate: LocalDate? = null,
    val repeat: RepeatRule? = null,
    val reminderAt: LocalDateTime? = null,
    val contentMode: TaskContentMode = TaskContentMode.NOTES,
    val checklist: List<ChecklistDraftItem> = emptyList(),
    val template: TemplateDraft? = null,
    val oneOffItems: List<ChecklistDraftItem> = emptyList(),
) {
    /** The checklist Save stores, in order. */
    val willAttach: List<ChecklistDraftItem>
        get() = checklist + template?.selectedItems.orEmpty() + oneOffItems
}

/** The template chosen in the editor's dropdown and its items, each preselected, with ids generated on choosing it. */
data class TemplateDraft(val listId: ListId, val name: String, val choices: List<TemplateChoice>) {
    val selectedItems: List<ChecklistDraftItem> get() = choices.filter { it.isSelected }.map { it.item }
}

/** One item of a [TemplateDraft]: the draft item it attaches and whether it is selected. */
data class TemplateChoice(val item: ChecklistDraftItem, val isSelected: Boolean = true)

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
    /** The due date (Pick date). */
    data object Due : DatePickerPurpose

    /** The first due date a repeat needs; picking a date sets it and [rule], cancelling leaves Repeat unchanged. */
    data class RepeatStart(val rule: RepeatRule) : DatePickerPurpose

    /** The reminder's date; picking one opens the time picker, cancelling leaves the reminder unchanged. */
    data object Reminder : DatePickerPurpose
}

/** Why the editor's reminder cannot be saved. */
enum class ReminderError {
    /** A new or changed reminder is not in the future. */
    PAST,

    /** The save takes a repeating series' reminder template, and the reminder is more than 6 days from the due date. */
    OUTSIDE_WINDOW,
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
    /** Whether the inline previous/next week buttons are showing (U-03). Not an unsaved change. */
    val isWeekControlsOpen: Boolean,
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
    /** The reminder date picked in the date picker while its time picker shows; null while none shows. */
    val reminderTimeDate: LocalDate? = null,
    /** The reminder's inline error; set by Save and by picking a reminder time, cleared when it no longer applies. */
    val reminderError: ReminderError? = null,
    /** Whether the reminder the editor opened with had already passed; shown with "(passed)" while unchanged. */
    val initialReminderPassed: Boolean = false,
    /** The stored checklist of an existing task, observed live while the editor shows; its ticks are written at once. */
    val storedChecklist: TaskChecklist? = null,
    /** False until an existing task's stored checklist has loaded into the draft; checklist edits wait for it. */
    val isChecklistLoaded: Boolean = true,
    /** Items whose immediate tick waits for storage; their checkboxes are off meanwhile. */
    val pendingTicks: Set<ChecklistItemId> = emptySet(),
    /** The "Add item for this task" field's text, kept when it is rejected. */
    val newItemText: String = "",
    /** The "Add item for this task" field's rejection (blank or too long); cleared when the text changes. */
    val newItemError: TaskInputError? = null,
    /** The open U-2 question; null while none shows. */
    val contentRemovalPrompt: ContentRemovalPrompt? = null,
    /** The stored checklist could not be read; Save waits and the section offers Try again. */
    val checklistLoadFailed: Boolean = false,
    /**
     * The ID generated when a new-task editor opened, passed to every create attempt of this editor (so a retried save
     * reuses it); null for an existing task.
     */
    val newTaskId: TaskId? = null,
) {
    /**
     * The template an existing checklist task's items came from (its first item with a source list), for the
     * "From “{template}”" line; null when there is none or it no longer exists (section 8, 14b).
     */
    fun sourceTemplate(templates: List<ChecklistTemplate>): ChecklistTemplate? {
        val id = storedChecklist?.items?.firstNotNullOfOrNull { it.sourceListId } ?: return null
        return templates.firstOrNull { it.listId.value == id }
    }

    /** [sourceTemplate]'s items not yet attached in the draft (no item has them as source), for "Add from template". */
    fun templateItemsToAdd(templates: List<ChecklistTemplate>): List<TemplateItem> {
        val template = sourceTemplate(templates) ?: return emptyList()
        val attached = fields.willAttach.mapNotNullTo(mutableSetOf()) { it.sourceItemId }
        return template.items.filter { it.id.value !in attached }
    }

    /** Typed but not yet added item text counts as an unsaved change; ticks never do (they are stored at once). */
    val hasUnsavedChanges: Boolean get() = fields != initial || newItemText.isNotBlank()

    /** Whether [id] is a stored item of the task (not one added in this draft), so it can be ticked now. */
    fun isStoredItem(id: ChecklistItemId): Boolean = storedChecklist?.items?.any { it.id == id } == true

    /** Whether the stored item [id] is ticked; draft-only items are never ticked. */
    fun isItemChecked(id: ChecklistItemId): Boolean =
        storedChecklist?.items?.firstOrNull { it.id == id }?.isChecked == true

    /** The draft as Save sends it: only the selected mode's content (U-2). */
    fun toDraft(): TaskDraft {
        val isChecklist = fields.contentMode == TaskContentMode.CHECKLIST
        return TaskDraft(
            title = fields.title,
            categoryId = fields.category.id,
            notes = if (isChecklist) null else fields.notes,
            weekStart = fields.week,
            dueDate = fields.dueDate,
            repeat = fields.repeat?.let { RepeatSchedule(it) },
            reminderAt = fields.reminderAt,
            contentMode = fields.contentMode,
            checklist = if (isChecklist) fields.willAttach else emptyList(),
        )
    }

    /**
     * The deadline outside its week, shown under Due date whenever there is one; null when the deadline fits (or there is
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
            val items = fields.willAttach
            return items.isNotEmpty() && items.all { isItemChecked(it.id) }
        }

    /** I5: a completed existing task whose draft adds at least one item says that Save reopens it. */
    val showsReopenNotice: Boolean
        get() {
            val stored = task ?: return false
            if (!stored.isCompleted || fields.contentMode != TaskContentMode.CHECKLIST) return false
            return fields.willAttach.any { !isStoredItem(it.id) }
        }

    /**
     * Whether "Move to Inbox" is offered: the task has a week, no repeat is set and the task was never part of a series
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
            return local.ifEmpty { rejectedErrors }
        }

    /**
     * The shared checks of the draft Save would send: [validateTaskInput] (notes only in Notes mode), then
     * [validateTaskDraft] (checklist item titles, the week-bounded deadline with grandfathering).
     */
    fun localErrors(): List<TaskInputError> {
        val draft = toDraft()
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> result.errors
            is TaskInputValidationResult.Valid -> emptyList()
        }
        return input + validateTaskDraft(draft, task)
    }

    /** The error of the checklist item at [index] of [EditorFields.willAttach], or null. */
    fun checklistItemError(index: Int): TaskInputError? = errors.firstOrNull {
        (it is TaskInputError.ChecklistItemBlank && it.index == index) ||
            (it is TaskInputError.ChecklistItemTooLong && it.index == index)
    }

    fun errorFor(field: TaskInputField): TaskInputError? = errors.firstOrNull { it.field == field }
}

/** A snackbar message. [id] is unique per message, so identical failures are still reported separately. */
sealed interface PlannerMessage {
    val id: Long

    /** Action: Retry. */
    data class CompletionFailed(override val id: Long, val taskId: TaskId, val title: String, val completed: Boolean) :
        PlannerMessage

    data class TaskMissing(override val id: Long, val title: String) : PlannerMessage

    /** Action: Retry, which deletes again with the same [scope] without asking again. */
    data class DeletionFailed(
        override val id: Long,
        val taskId: TaskId,
        val title: String,
        val scope: ChangeScope = ChangeScope.THIS_OCCURRENCE,
    ) : PlannerMessage

    /** Action: Show, which selects [week], expands [category] there and reveals [taskId]. */
    data class SavedToWeek(override val id: Long, val week: WeekStart, val taskId: TaskId, val category: Category) :
        PlannerMessage

    /** "Saved to Inbox." Action: Show, which opens the Inbox. */
    data class SavedToInbox(override val id: Long, val taskId: TaskId) : PlannerMessage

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
