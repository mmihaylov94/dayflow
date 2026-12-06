package app.dayflow.lists.ui

import app.dayflow.lists.ListDetail
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListSummary
import app.dayflow.lists.ListTextError
import app.dayflow.lists.TripId
import app.dayflow.lists.TripItemId
import app.dayflow.lists.TripPhase
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart

/**
 * Everything Lists shows. Kept for the ViewModel's lifetime, so it survives rotation but not process death (D-25); an
 * active trip itself is stored and restored from the database. Nothing here is shown optimistically: lists, items and
 * trips change only when storage emits.
 */
data class ListsUiState(
    val screen: ListsScreen = ListsScreen.Overview,
    /** Every list, observed for the ViewModel's lifetime. */
    val lists: ListsOverviewState = ListsOverviewState.Loading,
    /** The open list (with its trip), observed while [screen] is its detail or import. */
    val detail: ListDetailState = ListDetailState.Loading,
    /** Whether a List's "Done (N)" section is open; it starts collapsed whenever a list opens. */
    val isDoneExpanded: Boolean = false,
    /** The "New list" dialog; null while hidden. */
    val newList: NewListDialog? = null,
    /** The "Rename list" dialog; null while hidden. */
    val rename: RenameListDialog? = null,
    /** The list delete confirmation; null while hidden. */
    val deleteListConfirm: DeleteListConfirmation? = null,
    /** The item title dialog; null while hidden. */
    val itemEdit: ItemEditDialog? = null,
    /** The item delete confirmation; null while hidden. */
    val deleteItemConfirm: DeleteItemConfirmation? = null,
    /** The finish confirmation, asked only while chosen trip items are still unbought; null while hidden. */
    val finishTripConfirm: FinishTripConfirmation? = null,
    /** The "Schedule as task" flow (category, then week); null while hidden. */
    val schedule: ScheduleFlow? = null,
    /** The pinned quick-add field of a list's detail. */
    val quickAdd: TextEntry = TextEntry(),
    /** The trip's "Add extra" field. */
    val extra: TextEntry = TextEntry(),
    /** Import candidates: every task, observed while the import shows. */
    val importCandidates: ImportCandidatesState = ImportCandidatesState.Loading,
    /** The import's selected tasks; nothing is preselected. */
    val importSelection: Set<TaskId> = emptySet(),
    /** An import is waiting for storage; the import ignores further input meanwhile. */
    val isImporting: Boolean = false,
    /**
     * Ids (list, item, trip or trip item, as their string value) with a write in flight. Their rows and actions are
     * off meanwhile, which is also the duplicate-tap guard.
     */
    val pending: Set<String> = emptySet(),
    /** A one-shot snackbar message, cleared by its id. */
    val message: ListsMessage? = null,
    /**
     * A one-shot request for the root to open a task's editor over Lists (scheduling an item that is already linked,
     * AC-63); cleared by its id.
     */
    val openTaskRequest: OpenTaskRequest? = null,
) {
    /** The list whose detail or import shows; null on the overview. */
    val openListId: ListId?
        get() = when (val s = screen) {
            ListsScreen.Overview -> null
            is ListsScreen.Detail -> s.listId
            is ListsScreen.Import -> s.listId
        }

    /** The loaded detail of the open list, or null while it is loading, missing or failed. */
    val loadedDetail: ListDetail?
        get() = (detail as? ListDetailState.Loaded)?.detail?.takeIf { it.list.id == openListId }

    fun isPending(id: ListId): Boolean = id.value in pending

    fun isPending(id: ListItemId): Boolean = id.value in pending

    fun isPending(id: TripId): Boolean = id.value in pending

    fun isPending(id: TripItemId): Boolean = id.value in pending
}

/** What Lists shows. Back goes from [Import] to [Detail], from [Detail] to [Overview], and from there to the week. */
sealed interface ListsScreen {
    data object Overview : ListsScreen

    /** A list: its items, or its active trip for a Shopping list or Checklist. */
    data class Detail(val listId: ListId) : ListsScreen

    /** "Add from tasks" for [listId]. */
    data class Import(val listId: ListId) : ListsScreen
}

sealed interface ListsOverviewState {
    data object Loading : ListsOverviewState

    data class Loaded(val lists: List<ListSummary>) : ListsOverviewState

    /** The query failed; the screen offers Try again. */
    data object Failed : ListsOverviewState
}

sealed interface ListDetailState {
    data object Loading : ListDetailState

    data class Loaded(val detail: ListDetail) : ListDetailState

    /** No list has the open id (it was deleted). */
    data object Missing : ListDetailState

    /** The query failed; the screen offers Try again. */
    data object Failed : ListDetailState
}

sealed interface ImportCandidatesState {
    data object Loading : ImportCandidatesState

    data class Loaded(val tasks: List<Task>) : ImportCandidatesState

    /** The query failed; the screen offers Try again. */
    data object Failed : ImportCandidatesState
}

