package app.dayflow.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.data.TaskOperations
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/**
 * Screen state and actions of the weekly planner. State is one immutable [WeeklyPlannerUiState] in Compose snapshot
 * state, written synchronously on the ViewModel's (main) dispatcher, so text fields never lag behind it.
 *
 * [timeZone] is read on every navigation action, so a timezone change while the app runs is picked up. Tests pass
 * their own [coroutineScope]; the default is evaluated only in production.
 */
class WeeklyPlannerViewModel(
    private val tasks: TaskOperations,
    private val clock: Clock,
    private val timeZone: () -> TimeZone,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(coroutineScope) {

    var uiState: WeeklyPlannerUiState by mutableStateOf(initialState())
        private set

    /** Incremented for every published request, so equal weeks never conflate (A → B → A). */
    private var generation = 0L
    private val weekRequests = MutableStateFlow(WeekRequest(uiState.selectedWeek, generation))
    private var lastMessageId = 0L

    init {
        viewModelScope.launch { weekRequests.collectLatest(::observe) }
    }

    fun showPreviousWeek() = selectWeek { uiState.selectedWeek.previous() }

    fun showNextWeek() = selectWeek { uiState.selectedWeek.next() }

    fun showCurrentWeek() = selectWeek { current -> current }

    fun showWeek(week: WeekStart) = selectWeek { week }

    /** Re-observes the selected week after a load failure; does nothing otherwise. */
    fun retryLoading() {
        if (uiState.content !is WeekContent.Failed) return
        uiState = uiState.copy(content = WeekContent.Loading(uiState.selectedWeek))
        publish(uiState.selectedWeek)
    }

    /** Asks storage to complete or reopen [task]. The list changes only when storage confirms. */
    fun setCompleted(task: Task, completed: Boolean) = changeCompletion(task.id, task.title, completed)

    /** Opens a new-task editor in the viewed week, with [category] preselected (P-07). Ignored while one is open. */
    fun startNewTask(category: Category? = null) {
        if (uiState.editor != null) return
        openEditor(EditorTarget.New, EditorFields("", category, "", uiState.selectedWeek))
    }

    /** Opens the editor on [task]'s current values. Ignored while an editor is open. */
    fun startEditing(task: Task) {
        if (uiState.editor != null) return
        openEditor(EditorTarget.Existing(task.id), EditorFields(task.title, task.category, task.notes ?: "", task.weekStart))
    }

    fun updateTitle(value: String) = updateFields { it.copy(title = value) }

    fun selectCategory(category: Category) = updateFields { it.copy(category = category) }

    fun updateNotes(value: String) = updateFields { it.copy(notes = value) }

    fun moveEditorToPreviousWeek() = updateFields { it.copy(week = it.week.previous()) }

    fun moveEditorToNextWeek() = updateFields { it.copy(week = it.week.next()) }

    /**
     * Validates the fields and, when valid, stores them. A no-op while a save is in flight, which is the duplicate-tap
     * guard; it runs synchronously before any coroutine starts. Also the Retry action of a failed save.
     */
    fun save() {
        val editor = uiState.editor ?: return
        if (editor.isSaving) return
        val fields = editor.fields
        val category = fields.category
        val valid = validateTaskInput(fields.title, category?.id, fields.notes) is TaskInputValidationResult.Valid
        if (!valid || category == null) {
            updateEditor { it.copy(showValidation = true, failure = null, rejectedErrors = emptyList()) }
            return
        }
        updateEditor { it.copy(isSaving = true, failure = null, rejectedErrors = emptyList(), showValidation = true) }
        val draft = TaskDraft(fields.title, category.id, fields.notes, fields.week)
        val target = editor.target
        viewModelScope.launch {
            try {
                when (target) {
                    EditorTarget.New -> when (val result = tasks.createTask(draft)) {
                        is TaskCreated -> onSaved(draft.weekStart)
                        is TaskInputRejected -> onRejected(result.errors)
                    }
                    is EditorTarget.Existing -> when (val result = tasks.editTask(target.id, draft)) {
                        is TaskUpdated, is TaskUnchanged -> onSaved(draft.weekStart)
                        is TaskInputRejected -> onRejected(result.errors)
                        is TaskNotFound -> onSaveFailed(SaveFailure.TASK_MISSING)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onSaveFailed(SaveFailure.STORAGE_ERROR)
            }
        }
    }

    /** Cancel and system Back: closes at once without changes, otherwise asks first (P-06). Ignored while saving. */
    fun requestCloseEditor() {
        val editor = uiState.editor ?: return
        if (editor.isSaving) return
        if (editor.hasUnsavedChanges) {
            updateEditor { it.copy(isConfirmingDiscard = true) }
        } else {
            uiState = uiState.copy(editor = null)
        }
    }

    /** Closes the editor without saving. Ignored while saving, so the editor never closes with a pending write. */
    fun confirmDiscard() {
        val editor = uiState.editor ?: return
        if (editor.isSaving) return
        uiState = uiState.copy(editor = null)
    }

    fun dismissDiscardPrompt() = updateEditor { it.copy(isConfirmingDiscard = false) }

    /** Clears [message] if it is still the current one, then runs its action. */
    fun onMessageAction(message: PlannerMessage) {
        if (uiState.message?.id != message.id) return
        uiState = uiState.copy(message = null)
        when (message) {
            is PlannerMessage.CompletionFailed -> changeCompletion(message.taskId, message.title, message.completed)
            is PlannerMessage.TaskMissing -> Unit
            is PlannerMessage.SavedToWeek -> showWeek(message.week)
        }
    }

    /** Clears [message] if it is still the current one. */
    fun onMessageShown(message: PlannerMessage) {
        if (uiState.message?.id == message.id) uiState = uiState.copy(message = null)
    }

    private fun initialState(): WeeklyPlannerUiState {
        val week = WeekStart.current(clock, timeZone())
        return WeeklyPlannerUiState(
            selectedWeek = week,
            currentWeek = week,
            content = WeekContent.Loading(week),
            pendingCompletion = emptySet(),
            editor = null,
            message = null,
        )
    }

    /** Refreshes the current week, then selects [target]'s result unless it is already selected. */
    private inline fun selectWeek(target: (current: WeekStart) -> WeekStart) {
        val current = WeekStart.current(clock, timeZone())
        val week = target(current)
        if (week == uiState.selectedWeek) {
            uiState = uiState.copy(currentWeek = current)
            return
        }
        uiState = uiState.copy(selectedWeek = week, currentWeek = current, content = WeekContent.Loading(week))
        publish(week)
    }

    private fun publish(week: WeekStart) {
        generation++
        weekRequests.value = WeekRequest(week, generation)
    }

    /** Applies [request]'s emissions only while it is the latest request. */
    private suspend fun observe(request: WeekRequest) {
        try {
            tasks.observeWeek(request.week).collect { list ->
                if (request.generation == generation) {
                    uiState = uiState.copy(content = WeekContent.Loaded(request.week, groupByCategory(list)))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (request.generation == generation) uiState = uiState.copy(content = WeekContent.Failed(request.week))
        }
    }

    private fun changeCompletion(id: TaskId, title: String, completed: Boolean) {
        if (id in uiState.pendingCompletion) return
        uiState = uiState.copy(pendingCompletion = uiState.pendingCompletion + id)
        viewModelScope.launch {
            try {
                when (if (completed) tasks.completeTask(id) else tasks.reopenTask(id)) {
                    is TaskUpdated, is TaskUnchanged -> Unit
                    is TaskNotFound -> uiState = uiState.copy(message = PlannerMessage.TaskMissing(nextMessageId(), title))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(message = PlannerMessage.CompletionFailed(nextMessageId(), id, title, completed))
            } finally {
                uiState = uiState.copy(pendingCompletion = uiState.pendingCompletion - id)
            }
        }
    }

    private fun openEditor(target: EditorTarget, fields: EditorFields) {
        uiState = uiState.copy(
            editor = TaskEditorState(
                target = target,
                initial = fields,
                fields = fields,
                showValidation = false,
                isSaving = false,
                failure = null,
                isConfirmingDiscard = false,
                rejectedErrors = emptyList(),
            ),
        )
    }

    private inline fun updateEditor(change: (TaskEditorState) -> TaskEditorState) {
        val editor = uiState.editor ?: return
        uiState = uiState.copy(editor = change(editor))
    }

    /** Field edits are ignored while saving and never clear a failure, so the retry banner stays until Save. */
    private inline fun updateFields(change: (EditorFields) -> EditorFields) {
        val editor = uiState.editor ?: return
        if (editor.isSaving) return
        uiState = uiState.copy(editor = editor.copy(fields = change(editor.fields)))
    }

    private fun onSaved(week: WeekStart) {
        val message = if (week != uiState.selectedWeek) PlannerMessage.SavedToWeek(nextMessageId(), week) else uiState.message
        uiState = uiState.copy(editor = null, message = message)
    }

    private fun onRejected(errors: List<TaskInputError>) =
        updateEditor { it.copy(isSaving = false, showValidation = true, rejectedErrors = errors) }

    private fun onSaveFailed(failure: SaveFailure) = updateEditor { it.copy(isSaving = false, failure = failure) }

    private fun nextMessageId(): Long = ++lastMessageId
}

private data class WeekRequest(val week: WeekStart, val generation: Long)
