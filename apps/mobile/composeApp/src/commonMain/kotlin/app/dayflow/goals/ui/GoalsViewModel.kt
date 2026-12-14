package app.dayflow.goals.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.data.GoalOperations
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanged
import app.dayflow.goals.GoalLinkGoalMissing
import app.dayflow.goals.GoalLinkResult
import app.dayflow.goals.GoalLinkTaskMissing
import app.dayflow.goals.GoalLinkUnchanged
import app.dayflow.goals.GoalNotFound
import app.dayflow.goals.GoalRejected
import app.dayflow.goals.GoalSaved
import app.dayflow.goals.GoalUnchanged
import app.dayflow.goals.GoalValidation
import app.dayflow.goals.validateGoalDraft
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Screen state and actions of Goals (V2 section 4), opened from Profile → Goals. State is one immutable [GoalsUiState]
 * in Compose snapshot state, written on the ViewModel's (main) dispatcher.
 *
 * Every write goes to [goals] and nothing is shown before storage answers: goals, counts and linked tasks change only
 * through the observations. The goal list is observed for the ViewModel's lifetime; the open goal while its details
 * show. The link sheet's search is not here: the root owns a second [app.dayflow.planner.TaskSearchViewModel] for it
 * (D-113); this decides only what a tapped row does ([requestLink]).
 * Writes are guarded against duplicate taps; a storage failure keeps the form open with Try again, or posts
 * [GoalsMessage.WriteFailed] whose Retry runs the write again. Tests pass their own [coroutineScope].
 */
