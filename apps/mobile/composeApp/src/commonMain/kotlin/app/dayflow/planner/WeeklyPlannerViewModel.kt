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

    /** Ids of reveal and focus requests, unique per request, so a repeat is never mistaken for a handled one. */
    private var lastRequestId = 0L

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

    /** Opens the Add task button's category chooser. Ignored while an editor is open. */
    fun openCategoryChooser() {
        if (uiState.editor != null) return
        uiState = uiState.copy(isCategoryChooserOpen = true)
    }

    /** Closes the category chooser without opening an editor (scrim, swipe or Back). */
    fun dismissCategoryChooser() {
        if (uiState.isCategoryChooserOpen) uiState = uiState.copy(isCategoryChooserOpen = false)
    }

    /** Closes the category chooser and opens a new-task editor for [category] in the viewed week. */
    fun chooseCategory(category: Category) {
        dismissCategoryChooser()
        startNewTask(category)
    }

    /**
     * Collapses or expands [category] in the selected week by recording the opposite of what is shown now. Also drops a
     * pending reveal: the user has taken over the list, so it must not jump to the task later.
     */
    fun toggleCategory(category: Category) {
        setRecordedExpansion(uiState.selectedWeek, category, !uiState.isExpanded(category))
        if (uiState.pendingReveal != null) uiState = uiState.copy(pendingReveal = null)
    }

    /** Clears the pending reveal if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeReveal(id: Long) {
        if (uiState.pendingReveal?.id == id) uiState = uiState.copy(pendingReveal = null)
    }

    /**
     * Opens a new-task editor for [category] in the viewed week (category-first creation). Ignored while an editor is
     * open. Leaves the category's expansion unchanged.
     */
    fun startNewTask(category: Category) {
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

    /** Shows the editor's inline previous/next week buttons (the "Change" action). Ignored while saving. */
    fun showWeekControls() {
        val editor = uiState.editor ?: return
        if (editor.isSaving) return
        uiState = uiState.copy(editor = editor.copy(isWeekControlsOpen = true))
    }

    /** Clears the editor's focus request if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeFocusRequest(id: Long) {
        val editor = uiState.editor ?: return
        if (editor.focusRequest?.id == id) uiState = uiState.copy(editor = editor.copy(focusRequest = null))
    }

    /**
     * Validates the fields and, when valid, stores them. A no-op while a save is in flight, which is the duplicate-tap
     * guard; it runs synchronously before any coroutine starts. Also the Retry action of a failed save. An invalid
     * attempt asks the screen to focus the first invalid field.
     */
    fun save() {
        val editor = uiState.editor ?: return
        if (editor.isSaving) return
        val fields = editor.fields
        val validation = validateTaskInput(fields.title, fields.category.id, fields.notes)
        if (validation is TaskInputValidationResult.Invalid) {
            updateEditor {
                it.copy(
                    showValidation = true,
                    failure = null,
                    rejectedErrors = emptyList(),
                    focusRequest = focusRequestFor(validation.errors),
                )
            }
            return
        }
        updateEditor {
            it.copy(
                isSaving = true,
                failure = null,
                rejectedErrors = emptyList(),
                showValidation = true,
                focusRequest = null,
            )
        }
        val draft = TaskDraft(fields.title, fields.category.id, fields.notes, fields.week)
        val target = editor.target
        viewModelScope.launch {
            try {
                when (target) {
                    EditorTarget.New -> when (val result = tasks.createTask(draft)) {
                        is TaskCreated -> onSaved(result.task)
                        is TaskInputRejected -> onRejected(result.errors)
                    }
                    is EditorTarget.Existing -> when (val result = tasks.editTask(target.id, draft)) {
                        is TaskUpdated -> onSaved(result.task)
                        is TaskUnchanged -> onSaved(result.task)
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
            is PlannerMessage.SavedToWeek -> {
                showWeek(message.week)
                expandAndReveal(message.week, message.category, message.taskId)
            }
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
            isCategoryChooserOpen = false,
            expansionChoices = emptyMap(),
            pendingReveal = null,
        )
    }

    /**
     * Refreshes the current week, then selects [target]'s result unless it is already selected. Selecting another week
     * drops a pending reveal; recorded expansion choices stay with their week.
     */
    private inline fun selectWeek(target: (current: WeekStart) -> WeekStart) {
        val current = WeekStart.current(clock, timeZone())
        val week = target(current)
        if (week == uiState.selectedWeek) {
            uiState = uiState.copy(currentWeek = current)
            return
        }
        uiState = uiState.copy(
            selectedWeek = week,
            currentWeek = current,
            content = WeekContent.Loading(week),
            pendingReveal = null,
        )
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
            isCategoryChooserOpen = false,
            editor = TaskEditorState(
                target = target,
                initial = fields,
                fields = fields,
                showValidation = false,
                isSaving = false,
                failure = null,
                isConfirmingDiscard = false,
                rejectedErrors = emptyList(),
                isWeekControlsOpen = false,
                focusRequest = null,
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

    /**
     * Closes the editor after storage confirmed [saved]. Into the viewed week: expands its category and reveals it.
     * Into another week: offers "Saved to…" with Show and leaves the viewed week's expansion alone.
     */
    private fun onSaved(saved: Task) {
        val week = saved.weekStart
        if (week != uiState.selectedWeek) {
            val message = PlannerMessage.SavedToWeek(nextMessageId(), week, saved.id, saved.category)
            uiState = uiState.copy(editor = null, message = message)
        } else {
            uiState = uiState.copy(editor = null)
            expandAndReveal(week, saved.category, saved.id)
        }
    }

    /**
     * Removes [week]'s recorded choice for [category] (A-13), so the default rule expands it because it holds the task,
     * and asks the list to reveal [taskId]. The reveal waits until a repository emission contains the task.
     */
    private fun expandAndReveal(week: WeekStart, category: Category, taskId: TaskId) {
        setRecordedExpansion(week, category, null)
        uiState = uiState.copy(pendingReveal = RevealRequest(nextRequestId(), taskId))
    }

    /** Records [expanded] for [week]'s [category]; null removes the choice so the default rule applies again. */
    private fun setRecordedExpansion(week: WeekStart, category: Category, expanded: Boolean?) {
        val all = uiState.expansionChoices
        val weekChoices = all[week].orEmpty()
        val updated = if (expanded == null) weekChoices - category else weekChoices + (category to expanded)
        uiState = uiState.copy(expansionChoices = if (updated.isEmpty()) all - week else all + (week to updated))
    }

    private fun onRejected(errors: List<TaskInputError>) = updateEditor {
        it.copy(
            isSaving = false,
            showValidation = true,
            rejectedErrors = errors,
            focusRequest = focusRequestFor(errors),
        )
    }

    private fun onSaveFailed(failure: SaveFailure) = updateEditor { it.copy(isSaving = false, failure = failure) }

    /** Targets the first field with an error, in the order title, category, notes; null when there is none. */
    private fun focusRequestFor(errors: List<TaskInputError>): FieldFocusRequest? =
        errors.minByOrNull { it.field.ordinal }?.let { FieldFocusRequest(nextRequestId(), it.field) }

    private fun nextMessageId(): Long = ++lastMessageId

    private fun nextRequestId(): Long = ++lastRequestId
}

private data class WeekRequest(val week: WeekStart, val generation: Long)
