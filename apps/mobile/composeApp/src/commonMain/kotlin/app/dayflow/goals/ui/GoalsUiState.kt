package app.dayflow.goals.ui

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalInputField
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.goals.GoalValidation
import app.dayflow.goals.validateGoalDraft
import app.dayflow.task.EditorConflict
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import kotlinx.datetime.LocalDate

/**
 * Everything the Goals screen shows (V2 section 4): the goal list, the open goal's details, the full-screen goal editor
 * in their place while [form] is set (post-v2 smoke fixes), and the modal delete confirmation, discard question or link
 * sheet over them.
 */
data class GoalsUiState(
    val goals: GoalListState = GoalListState.Loading,
    /** The goal whose details show; null while the list shows. */
    val openGoalId: GoalId? = null,
    val detail: GoalDetailState = GoalDetailState.Loading,
    /** The full-screen Create goal or Edit goal editor; null while hidden. */
    val form: GoalFormState? = null,
    /** The saved goal the delete confirmation asks about, by its stored id and name; null while hidden. */
    val deleteConfirmation: GoalDeleteConfirmation? = null,
    /** The "Link a task" sheet; null while hidden. */
    val picker: GoalPickerState? = null,
    /** Tasks whose link or unlink waits for storage; their actions are off meanwhile. */
    val pendingLinks: Set<TaskId> = emptySet(),
    /** A delete waits for storage; the delete dialog is read-only meanwhile. */
    val isDeleting: Boolean = false,
    /** A new status of the open outcome waits for storage; its buttons are off meanwhile. */
    val isStatusPending: Boolean = false,
    /** A one-shot snackbar message, cleared by its id. */
    val message: GoalsMessage? = null,
    /**
     * The editor closed (Cancel, Back or Discard without saving; a save; a delete): focus goes to the list's New goal or
     * the details' Edit goal, whichever shows. Cleared once handled ([GoalsViewModel.formOpenerFocused]).
     */
    val focusFormOpener: Boolean = false,
) {
    /** The open goal once it has loaded. */
    val openGoal: Goal? get() = (detail as? GoalDetailState.Loaded)?.detail?.summary?.goal

    /** The tasks the form would leave on its outcome, unfinished first: the stored ones with what was linked and unlinked in it. */
    val formTasks: List<Task>
        get() {
            val form = form ?: return emptyList()
            val stored = (detail as? GoalDetailState.Loaded)?.detail?.takeIf { it.summary.goal.id == form.goalId }?.linkedTasks.orEmpty()
            val kept = stored.filter { it.id !in form.unlinked }
            return (kept + form.linked.filter { added -> kept.none { it.id == added.id } }).sortedWith(TaskInboxOrder)
        }
}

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
 * hidden until the first Save ([showValidation]); [failed] means storage threw and Save offers to try again. Tasks are
 * linked and unlinked in the form of an outcome only, and stored with it ([links]).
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
    /** The values the form opened with: empty for New goal, the stored ones for Edit goal. */
    val initial: GoalDraft = GoalDraft(name = "", kind = GoalKind.NUMERIC, targetText = ""),
    /** "Discard changes?" shows over the form. */
    val confirmingDiscard: Boolean = false,
    /** A one-shot focus move inside the form; cleared once handled ([GoalsViewModel.formFocusHandled]). */
    val focus: GoalFormFocus? = null,
    /** The goal the form opened with; null for New goal. */
    val baseline: Goal? = null,
    /** The question about units another device changed too; kept while closed, so its answers come back. */
    val conflict: GoalConflict? = null,
    /** What an outcome has instead of a target. */
    val description: String = "",
    val plan: String = "",
    val startDate: LocalDate? = null,
    val targetDate: LocalDate? = null,
    val status: GoalStatus = GoalStatus.ACTIVE,
    /** The tasks linked in this form, as they were then. */
    val linked: List<Task> = emptyList(),
    /** The goal's tasks that were unlinked in this form. */
    val unlinked: Set<TaskId> = emptySet(),
    /** The date whose calendar shows; null while none does. */
    val picking: GoalDateField? = null,
    /** The edited goal was deleted elsewhere, with the form open or only kept; Create stores its text as a new goal. */
    val isFromDeletedGoal: Boolean = false,
) {
    /** What Save does to the goal's tasks. */
    val links: GoalLinkChanges
        get() = if (kind != GoalKind.OUTCOME) GoalLinkChanges.NONE else GoalLinkChanges(linked.mapTo(linkedSetOf()) { it.id }, unlinked)

    /** Whether [task] is on this goal as far as the form knows. */
    fun isLinked(task: Task): Boolean =
        linked.any { it.id == task.id } || (goalId != null && task.goalId == goalId && task.id !in unlinked)

    fun dateOf(field: GoalDateField): LocalDate? = if (field == GoalDateField.START) startDate else targetDate

    fun toDraft(): GoalDraft = GoalDraft(name, kind, targetText, unit, currentText, description, plan, startDate, targetDate, status)

    /**
     * Whether any value of the form differs, as exact strings, from [initial] (the way the
     * task editor compares its draft). A value changed and then put back, or the type switched and switched back, is
     * unchanged, so closing does not ask.
     */
    val isChanged: Boolean get() = toDraft() != initial || !links.isEmpty

    /** Empty until [showValidation]; then the shared validation of the typed values, or a repository rejection. */
    val errors: List<GoalInputError>
        get() {
            if (!showValidation) return emptyList()
            val local = (validateGoalDraft(toDraft()) as? GoalValidation.Invalid)?.errors.orEmpty()
            return local.ifEmpty { rejectedErrors }
        }

    fun errorFor(field: GoalInputField): GoalInputError? = errors.firstOrNull { it.field == field }
}

