package app.dayflow.backup

import app.dayflow.goals.GoalStatus
import app.dayflow.task.CategoryColor
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/*
 * The backup's rows (format version 4): column-faithful copies of the Room schema v17 rows without their derived
 * columns (search keys and the category name key, rebuilt on restore), with camelCase names and the stored primitive
 * values (strings as stored, instants as epoch milliseconds, booleans as stored). Copying rows rather than domain
 * objects keeps legacy values lossless (a `shopping` list kind, a v9 draft's null priority, unused trip rows).
 *
 * Every key is required in the file (M2): the codec's shape check rejects a missing key before decoding, so the
 * Kotlin defaults ([CategoryRecord.color] and the outcome fields of [GoalRecord], for source compatibility) never fill in a
 * value from a file. Nullable
 * properties are written as explicit nulls and must be present. Files of format versions 1 to 3 are decoded
 * with the frozen `backup/v1`, `backup/v2` and `backup/v3` classes; these classes are the current format only.
 */

/** A `tasks` row (`TaskEntity`). */
@Serializable
data class TaskRecord(
    val id: String,
    val title: String,
    val categoryId: String,
    val notes: String?,
    val weekStart: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?,
    val dueDate: String?,
    val seriesId: String?,
    val occurrenceDate: String?,
    val reminderAt: String?,
    val reopenedAt: Long?,
    val contentMode: String,
    val priority: String,
    val plannedTime: String?,
    /** A hard link to a goal in [BackupSnapshot.goals], or null. */
    val goalId: String?,
)

/** A `task_series` row (`TaskSeriesEntity`). [generatedThrough] keeps deleted occurrences deleted. */
@Serializable
data class SeriesRecord(
    val id: String,
    val chainId: String,
    val title: String,
    val categoryId: String,
    val notes: String?,
    val repeatRule: String,
    val anchorDate: String,
    val startDate: String,
    val untilDate: String?,
    val generatedThrough: String,
    val createdAt: Long,
    val updatedAt: Long,
    val reminderOffsetDays: Int?,
    val reminderTime: String?,
    val contentMode: String,
    val weekdays: String?,
    val dueOffsetDays: Int?,
    val priority: String,
    val plannedTime: String?,
    val endCount: Int?,
)

