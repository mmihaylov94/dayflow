package app.dayflow.lists

import app.dayflow.task.Task
import app.dayflow.task.TaskId

/** Outcome of creating, renaming or deleting a list. */
sealed interface ListResult

/** Outcome of adding, editing, deleting, moving or checking an item. */
sealed interface ItemResult

/** Outcome of scheduling an item as a task. */
sealed interface ScheduleResult

/** Outcome of adding task titles to a list. */
sealed interface ImportResult

/** Outcome of a trip operation. */
sealed interface TripResult

data class ListCreated(val list: ItemList) : ListResult

/** A real change was saved. [list] is the row as stored after the change. */
data class ListUpdated(val list: ItemList) : ListResult

/** The request matched the stored list, so nothing was written. */
data class ListUnchanged(val list: ItemList) : ListResult

/** The list, its items and any trip were removed; tasks are untouched. */
data class ListDeleted(val id: ListId) : ListResult

/** No list with [id] exists. Nothing was written. */
data class ListNotFound(val id: ListId) : ListResult, ItemResult, ImportResult, TripResult

/** The text failed [validateListText]; nothing was written. */
data class ListTextRejected(val error: ListTextError) : ListResult, ItemResult, TripResult

data class ItemAdded(val item: ListItem) : ItemResult

/** A real change was saved. [item] is the item as read after the change (a linked item shows its task's state). */
data class ItemUpdated(val item: ListItem) : ItemResult

/** The request matched the stored item, so nothing was written. */
data class ItemUnchanged(val item: ListItem) : ItemResult

/** The item was removed; a linked task is untouched. */
data class ItemDeleted(val id: ListItemId) : ItemResult

/** No item with [id] exists. Nothing was written. */
data class ItemNotFound(val id: ListItemId) : ItemResult, ScheduleResult

/** One task was created from the item and linked to it. */
data class ItemScheduled(val item: ListItem, val task: Task) : ScheduleResult

/** The item is already linked to [task]; nothing was written (duplicate-scheduling guard). */
data class AlreadyScheduled(val item: ListItem, val task: Task) : ScheduleResult

/**
 * [added] are the new items in the order they were appended. [skippedDuplicates] counts the distinct trimmed titles
 * that were already on the list. [missing] are the requested IDs with no task, which were skipped.
 */
data class ItemsImported(
    val added: List<ListItem>,
    val skippedDuplicates: Int,
    val missing: Set<TaskId>,
) : ImportResult

data class TripStarted(val trip: Trip) : TripResult

/** A trip was already active on the list; it is returned and no second trip was created. */
data class TripAlreadyActive(val trip: Trip) : TripResult

/** A real change was saved. [trip] is the trip as stored after the change. */
data class TripUpdated(val trip: Trip) : TripResult

/** The request matched the stored trip, so nothing was written. */
data class TripUnchanged(val trip: Trip) : TripResult

/** The trip and its rows were deleted; the list's reusable items are untouched. */
data class TripFinished(val id: TripId) : TripResult

/** No trip with [id] exists. Nothing was written. */
data class TripNotFound(val id: TripId) : TripResult

/** No trip item with [id] exists. Nothing was written. */
data class TripItemNotFound(val id: TripItemId) : TripResult
