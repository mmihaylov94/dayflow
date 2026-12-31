package app.dayflow.lists.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.OpenForm
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.data.CategoryOperations
import app.dayflow.data.ListOperations
import app.dayflow.data.refuse
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.CategoryUnknown
import app.dayflow.lists.ImportResult
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemNeedsSubtaskChoice
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemResult
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListEditConflicts
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListNotFound
import app.dayflow.lists.ListResult
import app.dayflow.lists.ListSummary
import app.dayflow.lists.ListTextRejected
import app.dayflow.lists.ListTextValidationResult
import app.dayflow.lists.ListUnchanged
import app.dayflow.lists.ListUpdated
import app.dayflow.lists.ScheduleResult
import app.dayflow.lists.validateListText
import app.dayflow.planner.EditorKind
import app.dayflow.task.CategoryId
import app.dayflow.task.EditContext
import app.dayflow.task.EditorConflict
import app.dayflow.task.Keep
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.UnitRef
import app.dayflow.task.WeekStart
import app.dayflow.task.nextConflict
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import app.dayflow.data.keepsDataSince
import app.dayflow.data.launchWrite
import app.dayflow.data.repeatingOnReset
import kotlinx.datetime.TimeZone

/**
 * Screen state and actions of Lists: the overview, a list's detail and "Add from tasks". State is one
 * immutable [ListsUiState] in Compose snapshot state, written on the ViewModel's (main) dispatcher.
 *
 * Every write goes to [lists] and nothing is shown before storage answers; lists and items change only through the
 * observations. Each write is guarded against duplicate taps (its id joins [ListsUiState.pending], or a dialog's
 * or field's `isSaving` is set, synchronously before the coroutine starts). A failed precondition
 * ([IllegalArgumentException], such as a stale screen) only clears the guard: Retry could not succeed,
 * so no message is posted. A storage failure offers Retry: a dialog
 * says so and its Save tries again; any other write posts [ListsMessage.WriteFailed], whose action runs it again.
 *
 * The list overview is observed for the ViewModel's lifetime; the open list while its detail or import shows; the
 * import candidates only while the import shows. [clock] and [timeZone] give the week chooser's current week. Tests
 * pass their own [coroutineScope].
 */