/**
 * A dialog's or field's save problem: a text rejection (shown under the field) or a storage failure (the dialog says
 * so and Save tries again).
 */
sealed interface EntryProblem {
    data class Rejected(val error: ListTextError) : EntryProblem

    data object Failed : EntryProblem
}

/** A single-line text field with its problem and in-flight flag. [isSaving] is the duplicate-tap guard. */
data class TextEntry(val text: String = "", val problem: EntryProblem? = null, val isSaving: Boolean = false)

/** "New list": a name and one of the three kinds, fixed after creation (U-1). List is preselected. */
data class NewListDialog(
    val name: String = "",
    val kind: ListKind = ListKind.LIST,
    val problem: EntryProblem? = null,
    val isSaving: Boolean = false,
)

data class RenameListDialog(
    val listId: ListId,
    val name: String,
    val problem: EntryProblem? = null,
    val isSaving: Boolean = false,
)

/**
 * The list delete question; [hasTrip] adds that the trip in progress is discarded, and only a [ListKind.LIST] (the
 * only kind with scheduled tasks) says that scheduled tasks stay.
 */
data class DeleteListConfirmation(val listId: ListId, val name: String, val hasTrip: Boolean, val kind: ListKind)

data class ItemEditDialog(
    val itemId: ListItemId,
    val title: String,
    val problem: EntryProblem? = null,
    val isSaving: Boolean = false,
)

/** The item delete question; [isLinked] adds that the scheduled task stays in the planner. */
data class DeleteItemConfirmation(val itemId: ListItemId, val title: String, val isLinked: Boolean)

/** The finish question while [unboughtCount] chosen items are not yet bought (or done). */
data class FinishTripConfirmation(val tripId: TripId, val unboughtCount: Int, val kind: ListKind)

/** "Schedule as task" (U-3): the category sheet, then the week chooser. [token] identifies one run of the flow. */
sealed interface ScheduleFlow {
    val token: Long
    val itemId: ListItemId

    data class ChooseCategory(override val token: Long, override val itemId: ListItemId) : ScheduleFlow

    /** The week chooser on [week], which starts on [currentWeek]. [isBusy] while the schedule waits for storage. */
    data class ChooseWeek(
        override val token: Long,
        override val itemId: ListItemId,
        val category: Category,
        val week: WeekStart,
        val currentWeek: WeekStart,
        val isBusy: Boolean = false,
    ) : ScheduleFlow
}

/** A one-shot request to open [taskId]'s editor over Lists. [id] is unique per request. */
data class OpenTaskRequest(val id: Long, val taskId: TaskId)

/** A write that failed and that a message's Retry runs again with the same arguments. */
sealed interface ListWrite {
    data class AddItem(val listId: ListId, val title: String) : ListWrite

    data class SetChecked(val itemId: ListItemId, val title: String, val checked: Boolean) : ListWrite

    data class MoveItem(val itemId: ListItemId, val title: String, val toIndex: Int) : ListWrite

    data class DeleteItem(val itemId: ListItemId, val title: String) : ListWrite

    data class DeleteList(val listId: ListId, val name: String) : ListWrite

    data class Schedule(val itemId: ListItemId, val title: String, val category: Category, val week: WeekStart) :
        ListWrite

    data class Import(val listId: ListId, val taskIds: Set<TaskId>) : ListWrite

    data class StartTrip(val listId: ListId) : ListWrite

    data class SetSkipped(val tripItemId: TripItemId, val title: String, val skipped: Boolean) : ListWrite

    data class SetBought(val tripItemId: TripItemId, val title: String, val bought: Boolean) : ListWrite

    data class AddExtra(val tripId: TripId, val title: String) : ListWrite

    data class RemoveExtra(val tripItemId: TripItemId, val title: String) : ListWrite

    data class SetPhase(val tripId: TripId, val phase: TripPhase) : ListWrite

    data class FinishTrip(val tripId: TripId) : ListWrite
}

/** A snackbar message. [id] is unique per message, so identical failures are still reported separately. */
sealed interface ListsMessage {
    val id: Long

    /** A write failed. Action: Retry, which runs [write] again. */
    data class WriteFailed(override val id: Long, val write: ListWrite) : ListsMessage

    /** "Scheduled in {range}". Action: Show, which opens [week] and reveals [taskId] under [category]. */
    data class Scheduled(override val id: Long, val week: WeekStart, val category: Category, val taskId: TaskId) :
        ListsMessage

    /** "Added N items", plus ", M already on the list" when [skippedDuplicates] > 0. */
    data class Imported(override val id: Long, val added: Int, val skippedDuplicates: Int) : ListsMessage

    /** "This item no longer exists." */
    data class ItemMissing(override val id: Long) : ListsMessage

    /** "This list no longer exists." */
    data class ListMissing(override val id: Long) : ListsMessage
}

/** The item the open detail shows with [id], or null. */
internal fun ListsUiState.shownItem(id: ListItemId): ListItem? = loadedDetail?.items?.firstOrNull { it.id == id }
