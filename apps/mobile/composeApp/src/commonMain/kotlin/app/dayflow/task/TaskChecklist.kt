package app.dayflow.task

import kotlin.jvm.JvmInline
import kotlin.jvm.JvmName
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Stable checklist-item identifier: a canonical lowercase UUID string, generated once by the client (the editor) and
 * never changed, so a retried save never duplicates an item. An item that comes back after its delete was captured is a
 * new item with a new identifier.
 */
@JvmInline
value class ChecklistItemId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): ChecklistItemId = ChecklistItemId(Uuid.random().toString())
    }
}

/**
 * What a task stores in its Notes slot: notes or a checklist, never both (U-2).
 *
 * Persist [id] only. Never persist or parse the enum name or ordinal.
 */
enum class TaskContentMode(val id: String) {
    NOTES("notes"),
    CHECKLIST("checklist"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): TaskContentMode? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One item of a task's own checklist, at [position] (0..n-1 within its task). Items belong to one task; two tasks made
 * from one template have distinct ids and independent progress.
 *
 * - [checkedAt] is when the item was ticked, or null while unticked.
 * - [checkedByCompletion] is whether the task's completion ticked it (U-1), so a reopen unticks exactly those items.
 * - [sourceListId] and [sourceItemId] are the template list and item it was attached from, or null for a one-off item.
 *   They are read only by the editor of an existing checklist task.
 */
data class ChecklistItem(
    val id: ChecklistItemId,
    val title: String,
    val position: Int,
    val checkedAt: Instant?,
    val checkedByCompletion: Boolean,
    val sourceListId: String?,
    val sourceItemId: String?,
) {
    val isChecked: Boolean get() = checkedAt != null
}

/** A checklist task's progress: [done] of [total] items checked. */
data class ChecklistProgress(val done: Int, val total: Int)

/** A task's checklist, its [items] in position order. */
data class TaskChecklist(val taskId: TaskId, val items: List<ChecklistItem>)

/**
 * One checklist item as the editor drafts it. [id] is client-generated; a save inserts new ids unchecked, deletes
 * missing ids and updates only the title and position of existing ones, so it never writes a tick.
 */
data class ChecklistDraftItem(
    val id: ChecklistItemId,
    val title: String,
    val sourceListId: String? = null,
    val sourceItemId: String? = null,
)

/**
 * A subtask row the editor removed from its draft, kept so Undo can put it back (AC-TF57 to AC-TF59): [item] keeps its
 * id, title and template source, and [index] is the row position it had when removed. The checked state is not part of
 * it; a restored stored item takes it from the stored checklist.
 */
data class RemovedSubtask(val item: ChecklistDraftItem, val index: Int)

/** A checklist's structure: its trimmed titles in position order. Ticks and source ids are not part of it. */
fun checklistStructure(items: List<ChecklistItem>): List<String> =
    items.sortedBy { it.position }.map { it.title.trim() }

/** A drafted checklist's structure: its trimmed titles in draft order. */
@JvmName("draftChecklistStructure")
fun checklistStructure(items: List<ChecklistDraftItem>): List<String> = items.map { it.title.trim() }

/**
 * The outcome of ticking or unticking one item ([planTick]). [items] is the checklist after the change. [completes]
 * means the tick left a non-empty checklist fully checked, so an unfinished task completes (I1); [reopens] means an
 * item was unticked, so a completed task reopens (I2). The caller applies either only when the task's state allows it.
 */
data class TickPlan(val items: List<ChecklistItem>, val completes: Boolean, val reopens: Boolean)

/**
 * What a manual completion does with the open items of a checklist (D-91, revising D-53): the user chooses it in the
 * "Complete open subtasks too?" dialog. Only asked while at least one item is open ([openSubtaskCount] > 0).
 */
enum class OpenSubtaskChoice {
    /** "Complete all": every open item is checked and flagged as checked by the completion. */
    COMPLETE_ALL,