class ListsViewModel(
    private val lists: ListOperations,
    private val clock: Clock,
    private val timeZone: () -> TimeZone,
    private val categories: CategoryOperations,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val dataEpoch: StateFlow<Long>? = null,
    private val restore: RestoreCoordinator? = null,
) : ViewModel(coroutineScope) {

    var uiState: ListsUiState by mutableStateOf(ListsUiState())
        private set

    private var listsJob: Job? = null
    private var detailJob: Job? = null
    private var candidatesJob: Job? = null
    private var lastMessageId = 0L
    private var lastRequestId = 0L
    private var lastFlowToken = 0L

    /** Something the user typed or chose here is not saved ([ListsUiState.hasChanges]), and no replacement may take it ([OpenForm]). */
    internal val hasChangedForm: Boolean get() = openForm.hasUnstoredText

    private val openForm = OpenForm(isChanged = { uiState.hasChanges }, isSaving = { uiState.isSavingChanges })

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

    /** A restore committed, or other data came in another way: the open list, its dialogs, the schedule flow and the import selection are reset (they pointed at the old data), then the new epoch is adopted. */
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
        reset()
    }

    init {
        restore?.addEditor(openForm)
        observeDataEpoch()
        observeCategories()
        observeLists()
    }

    /** Observes the category catalog for the ViewModel's lifetime (V2 section 3); a failure keeps the last one. */
    private fun observeCategories() {
        viewModelScope.launch {
            try {
                categories.observeCategories().collect { uiState = uiState.copy(categories = it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: the last catalog stays.
            }
        }
    }

    // Navigation

    /** An overview row: opens [id]'s detail with "Done (N)" collapsed. */
    fun openList(id: ListId) {
        if (uiState.screen != ListsScreen.Overview || hasOpenDialog()) return
        showDetail(id)
    }

    /** "Add from tasks" on a list's detail: shows every task, nothing selected. */
    fun openImport() {
        val screen = uiState.screen as? ListsScreen.Detail ?: return
        uiState.loadedDetail ?: return
        if (hasOpenDialog()) return
        uiState = uiState.copy(
            screen = ListsScreen.Import(screen.listId),
            importSelection = emptySet(),
            importCandidates = ImportCandidatesState.Loading,
        )
        observeCandidates()
    }

    /**
     * Back (toolbar or system) inside Lists: from the import to the detail, from the detail to the overview. Does
     * nothing on the overview, where the root returns to the week instead. Ignored while an import waits for storage.
     */
    fun back() {
        when (val screen = uiState.screen) {
            ListsScreen.Overview -> Unit
            is ListsScreen.Detail -> {
                stopDetail()
                uiState = clearTransient(uiState).copy(screen = ListsScreen.Overview)
            }
            is ListsScreen.Import -> {
                if (uiState.isImporting) return
                stopCandidates()
                uiState = uiState.copy(screen = ListsScreen.Detail(screen.listId), importSelection = emptySet())
            }
        }
    }

    /**
     * Leaves Lists (disposition 10): the root calls this whenever the planner's destination changes from Lists to
     * anything else. Clears every dialog, the schedule flow, the import selection, the quick-add text and any
     * open-task request, and returns to the overview. The list overview stays observed; the open list is observed again
     * on the next open. Writes already in flight keep running, and their results may only post a message.
     */
    fun reset() {
        stopDetail()
        stopCandidates()
        uiState = clearTransient(uiState).copy(
            screen = ListsScreen.Overview,
            detail = ListDetailState.Loading,
            openTaskRequest = null,
        )
    }

    /** Re-observes the overview after a load failure; does nothing otherwise. */
    fun retryLists() {
        if (uiState.lists != ListsOverviewState.Failed) return
        uiState = uiState.copy(lists = ListsOverviewState.Loading)
        observeLists()
    }

    /** Re-observes the open list after a load failure; does nothing otherwise. */
    fun retryDetail() {
        val id = uiState.openListId ?: return
        if (uiState.detail != ListDetailState.Failed) return
        uiState = uiState.copy(detail = ListDetailState.Loading)
        observeDetail(id)
    }

    /** Re-observes the import candidates after a load failure; does nothing otherwise. */
    fun retryImportCandidates() {
        if (uiState.screen !is ListsScreen.Import || uiState.importCandidates != ImportCandidatesState.Failed) return
        uiState = uiState.copy(importCandidates = ImportCandidatesState.Loading)
        observeCandidates()
    }

    // New list, rename and delete (overview)

    /** The overview's "New list" button: opens the dialog with List preselected. */
    fun openNewList() {
        if (uiState.screen != ListsScreen.Overview || hasOpenDialog()) return
        uiState = uiState.copy(newList = NewListDialog())
    }

    fun updateNewListName(name: String) = updateNewList { it.copy(name = name, problem = clearedRejection(it.problem)) }

    fun selectNewListKind(kind: ListKind) = updateNewList { it.copy(kind = kind) }

    /** Cancel, Back or tapping outside the dialog. Ignored while it saves. */
    fun dismissNewList() {
        val dialog = uiState.newList ?: return
        if (!dialog.isSaving) uiState = uiState.copy(newList = null)
    }

    /**
     * "Create": validates the name ([validateListText]) and creates the list. A rejected name stays in the field with
     * its error. On success the dialog closes and the new list opens.
     */
    fun createList() {
        val dialog = uiState.newList ?: return
        if (dialog.isSaving) return
        val problem = localProblem(dialog.name)
        if (problem != null) {
            uiState = uiState.copy(newList = dialog.copy(problem = problem))
            return
        }
        uiState = uiState.copy(newList = dialog.copy(isSaving = true, problem = null))
        launchWrite {
            val result = try {
                dataEpoch.repeatingOnReset { lists.createList(dialog.name, dialog.kind) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateNewList(whileSaving = true) { it.copy(isSaving = false, problem = EntryProblem.Failed) }
                return@launchWrite
            }
            when (result) {
                is ListCreated -> if (uiState.newList?.isSaving == true) {
                    uiState = uiState.copy(newList = null)
                    if (uiState.screen == ListsScreen.Overview && !hasOpenDialog()) showDetail(result.list.id)
                }
                is ListTextRejected -> updateNewList(whileSaving = true) {
                    it.copy(isSaving = false, problem = EntryProblem.Rejected(result.error))
                }
                else -> updateNewList(whileSaving = true) { it.copy(isSaving = false, problem = EntryProblem.Failed) }
            }
        }
    }

    /** An overview row's "Rename": opens the dialog on the list's name. */
    fun requestRename(summary: ListSummary) {
        if (uiState.screen != ListsScreen.Overview || hasOpenDialog() || uiState.isPending(summary.list.id)) return
        uiState = uiState.copy(rename = RenameListDialog(summary.list.id, summary.list.name))
    }

    fun updateRenameName(name: String) {
        val dialog = uiState.rename ?: return
        if (dialog.isSaving) return
        uiState = uiState.copy(rename = dialog.copy(name = name, problem = clearedRejection(dialog.problem)))
    }

    fun dismissRename() {
        val dialog = uiState.rename ?: return
        if (!dialog.isSaving) uiState = uiState.copy(rename = null)
    }

    /** "Save" in the rename dialog; a missing list closes it with "This list no longer exists." */
    fun saveRename() = saveRename(confirmed = false)

    /** The rename or item dialog's answer in its conflict question; nothing is written yet. */
    fun answerConflict(ref: UnitRef, keep: Keep) = updateQuestion { it.answer(ref, keep) }

    /** "Keep editing", Back or a tap outside the question: the dialog again, nothing written. */
    fun dismissConflict() = updateQuestion { it.copy(isOpen = false) }

    /** The question's Save, once it is answered. */
    fun saveWithAnswers() {
        val question = uiState.rename?.conflict ?: uiState.itemEdit?.conflict ?: return
        if (!question.isOpen || !question.isComplete) return
        if (uiState.rename != null) saveRename(confirmed = true) else saveItemEdit(confirmed = true)
    }

    private inline fun updateQuestion(change: (EditorConflict) -> EditorConflict) {
        val rename = uiState.rename
        val edit = uiState.itemEdit
        when {
            rename != null -> if (!rename.isSaving) uiState = uiState.copy(rename = rename.copy(conflict = rename.conflict?.let(change)))
            edit != null -> if (!edit.isSaving) uiState = uiState.copy(itemEdit = edit.copy(conflict = edit.conflict?.let(change)))
        }
    }

    private fun saveRename(confirmed: Boolean) {
        updateQuestion { it.copy(isConfirmed = confirmed, isOpen = false) }
        val dialog = uiState.rename ?: return
        if (dialog.isSaving) return
        val problem = localProblem(dialog.name)
        if (problem != null) {
            uiState = uiState.copy(rename = dialog.copy(problem = problem))
            return
        }
        uiState = uiState.copy(rename = dialog.copy(isSaving = true, problem = null))
        launchWrite {
            val result: ListResult = try {
                dataEpoch.repeatingOnReset {
                    lists.renameList(dialog.listId, dialog.name, EditContext(dialog.baseline, dialog.conflict?.resolutions.orEmpty()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateRename(dialog) { it.copy(isSaving = false, problem = EntryProblem.Failed) }
                return@launchWrite
            }
            when (result) {
                is ListUpdated, is ListUnchanged -> closeRename(dialog)
                is ListTextRejected -> updateRename(dialog) {
                    it.copy(isSaving = false, problem = EntryProblem.Rejected(result.error))
                }
                is ListNotFound -> {
                    closeRename(dialog)
                    postMessage {
                        if (dialog.name == dialog.baseline) ListsMessage.ListMissing(it) else ListsMessage.EditedGone(it, EditorKind.LIST)
                    }
                }
                is ListEditConflicts -> updateRename(dialog) {
                    it.copy(isSaving = false, conflict = nextConflict(it.conflict, result.units))
                }
                else -> updateRename(dialog) { it.copy(isSaving = false, problem = EntryProblem.Failed) }
            }
        }
    }

    /** An overview row's "Delete": asks first; for a List the question says scheduled tasks stay. */
    fun requestDeleteList(summary: ListSummary) {
        if (uiState.screen != ListsScreen.Overview || hasOpenDialog() || uiState.isPending(summary.list.id)) return
        uiState = uiState.copy(
            deleteListConfirm = DeleteListConfirmation(
                listId = summary.list.id,
                name = summary.list.name,
                kind = summary.list.kind,
            ),
        )
    }

    fun dismissDeleteList() {
        if (uiState.deleteListConfirm != null) uiState = uiState.copy(deleteListConfirm = null)
    }

    /** Hides the question and deletes the list; its row goes when storage confirms. A failure offers Retry. */
    fun confirmDeleteList() {
        val confirm = uiState.deleteListConfirm ?: return
        uiState = uiState.copy(deleteListConfirm = null)
        perform(ListWrite.DeleteList(confirm.listId, confirm.name))
    }

    // Items

    /** The quick-add field's text. Its problem clears as the user types. */
    fun updateQuickAdd(text: String) {
        val entry = uiState.quickAdd
        uiState = uiState.copy(quickAdd = entry.copy(text = text, problem = clearedRejection(entry.problem)))
    }

    /**
     * The quick-add's Add (or the keyboard action): appends the text as an item. Ignored while an add waits for
     * storage, so rapid taps add one item (AC-59). A rejected title stays with its error; success clears the field
     * (when it still holds the added text), keeping it focused for the next item.
     */
    fun submitQuickAdd() {
        val detail = editableDetail() ?: return
        val entry = uiState.quickAdd
        if (entry.isSaving) return
        val problem = localProblem(entry.text)
        if (problem != null) {
            uiState = uiState.copy(quickAdd = entry.copy(problem = problem))
            return
        }
        uiState = uiState.copy(quickAdd = entry.copy(isSaving = true, problem = null))
        addItem(detail.list.id, entry.text)
    }

    /**
     * A List item's checkbox or swipe: checks or unchecks it by the opposite of its latest shown state. Checking a linked
     * item whose task has open checklist items opens [ListsUiState.subtaskChoice] instead (D-91, AC-TA37). Ignored while
     * that dialog shows.
     */
    fun toggleChecked(item: ListItem) {
        val detail = editableDetail() ?: return
        if (!detail.list.kind.supportsCheckOff || uiState.subtaskChoice != null) return
        val shown = uiState.shownItem(item.id) ?: return
        perform(ListWrite.SetChecked(shown.id, shown.title, !shown.isChecked))
    }

    /**
     * The "Complete open subtasks too?" answer for a linked item: hides the dialog and checks the item again with
     * [choice], which completes its task accordingly (AC-TA38, AC-TA39). The row's pending guard keeps a repeated answer
     * to one write. Ignored while no dialog shows.
     */
    fun chooseOpenSubtasks(choice: OpenSubtaskChoice) {
        val prompt = uiState.subtaskChoice ?: return
        uiState = uiState.copy(subtaskChoice = null)
        perform(ListWrite.SetChecked(prompt.itemId, prompt.title, checked = true, choice = choice))
    }

    /** The dialog's Cancel, Back or a tap outside (AC-TA40): hides it; nothing is written. */
    fun cancelOpenSubtasks() {
        if (uiState.subtaskChoice != null) uiState = uiState.copy(subtaskChoice = null)
    }

    /** Opens or closes a List's "Done (N)" section. */
    fun toggleDoneExpanded() {
        uiState = uiState.copy(isDoneExpanded = !uiState.isDoneExpanded)
    }

    /** "Move up" or "Move down" (menu or accessibility action): moves the item to [toIndex], a row's target. */
    fun moveItem(item: ListItem, toIndex: Int) {
        editableDetail() ?: return
        val shown = uiState.shownItem(item.id) ?: return
        if (shown.position == toIndex) return
        perform(ListWrite.MoveItem(shown.id, shown.title, toIndex))
    }

    /** Tapping an item or its "Edit": opens the title dialog. */
    fun requestEditItem(item: ListItem) {
        editableDetail() ?: return
        if (hasOpenDialog() || uiState.isPending(item.id)) return
        val shown = uiState.shownItem(item.id) ?: return
        uiState = uiState.copy(itemEdit = ItemEditDialog(shown.id, shown.title))
    }

    fun updateItemEditTitle(title: String) {
        val dialog = uiState.itemEdit ?: return
        if (dialog.isSaving) return
        uiState = uiState.copy(itemEdit = dialog.copy(title = title, problem = clearedRejection(dialog.problem)))
    }

    fun dismissItemEdit() {
        val dialog = uiState.itemEdit ?: return
        if (!dialog.isSaving) uiState = uiState.copy(itemEdit = null)
    }

    /** "Save" in the item dialog; a missing item closes it with "This item no longer exists." */
    fun saveItemEdit() = saveItemEdit(confirmed = false)

    private fun saveItemEdit(confirmed: Boolean) {
        updateQuestion { it.copy(isConfirmed = confirmed, isOpen = false) }
        val dialog = uiState.itemEdit ?: return
        if (dialog.isSaving) return
        val problem = localProblem(dialog.title)
        if (problem != null) {
            uiState = uiState.copy(itemEdit = dialog.copy(problem = problem))
            return
        }
        uiState = uiState.copy(itemEdit = dialog.copy(isSaving = true, problem = null))
        launchWrite {
            val result: ItemResult = try {
                dataEpoch.repeatingOnReset {
                    lists.editItem(dialog.itemId, dialog.title, EditContext(dialog.baseline, dialog.conflict?.resolutions.orEmpty()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateItemEdit(dialog) { it.copy(isSaving = false, problem = EntryProblem.Failed) }
                return@launchWrite
            }
            when (result) {
                is ItemUpdated, is ItemUnchanged -> closeItemEdit(dialog)
                is ListTextRejected -> updateItemEdit(dialog) {
                    it.copy(isSaving = false, problem = EntryProblem.Rejected(result.error))
                }
                is ItemNotFound -> {
                    closeItemEdit(dialog)
                    postMessage {
                        if (dialog.title == dialog.baseline) ListsMessage.ItemMissing(it) else ListsMessage.EditedGone(it, EditorKind.LIST_ITEM)
                    }
                }
                is ListEditConflicts -> updateItemEdit(dialog) {
                    it.copy(isSaving = false, conflict = nextConflict(it.conflict, result.units))
                }
                else -> updateItemEdit(dialog) { it.copy(isSaving = false, problem = EntryProblem.Failed) }
            }
        }
    }

    /** "Delete" or a right-to-left swipe: asks first; a linked item's question says the task stays (U-4). */
    fun requestDeleteItem(item: ListItem) {
        editableDetail() ?: return
        if (hasOpenDialog() || uiState.isPending(item.id)) return
        val shown = uiState.shownItem(item.id) ?: return
        uiState = uiState.copy(deleteItemConfirm = DeleteItemConfirmation(shown.id, shown.title, shown.link != null))
    }

    fun dismissDeleteItem() {
        if (uiState.deleteItemConfirm != null) uiState = uiState.copy(deleteItemConfirm = null)
    }

    /** Hides the question and deletes the item; its row goes when storage confirms. A failure offers Retry. */
    fun confirmDeleteItem() {
        val confirm = uiState.deleteItemConfirm ?: return
        uiState = uiState.copy(deleteItemConfirm = null)
        perform(ListWrite.DeleteItem(confirm.itemId, confirm.title))
    }

    // Schedule as task (List kind, unlinked items, U-3)

    /** "Schedule as task" on an unlinked item, checked or not: opens the category sheet. */
    fun requestSchedule(item: ListItem) {
        val detail = editableDetail() ?: return
        if (!detail.list.kind.supportsCheckOff || hasOpenDialog() || uiState.isPending(item.id)) return
        val shown = uiState.shownItem(item.id) ?: return
        if (shown.link != null) return
        uiState = uiState.copy(schedule = ScheduleFlow.ChooseCategory(++lastFlowToken, shown.id))
    }

    /** The category sheet's choice: opens the week chooser on the current week. */
    fun chooseScheduleCategory(category: CategoryId) {
        val flow = uiState.schedule as? ScheduleFlow.ChooseCategory ?: return
        val current = WeekStart.current(clock, timeZone())
        uiState = uiState.copy(
            schedule = ScheduleFlow.ChooseWeek(flow.token, flow.itemId, category, current, current),
        )
    }

    fun moveScheduleToPreviousWeek() = updateScheduleWeek { it.copy(week = it.week.previous()) }

    fun moveScheduleToNextWeek() = updateScheduleWeek { it.copy(week = it.week.next()) }

    fun selectScheduleWeek(week: WeekStart) = updateScheduleWeek { it.copy(week = week) }

    /** Closes the sheet (scrim, swipe or Back) without scheduling. Ignored while the schedule waits for storage. */
    fun dismissSchedule() {
        val flow = uiState.schedule ?: return
        if (flow is ScheduleFlow.ChooseWeek && flow.isBusy) return
        uiState = uiState.copy(schedule = null)
    }

    /**
     * The chooser's "Schedule": one [ListOperations.scheduleItem] call. Sets [ScheduleFlow.ChooseWeek.isBusy]
     * synchronously, the duplicate-tap guard. The flow closes on every outcome: a new task posts "Scheduled in {range}"
     * with Show; an item that is already linked asks the root to open the existing task over the list (AC-63), only if
     * this flow is still the open one; a missing item posts "This item no longer exists."; a failure offers Retry.
     */
    fun confirmSchedule() {
        val flow = uiState.schedule as? ScheduleFlow.ChooseWeek ?: return
        if (flow.isBusy) return
        val title = uiState.shownItem(flow.itemId)?.title.orEmpty()
        uiState = uiState.copy(schedule = flow.copy(isBusy = true))
        schedule(ListWrite.Schedule(flow.itemId, title, flow.category, flow.week), flow.token)
    }

    /** Clears the open-task request if [id] is still the current one, once the root has handled it. */
    fun acknowledgeOpenTaskRequest(id: Long) {
        if (uiState.openTaskRequest?.id == id) uiState = uiState.copy(openTaskRequest = null)
    }

    // Import

    /** Selects or clears [task] (a selection checkbox, never completion). */
    fun toggleImportSelection(task: Task) {
        if (uiState.screen !is ListsScreen.Import || uiState.isImporting) return
        val candidates = (uiState.importCandidates as? ImportCandidatesState.Loaded)?.tasks ?: return
        if (candidates.none { it.id == task.id }) return
        val selection = uiState.importSelection
        uiState = uiState.copy(importSelection = if (task.id in selection) selection - task.id else selection + task.id)
    }

    /**
     * "Add N to list": one [ListOperations.addFromTasks] call for the selection. Sets [ListsUiState.isImporting]
     * synchronously, the duplicate-tap guard. Success returns to the detail with "Added N items[, M already on the
     * list]"; a failure keeps the selection and offers Retry.
     */
    fun confirmImport() {
        val screen = uiState.screen as? ListsScreen.Import ?: return
        if (uiState.isImporting || uiState.importSelection.isEmpty()) return
        uiState = uiState.copy(isImporting = true)
        runImport(ListWrite.Import(screen.listId, uiState.importSelection))
    }

    // Messages

    /** Clears [message] if it is still the current one, then runs its Retry. Show is handled by the root. */
    fun onMessageAction(message: ListsMessage) {
        if (uiState.message?.id != message.id) return
        uiState = uiState.copy(message = null)
        if (message is ListsMessage.WriteFailed) retry(message.write)
    }

    /** Clears [message] if it is still the current one. */
    fun onMessageShown(message: ListsMessage) {
        if (uiState.message?.id == message.id) uiState = uiState.copy(message = null)
    }

    // Internals

    private fun retry(write: ListWrite) {
        when (write) {
            is ListWrite.AddItem -> {
                if (uiState.quickAdd.isSaving) return
                uiState = uiState.copy(quickAdd = uiState.quickAdd.copy(isSaving = true, problem = null))
                addItem(write.listId, write.title)
            }
            is ListWrite.Schedule -> schedule(write, token = null)
            is ListWrite.Import -> {
                if (uiState.isImporting) return
                uiState = uiState.copy(isImporting = true)
                runImport(write)
            }
            else -> perform(write)
        }
    }

    /** The pending key of a write that targets one row; quick-add and import have their own guards. */
    private fun pendingKey(write: ListWrite): String? = when (write) {
        is ListWrite.SetChecked -> write.itemId.value
        is ListWrite.MoveItem -> write.itemId.value
        is ListWrite.DeleteItem -> write.itemId.value
        is ListWrite.DeleteList -> write.listId.value
        is ListWrite.Schedule -> write.itemId.value
        is ListWrite.AddItem, is ListWrite.Import -> null
    }

    /**
     * Runs a row write ([pendingKey] not null) unless the same row already has one in flight. Not-found outcomes are
     * left to the observations, except a missing list or item the user acted on, which posts its message.
     */
    private fun perform(write: ListWrite) {
        val key = checkNotNull(pendingKey(write))
        if (key in uiState.pending) return
        uiState = uiState.copy(pending = uiState.pending + key)
        launchWrite {
            try {
                when (write) {
                    is ListWrite.SetChecked ->
                        onItemResult(dataEpoch.repeatingOnReset { lists.setItemChecked(write.itemId, write.checked, write.choice) }, write)
                    is ListWrite.MoveItem -> dataEpoch.repeatingOnReset { lists.moveItem(write.itemId, write.toIndex) }
                    is ListWrite.DeleteItem -> dataEpoch.repeatingOnReset { lists.deleteItem(write.itemId) }
                    is ListWrite.DeleteList -> dataEpoch.repeatingOnReset { lists.deleteList(write.listId) }
                    is ListWrite.AddItem, is ListWrite.Import, is ListWrite.Schedule -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                // A failed precondition (for example a stale screen): Retry cannot succeed.
            } catch (e: Exception) {
                postMessage { ListsMessage.WriteFailed(it, write) }
            } finally {
                uiState = uiState.copy(pending = uiState.pending - key)
            }
        }
    }

    /**
     * A missing list or item posts its message. [ItemNeedsSubtaskChoice] opens the completion dialog for [write]'s item,
     * only while that item still shows and no other dialog is open.
     */
    private fun onItemResult(result: ItemResult, write: ListWrite.SetChecked) {
        when (result) {
            is ItemNotFound -> postMessage { ListsMessage.ItemMissing(it) }
            is ListNotFound -> postMessage { ListsMessage.ListMissing(it) }
            is ItemNeedsSubtaskChoice ->
                if (uiState.shownItem(write.itemId) != null && !hasOpenDialog()) {
                    uiState = uiState.copy(
                        subtaskChoice = ListSubtaskChoicePrompt(write.itemId, result.item.title, result.open, result.total),
                    )
                }
            is ItemAdded, is ItemUpdated, is ItemUnchanged, is ItemDeleted, is ListTextRejected,
            is ListEditConflicts -> Unit
        }
    }

    /** The quick-add's write; `quickAdd.isSaving` is already set. */
    private fun addItem(listId: ListId, title: String) {
        launchWrite {
            var problem: EntryProblem? = null
            try {
                when (val result = dataEpoch.repeatingOnReset { lists.addItem(listId, title) }) {
                    is ItemAdded -> if (uiState.screen == ListsScreen.Detail(listId)) {
                        clearEntryText(title)
                    }
                    is ListTextRejected -> problem = EntryProblem.Rejected(result.error)
                    is ListNotFound -> postMessage { ListsMessage.ListMissing(it) }
                    else -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                // A failed precondition (for example a stale screen): Retry cannot succeed.
            } catch (e: Exception) {
                postMessage { ListsMessage.WriteFailed(it, ListWrite.AddItem(listId, title)) }
            } finally {
                // A rejection is shown only while the same list's detail still shows (not after reset or Back).
                if (uiState.screen != ListsScreen.Detail(listId)) problem = null
                val entry = uiState.quickAdd
                uiState = uiState.copy(quickAdd = entry.copy(isSaving = false, problem = problem ?: entry.problem))
            }
        }
    }

    /** Clears the quick-add field after a successful add, unless the user has typed something else since. */
    private fun clearEntryText(added: String) {
        val entry = uiState.quickAdd
        if (entry.text != added) return
        uiState = uiState.copy(quickAdd = entry.copy(text = "", problem = null))
    }

    /**
     * Schedules [write]'s item. [token] is the flow that asked (null for a message's Retry). Only that flow, while
     * still open, closes and may ask to open an already linked task; a Retry asks only while a list's detail shows.
     */
    private fun schedule(write: ListWrite.Schedule, token: Long?) {
        val key = write.itemId.value
        if (key in uiState.pending) {
            // Another write of this item is in flight: the sheet that asked stays open and usable.
            val flow = uiState.schedule as? ScheduleFlow.ChooseWeek
            if (token != null && flow?.token == token) uiState = uiState.copy(schedule = flow.copy(isBusy = false))
            return
        }
        uiState = uiState.copy(pending = uiState.pending + key)
        launchWrite {
            var rejected = false
            val result: ScheduleResult? = try {
                dataEpoch.repeatingOnReset { lists.scheduleItem(write.itemId, write.category, write.week) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                rejected = true
                null
            } catch (e: Exception) {
                null
            } finally {
                uiState = uiState.copy(pending = uiState.pending - key)
            }
            val isOwnFlow = token != null && uiState.schedule?.token == token
            if (isOwnFlow) uiState = uiState.copy(schedule = null)
            when (result) {
                null -> if (!rejected) postMessage { ListsMessage.WriteFailed(it, write) }
                is ItemScheduled -> {
                    val week = result.task.weekStart ?: write.week
                    postMessage { ListsMessage.Scheduled(it, week, result.task.categoryId, result.task.id) }
                }
                is AlreadyScheduled -> {
                    val mayOpen = if (token != null) isOwnFlow else uiState.screen is ListsScreen.Detail
                    if (mayOpen) {
                        uiState = uiState.copy(openTaskRequest = OpenTaskRequest(++lastRequestId, result.task.id))
                    }
                }
                is ItemNotFound -> postMessage { ListsMessage.ItemMissing(it) }
                // The category was deleted meanwhile: nothing was written; the category sheet asks again with "This
                // category no longer exists." (plan section 6).
                is CategoryUnknown -> if (uiState.screen is ListsScreen.Detail && uiState.schedule == null) {
                    uiState = uiState.copy(
                        schedule = ScheduleFlow.ChooseCategory(++lastFlowToken, write.itemId, categoryGone = true),
                    )
                }
            }
        }
    }

    /** The import's write; `isImporting` is already set. */
    private fun runImport(write: ListWrite.Import) {
        launchWrite {
            var rejected = false
            val result: ImportResult? = try {
                dataEpoch.repeatingOnReset { lists.addFromTasks(write.listId, write.taskIds) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                rejected = true
                null
            } catch (e: Exception) {
                null
            } finally {
                uiState = uiState.copy(isImporting = false)
            }
            val onImport = uiState.screen == ListsScreen.Import(write.listId)
            when (result) {
                null -> if (!rejected) postMessage { ListsMessage.WriteFailed(it, write) }
                is ItemsImported -> {
                    if (onImport) {
                        stopCandidates()
                        uiState = uiState.copy(screen = ListsScreen.Detail(write.listId), importSelection = emptySet())
                    }
                    postMessage {
                        ListsMessage.Imported(
                            id = it,
                            added = result.added.size,
                            alreadyOnList = result.skippedAlreadyOnList,
                            repeatedInSelection = result.skippedRepeatedInSelection,
                            missing = result.missing.size,
                        )
                    }
                }
                is ListNotFound -> {
                    if (onImport) {
                        stopCandidates()
                        uiState = uiState.copy(screen = ListsScreen.Detail(write.listId), importSelection = emptySet())
                    }
                    postMessage { ListsMessage.ListMissing(it) }
                }
            }
        }
    }

    /** The open list's detail while its items may be edited: loaded and on its detail screen. */
    private fun editableDetail() = uiState.loadedDetail?.takeIf { uiState.screen is ListsScreen.Detail }

    private fun hasOpenDialog(): Boolean = with(uiState) {
        newList != null || rename != null || deleteListConfirm != null || itemEdit != null ||
            deleteItemConfirm != null || schedule != null || subtaskChoice != null
    }

    private fun showDetail(id: ListId) {
        uiState = clearTransient(uiState).copy(
            screen = ListsScreen.Detail(id),
            detail = ListDetailState.Loading,
            isDoneExpanded = false,
        )
        observeDetail(id)
    }

    /** [state] without dialogs, the schedule flow, the import selection and the quick-add text. */
    private fun clearTransient(state: ListsUiState): ListsUiState = state.copy(
        newList = null,
        rename = null,
        deleteListConfirm = null,
        itemEdit = null,
        deleteItemConfirm = null,
        schedule = null,
        subtaskChoice = null,
        importSelection = emptySet(),
        quickAdd = TextEntry(isSaving = state.quickAdd.isSaving),
    )

    private fun observeLists() {
        listsJob?.cancel()
        listsJob = viewModelScope.launch {
            try {
                lists.observeLists().collect { uiState = uiState.copy(lists = ListsOverviewState.Loaded(it)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(lists = ListsOverviewState.Failed)
            }
        }
    }

    private fun observeDetail(id: ListId) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            try {
                lists.observeList(id).collect { detail ->
                    if (uiState.openListId != id) return@collect
                    uiState = uiState.copy(
                        detail = if (detail == null) ListDetailState.Missing else ListDetailState.Loaded(detail),
                    )
                    // The completion dialog closes with its item (AC-TA44).
                    uiState.subtaskChoice?.let { prompt ->
                        if (uiState.shownItem(prompt.itemId) == null) uiState = uiState.copy(subtaskChoice = null)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (uiState.openListId == id) uiState = uiState.copy(detail = ListDetailState.Failed)
            }
        }
    }

    private fun stopDetail() {
        detailJob?.cancel()
        detailJob = null
    }

    private fun observeCandidates() {
        candidatesJob?.cancel()
        candidatesJob = viewModelScope.launch {
            try {
                lists.observeImportCandidates().collect { tasks ->
                    val ids = tasks.mapTo(HashSet()) { it.id }
                    uiState = uiState.copy(
                        importCandidates = ImportCandidatesState.Loaded(tasks),
                        importSelection = uiState.importSelection.intersect(ids),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(importCandidates = ImportCandidatesState.Failed)
            }
        }
    }

    private fun stopCandidates() {
        candidatesJob?.cancel()
        candidatesJob = null
    }

    private inline fun updateNewList(whileSaving: Boolean = false, change: (NewListDialog) -> NewListDialog) {
        val dialog = uiState.newList ?: return
        if (dialog.isSaving != whileSaving) return
        uiState = uiState.copy(newList = change(dialog))
    }

    /** Applies [change] only while the rename dialog is still the one that started the save. */
    private inline fun updateRename(started: RenameListDialog, change: (RenameListDialog) -> RenameListDialog) {
        val dialog = uiState.rename ?: return
        if (dialog.listId != started.listId || !dialog.isSaving) return
        uiState = uiState.copy(rename = change(dialog))
    }

    private fun closeRename(started: RenameListDialog) {
        val dialog = uiState.rename ?: return
        if (dialog.listId == started.listId && dialog.isSaving) uiState = uiState.copy(rename = null)
    }

    /** Applies [change] only while the item dialog is still the one that started the save. */
    private inline fun updateItemEdit(started: ItemEditDialog, change: (ItemEditDialog) -> ItemEditDialog) {
        val dialog = uiState.itemEdit ?: return
        if (dialog.itemId != started.itemId || !dialog.isSaving) return
        uiState = uiState.copy(itemEdit = change(dialog))
    }

    private fun closeItemEdit(started: ItemEditDialog) {
        val dialog = uiState.itemEdit ?: return
        if (dialog.itemId == started.itemId && dialog.isSaving) uiState = uiState.copy(itemEdit = null)
    }

    private inline fun updateScheduleWeek(change: (ScheduleFlow.ChooseWeek) -> ScheduleFlow.ChooseWeek) {
        val flow = uiState.schedule as? ScheduleFlow.ChooseWeek ?: return
        if (flow.isBusy) return
        uiState = uiState.copy(schedule = change(flow))
    }

    private inline fun postMessage(create: (Long) -> ListsMessage) {
        uiState = uiState.copy(message = create(++lastMessageId))
    }
}

/** The shared validation's rejection of [text] as an [EntryProblem], or null when it is valid. */
private fun localProblem(text: String): EntryProblem? =
    (validateListText(text) as? ListTextValidationResult.Invalid)?.let { EntryProblem.Rejected(it.error) }

/** A text rejection clears once the user edits the text; a storage failure stays until the next Save. */
private fun clearedRejection(problem: EntryProblem?): EntryProblem? =
    if (problem is EntryProblem.Rejected) null else problem
