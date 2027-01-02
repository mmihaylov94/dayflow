package app.dayflow.goals.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.DraftFlush
import app.dayflow.backup.OpenForm
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreState
import app.dayflow.data.GoalFormDraft
import app.dayflow.data.GoalFormDraftStore
import app.dayflow.data.GoalOperations
import app.dayflow.data.refuse
import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalEditConflicts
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
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalUnchanged
import app.dayflow.goals.GoalValidation
import app.dayflow.goals.goalFrom
import app.dayflow.goals.goalKindMayChange
import app.dayflow.goals.validateGoalDraft
import app.dayflow.task.EditContext
import app.dayflow.task.EditorConflict
import app.dayflow.task.Keep
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.UnitRef
import app.dayflow.task.nextConflict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import app.dayflow.data.keepsDataSince
import app.dayflow.data.launchWrite
import app.dayflow.data.repeatingOnReset
import kotlinx.datetime.LocalDate

/**
 * Screen state and actions of Goals (V2 section 4), opened from Profile → Goals. State is one immutable [GoalsUiState]
 * in Compose snapshot state, written on the ViewModel's (main) dispatcher.
 *
 * Every write goes to [goals] and nothing is shown before storage answers: goals, counts and linked tasks change only
 * through the observations. The goal list is observed for the ViewModel's lifetime; the open goal while its details
 * show. The link sheet's search is not here: the root owns a second [app.dayflow.planner.TaskSearchViewModel] for it
 * (D-113); this decides only what a tapped row does ([requestLink]).
 * Writes are guarded against duplicate taps; a storage failure keeps the form open with its values and the failure
 * line, shows inside the open link sheet, or posts [GoalsMessage.WriteFailed]. A changed form asks "Discard changes?"
 * before it closes. Tests pass their own [coroutineScope].
 *
 * The open form is kept in [formDrafts] for the account that [formAccount] names (OG11, [GoalFormKeeper]) and comes back with
 * the next start: [restoredForm] is set, the root shows Goals and calls [openRestoredForm]. [findTask] reads the tasks that
 * were linked in it.
 */
