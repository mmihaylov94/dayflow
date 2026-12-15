package app.dayflow.backup.v2

import kotlinx.serialization.Serializable

/*
 * Format version 2 (final format of v2 section 5, written on Room schema 13 by PR #35, 13707c8), frozen: these classes
 * are the exact shape of a version 2 payload and envelope counts, and never change. A version 2 file is decoded strictly
 * with them (a version 3 key in it, such as a category `color`, is an unknown key), its digest and counts are checked
 * against them, and it is then upgraded by `upgradeV2`. Do not use them for anything else, and do not add defaults:
 * the codec's shape check requires every key anyway.
 */

/** A `tasks` row (`TaskEntity`). */
@Serializable
internal data class TaskRecordV2(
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
internal data class SeriesRecordV2(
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
internal data class TaskChecklistItemRecordV2(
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
internal data class SeriesChecklistItemRecordV2(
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
internal data class ListRecordV2(
    val id: String,
    val name: String,
    val kind: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `list_items` row. */
@Serializable
internal data class ListItemRecordV2(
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
internal data class TripRecordV2(
    val id: String,
    val listId: String,
    val phase: String,
    val startedAt: Long,
    val updatedAt: Long,
)

/** A retained, unused `checklist_trip_items` row (C-2). */
@Serializable
internal data class TripItemRecordV2(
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
internal data class DraftRecordV2(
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
internal data class DraftItemRecordV2(
    val itemId: String,
    val position: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** An `editor_draft_removed_items` row. */
@Serializable
internal data class DraftRemovedItemRecordV2(
    val itemId: String,
    val stackPosition: Int,
    val originalIndex: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** A `categories` row without its derived `name_key`; version 2 has no color. */
@Serializable
internal data class CategoryRecordV2(
    val id: String,
    val name: String,
    val icon: String,
    val position: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `collapsed_categories` row. */
@Serializable
internal data class CollapsedCategoryRecordV2(val categoryId: String)

/** An `app_preferences` row whose key is backed up. */
@Serializable
internal data class AppPreferenceRecordV2(val key: String, val value: String)

/** A `goals` row (amounts in whole hundredths). */
@Serializable
internal data class GoalRecordV2(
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
internal data class EditorDraftSectionV2(
    val draft: DraftRecordV2?,
    val items: List<DraftItemRecordV2>,
    val removedItems: List<DraftRemovedItemRecordV2>,
)

/** A reminder value already posted for a task. */
@Serializable
internal data class DeliveredMarkV2(
    val taskId: String,
    val reminderAt: String,
)

/** The version 2 payload sections; the property names are the section names. */
@Serializable
internal data class BackupSnapshotV2(
    val tasks: List<TaskRecordV2>,
    val taskSeries: List<SeriesRecordV2>,
    val taskChecklistItems: List<TaskChecklistItemRecordV2>,
    val seriesChecklistItems: List<SeriesChecklistItemRecordV2>,
    val lists: List<ListRecordV2>,
    val listItems: List<ListItemRecordV2>,
    val legacyChecklistTrips: List<TripRecordV2>,
    val legacyChecklistTripItems: List<TripItemRecordV2>,
    val editorDraft: EditorDraftSectionV2,
    val reminderDelivery: List<DeliveredMarkV2>,
    val categories: List<CategoryRecordV2>,
    val collapsedCategories: List<CollapsedCategoryRecordV2>,
    val appPreferences: List<AppPreferenceRecordV2>,
    val goals: List<GoalRecordV2>,
)

/**
 * The version 2 envelope counts, frozen with the payload (AC3.6): a version 2 file's counts are checked against its
 * own sections with this class, before the upgrade. Format version 3 has a counts class of the same shape
 * (`BackupFileCounts`), deliberately not shared.
 */
@Serializable
internal data class BackupFileCountsV2(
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
        fun of(snapshot: BackupSnapshotV2) = BackupFileCountsV2(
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
