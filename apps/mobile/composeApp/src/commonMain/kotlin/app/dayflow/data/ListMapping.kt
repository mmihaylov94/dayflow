package app.dayflow.data

import app.dayflow.lists.ItemList
import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListSummary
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

internal fun ListSummaryRow.toSummary(): ListSummary = ListSummary(list.toItemList(), itemCount)

/**
 * Maps an item read through its link. A linked item whose task exists takes its check state from the task; a link to
 * a missing task reads as unlinked and unchecked. [position] is the item's rank in its list.
 */
internal fun ListItemRow.toListItem(position: Int): ListItem {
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
        position = position,
        checkedAt = if (item.linkedTaskId == null) item.checkedAt?.let(Instant::fromEpochMilliseconds) else null,
        link = link,
    )
}