class GoalsViewModel(
    private val goals: GoalOperations,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val dataEpoch: StateFlow<Long>? = null,
    private val restore: RestoreCoordinator? = null,
    private val formDrafts: GoalFormDraftStore? = null,
    private val formAccount: suspend () -> String? = { null },
    private val findTask: suspend (TaskId) -> Task? = { null },
) : ViewModel(coroutineScope) {

    var uiState: GoalsUiState by mutableStateOf(GoalsUiState())
        private set

    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var lastMessageId = 0L

    /** Something the user typed or chose in the form is not saved, and no replacement may take it ([OpenForm]). */
    internal val hasChangedForm: Boolean get() = openForm.hasUnstoredText

    private val openForm = OpenForm(
        isChanged = { uiState.form?.isChanged == true && !uiState.isDeleting },
        isSaving = { uiState.form?.isSaving == true },
        keepForm = ::keepForm,
    )

    private val keeper = GoalFormKeeper(formDrafts, formAccount, dataEpoch, launch = { launchWrite(it) }, form = { uiState.form })

    /** The form kept from an earlier process, until [openRestoredForm] opens it. */
    internal var restoredForm: GoalFormState? by mutableStateOf(null)
        private set

    private var restoredDraft: GoalFormDraft? = null

    override fun onCleared() {
        restore?.removeEditor(openForm)
    }

    /** The data epoch this state belongs to (v2 section 5, D-147); write launches are tagged with it ([launchWrite]). */
    private var viewEpoch: Long = dataEpoch?.value ?: 0L

    /**
     * A leaf write tagged with [viewEpoch]: once a restore committed, a write started before it writes nothing. After a reset or
     * repair of the same account, [repeatingOnReset] around each storage call repeats it.
     */
    private fun launchWrite(block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launchWrite(dataEpoch, viewEpoch, block)

    /** A restore committed, or other data came in another way: the open goal, the link sheet, the goal form, the delete question and messages are reset (they pointed at the old data), then the new epoch is adopted. */
    private fun observeDataEpoch() {
        val epochs = dataEpoch ?: return
        viewModelScope.launch {
            epochs.collect {
                if (it > viewEpoch) {
                    // The same account's data came again: what is open and typed here stays, and the observations refresh it.
                    if (!epochs.keepsDataSince(viewEpoch)) {
                        if (openForm.isLostOnReset) epochs.refuse(viewEpoch)
                        resetForReplacedData()
                    }
                    viewEpoch = it
                }
            }
        }
    }

    private fun resetForReplacedData() {
        // The kept form went with the data it belonged to: no removal may meet what came instead.
        keeper.forget()
        restoredForm = null
        closeAll()
        uiState = uiState.copy(picker = null, deleteConfirmation = null, message = null)
    }

    init {
        restore?.addEditor(openForm)
        observeDataEpoch()
        observeGoals()
        readKeptForm()
    }

    // The form kept over the end of the process (OG11)

    /**
     * Reads the kept form once at the start, after a restore that runs or still shows its result. It stays closed and
     * untouched when it belongs to another account.
     */
    private fun readKeptForm() {
        val store = formDrafts ?: return
        viewModelScope.launch {
            try {
                while (true) {
                    restore?.state?.first { it == RestoreState.Idle }
                    val epoch = viewEpoch
                    val draft = store.load()?.takeIf { it.accountId == formAccount() } ?: return@launch
                    val form = formOf(draft)
                    if (dataEpoch == null || dataEpoch.value == epoch) {
                        if (form == null) keeper.remove() else offer(draft, form)
                        return@launch
                    }
                    // Other data came in meanwhile: what was read belongs to the data before it.
                    yield()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Unreadable now: kept for the next start.
            }
        }
    }

    /** [draft] as a form, or null when the goal has all of it already: its save had ended, only the form had not gone yet. */
    private suspend fun formOf(draft: GoalFormDraft): GoalFormState? {
        val stored = goals.observeGoal(draft.goalId ?: draft.newGoalId).first()
        val linked = draft.links.linked.mapNotNull { findTask(it) }
        return when {
            draft.goalId == null -> if (stored == null) draft.toForm(linked) else null
            stored == null -> draft.values.toFormOfNewGoal(linked)
            else -> draft.toForm(linked).takeUnless { it.isStoredIn(stored) }
        }
    }

    private fun GoalFormState.isStoredIn(stored: GoalDetail): Boolean {
        val valid = validateGoalDraft(toDraft()) as? GoalValidation.Valid ?: return false
        val tasks = stored.linkedTasks.map { it.id }
        return goalFrom(stored.summary.goal, valid) == stored.summary.goal && tasks.containsAll(links.linked) && tasks.none { it in links.unlinked }
    }

    private fun offer(draft: GoalFormDraft, form: GoalFormState) {
        // A form the user opened meanwhile is the one to keep.
        if (uiState.form != null) return
        restoredDraft = draft
        restoredForm = form
    }

    /** Opens [restoredForm], over the details of its goal. Called once Goals shows. */
    internal fun openRestoredForm() {
        val form = restoredForm ?: return
        restoredForm = null
        if (uiState.form != null) return
        restoredDraft?.let(keeper::adopt)
        form.goalId?.let(::openGoal)
        uiState = uiState.copy(form = form, focusFormOpener = false)
        if (form.isFromDeletedGoal) keeper.onChanged()
    }

    /** The app goes to the background: the form is kept at once. */
    fun flushForm() = keeper.flush()

    /**
     * Keeps the form for a planner that closes, and waits for it ([OpenForm.keep]). Unlike [OpenForm.store], which
     * holds back whoever replaces the data, this answers [DraftFlush.STORED] for a form with changes.
     */
    internal suspend fun keepForm(): DraftFlush {
        var flush = if (viewModelScope.isActive) DraftFlush.CANCELLED else DraftFlush.NOTHING
        // In this scope: a caller that gives up waiting does not stop the write.
        viewModelScope.launch { flush = keeper.keep() }.join()
        return flush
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
     * Back inside Goals: closes the move confirmation, the link sheet, the delete confirmation, "Discard changes?" (as
     * Keep editing) or the form (asking first when it changed; nothing while it saves) first, then the details. Returns
     * false when nothing was open, so the caller leaves Goals (to the Profile page).
     */
    fun back(): Boolean {
        val state = uiState
        when {
            state.picker?.replaceConfirmation != null -> dismissReplace()
            state.picker != null -> dismissPicker()
            state.deleteConfirmation != null -> dismissDelete()
            state.form?.confirmingDiscard == true -> keepEditing()
            state.form?.conflict?.question?.isOpen == true -> dismissConflict()
            state.form?.picking != null -> dismissDatePicker()
            state.form != null -> requestCloseForm()
            state.openGoalId != null -> closeGoal()
            else -> return false
        }
        return true
    }

    /** The details' Back: the goal list shows again. */
    fun closeGoal() {
        detailJob?.cancel()
        detailJob = null
        val closing = uiState.openGoalId
        val message = uiState.message
        if (closing != null && message is GoalsMessage.WriteFailed && message.retryable && message.unlinksFrom(closing)) {
            // Its Retry could no longer re-check the details' list: shown again without it (N1).
            uiState = uiState.copy(message = message.copy(id = nextMessageId(), retryable = false))
        }
        uiState = uiState.copy(
            openGoalId = null,
            detail = GoalDetailState.Loading,
            picker = null,
            deleteConfirmation = null,
            focusFormOpener = false,
        )
    }

    /**
     * Leaving Goals (the root resets it whenever the destination changes away): the list shows next time. An open form is given
     * up with its kept copy; without one, as at the start, the kept form of the process before stays.
     */
    fun reset() {
        if (uiState.form != null) keeper.remove()
        closeAll()
    }

    private fun closeAll() {
        closeGoal()
        uiState = uiState.copy(
            form = null, pendingLinks = emptySet(), isDeleting = false, isStatusPending = false, focusFormOpener = false,
        )
    }

    // Form

    /** "New goal": an empty numeric form with a new id. */
    fun startNewGoal() {
        if (uiState.form != null) return
        uiState = uiState.copy(form = GoalFormState(goalId = null, newGoalId = GoalId.random()), focusFormOpener = false)
    }

    /** The details' "Edit goal": the form with the stored values. Ignored until the goal has loaded. */
    fun editOpenGoal() {
        if (uiState.form != null) return
        val goal = (uiState.detail as? GoalDetailState.Loaded)?.detail?.summary?.goal ?: return
        val stored = GoalDraft(
            name = goal.name,
            kind = goal.kind,
            targetText = goal.target.format(),
            unit = goal.unit.orEmpty(),
            currentText = goal.current.format(),
            description = goal.description.orEmpty(),
            plan = goal.plan.orEmpty(),
            startDate = goal.startDate,
            targetDate = goal.targetDate,
            status = goal.status,
        )
        uiState = uiState.copy(form = stored.toForm(goal.id, goal.id).copy(baseline = goal), focusFormOpener = false)
    }

    fun updateName(name: String) = updateForm { it.copy(name = name) }

    /** The type, for a new goal; a saved one only changes between the two that count ([goalKindMayChange]). */
    fun selectKind(kind: GoalKind) = updateForm { if (it.goalId == null || goalKindMayChange(it.kind, kind)) it.copy(kind = kind) else it }

    fun updateTarget(text: String) = updateForm { it.copy(targetText = text) }

    fun updateUnit(text: String) = updateForm { it.copy(unit = text) }

    fun updateCurrent(text: String) = updateForm { it.copy(currentText = text) }

    fun updateDescription(text: String) = updateForm { it.copy(description = text) }

    fun updatePlan(text: String) = updateForm { it.copy(plan = text) }

    fun updateStatus(status: GoalStatus) = updateForm { it.copy(status = status) }

    /** A date row's Set or Change: its calendar. */
    fun openDatePicker(field: GoalDateField) = updateForm { it.copy(picking = field) }

    fun dismissDatePicker() = updateForm { it.copy(picking = null) }

    /** The calendar's date, for the row that opened it. */
    fun pickDate(date: LocalDate) = updateForm { form -> form.picking?.let { form.withDate(it, date).copy(picking = null) } ?: form }

    /** A date row's own Clear. */
    fun clearDate(field: GoalDateField) = updateForm { it.withDate(field, null) }

    private fun GoalFormState.withDate(field: GoalDateField, date: LocalDate?) =
        if (field == GoalDateField.START) copy(startDate = date) else copy(targetDate = date)

    /** A linked task's Unlink in the form. Save stores it. */
    fun unlinkInForm(task: Task) = updateForm { form ->
        form.copy(
            linked = form.linked.filter { it.id != task.id },
            unlinked = if (form.goalId != null && task.goalId == form.goalId) form.unlinked + task.id else form.unlinked,
        )
    }

    private fun linkInForm(task: Task) = updateForm { form ->
        when {
            form.isLinked(task) -> form
            task.id in form.unlinked -> form.copy(unlinked = form.unlinked - task.id)
            else -> form.copy(linked = form.linked + task)
        }
    }

    /**
     * Cancel or Back on the goal editor: an unchanged form (including one changed and then put back) closes at once; a
     * changed one asks "Discard changes?" instead. Nothing happens while it saves, while the question shows, or while the
     * delete confirmation shows or its delete runs, so a discard question never stacks on a delete (post-v2 AC6.7).
     */
    fun requestCloseForm() {
        val form = uiState.form ?: return
        if (form.isSaving || form.confirmingDiscard || deleteInProgress()) return
        if (form.isChanged) {
            uiState = uiState.copy(form = form.copy(confirmingDiscard = true, focus = null))
        } else {
            closeFormUnsaved()
        }
    }

    /** "Keep editing" (or Back or tapping outside the question): the form again with every value kept; focus on Name. */
    fun keepEditing() = updateForm { if (it.confirmingDiscard) it.copy(confirmingDiscard = false, focus = GoalFormFocus.NAME) else it }

    /** "Discard": closes the form and saves nothing. */
    fun confirmDiscard() {
        val form = uiState.form ?: return
        if (form.confirmingDiscard && !form.isSaving) closeFormUnsaved()
    }

    /** The form's one-shot focus move ([GoalFormState.focus]) was handled. */
    fun formFocusHandled() = updateForm(allowWhileSaving = true) { it.copy(focus = null) }

    /** Focus went back to New goal or Edit goal after the form closed ([GoalsUiState.focusFormOpener]). */
    fun formOpenerFocused() {
        if (uiState.focusFormOpener) uiState = uiState.copy(focusFormOpener = false)
    }

    private fun closeFormUnsaved() {
        keeper.remove()
        uiState = uiState.copy(form = null, focusFormOpener = true)
    }

    /** The delete confirmation shows or a delete runs: the editor's Save, Cancel and Back wait (AC6.7). */
    private fun deleteInProgress(): Boolean = uiState.deleteConfirmation != null || uiState.isDeleting

    /**
     * Save (or Create): shows the errors when the input is invalid; otherwise writes. A new goal opens its details after
     * it is stored; an edit returns to the details. Either way focus goes to the details' Edit goal (AC6.8). A storage
     * failure keeps the form open with its values and [GoalFormState.failed], and moves focus to Save; closing it
     * afterwards still asks while the values differ. When the goal is gone, the form becomes one of a new goal. Ignored while the delete confirmation shows or a delete runs.
     */
    fun saveForm() = saveForm(confirmed = false)

    /** An answer in the conflict question; nothing is written yet. */
    fun answerConflict(ref: UnitRef, keep: Keep) = updateQuestion { it.answer(ref, keep) }

    /** "Keep editing", Back or a tap outside the question: the form again, nothing written. */
    fun dismissConflict() = updateQuestion { it.copy(isOpen = false) }

    /** The question's Save, once every unit is answered. */
    fun saveWithAnswers() {
        val question = uiState.form?.conflict?.question ?: return
        if (question.isOpen && question.isComplete) saveForm(confirmed = true)
    }

    private inline fun updateQuestion(change: (EditorConflict) -> EditorConflict) = updateForm { form ->
        form.copy(conflict = form.conflict?.let { it.copy(question = change(it.question)) })
    }

    private fun saveForm(confirmed: Boolean) {
        updateQuestion { it.copy(isConfirmed = confirmed, isOpen = false) }
        val form = uiState.form ?: return
        if (form.isSaving || form.confirmingDiscard || deleteInProgress()) return
        if (validateGoalDraft(form.toDraft()) is GoalValidation.Invalid) {
            uiState = uiState.copy(form = form.copy(showValidation = true, failed = false, focus = GoalFormFocus.ERROR))
            return
        }
        uiState = uiState.copy(
            form = form.copy(showValidation = true, isSaving = true, failed = false, rejectedErrors = emptyList(), focus = null),
        )
        launchWrite {
            val result = try {
                val editing = form.goalId
                if (editing == null) {
                    dataEpoch.repeatingOnReset { goals.createGoal(form.toDraft(), form.newGoalId, form.links) }
                } else {
                    val answers = form.conflict?.question?.resolutions.orEmpty()
                    dataEpoch.repeatingOnReset { goals.editGoal(editing, form.toDraft(), form.baseline?.let { EditContext(it, answers) }, form.links) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateForm(allowWhileSaving = true) { it.copy(isSaving = false, failed = true, focus = GoalFormFocus.SAVE) }
                return@launchWrite
            }
            when (result) {
                is GoalRejected -> updateForm(allowWhileSaving = true) { it.copy(isSaving = false, rejectedErrors = result.errors) }
                is GoalSaved, is GoalUnchanged -> {
                    keeper.remove()
                    uiState = uiState.copy(form = null)
                    if (form.goalId == null && result is GoalSaved) openGoal(result.goal.id)
                    uiState = uiState.copy(focusFormOpener = uiState.openGoalId != null)
                }
                is GoalNotFound -> keepTextOfDeletedGoal(form)
                is GoalEditConflicts -> updateForm(allowWhileSaving = true) {
                    val question = nextConflict(it.conflict?.question, result.units)
                    it.copy(isSaving = false, conflict = GoalConflict(question, result.mine, result.stored))
                }
            }
        }
    }

    /** The goal was deleted elsewhere while its form was open: the form stays, as one of a new goal with the same text. */
    private fun keepTextOfDeletedGoal(form: GoalFormState) {
        closeGoal()
        uiState = uiState.copy(form = form.toDraft().toFormOfNewGoal(form.linked))
        keeper.onChanged()
    }

    // Status

    /** The details' Mark as achieved, Pause, Resume and Reopen goal: stored at once. Only the user changes a status (OG8). */
    fun setStatus(status: GoalStatus) {
        val goal = uiState.openGoal ?: return
        if (goal.kind != GoalKind.OUTCOME || goal.status == status) return
        store(GoalWrite.Status(goal.id, goal.name, status))
    }

    private fun store(write: GoalWrite.Status) {
        if (uiState.isStatusPending) return
        uiState = uiState.copy(isStatusPending = true)
        launchWrite {
            val result = try {
                dataEpoch.repeatingOnReset { goals.setGoalStatus(write.goalId, write.status) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(isStatusPending = false, message = GoalsMessage.WriteFailed(nextMessageId(), write))
                return@launchWrite
            }
            uiState = uiState.copy(
                isStatusPending = false,
                message = if (result is GoalSaved) GoalsMessage.StatusChanged(nextMessageId(), write.status) else uiState.message,
            )
        }
    }

    // Delete

    /**
     * "Delete goal" at the top right of Edit goal (post-v2 smoke fixes AC6.6): asks first, naming the **saved** goal,
     * never the name being edited: the open details' stored name when they show this goal, else the name the form opened
     * with. The question is about the form's saved [GoalFormState.goalId]. Ignored for Create goal, while the form saves
     * or asks "Discard changes?", while a delete runs, and while the question already shows (AC6.7). Without a form it
     * asks about the open details' goal.
     */
    fun requestDelete() {
        val state = uiState
        if (state.isDeleting || state.deleteConfirmation != null) return
        val loaded = (state.detail as? GoalDetailState.Loaded)?.detail?.summary?.goal
        val form = state.form
        val confirmation = if (form != null) {
            val goalId = form.goalId ?: return
            if (form.isSaving || form.confirmingDiscard) return
            GoalDeleteConfirmation(goalId, loaded?.takeIf { it.id == goalId }?.name ?: form.initial.name)
        } else {
            val goal = loaded ?: return
            GoalDeleteConfirmation(goal.id, goal.name)
        }
        uiState = state.copy(deleteConfirmation = confirmation)
    }

    fun dismissDelete() {
        if (uiState.isDeleting) return
        uiState = uiState.copy(deleteConfirmation = null)
    }

    /**
     * Deletes the confirmed goal by its saved id; its tasks stay, only the links go. On success the editor of that goal,
     * the question and its details close, the list shows with "Goal deleted." and focus goes to New goal. A failure
     * closes only the question: the editor keeps every edit and the snackbar offers Retry.
     */
    fun confirmDelete() {
        val confirmation = uiState.deleteConfirmation ?: return
        if (uiState.isDeleting) return
        delete(confirmation.goalId, confirmation.name)
    }

    private fun delete(goalId: GoalId, name: String) {
        uiState = uiState.copy(isDeleting = true)
        launchWrite {
            try {
                dataEpoch.repeatingOnReset { goals.deleteGoal(goalId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    isDeleting = false,
                    deleteConfirmation = null,
                    message = GoalsMessage.WriteFailed(nextMessageId(), GoalWrite.Delete(goalId, name)),
                )
                return@launchWrite
            }
            // The same for a confirmed delete and for the snackbar's Retry (AC6.6, AC6.7).
            if (uiState.form?.goalId == goalId) keeper.remove()
            uiState = uiState.copy(
                isDeleting = false,
                deleteConfirmation = null,
                form = uiState.form?.takeUnless { it.goalId == goalId },
            )
            if (uiState.openGoalId == goalId) closeGoal()
            uiState = uiState.copy(
                message = GoalsMessage.GoalDeleted(nextMessageId()),
                focusFormOpener = uiState.form == null && uiState.openGoalId == null,
            )
        }
    }

    // Linking

    /** The details' "Link task": opens the sheet, which starts on the search hint (its search is the root's). */
    fun openPicker() {
        val id = uiState.openGoalId ?: return
        if (uiState.picker != null) return
        uiState = uiState.copy(picker = GoalPickerState(id))
    }

    /** The editor's "Link task", for an outcome: the same sheet, whose choices wait for Save. */
    fun openPickerInForm() {
        val form = uiState.form ?: return
        if (form.isSaving || form.kind != GoalKind.OUTCOME || uiState.picker != null || deleteInProgress()) return
        uiState = uiState.copy(picker = GoalPickerState(form.goalId ?: form.newGoalId, inForm = true))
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
        if (picker.inForm) {
            val isElsewhere = task.goalId != null && task.goalId != picker.goalId && uiState.form?.isLinked(task) == false
            if (isElsewhere) uiState = uiState.copy(picker = picker.copy(replaceConfirmation = task)) else linkInForm(task)
            return
        }
        // A new tap on the task supersedes the sheet's notice about it, so an older Retry can never run after it.
        val notice = picker.notice?.takeUnless { it.concerns(task.id) }
        val current = task.goalId
        uiState = uiState.copy(
            picker = when {
                current == null || current == picker.goalId -> picker.copy(notice = notice)
                else -> picker.copy(notice = notice, replaceConfirmation = task)
            },
        )
        if (current == null) runLink(GoalWrite.Link(picker.goalId, task.id, task.title, expectedGoal = null, goalName = goalName(picker.goalId)))
    }

    /** The move confirmation's "Move": links the task to this goal, which removes it from the other one. */
    fun confirmReplace() {
        val picker = uiState.picker ?: return
        val task = picker.replaceConfirmation ?: return
        uiState = uiState.copy(picker = picker.copy(replaceConfirmation = null))
        if (picker.inForm) return linkInForm(task)
        runLink(GoalWrite.Link(picker.goalId, task.id, task.title, expectedGoal = task.goalId, goalName = goalName(picker.goalId)))
    }

    /**
     * The sheet notice's Retry (G2), single-shot: the notice goes first, then the failed write is checked against
     * [current], the task as the sheet's live results show it now (null when it is no longer among them). A retry is
     * dropped when it is stale (another goal's write, or the task is gone from the results); it does nothing when the
     * task is already linked here; it repeats the write only while the task is still on the goal it was on when the user
     * decided ([GoalWrite.Link.expectedGoal]); and when the task's goal changed since, it goes through [requestLink]
     * again, so a task now on another goal asks "Move … to …?" instead of being moved silently.
     */
    fun retrySheetWrite(current: Task?) {
        val picker = uiState.picker ?: return
        val failed = picker.notice as? GoalsMessage.WriteFailed ?: return
        uiState = uiState.copy(picker = picker.copy(notice = null))
        // The sheet offers Retry only when this holds (noticeRetryable); checked again, as the task may have changed.
        if (current == null || !picker.noticeRetryable(current) || current.id in uiState.pendingLinks) return
        when (val write = failed.write) {
            is GoalWrite.Link -> if (current.goalId == write.expectedGoal) runLink(write) else requestLink(current)
            is GoalWrite.Unlink -> runLink(write)
            is GoalWrite.Delete, is GoalWrite.Status -> Unit
        }
    }

    /** The sheet notice's Dismiss: the notice goes; nothing is written. */
    fun dismissSheetNotice() {
        val picker = uiState.picker ?: return
        if (picker.notice != null) uiState = uiState.copy(picker = picker.copy(notice = null))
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
    fun unlink(task: Task) = runLink(GoalWrite.Unlink(task.id, task.title, goalId = task.goalId))

    private fun runLink(write: GoalWrite) {
        val taskId = when (write) {
            is GoalWrite.Link -> write.taskId
            is GoalWrite.Unlink -> write.taskId
            is GoalWrite.Delete, is GoalWrite.Status -> return
        }
        if (taskId in uiState.pendingLinks) return
        uiState = uiState.copy(pendingLinks = uiState.pendingLinks + taskId)
        launchWrite {
            val result: GoalLinkResult = try {
                when (write) {
                    is GoalWrite.Link -> dataEpoch.repeatingOnReset { goals.linkTask(write.goalId, write.taskId) }
                    is GoalWrite.Unlink -> dataEpoch.repeatingOnReset { goals.unlinkTask(write.taskId) }
                    is GoalWrite.Delete, is GoalWrite.Status -> return@launchWrite
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(pendingLinks = uiState.pendingLinks - taskId)
                post(GoalsMessage.WriteFailed(nextMessageId(), write))
                return@launchWrite
            }
            uiState = uiState.copy(pendingLinks = uiState.pendingLinks - taskId)
            when (result) {
                is GoalLinkChanged, is GoalLinkUnchanged -> Unit
                is GoalLinkTaskMissing, is GoalLinkGoalMissing -> post(GoalsMessage.LinkTargetMissing(nextMessageId(), taskId))
            }
        }
    }

    // Messages

    /**
     * Shows a link or unlink outcome (G2): inside the open link sheet as its notice (the full-height sheet would hide the
     * snackbar), replacing an older one; otherwise as the snackbar message. A failed link to another goal than the open
     * sheet's (a slow write that failed after the user moved to another goal's sheet) shows in that sheet naming its goal
     * ([GoalsMessage.LinkFailedElsewhere]), with Dismiss only, as neither Retry nor a new search there could repeat it
     * (N1, m-1). A failed link with no sheet open goes to the snackbar, which has no Retry for a link. A failed unlink for
     * the snackbar offers Retry only while its goal's details are open (N1).
     */
    private fun post(message: GoalsMessage) {
        val picker = uiState.picker
        val write = (message as? GoalsMessage.WriteFailed)?.write
        uiState = if (picker != null && write is GoalWrite.Link && write.goalId != picker.goalId) {
            val elsewhere = GoalsMessage.LinkFailedElsewhere(
                id = message.id,
                taskId = write.taskId,
                title = write.title,
                goalId = write.goalId,
                goalName = goalName(write.goalId) ?: write.goalName,
            )
            uiState.copy(picker = picker.copy(notice = elsewhere))
        } else if (picker != null) {
            uiState.copy(picker = picker.copy(notice = message))
        } else if (message is GoalsMessage.WriteFailed && message.write is GoalWrite.Unlink) {
            val open = uiState.openGoalId
            uiState.copy(message = message.copy(retryable = open != null && message.unlinksFrom(open)))
        } else {
            uiState.copy(message = message)
        }
    }

    private fun GoalsMessage.WriteFailed.unlinksFrom(goalId: GoalId): Boolean = (write as? GoalWrite.Unlink)?.goalId == goalId

    fun onMessageShown(message: GoalsMessage) {
        if (uiState.message?.id == message.id) uiState = uiState.copy(message = null)
    }

    /**
     * The snackbar's action: Retry repeats a failed delete, or a failed unlink while the open goal's details still list
     * the task (re-checked, so a task linked elsewhere since is never unlinked). A failed link offers no snackbar Retry
     * ([GoalsText.messageAction]): only the sheet can re-check it. A delete's Retry waits while the editor saves or a
     * delete runs (the snackbar stays tappable while the editor's own controls are off, R2 M2): nothing is written, and
     * the failure is shown again with its Retry, so it can be retried once the save is done.
     */
    fun onMessageAction(message: GoalsMessage) {
        onMessageShown(message)
        if (message !is GoalsMessage.WriteFailed || !message.retryable) return
        when (val write = message.write) {
            is GoalWrite.Delete -> if (uiState.isDeleting || uiState.form?.isSaving == true) {
                uiState = uiState.copy(message = message.copy(id = nextMessageId()))
            } else {
                delete(write.goalId, write.name)
            }
            is GoalWrite.Unlink -> {
                val linked = (uiState.detail as? GoalDetailState.Loaded)?.detail
                    ?.takeIf { it.summary.goal.id == write.goalId }?.linkedTasks.orEmpty()
                if (linked.any { it.id == write.taskId }) runLink(write)
            }
            is GoalWrite.Link -> Unit
            is GoalWrite.Status -> store(write)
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
        if ((form.isSaving || uiState.isDeleting) && !allowWhileSaving) return
        val changed = change(form)
        uiState = uiState.copy(form = changed)
        if (changed.toDraft() != form.toDraft() || changed.links != form.links) keeper.onChanged()
    }

    private fun nextMessageId(): Long = ++lastMessageId
}
