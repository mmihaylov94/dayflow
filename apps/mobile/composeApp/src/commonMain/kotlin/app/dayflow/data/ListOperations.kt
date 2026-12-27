package app.dayflow.data

import app.dayflow.lists.ImportCandidateOrder
import app.dayflow.lists.ImportResult
import app.dayflow.lists.ItemResult
import app.dayflow.lists.ListDetail
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListResult
import app.dayflow.lists.ListSummary
import app.dayflow.lists.ScheduleResult
import app.dayflow.lists.validateListText
import app.dayflow.task.CategoryId
import app.dayflow.task.EditContext
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlinx.coroutines.flow.Flow

/**
 * The list operations the Lists UI uses. [ListRepository] is the production implementation.
 *
 * Every implementation, test fakes included, honours this contract:
 * - Every `observe` call emits on collection and after every committed change that alters its value, and delivers
 *   storage errors through the Flow.
 * - Operations take IDs and text, never snapshots. Text is validated by [validateListText] and stored trimmed.
 * - Storage failures are thrown, never returned as an outcome.
 * - Check order: preconditions, then text rejection, then not-found. Preconditions throw [IllegalArgumentException]
 *   before any write:
 *   - [moveItem] with `toIndex` outside `0 until itemCount`;
 *   - [setItemChecked] and [scheduleItem] on a list that is not [ListKind.LIST].
 * - A request that matches the stored state writes nothing and returns the `Unchanged` outcome.
 * - List, item and import operations never change `tasks`, except [scheduleItem] (creates one task) and
 *   [setItemChecked] on a linked item (completes or reopens it).
 * - No implementation reads a time zone.
 */
interface ListOperations {
    /** Every list, oldest first (createdAt, then id), with its item count. */
    fun observeLists(): Flow<List<ListSummary>>

    /** The list with its items in position order; null when no list has [id]. */
    fun observeList(id: ListId): Flow<ListDetail?>

    /** Every task, unfinished and completed, Inbox and all weeks, in [ImportCandidateOrder]. Reads only. */
    fun observeImportCandidates(): Flow<List<Task>>

    /** ListCreated | ListTextRejected. */
    suspend fun createList(name: String, kind: ListKind): ListResult

    /**
     * ListUpdated | ListUnchanged | ListTextRejected | ListNotFound, and with [edit] (the name the dialog opened with)
     * ListEditConflicts when another writer renamed it meanwhile.
     */
    suspend fun renameList(id: ListId, name: String, edit: EditContext<String>? = null): ListResult

    /** ListDeleted | ListNotFound. Removes the list and its items; linked tasks are untouched. */
    suspend fun deleteList(id: ListId): ListResult

    /** ItemAdded | ListTextRejected | ListNotFound. Appends an unlinked, unchecked item at the end. */
    suspend fun addItem(listId: ListId, title: String): ItemResult

    /**
     * ItemUpdated | ItemUnchanged | ListTextRejected | ItemNotFound, and with [edit] (the title the dialog opened with)
     * ListEditConflicts when another writer changed it meanwhile. A linked task is untouched.
     */
    suspend fun editItem(id: ListItemId, title: String, edit: EditContext<String>? = null): ItemResult

    /** ItemDeleted | ItemNotFound. Later items move up one position; a linked task is untouched. */
    suspend fun deleteItem(id: ListItemId): ItemResult

    /** ItemUpdated | ItemUnchanged | ItemNotFound. Moves the item to [toIndex], shifting the items in between. */
    suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult

    /**
     * ItemUpdated | ItemUnchanged | ItemNotFound | ItemNeedsSubtaskChoice. On a linked item it completes or reopens the
     * task (D-17 no-ops and `reopenedAt` as for the planner); otherwise it sets or clears the item's own check-off.
     * Checking an item whose linked task exists, is not completed and has open checklist items needs [choice] (D-91,
     * AC-TA42): without one nothing is written and the result is [app.dayflow.lists.ItemNeedsSubtaskChoice]; with one
     * the task completes as [TaskOperations.completeTask] does with it. A dangling link and unchecking behave as before.
     */
    suspend fun setItemChecked(id: ListItemId, checked: Boolean, choice: OpenSubtaskChoice? = null): ItemResult

    /**
     * ItemScheduled | AlreadyScheduled | ItemNotFound | CategoryUnknown. Creates one task with only the item's title,
     * [category] and [week], links it and clears the item's check-off. An item already linked to an existing task
     * returns it and writes nothing. A [category] not in the catalog returns [app.dayflow.lists.CategoryUnknown] and
     * writes nothing (checked in the write transaction).
     */
    suspend fun scheduleItem(id: ListItemId, category: CategoryId, week: WeekStart): ScheduleResult

    /**
     * ItemsImported | ListNotFound. In one transaction, appends the trimmed titles of the existing tasks in [taskIds],
     * in [ImportCandidateOrder], as unlinked items, classifying each task as [app.dayflow.lists.ItemsImported]
     * describes: titles already on the list are skipped first, then titles repeated in the selection; missing IDs are
     * reported. Writes only list items; tasks are untouched.
     */
    suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult
}
