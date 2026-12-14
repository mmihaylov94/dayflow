package app.dayflow.goals.ui

import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalInputField
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalSummary
import app.dayflow.goals.GoalValidation
import app.dayflow.goals.validateGoalDraft
import app.dayflow.task.Task
import app.dayflow.task.TaskId

/**
 * Everything the Goals screen shows (V2 section 4): the goal list, the open goal's details, and at most one of the goal
 * form, the delete confirmation and the link sheet over it.
 */
data class GoalsUiState(
    val goals: GoalListState = GoalListState.Loading,
    /** The goal whose details show; null while the list shows. */
    val openGoalId: GoalId? = null,
    val detail: GoalDetailState = GoalDetailState.Loading,
    /** The New goal or Edit goal form; null while hidden. */
    val form: GoalFormState? = null,
    /** The goal the delete confirmation asks about; null while hidden. */
    val deleteConfirmation: GoalDeleteConfirmation? = null,
    /** The "Link a task" sheet; null while hidden. */
    val picker: GoalPickerState? = null,
    /** Tasks whose link or unlink waits for storage; their actions are off meanwhile. */
    val pendingLinks: Set<TaskId> = emptySet(),
    /** A delete waits for storage; the delete dialog is read-only meanwhile. */
    val isDeleting: Boolean = false,
    /** A one-shot snackbar message, cleared by its id. */
    val message: GoalsMessage? = null,
)

sealed interface GoalListState {
    data object Loading : GoalListState

    data class Loaded(val goals: List<GoalSummary>) : GoalListState

    /** The query failed; the screen offers Try again. */
    data object Failed : GoalListState
}

sealed interface GoalDetailState {
    data object Loading : GoalDetailState

    data class Loaded(val detail: GoalDetail) : GoalDetailState

    /** The goal no longer exists (deleted elsewhere). */
    data object Missing : GoalDetailState

    data object Failed : GoalDetailState
}

/**
 * The goal form's values as typed. [goalId] is the edited goal (null for New goal); [newGoalId] is generated once when a
 * New goal form opens and reused by every Save attempt, so a retried create never duplicates the goal. Errors stay
 * hidden until the first Save ([showValidation]); [failed] means storage threw and Save offers to try again.
 */
data class GoalFormState(
    val goalId: GoalId?,
    val newGoalId: GoalId,
    val name: String = "",
    val kind: GoalKind = GoalKind.NUMERIC,
    val targetText: String = "",
    val unit: String = "",
    val currentText: String = "",
    val showValidation: Boolean = false,
    val rejectedErrors: List<GoalInputError> = emptyList(),
    val isSaving: Boolean = false,
    val failed: Boolean = false,
) {
    fun toDraft(): GoalDraft = GoalDraft(name, kind, targetText, unit, currentText)

    /** Empty until [showValidation]; then the shared validation of the typed values, or a repository rejection. */
    val errors: List<GoalInputError>
        get() {
            if (!showValidation) return emptyList()
            val local = (validateGoalDraft(toDraft()) as? GoalValidation.Invalid)?.errors.orEmpty()
            return local.ifEmpty { rejectedErrors }
        }

    fun errorFor(field: GoalInputField): GoalInputError? = errors.firstOrNull { it.field == field }
}

data class GoalDeleteConfirmation(val goalId: GoalId, val name: String)

/**
 * The open "Link a task" sheet for goal [goalId] (D-113). Its search lives in a second, independent
 * [app.dayflow.planner.TaskSearchViewModel] owned by the root; this holds only what the goal decides.
 * [replaceConfirmation] is the tapped task that is linked to another goal while "Move … to …?" asks; null while hidden.
 */
data class GoalPickerState(val goalId: GoalId, val replaceConfirmation: Task? = null)

/** What a [GoalsMessage.WriteFailed] Retry repeats. */
sealed interface GoalWrite {
    data class Delete(val goalId: GoalId, val name: String) : GoalWrite

    data class Link(val goalId: GoalId, val taskId: TaskId, val title: String) : GoalWrite

    data class Unlink(val taskId: TaskId, val title: String) : GoalWrite
}

/** A snackbar message. [id] is unique per message. */
sealed interface GoalsMessage {
    val id: Long

    /** A write threw. Action: Retry, which runs [write] again. */
    data class WriteFailed(override val id: Long, val write: GoalWrite) : GoalsMessage

    /** "Goal deleted." after a confirmed delete. */
    data class GoalDeleted(override val id: Long) : GoalsMessage

    /** A link target vanished meanwhile (the task or goal was deleted); nothing changed. */
    data class LinkTargetMissing(override val id: Long) : GoalsMessage
}
