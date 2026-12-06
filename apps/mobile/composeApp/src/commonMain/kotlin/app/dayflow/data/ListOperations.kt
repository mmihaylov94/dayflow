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
import app.dayflow.lists.TripId
import app.dayflow.lists.TripItemId
import app.dayflow.lists.TripPhase
import app.dayflow.lists.TripResult
import app.dayflow.lists.validateListText
import app.dayflow.task.Category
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
 *   - [addItem], [editItem], [deleteItem], [moveItem] and [addFromTasks] on a list with an active trip (U-6);
 *   - [moveItem] with `toIndex` outside `0 until itemCount`;
 *   - [setItemChecked] and [scheduleItem] on a list that is not [ListKind.LIST];
 *   - [startTrip] on a [ListKind.LIST];
 *   - [setTripItemBought] (true) on a skipped trip item;
 *   - [removeTripExtra] on a trip item that is not an extra.
 * - A request that matches the stored state writes nothing and returns the `Unchanged` outcome.
 * - List, item, trip and import operations never change `tasks`, except [scheduleItem] (creates one task) and
 *   [setItemChecked] on a linked item (completes or reopens it).
 * - No implementation reads a time zone.
 */
interface ListOperations {
    /** Every list, oldest first (createdAt, then id), with its item count and active trip phase. */
    fun observeLists(): Flow<List<ListSummary>>

    /** The list with its items in position order and its active trip; null when no list has [id]. */
    fun observeList(id: ListId): Flow<ListDetail?>

    /** Every task, unfinished and completed, Inbox and all weeks, in [ImportCandidateOrder]. Reads only. */
    fun observeImportCandidates(): Flow<List<Task>>

    /** ListCreated | ListTextRejected. */
    suspend fun createList(name: String, kind: ListKind): ListResult

    /** ListUpdated | ListUnchanged | ListTextRejected | ListNotFound. Allowed during a trip. */
    suspend fun renameList(id: ListId, name: String): ListResult

    /** ListDeleted | ListNotFound. Removes the list, its items and any trip; linked tasks are untouched. */
    suspend fun deleteList(id: ListId): ListResult

    /** ItemAdded | ListTextRejected | ListNotFound. Appends an unlinked, unchecked item at the end. */
    suspend fun addItem(listId: ListId, title: String): ItemResult

    /** ItemUpdated | ItemUnchanged | ListTextRejected | ItemNotFound. A linked task is untouched. */
    suspend fun editItem(id: ListItemId, title: String): ItemResult

    /** ItemDeleted | ItemNotFound. Later items move up one position; a linked task is untouched. */
    suspend fun deleteItem(id: ListItemId): ItemResult

    /** ItemUpdated | ItemUnchanged | ItemNotFound. Moves the item to [toIndex], shifting the items in between. */
    suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult

    /**
     * ItemUpdated | ItemUnchanged | ItemNotFound. On a linked item it completes or reopens the task (D-17 no-ops and
     * `reopenedAt` as for the planner); otherwise it sets or clears the item's own check-off.
     */
    suspend fun setItemChecked(id: ListItemId, checked: Boolean): ItemResult

    /**
     * ItemScheduled | AlreadyScheduled | ItemNotFound. Creates one task with only the item's title, [category] and
     * [week], links it and clears the item's check-off. An item already linked to an existing task returns it and
     * writes nothing.
     */
    suspend fun scheduleItem(id: ListItemId, category: Category, week: WeekStart): ScheduleResult

    /**
     * ItemsImported | ListNotFound. In one transaction, appends the trimmed titles of the existing tasks in [taskIds],
     * in [ImportCandidateOrder], as unlinked items: identical titles collapse to the first, titles already on the list
     * are skipped and counted, missing IDs are reported. Writes only list items; tasks are untouched.
     */
    suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult

    /**
     * TripStarted | TripAlreadyActive | ListNotFound. Snapshots every item in list order, none skipped, in
     * [TripPhase.PREPARING]. An active trip is returned instead of creating a second one.
     */
    suspend fun startTrip(listId: ListId): TripResult

    /** TripUpdated | TripUnchanged | TripItemNotFound. Skipping a bought row clears its bought mark in the same write. */
    suspend fun setTripItemSkipped(id: TripItemId, skipped: Boolean): TripResult

    /** TripUpdated | ListTextRejected | TripNotFound. Appends a one-off extra, not skipped. */
    suspend fun addTripExtra(tripId: TripId, title: String): TripResult

    /** TripUpdated | TripItemNotFound. Extras only. */
    suspend fun removeTripExtra(id: TripItemId): TripResult

    /** TripUpdated | TripUnchanged | TripNotFound. Skips and bought marks are kept. */
    suspend fun setTripPhase(tripId: TripId, phase: TripPhase): TripResult

    /** TripUpdated | TripUnchanged | TripItemNotFound. */
    suspend fun setTripItemBought(id: TripItemId, bought: Boolean): TripResult

    /** TripFinished | TripNotFound. Deletes the trip and its rows only; the reusable items are untouched. */
    suspend fun finishTrip(tripId: TripId): TripResult
}
