package app.dayflow.data

import app.dayflow.lists.ItemList
import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListSummary
import app.dayflow.lists.Trip
import app.dayflow.lists.TripId
import app.dayflow.lists.TripItem
import app.dayflow.lists.TripItemId
import app.dayflow.lists.TripPhase
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** Maps a stored list. An unknown kind can only come from an out-of-band edit; it fails loudly. */
internal fun ListEntity.toItemList(): ItemList = ItemList(
    id = ListId(id),
    name = name,
    kind = ListKind.fromId(kind) ?: throw IllegalStateException("List $id has unknown kind '$kind'"),
    createdAt = Instant.fromEpochMilliseconds(createdAt),
    updatedAt = Instant.fromEpochMilliseconds(updatedAt),
)

internal fun ListSummaryRow.toSummary(): ListSummary =
    ListSummary(list.toItemList(), itemCount, tripPhase?.let(::tripPhaseFromStorage))

/**
 * Maps an item read through its link. A linked item whose task exists takes its check state from the task; a link to
 * a missing task reads as unlinked and unchecked.
 */
internal fun ListItemRow.toListItem(): ListItem {
    val link = if (item.linkedTaskId != null && taskId != null) {
        LinkedTask(
            taskId = TaskId(taskId),
            weekStart = taskWeekStart?.let { WeekStart.containing(LocalDate.parse(it)) },
            completedAt = taskCompletedAt?.let(Instant::fromEpochMilliseconds),
        )
    } else {
        null
    }
    return ListItem(
        id = ListItemId(item.id),
        title = item.title,
        position = item.position,
        checkedAt = if (item.linkedTaskId == null) item.checkedAt?.let(Instant::fromEpochMilliseconds) else null,
        link = link,
    )
}

internal fun ChecklistTripEntity.toTrip(items: List<ChecklistTripItemEntity>): Trip = Trip(
    id = TripId(id),
    phase = tripPhaseFromStorage(phase),
    items = items.sortedWith(compareBy({ it.position }, { it.id })).map { it.toTripItem() },
)

internal fun ChecklistTripItemEntity.toTripItem(): TripItem = TripItem(
    id = TripItemId(id),
    sourceItemId = sourceItemId?.let(::ListItemId),
    title = title,
    skipped = skipped,
    boughtAt = boughtAt?.let(Instant::fromEpochMilliseconds),
)

/** Reads a stored phase; an unknown value can only come from an out-of-band edit and fails loudly. */
private fun tripPhaseFromStorage(value: String): TripPhase =
    TripPhase.fromId(value) ?: throw IllegalStateException("Unknown trip phase '$value'")
