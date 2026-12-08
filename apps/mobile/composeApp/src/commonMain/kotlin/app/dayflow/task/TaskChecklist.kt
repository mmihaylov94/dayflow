package app.dayflow.task

import kotlin.jvm.JvmInline
import kotlin.jvm.JvmName
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Stable checklist-item identifier: a canonical lowercase UUID string, generated once by the client (the editor) and
 * never changed, so a retried save never duplicates an item.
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
 * A manual completion (U-1, I4): ticks every outstanding item at [now] and flags it as ticked by the completion.
 * Items already checked keep their tick and flag.
 */
fun planCompletion(items: List<ChecklistItem>, now: Instant): List<ChecklistItem> =
    items.map { if (it.isChecked) it else it.copy(checkedAt = now, checkedByCompletion = true) }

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
