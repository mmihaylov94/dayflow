package app.dayflow.backup.v3

import kotlinx.serialization.Serializable

/*
 * Format version 3 (written on Room schemas 14 to 16, up to Dayflow 3.0.0), frozen: these classes are the exact shape of a
 * version 3 payload and envelope counts, and never change. A version 3 file is decoded strictly with them (a version 4 key
 * in it, such as a goal `status`, is an unknown key), its digest and counts are checked against them, and it is then
 * upgraded by `upgradeV3`. Do not use them for anything else, and do not add defaults: the codec's shape check requires
 * every key anyway.
 */

/** A `tasks` row (`TaskEntity`). */
@Serializable
internal data class TaskRecordV3(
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
    val goalId: String?,
)

/** A `task_series` row (`TaskSeriesEntity`). */
@Serializable
internal data class SeriesRecordV3(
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
internal data class TaskChecklistItemRecordV3(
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
internal data class SeriesChecklistItemRecordV3(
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
internal data class ListRecordV3(
    val id: String,
    val name: String,
    val kind: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `list_items` row. */
@Serializable
internal data class ListItemRecordV3(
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
internal data class TripRecordV3(
    val id: String,
    val listId: String,
    val phase: String,
    val startedAt: Long,
    val updatedAt: Long,
)

/** A retained, unused `checklist_trip_items` row (C-2). */
@Serializable
internal data class TripItemRecordV3(
    val id: String,
    val tripId: String,
    val sourceItemId: String?,
    val title: String,
    val position: Int,
    val skipped: Boolean,
    val boughtAt: Long?,
)

/** The one `editor_draft` row (`EditorDraftEntity`). */
@Serializable
internal data class DraftRecordV3(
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
    val goalId: String?,
)

/** An `editor_draft_items` row. */
@Serializable
internal data class DraftItemRecordV3(
    val itemId: String,
    val position: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** An `editor_draft_removed_items` row. */
@Serializable
internal data class DraftRemovedItemRecordV3(
    val itemId: String,
    val stackPosition: Int,
    val originalIndex: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** A `categories` row without its derived `name_key`. [color] is the stored text, also when it is not a known key. */
@Serializable
internal data class CategoryRecordV3(
    val id: String,
    val name: String,
    val icon: String,
    val position: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val color: String,
)

/** A `collapsed_categories` row. */
@Serializable
internal data class CollapsedCategoryRecordV3(val categoryId: String)

/** An `app_preferences` row whose key is backed up. */
@Serializable
internal data class AppPreferenceRecordV3(val key: String, val value: String)

/** A `goals` row (amounts in whole hundredths). */
@Serializable
internal data class GoalRecordV3(
    val id: String,
    val name: String,
    val kind: String,
    val targetHundredths: Long,
    val currentHundredths: Long,
    val unit: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** The recoverable editor draft: the row (or null), its items and its removed subtasks. */
@Serializable
internal data class EditorDraftSectionV3(
    val draft: DraftRecordV3?,
    val items: List<DraftItemRecordV3>,
    val removedItems: List<DraftRemovedItemRecordV3>,
)

/** A reminder value already posted for a task. */
@Serializable
internal data class DeliveredMarkV3(
    val taskId: String,
    val reminderAt: String,
)

/** The version 3 payload sections; the property names are the section names. */
@Serializable
internal data class BackupSnapshotV3(
    val tasks: List<TaskRecordV3>,
    val taskSeries: List<SeriesRecordV3>,
    val taskChecklistItems: List<TaskChecklistItemRecordV3>,
    val seriesChecklistItems: List<SeriesChecklistItemRecordV3>,
    val lists: List<ListRecordV3>,
    val listItems: List<ListItemRecordV3>,
    val legacyChecklistTrips: List<TripRecordV3>,
    val legacyChecklistTripItems: List<TripItemRecordV3>,
    val editorDraft: EditorDraftSectionV3,
    val reminderDelivery: List<DeliveredMarkV3>,
    val categories: List<CategoryRecordV3>,
    val collapsedCategories: List<CollapsedCategoryRecordV3>,
    val appPreferences: List<AppPreferenceRecordV3>,
    val goals: List<GoalRecordV3>,
)

/**
 * The version 3 envelope counts, frozen with the payload: a version 3 file's counts are checked against its
 * own sections with this class, before the upgrade. Format version 4 has a counts class of the same shape
 * (`BackupFileCounts`), deliberately not shared.
 */
@Serializable
internal data class BackupFileCountsV3(
    val tasks: Int,
    val taskSeries: Int,
    val taskChecklistItems: Int,
    val seriesChecklistItems: Int,
    val lists: Int,
    val listItems: Int,
    val legacyChecklistTrips: Int,
    val legacyChecklistTripItems: Int,
    val editorDraft: Int,
    val editorDraftItems: Int,
    val editorDraftRemovedItems: Int,
    val reminderDelivery: Int,
    val categories: Int,
    val collapsedCategories: Int,
    val appPreferences: Int,
    val goals: Int,
) {
    companion object {
        fun of(snapshot: BackupSnapshotV3) = BackupFileCountsV3(
            tasks = snapshot.tasks.size,
            taskSeries = snapshot.taskSeries.size,
            taskChecklistItems = snapshot.taskChecklistItems.size,
            seriesChecklistItems = snapshot.seriesChecklistItems.size,
            lists = snapshot.lists.size,
            listItems = snapshot.listItems.size,
            legacyChecklistTrips = snapshot.legacyChecklistTrips.size,
            legacyChecklistTripItems = snapshot.legacyChecklistTripItems.size,
            editorDraft = if (snapshot.editorDraft.draft == null) 0 else 1,
            editorDraftItems = snapshot.editorDraft.items.size,
            editorDraftRemovedItems = snapshot.editorDraft.removedItems.size,
            reminderDelivery = snapshot.reminderDelivery.size,
            categories = snapshot.categories.size,
            collapsedCategories = snapshot.collapsedCategories.size,
            appPreferences = snapshot.appPreferences.size,
            goals = snapshot.goals.size,
        )
    }
}
