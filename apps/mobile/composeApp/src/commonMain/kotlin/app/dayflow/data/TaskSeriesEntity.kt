package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A row of the `task_series` table: one recurring series and the template its generated occurrences copy.
 *
 * - [repeatRule] is the stable `RepeatRule.id` (`daily`, `weekly`, `weekdays`), never the enum name or ordinal.
 *   [weekdays] holds the selected days of a `weekdays` series as ascending ISO day numbers joined by commas
 *   (Monday = 1, for example `1,3,5`), and is null for every other rule.
 * - [dueOffsetDays] (schema v7) makes the series dated: each generated occurrence is due
 *   `min(occurrence date + offset, Sunday of its week)`. Null means undated: generated occurrences have no deadline.
 *   Version 6 series are migrated with 0, so they stay due on their occurrence date.
 * - Dates are ISO-8601 local dates. [anchorDate] is the first occurrence date and fixes the grid (and weekday);
 *   [untilDate] is the last date, inclusive, or null while the series repeats indefinitely; [generatedThrough] is the
 *   high-water mark: dates on or before it are never generated again, so a deleted occurrence stays deleted.
 * - Series rows are never deleted; a stopped series stays as the history of its occurrences.
 * - [chainId] groups the pieces one recurring task was split into (C-13). A series created with a repeat, or by adding
 *   a repeat to a task that never had a series, uses its own [id]; a series created from an occurrence that already has
 *   a series (a split, or adding a repeat again after the series ended) inherits that series' [chainId]. A change at
 *   an occurrence's chain position ends or cuts back every other active piece still running there, so no position
 *   past a piece's high-water mark lies in two active pieces (I-1).
 * - [startDate] is the piece's position in its chain (R-7): the anchor for a created or converted series, the split
 *   occurrence's position for a split piece. An occurrence's chain position is the later of its occurrence date and
 *   its series' [startDate], so a piece whose anchor moved before the split date still orders after the old piece.
 * - [reminderOffsetDays] and [reminderTime] are the reminder template (`ReminderTemplate`): each generated occurrence
 *   gets a reminder at [reminderTime] (`HH:mm`) on its due date (its occurrence date when the series is undated) plus
 *   [reminderOffsetDays] (−6..+6). Both are set or
 *   both are null; the repository enforces that and the range (no SQL CHECK).
 * - [contentMode] is the template's `TaskContentMode.id`; generated occurrences take it. A checklist template's items
 *   are in `series_checklist_items`.
 */
@Entity(tableName = "task_series", indices = [Index("chain_id")])
data class TaskSeriesEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "chain_id") val chainId: String,
    val title: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val notes: String?,
    @ColumnInfo(name = "repeat_rule") val repeatRule: String,
    @ColumnInfo(name = "anchor_date") val anchorDate: String,
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "until_date") val untilDate: String?,
    @ColumnInfo(name = "generated_through") val generatedThrough: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "reminder_offset_days") val reminderOffsetDays: Int? = null,
    @ColumnInfo(name = "reminder_time") val reminderTime: String? = null,
    @ColumnInfo(name = "content_mode", defaultValue = "'notes'") val contentMode: String = CONTENT_MODE_NOTES,
    val weekdays: String? = null,
    @ColumnInfo(name = "due_offset_days") val dueOffsetDays: Int? = null,
)

/**
 * A `tasks` row read through `LEFT JOIN task_series`, so observed queries also follow series changes. [repeatRule],
 * [weekdays] and [untilDate] are null when the row has no series. [chainContinues] is whether an active later piece of the row's
 * chain exists: same chain, another series, starting after the row's chain position and not ended before its anchor.
 * [chainActiveAfter] is whether another active piece of the chain covers the row's chain position: it starts on or
 * before it and has no end or ends on or after it. [checklistDone] and [checklistTotal] count the row's checklist
 * items, ticked and all, from subqueries in the same SELECT, so observed reads re-run after a tick.
 */
data class TaskWithSeries(
    @Embedded val task: TaskEntity,
    @ColumnInfo(name = "series_repeat_rule") val repeatRule: String?,
    @ColumnInfo(name = "series_weekdays") val weekdays: String?,
    @ColumnInfo(name = "series_until_date") val untilDate: String?,
    @ColumnInfo(name = "series_chain_continues") val chainContinues: Boolean,
    @ColumnInfo(name = "series_chain_active_after") val chainActiveAfter: Boolean,
    @ColumnInfo(name = "checklist_done") val checklistDone: Int,
    @ColumnInfo(name = "checklist_total") val checklistTotal: Int,
)
