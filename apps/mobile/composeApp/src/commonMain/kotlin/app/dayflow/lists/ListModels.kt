package app.dayflow.lists

import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Stable list identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class ListId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): ListId = ListId(Uuid.random().toString())
    }
}

/** Stable list-item identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class ListItemId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): ListItemId = ListItemId(Uuid.random().toString())
    }
}

/**
 * A list's kind, chosen at creation and never changed (U-1). A [LIST] supports direct check-off and scheduling an item
 * as a task; a [CHECKLIST] is a reusable template that the task editor attaches to tasks, with no check-off.
 *
 * Persist [id] only. Never persist or parse the enum name or ordinal. The former `shopping` kind reads as [CHECKLIST].
 */
enum class ListKind(val id: String) {
    LIST("list"),
    CHECKLIST("checklist"),
    ;

    /** Items can be checked off directly and scheduled as tasks. */
    val supportsCheckOff: Boolean get() = this == LIST

    companion object {
        /** The stored id of the former Shopping list kind, which reads as [CHECKLIST] (14a). */
        private const val LEGACY_SHOPPING_ID = "shopping"

        /** Exact, case-sensitive match on [id], with `shopping` read as [CHECKLIST]; null when unknown. */
        fun fromId(id: String): ListKind? =
            if (id == LEGACY_SHOPPING_ID) CHECKLIST else entries.firstOrNull { it.id == id }
    }
}

/** A stored list. [name] is trimmed and valid ([validateListText]). Instants are UTC, millisecond precision. */
data class ItemList(
    val id: ListId,
    val name: String,
    val kind: ListKind,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** One row of the Lists overview: the list and its item count. */
data class ListSummary(
    val list: ItemList,
    val itemCount: Int,
)

/**
 * The task a list item was scheduled as, read live from `tasks`: its current week (null when it was moved to the
 * Inbox) and completion.
 */
data class LinkedTask(
    val taskId: TaskId,
    val weekStart: WeekStart?,
    val completedAt: Instant?,
)

/**
 * A reusable item of a list, at [position] (0..n-1 within its list).
 *
 * - [link] is set while the item is scheduled as a task that still exists; its check state is then the task's
 *   completion and [checkedAt] is null.
 * - Otherwise [checkedAt] is the direct check-off time (List kind only), or null while unchecked. A link to a task
 *   that no longer exists reads as unlinked and unchecked.
 */
data class ListItem(
    val id: ListItemId,
    val title: String,
    val position: Int,
    val checkedAt: Instant?,
    val link: LinkedTask?,
) {
    val isChecked: Boolean get() = if (link != null) link.completedAt != null else checkedAt != null
}

/** A list with its items in position order. */
data class ListDetail(
    val list: ItemList,
    val items: List<ListItem>,
)

/**
 * A Checklist offered as a template in the task editor: the list [listId] named [name], with its [items] in position
 * order. Attaching copies items into the task; editing or deleting the template never changes task checklists.
 */
data class ChecklistTemplate(
    val listId: ListId,
    val name: String,
    val items: List<TemplateItem>,
)

/** One item of a [ChecklistTemplate]: the list item [id] and its [title]. */
data class TemplateItem(val id: ListItemId, val title: String)

/**
 * The order of [app.dayflow.data.ListOperations.observeImportCandidates], which is also the order
 * [app.dayflow.data.ListOperations.addFromTasks] appends in: Inbox tasks first, then weeks newest first; within each,
 * unfinished before completed; ties go by oldest [Task.createdAt], then [TaskId.value].
 */
val ImportCandidateOrder: Comparator<Task> =
    compareBy<Task> { it.weekStart != null }
        .thenByDescending { it.weekStart }
        .thenBy { it.isCompleted }
        .thenBy { it.createdAt }
        .thenBy { it.id.value }
