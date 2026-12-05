package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput
import kotlinx.datetime.LocalDate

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
) {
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
 * [dueDate] and [week] are independent; a non-null [repeat] needs a [dueDate].
 */
data class EditorFields(
    val title: String,
    val category: Category,
    val notes: String,
    val week: WeekStart,
    val dueDate: LocalDate? = null,
    val repeat: RepeatRule? = null,
)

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
) {
    val hasUnsavedChanges: Boolean get() = fields != initial

    /** Only a stored task can be deleted. */
    val canDelete: Boolean get() = target is EditorTarget.Existing

    /**
     * Empty until [showValidation]; then the shared validation of the current [fields], or [rejectedErrors] when the
     * local check finds nothing, so an unpredicted repository rejection is still shown beside its fields.
     */
    val errors: List<TaskInputError>
        get() {
            if (!showValidation) return emptyList()
            val local = when (val result = validateTaskInput(fields.title, fields.category.id, fields.notes)) {
                is TaskInputValidationResult.Invalid -> result.errors
                is TaskInputValidationResult.Valid -> emptyList()
            }
            return local.ifEmpty { rejectedErrors }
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
}
