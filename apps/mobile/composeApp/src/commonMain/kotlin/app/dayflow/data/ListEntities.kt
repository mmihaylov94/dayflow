package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v5 row of the `lists` table. [kind] is the stable `ListKind.id` (`list`, `checklist`; a stored `shopping`
 * reads as `checklist`), never the enum name or ordinal; it is written once at creation and never updated. Instants
 * are epoch milliseconds UTC.
 */
@Entity(tableName = "lists")
data class ListEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Schema v15 row of the `list_items` table (v5, [sortKey] in v15): a reusable item of [listId], ordered within its list
 * by [sortKey] then id ([app.dayflow.task.SortKeys]). A move or an insert writes one row and a delete writes no other.
 *
 * - [checkedAt] is the direct check-off time of an unlinked item in a `list`-kind list, or null.
 * - [linkedTaskId] is the task the item was scheduled as (only in `list`-kind lists), or null. While it is set, the
 *   check state comes from `tasks.completed_at` and [checkedAt] is null. The unique index allows any number of NULLs.
 *
 * There are no foreign keys (P-17): the repository deletes child rows in one transaction, deleting a task detaches its
 * items in the same transaction, and reads treat a link to a missing task as unlinked and unchecked.
 */
@Entity(
    tableName = "list_items",
    indices = [
        Index(value = ["list_id", "sort_key"]),
        Index(value = ["linked_task_id"], unique = true),
    ],
)
data class ListItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "list_id") val listId: String,
    val title: String,
    @ColumnInfo(name = "sort_key") val sortKey: String,
    @ColumnInfo(name = "checked_at") val checkedAt: Long?,
    @ColumnInfo(name = "linked_task_id") val linkedTaskId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Schema v5 row of the `checklist_trips` table: the one trip of [listId] (unique) that was in progress before trips
 * were removed; [phase] was `preparing` or `in_progress`. The entity stays in the schema so its rows are kept unchanged
 * (C-2), but no query, screen or operation reads or writes it.
 */
@Entity(tableName = "checklist_trips", indices = [Index(value = ["list_id"], unique = true)])
data class ChecklistTripEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "list_id") val listId: String,
    val phase: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Schema v5 row of the `checklist_trip_items` table: a snapshot row of [tripId] at [position]. [sourceItemId] is the
 * reusable item it was copied from at start, or null for a one-off extra. Kept unchanged like [ChecklistTripEntity]
 * (C-2); nothing reads or writes it.
 */
@Entity(tableName = "checklist_trip_items", indices = [Index("trip_id")])
data class ChecklistTripItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "trip_id") val tripId: String,
    @ColumnInfo(name = "source_item_id") val sourceItemId: String?,
    val title: String,
    val position: Int,
    val skipped: Boolean,
    @ColumnInfo(name = "bought_at") val boughtAt: Long?,
)

/** A `lists` row with its item count. */
data class ListSummaryRow(
    @Embedded val list: ListEntity,
    @ColumnInfo(name = "item_count") val itemCount: Int,
)

/**
 * A `list_items` row read through `LEFT JOIN tasks` on its link. [taskId] is null when the item is unlinked or its
 * linked task no longer exists.
 */
data class ListItemRow(
    @Embedded val item: ListItemEntity,
    @ColumnInfo(name = "task_id") val taskId: String?,
    @ColumnInfo(name = "task_week_start") val taskWeekStart: String?,
    @ColumnInfo(name = "task_completed_at") val taskCompletedAt: Long?,
)
