package app.dayflow.lists

import app.dayflow.task.CategoryId
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.UnitConflict

/** Outcome of creating, renaming or deleting a list. */
sealed interface ListResult

/** Outcome of adding, editing, deleting, moving or checking an item. */
sealed interface ItemResult

/** Outcome of scheduling an item as a task. */
sealed interface ScheduleResult

/** Outcome of adding task titles to a list. */
sealed interface ImportResult

data class ListCreated(val list: ItemList) : ListResult

/** A real change was saved. [list] is the row as stored after the change. */
data class ListUpdated(val list: ItemList) : ListResult

/** The request matched the stored list, so nothing was written. */
data class ListUnchanged(val list: ItemList) : ListResult

/** The list and its items were removed; tasks are untouched. */
data class ListDeleted(val id: ListId) : ListResult

/** No list with [id] exists. Nothing was written. */
data class ListNotFound(val id: ListId) : ListResult, ItemResult, ImportResult

/** Another writer changed the same text as this edit; nothing was written. [units] holds the one name or title. */
data class ListEditConflicts(val units: List<UnitConflict>) : ListResult, ItemResult

/** The text failed [validateListText]; nothing was written. */
data class ListTextRejected(val error: ListTextError) : ListResult, ItemResult

data class ItemAdded(val item: ListItem) : ItemResult

/** A real change was saved. [item] is the item as read after the change (a linked item shows its task's state). */
data class ItemUpdated(val item: ListItem) : ItemResult

/** The request matched the stored item, so nothing was written. */
data class ItemUnchanged(val item: ListItem) : ItemResult

/** The item was removed; a linked task is untouched. */
data class ItemDeleted(val id: ListItemId) : ItemResult

/** No item with [id] exists. Nothing was written. */
data class ItemNotFound(val id: ListItemId) : ItemResult, ScheduleResult

/**
 * Checking [item] without a choice would complete its linked task [taskId], which exists, is not completed and has
 * [open] of [total] checklist items open (D-91, AC-TA42): nothing was written; the caller asks "Complete open subtasks
 * too?" and checks again with the answer.
 */
data class ItemNeedsSubtaskChoice(val item: ListItem, val taskId: TaskId, val open: Int, val total: Int) : ItemResult

/** One task was created from the item and linked to it. */
data class ItemScheduled(val item: ListItem, val task: Task) : ScheduleResult

/** The item is already linked to [task]; nothing was written (duplicate-scheduling guard). */
data class AlreadyScheduled(val item: ListItem, val task: Task) : ScheduleResult

/**
 * The chosen category [categoryId] is no longer in the catalog (deleted while the chooser was open, V2 section 3);
 * nothing was written. The Lists UI says so and offers the chooser again.
 */
data class CategoryUnknown(val id: ListItemId, val categoryId: CategoryId) : ScheduleResult

/**
 * Counts selected tasks, so `added.size + skippedAlreadyOnList + skippedRepeatedInSelection + missing.size` is the
 * number of requested IDs. Each existing task, in [ImportCandidateOrder], is:
 * - already on the list ([skippedAlreadyOnList]) when its trimmed title exactly matches an item that was on the list
 *   before the import (case-sensitive), which takes precedence;
 * - otherwise repeated in the selection ([skippedRepeatedInSelection]) when an earlier selected task has the same
 *   trimmed title;
 * - otherwise added: [added] are the new items in the order they were appended.
 *
 * [missing] are the requested IDs with no task, which were skipped.
 */
data class ItemsImported(
    val added: List<ListItem>,
    val skippedAlreadyOnList: Int,
    val skippedRepeatedInSelection: Int,
    val missing: Set<TaskId>,
) : ImportResult
