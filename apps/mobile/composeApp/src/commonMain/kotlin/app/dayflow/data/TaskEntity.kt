package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v6 row of the `tasks` table. Primitives only; [toTask] maps it to the domain [app.dayflow.task.Task].
 *
 * - [categoryId] is the stable `CategoryId` of a `categories` row (V2 section 3), never a display name, position or
 *   ordinal. There is no foreign key: the repository checks it on every write and a category delete reassigns it, so an
 *   unknown id can only come from an out-of-band edit and reads as "Unknown category".
 * - [weekStart] is the ISO-8601 Monday (`yyyy-MM-dd`) of the assigned week, or null for an Inbox task. The repository
 *   never stores null for a row linked to a series.
 * - Instants are epoch milliseconds UTC; [completedAt] is null while the task is incomplete.
 * - [dueDate] is the optional ISO-8601 local deadline, independent of [weekStart].
 * - [seriesId] links an occurrence to its `task_series` row; [occurrenceDate] is the row's ISO-8601 key within that
 *   series. It changes only when the row moves to a new series. Both are null for tasks that never repeated, and the
 *   unique index on (`series_id`, `occurrence_date`) allows any number of those (SQLite treats NULLs as distinct).
 *   There is no foreign key: the repository keeps the link, and series rows are never deleted.
 * - [reminderAt] is the optional reminder as a local wall-clock date and time, `yyyy-MM-ddTHH:mm` (minute precision,
 *   so text order is time order). It is resolved to an instant only when it is scheduled.
 * - [reopenedAt] is the instant (epoch milliseconds UTC) the task was last reopened, or null if it never was. Only the
 *   reopen statement writes it; every other update keeps it, and new rows start with null.
 * - [contentMode] is the stable `TaskContentMode.id` (`notes`, `checklist`): what the Notes slot stores (U-2). A
 *   checklist task keeps [notes] null and its items in `task_checklist_items`; a notes task has no items.
 * - Schema v10: [dueDate] is the planned day. [priority] is the stable `TaskPriority.id` (`high`, `medium`, `low`;
 *   default `medium`, so rows from before v10 are Medium), never the enum name or ordinal. [plannedTime] is the optional
 *   wall-clock time on the planned day, `HH:mm`; the repository stores it only with a [dueDate].
 * - Schema v12: [titleKey] and [notesKey] are the search keys (`searchKey`, Unicode lowercase) of [title] and [notes],
 *   written beside them on every insert and update; [notesKey] is null exactly when [notes] is. They have no Kotlin
 *   defaults, so every construction site supplies them; never `copy(title = ...)` or `copy(notes = ...)` without also
 *   setting the key. `index_tasks_category_id` serves the category usage counts and reassignment.
 * - Schema v13 (V2 section 4): [goalId] is the `goals.id` this one row is linked to, or null. There
 *   is no foreign key (as for series and list links, P-17): the goal repository clears the column when the goal is
 *   deleted, and deleting the row removes its link. Series rows have no goal column, so generation never copies it
 *   from the template; only a split or restart sets it on a regenerated row, from the row it deleted on that date
 *   (D-114).
 */
@Entity(
    tableName = "tasks",
    indices = [
        Index("week_start"),
        Index("due_date"),
        Index(value = ["series_id", "occurrence_date"], unique = true),
        Index("completed_at"),
        Index("reminder_at"),
        Index("category_id"),
        Index("goal_id"),
    ],
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "title_key", defaultValue = "''") val titleKey: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val notes: String?,
    @ColumnInfo(name = "notes_key") val notesKey: String?,
    @ColumnInfo(name = "week_start") val weekStart: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
    @ColumnInfo(name = "series_id") val seriesId: String? = null,
    @ColumnInfo(name = "occurrence_date") val occurrenceDate: String? = null,
    @ColumnInfo(name = "reminder_at") val reminderAt: String? = null,
    @ColumnInfo(name = "reopened_at") val reopenedAt: Long? = null,
    @ColumnInfo(name = "content_mode", defaultValue = "'notes'") val contentMode: String = CONTENT_MODE_NOTES,
    @ColumnInfo(defaultValue = "'medium'") val priority: String = PRIORITY_MEDIUM,
    @ColumnInfo(name = "planned_time") val plannedTime: String? = null,
    @ColumnInfo(name = "goal_id") val goalId: String? = null,
)

/** The stored `content_mode` of a notes task, also the column default for rows from before schema v6. */
internal const val CONTENT_MODE_NOTES = "notes"

/** The stored `priority` of a Medium task, also the column default for rows from before schema v10. */
internal const val PRIORITY_MEDIUM = "medium"