class GoalsViewModel(
    private val goals: GoalOperations,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(coroutineScope) {

    var uiState: GoalsUiState by mutableStateOf(GoalsUiState())
        private set

    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var lastMessageId = 0L

    init {
        observeGoals()
    }

    /** Try again after the goal list failed to load. */
    fun retryGoals() {
        if (uiState.goals == GoalListState.Failed) observeGoals()
    }

    // Navigation

    /** A goal card: shows that goal's details, observed until they close. */
    fun openGoal(id: GoalId) {
        uiState = uiState.copy(openGoalId = id, detail = GoalDetailState.Loading, picker = null)
        observeDetail(id)
    }

    /** Try again after the open goal failed to load. */
    fun retryDetail() {
        val id = uiState.openGoalId ?: return
        if (uiState.detail == GoalDetailState.Failed) openGoal(id)
    }

    /**
     * Back inside Goals: closes the move confirmation, the link sheet, the delete confirmation or the form first, then the
     * details. Returns false when nothing was open, so the caller leaves Goals (to the Profile page).
     */
    fun back(): Boolean {
        val state = uiState
        when {
            state.picker?.replaceConfirmation != null -> dismissReplace()
            state.picker != null -> dismissPicker()
            state.deleteConfirmation != null -> dismissDelete()
            state.form != null -> dismissForm()
            state.openGoalId != null -> closeGoal()
            else -> return false
        }
        return true
    }

    /** The details' Back: the goal list shows again. */
    fun closeGoal() {
        detailJob?.cancel()
        detailJob = null
        uiState = uiState.copy(openGoalId = null, detail = GoalDetailState.Loading, picker = null, deleteConfirmation = null)
    }

    /** Leaving Goals (the root resets it whenever the destination changes away): the list shows next time. */
    fun reset() {
        closeGoal()
        uiState = uiState.copy(form = null, pendingLinks = emptySet(), isDeleting = false)
    }

    // Form

    /** "New goal": an empty numeric form with a new id. */
    fun startNewGoal() {
        if (uiState.form != null) return
        uiState = uiState.copy(form = GoalFormState(goalId = null, newGoalId = GoalId.random()))
    }

    /** The details' "Edit goal": the form with the stored values. Ignored until the goal has loaded. */
    fun editOpenGoal() {
        if (uiState.form != null) return
        val goal = (uiState.detail as? GoalDetailState.Loaded)?.detail?.summary?.goal ?: return
        uiState = uiState.copy(
            form = GoalFormState(
                goalId = goal.id,
                newGoalId = goal.id,
                name = goal.name,
                kind = goal.kind,
                targetText = goal.target.format(),
                unit = goal.unit.orEmpty(),
                currentText = goal.current.format(),
            ),
        )
    }

    fun updateName(name: String) = updateForm { it.copy(name = name) }

    fun selectKind(kind: GoalKind) = updateForm { it.copy(kind = kind) }

    fun updateTarget(text: String) = updateForm { it.copy(targetText = text) }

    fun updateUnit(text: String) = updateForm { it.copy(unit = text) }

    fun updateCurrent(text: String) = updateForm { it.copy(currentText = text) }

    /** Cancel, Back or tapping outside the form: closes it, unless it is saving. */
    fun dismissForm() {
        if (uiState.form?.isSaving == true) return
        uiState = uiState.copy(form = null)
    }

    /**
     * Save (or Create): shows the errors when the input is invalid; otherwise writes. A new goal opens its details after
     * it is stored; an edit closes the form. A storage failure keeps the form open with [GoalFormState.failed].
     */
    fun saveForm() {
        val form = uiState.form ?: return
        if (form.isSaving) return
        if (validateGoalDraft(form.toDraft()) is GoalValidation.Invalid) {
            uiState = uiState.copy(form = form.copy(showValidation = true, failed = false))
            return
        }
        uiState = uiState.copy(form = form.copy(showValidation = true, isSaving = true, failed = false, rejectedErrors = emptyList()))
        viewModelScope.launch {
            val result = try {
                val editing = form.goalId
                if (editing == null) goals.createGoal(form.toDraft(), form.newGoalId) else goals.editGoal(editing, form.toDraft())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateForm(allowWhileSaving = true) { it.copy(isSaving = false, failed = true) }
                return@launch
            }
            when (result) {
                is GoalRejected -> updateForm(allowWhileSaving = true) { it.copy(isSaving = false, rejectedErrors = result.errors) }
                is GoalSaved, is GoalUnchanged -> {
                    uiState = uiState.copy(form = null)
                    if (form.goalId == null && result is GoalSaved) openGoal(result.goal.id)
                }
                is GoalNotFound -> uiState = uiState.copy(form = null)
            }
        }
    }

    // Delete

    /** The details' "Delete goal": asks first. */
    fun requestDelete() {
        val goal = (uiState.detail as? GoalDetailState.Loaded)?.detail?.summary?.goal ?: return
        uiState = uiState.copy(deleteConfirmation = GoalDeleteConfirmation(goal.id, goal.name))
    }

    fun dismissDelete() {
        if (uiState.isDeleting) return
        uiState = uiState.copy(deleteConfirmation = null)
    }

    /** Deletes the confirmed goal; its tasks stay, only the links go. The list shows with "Goal deleted." */
    fun confirmDelete() {
        val confirmation = uiState.deleteConfirmation ?: return
        if (uiState.isDeleting) return
        delete(confirmation.goalId, confirmation.name)
    }

    private fun delete(goalId: GoalId, name: String) {
        uiState = uiState.copy(isDeleting = true)
        viewModelScope.launch {
            try {
                goals.deleteGoal(goalId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    isDeleting = false,
                    deleteConfirmation = null,
                    message = GoalsMessage.WriteFailed(nextMessageId(), GoalWrite.Delete(goalId, name)),
                )
                return@launch
            }
            uiState = uiState.copy(isDeleting = false, deleteConfirmation = null)
            if (uiState.openGoalId == goalId) closeGoal()
            uiState = uiState.copy(message = GoalsMessage.GoalDeleted(nextMessageId()))
        }
    }

    // Linking

    /** The details' "Link task": opens the sheet, which starts on the search hint (its search is the root's). */
    fun openPicker() {
        val id = uiState.openGoalId ?: return
        if (uiState.picker != null) return
        uiState = uiState.copy(picker = GoalPickerState(id))
    }

    /** The sheet's Done, Back or a tap outside. */
    fun dismissPicker() {
        uiState = uiState.copy(picker = null)
    }

    /**
     * A search result row in the sheet (D-113): a task with no goal links at once and the sheet stays open, so several
     * tasks can be linked; a task already on this goal does nothing (its row is not tappable); a task on another goal
     * asks "Move … to …?" first. Ignored while that task's write waits or the confirmation shows.
     */
    fun requestLink(task: Task) {
        val picker = uiState.picker ?: return
        if (picker.replaceConfirmation != null || task.id in uiState.pendingLinks) return
        val current = task.goalId
        when {
            current == picker.goalId -> Unit
            current == null -> runLink(GoalWrite.Link(picker.goalId, task.id, task.title))
            else -> uiState = uiState.copy(picker = picker.copy(replaceConfirmation = task))
        }
    }

    /** The move confirmation's "Move": links the task to this goal, which removes it from the other one. */
    fun confirmReplace() {
        val picker = uiState.picker ?: return
        val task = picker.replaceConfirmation ?: return
        uiState = uiState.copy(picker = picker.copy(replaceConfirmation = null))
        runLink(GoalWrite.Link(picker.goalId, task.id, task.title))
    }

    /** The move confirmation's Cancel, Back or a tap outside: nothing changes and the sheet shows again. */
    fun dismissReplace() {
        val picker = uiState.picker ?: return
        if (picker.replaceConfirmation != null) uiState = uiState.copy(picker = picker.copy(replaceConfirmation = null))
    }

    /** The loaded name of goal [id], or null when it is not in the list (not loaded yet, or deleted meanwhile). */
    fun goalName(id: GoalId): String? =
        (uiState.goals as? GoalListState.Loaded)?.goals?.firstOrNull { it.goal.id == id }?.goal?.name

    /** A linked task's Unlink: the task stays, only its link goes. */
    fun unlink(task: Task) = runLink(GoalWrite.Unlink(task.id, task.title))

    private fun runLink(write: GoalWrite) {
        val taskId = when (write) {
            is GoalWrite.Link -> write.taskId
            is GoalWrite.Unlink -> write.taskId
            is GoalWrite.Delete -> return
        }
        if (taskId in uiState.pendingLinks) return
        uiState = uiState.copy(pendingLinks = uiState.pendingLinks + taskId)
        viewModelScope.launch {
            val result: GoalLinkResult = try {
                when (write) {
                    is GoalWrite.Link -> goals.linkTask(write.goalId, write.taskId)
                    is GoalWrite.Unlink -> goals.unlinkTask(write.taskId)
                    is GoalWrite.Delete -> return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    pendingLinks = uiState.pendingLinks - taskId,
                    message = GoalsMessage.WriteFailed(nextMessageId(), write),
                )
                return@launch
            }
            uiState = uiState.copy(pendingLinks = uiState.pendingLinks - taskId)
            when (result) {
                is GoalLinkChanged, is GoalLinkUnchanged -> Unit
                is GoalLinkTaskMissing, is GoalLinkGoalMissing ->
                    uiState = uiState.copy(message = GoalsMessage.LinkTargetMissing(nextMessageId()))
            }
        }
    }

    // Messages

    fun onMessageShown(message: GoalsMessage) {
        if (uiState.message?.id == message.id) uiState = uiState.copy(message = null)
    }

    /** The message's action: Retry repeats the failed write. */
    fun onMessageAction(message: GoalsMessage) {
        onMessageShown(message)
        if (message !is GoalsMessage.WriteFailed) return
        when (val write = message.write) {
            is GoalWrite.Delete -> if (!uiState.isDeleting) delete(write.goalId, write.name)
            is GoalWrite.Link, is GoalWrite.Unlink -> runLink(write)
        }
    }

    // Observation

    private fun observeGoals() {
        listJob?.cancel()
        uiState = uiState.copy(goals = GoalListState.Loading)
        listJob = viewModelScope.launch {
            try {
                goals.observeGoals().collect { uiState = uiState.copy(goals = GoalListState.Loaded(it)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(goals = GoalListState.Failed)
            }
        }
    }

    private fun observeDetail(id: GoalId) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            try {
                goals.observeGoal(id).collect { detail ->
                    if (uiState.openGoalId != id) return@collect
                    uiState = uiState.copy(
                        detail = if (detail == null) GoalDetailState.Missing else GoalDetailState.Loaded(detail),
                    )
                    if (detail == null) dismissPicker()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (uiState.openGoalId == id) uiState = uiState.copy(detail = GoalDetailState.Failed)
            }
        }
    }

    private inline fun updateForm(allowWhileSaving: Boolean = false, change: (GoalFormState) -> GoalFormState) {
        val form = uiState.form ?: return
        if (form.isSaving && !allowWhileSaving) return
        uiState = uiState.copy(form = change(form))
    }

    private fun nextMessageId(): Long = ++lastMessageId
}