    /** "Keep subtasks open": the task completes and no item changes. */
    KEEP_OPEN,
}

/**
 * Where a new task converted from a subtask came from (AC-TA22 to AC-TA27): item [itemId] of task [parentTaskId], kept in
 * the editor and its recoverable draft. Saving deletes the item only while it still belongs to [parentTaskId].
 */
data class ConversionSource(val itemId: ChecklistItemId, val parentTaskId: TaskId)

/**
 * The Undo record of a subtask deleted on the details page (AC-TA16, AC-TA17): [item] as it was stored (id, title, tick,
 * flag, template source and position) in task [taskId], and [parentCompletedAt], the task's `completed_at` when it was
 * deleted. A restore keeps the completion flag only while the task's completion is still that one (M3). [restoredId] is
 * the ID a restore gives the item, chosen once by the delete so a repeated Undo finds the restored item: the item's own,
 * or a new one while changes are captured, because the server never accepts a deleted ID again. Synchronization gives the
 * restored item its own ID back when the delete did not happen in the account (`docs/SYNC_PROTOCOL.md`, "Restored subtasks").
 * [originalId] is set when [item] is itself such a restored one: the subtask that it stands for, which can be here again by
 * the time of the Undo.
 */
data class DeletedSubtask(
    val taskId: TaskId,
    val item: ChecklistItem,
    val parentCompletedAt: Instant?,
    val restoredId: ChecklistItemId = item.id,
    val originalId: ChecklistItemId? = null,
)

/**
 * A manual completion (U-1, I4, D-91) with the user's [choice]: [OpenSubtaskChoice.COMPLETE_ALL] ticks every outstanding
 * item at [now] and flags it as ticked by the completion; [OpenSubtaskChoice.KEEP_OPEN] changes nothing. Items already
 * checked keep their tick and flag either way.
 */
fun planCompletion(items: List<ChecklistItem>, now: Instant, choice: OpenSubtaskChoice): List<ChecklistItem> =
    when (choice) {
        OpenSubtaskChoice.COMPLETE_ALL ->
            items.map { if (it.isChecked) it else it.copy(checkedAt = now, checkedByCompletion = true) }
        OpenSubtaskChoice.KEEP_OPEN -> items
    }

/** The number of [items] that are not checked: the "open" count the completion dialog asks about (AC-TA37). */
fun openSubtaskCount(items: List<ChecklistItem>): Int = items.count { !it.isChecked }

/**
 * [items] with the element at [from] moved to [to], the others keeping their order (AC-TA33, the editor's drag and
 * Move up / Move down). A [from] outside [items] changes nothing; [to] is limited to the list's indices.
 */
fun <T> moveSubtask(items: List<T>, from: Int, to: Int): List<T> {
    if (from !in items.indices) return items
    val target = to.coerceIn(items.indices)
    if (target == from) return items
    val moved = items.toMutableList()
    val element = moved.removeAt(from)
    moved.add(target, element)
    return moved
}

/**
 * The rows the user moved, latest last, after row [id] moved too. Every one stays listed while the editor is open, also
 * when it stands in its old place again: a row it passed may only be removed for now, and Undo brings that one back.
 * The save takes the list through [movesBehind].
 */
fun <T> recordMove(moved: List<T>, id: T): List<T> = moved - id + id

/** [recordMove] for a removed row [id] that Undo put back: it counts only when the rows moved so far do not explain [order]. */
fun <T> recordRestore(opened: List<T>, order: List<T>, moved: List<T>, id: T): List<T> =
    if (inOpenedOrder(opened, order, moved)) moved else recordMove(moved, id)

/**
 * The rows of [moved] that a save of [order] counts as moved. Different moves can give the same order, so the save needs
 * to know which rows the user moved ([SortKeys.assign]). A row leaves the list, oldest first, once the others explain
 * the order: without it, the rows not listed still stand in their [opened] order. So a move back leaves nothing. A row
 * added since has no opened place and never stays.
 */
fun <T> movesBehind(opened: List<T>, order: List<T>, moved: List<T>): List<T> =
    moved.fold(moved) { list, candidate -> (list - candidate).takeIf { inOpenedOrder(opened, order, it) } ?: list }

/** Whether the rows of [order] that are not in [moved] stand in the same relative order as in [opened]. */
private fun <T> inOpenedOrder(opened: List<T>, order: List<T>, moved: List<T>): Boolean {
    val places = opened.withIndex().associate { (place, id) -> id to place }
    return order.filter { it !in moved }.mapNotNull { places[it] }.zipWithNext().all { (a, b) -> a < b }
}

/**
 * Ticks or unticks item [id] at [now]. A request that matches the item's state, or an unknown [id], changes nothing.
 *
 * - A tick that leaves every item checked [TickPlan.completes]; that completing item is flagged (I1).
 * - An untick clears the item's tick and every flag, and [TickPlan.reopens] (I2).
 */
fun planTick(items: List<ChecklistItem>, id: ChecklistItemId, checked: Boolean, now: Instant): TickPlan {
    val target = items.firstOrNull { it.id == id }
    if (target == null || target.isChecked == checked) return TickPlan(items, completes = false, reopens = false)
    if (!checked) {
        val unticked = items.map { item ->
            val cleared = item.copy(checkedByCompletion = false)
            if (item.id == id) cleared.copy(checkedAt = null) else cleared
        }
        return TickPlan(unticked, completes = false, reopens = true)
    }
    val completes = items.all { it.id == id || it.isChecked }
    val ticked = items.map { if (it.id == id) it.copy(checkedAt = now, checkedByCompletion = completes) else it }
    return TickPlan(ticked, completes = completes, reopens = false)
}

/** A reopen (U-1, I2, I4): unticks the items the completion flagged and clears every flag; other ticks stay. */
fun planReopen(items: List<ChecklistItem>): List<ChecklistItem> =
    items.map { if (it.checkedByCompletion) it.copy(checkedAt = null, checkedByCompletion = false) else it }
