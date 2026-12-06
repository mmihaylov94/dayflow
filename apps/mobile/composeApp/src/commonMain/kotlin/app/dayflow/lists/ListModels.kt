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

/** Stable trip identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class TripId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): TripId = TripId(Uuid.random().toString())
    }
}

/** Stable trip-item identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class TripItemId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): TripItemId = TripItemId(Uuid.random().toString())
    }
}

/**
 * A list's kind, chosen at creation and never changed (U-1). Only [LIST] supports direct check-off and scheduling an
 * item as a task; [SHOPPING] and [CHECKLIST] support trips.
 *
 * Persist [id] only. Never persist or parse the enum name or ordinal.
 */
enum class ListKind(val id: String) {
    LIST("list"),
    SHOPPING("shopping"),
    CHECKLIST("checklist"),
    ;

    /** Items can be checked off directly and scheduled as tasks. */
    val supportsCheckOff: Boolean get() = this == LIST

    /** The list runs trips (preparation, then shopping, then finish). */
    val supportsTrips: Boolean get() = this != LIST

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): ListKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The phase of an active trip. Persist [id] only. Never persist or parse the enum name or ordinal.
 */
enum class TripPhase(val id: String) {
    PREPARING("preparing"),
    IN_PROGRESS("in_progress"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): TripPhase? = entries.firstOrNull { it.id == id }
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

/** One row of the Lists overview: the list, its item count and the phase of its active trip, if any. */
data class ListSummary(
    val list: ItemList,
    val itemCount: Int,
    val tripPhase: TripPhase?,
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

/** A list with its items in position order and its active trip, if any. */
data class ListDetail(
    val list: ItemList,
    val items: List<ListItem>,
    val trip: Trip?,
)

/**
 * An active trip on a Shopping list or Checklist. [items] are a snapshot taken at start plus any extras, in position
 * order. Trip changes never touch the list's reusable items.
 */
data class Trip(
    val id: TripId,
    val phase: TripPhase,
    val items: List<TripItem>,
)

/**
 * One row of a trip. [sourceItemId] is the reusable item it was copied from, or null for a one-off extra. Skipped and
 * bought are separate states, and a row is never both: skipping clears [boughtAt], and a skipped row cannot be bought.
 */
data class TripItem(
    val id: TripItemId,
    val sourceItemId: ListItemId?,
    val title: String,
    val skipped: Boolean,
    val boughtAt: Instant?,
) {
    val isExtra: Boolean get() = sourceItemId == null

    val isBought: Boolean get() = boughtAt != null
}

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