/** A `task_checklist_items` row (a subtask). */
@Serializable
data class TaskChecklistItemRecord(
    val id: String,
    val taskId: String,
    val title: String,
    val position: Int,
    val checkedAt: Long?,
    val checkedByCompletion: Boolean,
    val sourceListId: String?,
    val sourceItemId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `series_checklist_items` row (a series' subtask template). */
@Serializable
data class SeriesChecklistItemRecord(
    val id: String,
    val seriesId: String,
    val title: String,
    val position: Int,
    val sourceListId: String?,
    val sourceItemId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `lists` row. */
@Serializable
data class ListRecord(
    val id: String,
    val name: String,
    val kind: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `list_items` row. [linkedTaskId] is a soft link: a missing task reads as unlinked. */
@Serializable
data class ListItemRecord(
    val id: String,
    val listId: String,
    val title: String,
    val position: Int,
    val checkedAt: Long?,
    val linkedTaskId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A retained, unused `checklist_trips` row (C-2). */
@Serializable
data class TripRecord(
    val id: String,
    val listId: String,
    val phase: String,
    val startedAt: Long,
    val updatedAt: Long,
)

/** A retained, unused `checklist_trip_items` row (C-2); orphans are allowed. */
@Serializable
data class TripItemRecord(
    val id: String,
    val tripId: String,
    val sourceItemId: String?,
    val title: String,
    val position: Int,
    val skipped: Boolean,
    val boughtAt: Long?,
)

/** The one `editor_draft` row (`EditorDraftEntity`); its id is always 1. */
@Serializable
data class DraftRecord(
    val id: Int,
    val targetTaskId: String?,
    val newTaskId: String?,
    val editorReturn: String,
    val detailReturn: String?,
    val listId: String?,
    val tab: String,
    val viewedWeek: String,
    val title: String,
    val categoryId: String,
    val notes: String,
    val contentMode: String,
    val weekStart: String?,
    val dueDate: String?,
    val repeatRule: String?,
    val weekdays: String?,
    val reminderAt: String?,
    val moreExpanded: Boolean,
    val initialCategoryId: String,
    val initialWeekStart: String?,
    val updatedAt: Long,
    val checklistPending: Boolean,
    val priority: String?,
    val plannedTime: String?,
    val repeatEnd: String?,
    val repeatUntil: String?,
    val repeatCount: Long?,
    val convertItemId: String?,
    val convertTaskId: String?,
    /** A soft link: a goal missing from the file restores unchanged and the editor shows no goal. */
    val goalId: String?,
)

/** An `editor_draft_items` row. */
@Serializable
data class DraftItemRecord(
    val itemId: String,
    val position: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** An `editor_draft_removed_items` row. */
@Serializable
data class DraftRemovedItemRecord(
    val itemId: String,
    val stackPosition: Int,
    val originalIndex: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/**
 * A `categories` row without its derived `name_key`. [icon] is the stored icon key (an unknown key reads as the
 * default icon). [color] (format version 3) is the stored color key: one of the 32 names or, since version 4, a
 * custom color as `#RRGGBB`. Any other name is kept and renders as Plum (Q1, AC3.10); a missing or non-string `color` is refused by the codec. A format 1 or 2 file
 * gets Plum on upgrade. The Kotlin default only keeps existing constructor calls compiling.
 */
@Serializable
data class CategoryRecord(
    val id: String,
    val name: String,
    val icon: String,
    val position: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val color: String = CategoryColor.DEFAULT.key,
)

/** A `collapsed_categories` row: a hard link to a category in [BackupSnapshot.categories]. */
@Serializable
data class CollapsedCategoryRecord(val categoryId: String)

/** An `app_preferences` row whose key is backed up (`show_completed` only). */
@Serializable
data class AppPreferenceRecord(val key: String, val value: String)

/**
 * A `goals` row. Amounts are whole hundredths (`450` is 4.5), so they round-trip exactly; progress is not stored. The fields
 * from [status] on belong to an outcome (version 4); the dates are `yyyy-MM-dd` or null.
 */
@Serializable
data class GoalRecord(
    val id: String,
    val name: String,
    val kind: String,
    val targetHundredths: Long,
    val currentHundredths: Long,
    val unit: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String = GoalStatus.ACTIVE.id,
    val description: String? = null,
    val plan: String? = null,
    val startDate: String? = null,
    val targetDate: String? = null,
)

/** The recoverable editor draft: the row (or null when there is none), its items and its removed subtasks. */
@Serializable
data class EditorDraftSection(
    val draft: DraftRecord?,
    val items: List<DraftItemRecord>,
    val removedItems: List<DraftRemovedItemRecord>,
)

/**
 * A reminder value already posted for a task (`yyyy-MM-ddTHH:mm`), so the same value never fires twice. The scheduled
 * alarm record is device state and is not backed up.
 */
@Serializable
data class DeliveredMark(
    val taskId: String,
    val reminderAt: String,
)

/**
 * Everything a backup holds: every Room table (the `app_preferences` rows filtered to the backed-up keys) and the
 * reminder delivery record. The property names are the payload's
 * section names ([BackupSection]). The backup does not include scheduled alarms, notification or alarm permissions,
 * permission-request bookkeeping or in-memory screen state.
 */
@Serializable
data class BackupSnapshot(
    val tasks: List<TaskRecord>,
    val taskSeries: List<SeriesRecord>,
    val taskChecklistItems: List<TaskChecklistItemRecord>,
    val seriesChecklistItems: List<SeriesChecklistItemRecord>,
    val lists: List<ListRecord>,
    val listItems: List<ListItemRecord>,
    val legacyChecklistTrips: List<TripRecord>,
    val legacyChecklistTripItems: List<TripItemRecord>,
    val editorDraft: EditorDraftSection,
    val reminderDelivery: List<DeliveredMark>,
    val categories: List<CategoryRecord>,
    val collapsedCategories: List<CollapsedCategoryRecord>,
    val appPreferences: List<AppPreferenceRecord>,
    val goals: List<GoalRecord>,
)

/** The app that wrote a backup. */
data class BackupAppVersion(val name: String, val code: Long)

/** The envelope facts of a backup besides its data. [roomSchemaVersion] is informational only. */
data class BackupMetadata(
    val formatVersion: Int,
    val provisional: Boolean,
    val createdAt: Instant,
    val appVersion: BackupAppVersion,
    val roomSchemaVersion: Int,
)

/** What a backup contains, for the export result and the restore preview. */
@Serializable
data class BackupCounts(
    val tasks: Int,
    val completedTasks: Int,
    val repeatingSeries: Int,
    val subtasks: Int,
    val lists: Int,
    val listItems: Int,
    val tasksWithReminders: Int,
    val hasDraft: Boolean,
    val categories: Int = 0,
    val goals: Int = 0,
) {
    val openTasks: Int get() = tasks - completedTasks
}

/** A backup's metadata and counts. */
data class BackupSummary(val metadata: BackupMetadata, val counts: BackupCounts)

/** [BackupCounts] of this snapshot; [BackupCounts.tasksWithReminders] counts unfinished tasks with a reminder. */
fun BackupSnapshot.counts(): BackupCounts = BackupCounts(
    tasks = tasks.size,
    completedTasks = tasks.count { it.completedAt != null },
    repeatingSeries = taskSeries.size,
    subtasks = taskChecklistItems.size,
    lists = lists.size,
    listItems = listItems.size,
    tasksWithReminders = tasks.count { it.completedAt == null && it.reminderAt != null },
    hasDraft = editorDraft.draft != null,
    categories = categories.size,
    goals = goals.size,
)
