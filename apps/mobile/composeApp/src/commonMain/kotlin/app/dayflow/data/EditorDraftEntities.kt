package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** The fixed primary key of the one `editor_draft` row. */
internal const val EDITOR_DRAFT_ID: Int = 1

/**
 * The `editor_draft` table (schema v7, [checklistPending] since v8): at most one row, with the fixed [id]
 * [EDITOR_DRAFT_ID], written by replacing it. It mirrors [EditorDraft]; every value is a stable id or an ISO-8601
 * string, never an enum name or ordinal.
 *
 * - [targetTaskId] is the edited task, [newTaskId] the id pre-generated for a new task.
 * - [editorReturn] and [detailReturn] are [EditorReturn] ids; [tab] an [EditorDraftTab] id; [listId] a list id.
 * - [viewedWeek], [weekStart] and [initialWeekStart] are Mondays; [dueDate] a date; [reminderAt] `yyyy-MM-ddTHH:mm`.
 * - [categoryId] and [initialCategoryId] are `CategoryId` values, kept even when no longer in the catalog (the editor
 *   then restores with no category chosen) and reassigned by a category delete; [contentMode] a `TaskContentMode` id; [repeatRule] a
 *   `RepeatRule` id and [weekdays] ascending ISO day numbers joined by commas, kept even while empty is invalid.
 * - [moreExpanded] is stored as 0 or 1; [updatedAt] is epoch milliseconds UTC.
 * - [checklistPending] (`checklist_pending`, schema v8, 0 or 1, default 0, so a version 7 row reads as not pending) is
 *   [EditorDraft.checklistPending]: the edited task's checklist was unknown when the draft was written, so the row has
 *   no items.
 * - Schema v10, all nullable with no default, so a version 9 row reads them as null (a legacy draft that inherits on
 *   restore): [priority] a `TaskPriority` id, [plannedTime] `HH:mm`, [repeatEnd] a `RepeatEndKind` id (`never`,
 *   `until`, `count`), [repeatUntil] a date and [repeatCount] the "After N" count as typed (null while empty;
 *   a Kotlin Long on the same INTEGER column, so the exported schema is unchanged).
 * - Schema v11, both nullable with no default, so a version 10 row reads them as null (no conversion):
 *   [convertItemId] and [convertTaskId] are the subtask a "Convert to task" editor converts and the task it belonged
 *   to ([app.dayflow.task.ConversionSource]). Both are set together or neither; a row with only one loads as no
 *   conversion. The parent is kept so Save deletes the item only while it still belongs to that task (m8).
 * - Schema v13 (V2 section 4), nullable with no default, so a version 12 or older row reads it as null (no
 *   goal): [goalId] is the goal chosen in the editor ([EditorDraft.goalId]).
 */
@Entity(tableName = "editor_draft")
data class EditorDraftEntity(
    @PrimaryKey val id: Int = EDITOR_DRAFT_ID,
    @ColumnInfo(name = "target_task_id") val targetTaskId: String?,
    @ColumnInfo(name = "new_task_id") val newTaskId: String?,
    @ColumnInfo(name = "editor_return") val editorReturn: String,
    @ColumnInfo(name = "detail_return") val detailReturn: String?,
    @ColumnInfo(name = "list_id") val listId: String?,
    val tab: String,
    @ColumnInfo(name = "viewed_week") val viewedWeek: String,
    val title: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val notes: String,
    @ColumnInfo(name = "content_mode") val contentMode: String,
    @ColumnInfo(name = "week_start") val weekStart: String?,
    @ColumnInfo(name = "due_date") val dueDate: String?,
    @ColumnInfo(name = "repeat_rule") val repeatRule: String?,
    val weekdays: String?,
    @ColumnInfo(name = "reminder_at") val reminderAt: String?,
    @ColumnInfo(name = "more_expanded") val moreExpanded: Boolean,
    @ColumnInfo(name = "initial_category_id") val initialCategoryId: String,
    @ColumnInfo(name = "initial_week_start") val initialWeekStart: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "checklist_pending", defaultValue = "0") val checklistPending: Boolean = false,
    val priority: String? = null,
    @ColumnInfo(name = "planned_time") val plannedTime: String? = null,
    @ColumnInfo(name = "repeat_end") val repeatEnd: String? = null,
    @ColumnInfo(name = "repeat_until") val repeatUntil: String? = null,
    @ColumnInfo(name = "repeat_count") val repeatCount: Long? = null,
    @ColumnInfo(name = "convert_item_id") val convertItemId: String? = null,
    @ColumnInfo(name = "convert_task_id") val convertTaskId: String? = null,
    @ColumnInfo(name = "goal_id") val goalId: String? = null,
)

/** One subtask row of the draft, in [position] order; [itemId] is the draft item's stable id. */
@Entity(tableName = "editor_draft_items")
data class EditorDraftItemEntity(
    @PrimaryKey @ColumnInfo(name = "item_id") val itemId: String,
    val position: Int,
    val title: String,
    @ColumnInfo(name = "source_list_id") val sourceListId: String?,
    @ColumnInfo(name = "source_item_id") val sourceItemId: String?,
)

/**
 * One subtask the draft's editor removed (`editor_draft_removed_items`, schema v9), kept so Undo can restore it after a
 * restart (AC-TF59). [stackPosition] orders the removals (0 = oldest, the highest = the latest, which Undo restores
 * first); [originalIndex] is the row index the item had when removed. [itemId], [title], [sourceListId] and
 * [sourceItemId] are the removed [app.dayflow.task.ChecklistDraftItem]. The checked state is not stored.
 */
@Entity(tableName = "editor_draft_removed_items")
data class EditorDraftRemovedItemEntity(
    @PrimaryKey @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "stack_position") val stackPosition: Int,
    @ColumnInfo(name = "original_index") val originalIndex: Int,
    val title: String,
    @ColumnInfo(name = "source_list_id") val sourceListId: String?,
    @ColumnInfo(name = "source_item_id") val sourceItemId: String?,
)