/** The goal form's conflict question with both sides, for showing their values. */
data class GoalConflict(val question: EditorConflict, val mine: Goal, val stored: Goal)

/** Where focus moves inside the goal form: Name after Keep editing, Save after a failed save, the first error after a refused one. */
enum class GoalFormFocus { NAME, SAVE, ERROR }

/** An outcome's two dates. */
enum class GoalDateField { START, TARGET }

data class GoalDeleteConfirmation(val goalId: GoalId, val name: String)

/**
 * The open "Link a task" sheet for goal [goalId] (D-113). Its search lives in a second, independent
 * [app.dayflow.planner.TaskSearchViewModel] owned by the root; this holds only what the goal decides.
 * [replaceConfirmation] is the tapped task that is linked to another goal while "Move … to …?" asks; null while hidden.
 * [notice] is a link outcome shown inside the sheet (G2): [GoalsMessage.WriteFailed] with Retry, or
 * [GoalsMessage.LinkTargetMissing]; null while none. Only the latest shows. [inForm]: the goal editor opened it, so a choice
 * changes only the form, whose Save stores it.
 */
data class GoalPickerState(
    val goalId: GoalId,
    val replaceConfirmation: Task? = null,
    val notice: GoalsMessage? = null,
    val inForm: Boolean = false,
)

/** What a [GoalsMessage.WriteFailed] Retry repeats. */
sealed interface GoalWrite {
    data class Delete(val goalId: GoalId, val name: String) : GoalWrite

    data class Status(val goalId: GoalId, val name: String, val status: GoalStatus) : GoalWrite

    /**
     * Links [taskId] to [goalId]. [expectedGoal] is the goal the task was on when the user decided (null for a task
     * with no goal; the other goal after "Move"), so a Retry repeats the write only while that is still so. [goalName]
     * is the goal's name when the user decided (null while not loaded), for naming it after the goal is gone.
     */
    data class Link(
        val goalId: GoalId,
        val taskId: TaskId,
        val title: String,
        val expectedGoal: GoalId? = null,
        val goalName: String? = null,
    ) : GoalWrite

    /** Unlinks [taskId] from [goalId] (the goal whose details offered Unlink), so a Retry can check it is still there. */
    data class Unlink(val taskId: TaskId, val title: String, val goalId: GoalId? = null) : GoalWrite
}

/** A snackbar message. [id] is unique per message. */
sealed interface GoalsMessage {
    val id: Long

    /**
     * A write threw. Action: Retry, which runs [write] again, unless [retryable] is false: an unlink whose goal's details
     * are no longer open, where a Retry could not re-check the task and would do nothing (N1).
     */
    data class WriteFailed(override val id: Long, val write: GoalWrite, val retryable: Boolean = true) : GoalsMessage

    /** "Goal deleted." after a confirmed delete. */
    data class GoalDeleted(override val id: Long) : GoalsMessage

    /** The open outcome was marked as achieved, paused, resumed or reopened. */
    data class StatusChanged(override val id: Long, val status: GoalStatus) : GoalsMessage

    /**
     * A link to [goalId] failed while another goal's link sheet is open (a slow write that failed after the user moved
     * on, m-1): shown in that sheet naming the goal, "Couldn't link “{title}” to {goalName}.", with Dismiss only, as
     * neither a Retry nor a search there could repeat it.
     */
    data class LinkFailedElsewhere(
        override val id: Long,
        val taskId: TaskId,
        val title: String,
        val goalId: GoalId,
        val goalName: String?,
    ) : GoalsMessage

    /** A link target vanished meanwhile ([taskId], or the goal, was deleted); nothing changed. */
    data class LinkTargetMissing(override val id: Long, val taskId: TaskId? = null) : GoalsMessage
}

/**
 * Whether the sheet's notice offers Retry for [current], the task as the sheet's live results show it now (null when
 * it is not among them): only a failed write that Retry can act on (N1). A link must be this sheet's goal's and the task
 * not already on it; an unlink must still find the task on the goal it was unlinked from.
 */
fun GoalPickerState.noticeRetryable(current: Task?): Boolean {
    val failed = notice as? GoalsMessage.WriteFailed ?: return false
    if (current == null || !failed.concerns(current.id)) return false
    return when (val write = failed.write) {
        is GoalWrite.Link -> write.goalId == goalId && current.goalId != goalId
        is GoalWrite.Unlink -> write.goalId != null && current.goalId == write.goalId
        is GoalWrite.Delete, is GoalWrite.Status -> false
    }
}

/** Whether [message] is about task [taskId]: a failed link or unlink of it, or its link target gone. */
fun GoalsMessage.concerns(taskId: TaskId): Boolean = when (this) {
    is GoalsMessage.WriteFailed -> when (val write = write) {
        is GoalWrite.Link -> write.taskId == taskId
        is GoalWrite.Unlink -> write.taskId == taskId
        is GoalWrite.Delete, is GoalWrite.Status -> false
    }
    is GoalsMessage.LinkTargetMissing -> this.taskId == taskId
    is GoalsMessage.LinkFailedElsewhere -> this.taskId == taskId
    is GoalsMessage.GoalDeleted, is GoalsMessage.StatusChanged -> false
}
