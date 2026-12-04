package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput

/** Everything the weekly planner shows. Invariant: `content.week == selectedWeek`. */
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

/** The task the weekly list's delete dialog asks about. */
data class DeleteConfirmation(val taskId: TaskId, val title: String)

/** A one-shot request to scroll [taskId]'s row fully into view (U-04). [id] is unique per request. */
data class RevealRequest(val id: Long, val taskId: TaskId)

/** A one-shot request to bring [field] into view and focus it. Every failed save issues a new [id]. */
data class FieldFocusRequest(val id: Long, val field: TaskInputField)

/** The editor's values. A new task always starts with a category (category-first creation, D-27, superseding D-24). */
data class EditorFields(val title: String, val category: Category, val notes: String, val week: WeekStart)

sealed interface EditorTarget {
    data object New : EditorTarget
    data class Existing(val id: TaskId) : EditorTarget
}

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

    /** Action: Retry, which deletes again without asking again. */
    data class DeletionFailed(override val id: Long, val taskId: TaskId, val title: String) : PlannerMessage

    /** Action: Show, which selects [week], expands [category] there and reveals [taskId]. */
    data class SavedToWeek(override val id: Long, val week: WeekStart, val taskId: TaskId, val category: Category) :
        PlannerMessage
}
