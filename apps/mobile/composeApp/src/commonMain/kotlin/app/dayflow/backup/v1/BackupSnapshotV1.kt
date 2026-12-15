package app.dayflow.backup.v1

import kotlinx.serialization.Serializable

/*
 * Format version 1 (provisional, written by the f23d50b build on Room schema 11), frozen: these classes are the exact
 * shape of a version 1 payload and never change. A version 1 file is decoded strictly with them (a version 2 key in it
 * is an unknown key) and then upgraded by `upgradeV1`. Do not use them for anything else.
 */

/** A `tasks` row (`TaskEntity`). */
@Serializable
internal data class TaskRecordV1(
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
)

/** A `task_series` row (`TaskSeriesEntity`). [generatedThrough] keeps deleted occurrences deleted. */
@Serializable
internal data class SeriesRecordV1(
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
internal data class TaskChecklistItemRecordV1(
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
internal data class SeriesChecklistItemRecordV1(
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
internal data class ListRecordV1(
    val id: String,
    val name: String,
    val kind: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A `list_items` row. [linkedTaskId] is a soft link: a missing task reads as unlinked. */
@Serializable
internal data class ListItemRecordV1(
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
internal data class TripRecordV1(
    val id: String,
    val listId: String,
    val phase: String,
    val startedAt: Long,
    val updatedAt: Long,
)

/** A retained, unused `checklist_trip_items` row (C-2); orphans are allowed. */
@Serializable
internal data class TripItemRecordV1(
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
internal data class DraftRecordV1(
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
)

/** An `editor_draft_items` row. */
@Serializable
internal data class DraftItemRecordV1(
    val itemId: String,
    val position: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** An `editor_draft_removed_items` row. */
@Serializable
internal data class DraftRemovedItemRecordV1(
    val itemId: String,
    val stackPosition: Int,
    val originalIndex: Int,
    val title: String,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** The recoverable editor draft: the row (or null when there is none), its items and its removed subtasks. */
@Serializable
internal data class EditorDraftSectionV1(
    val draft: DraftRecordV1?,
    val items: List<DraftItemRecordV1>,
    val removedItems: List<DraftRemovedItemRecordV1>,
)

/**
 * A reminder value already posted for a task (`yyyy-MM-ddTHH:mm`), so the same value never fires twice. The scheduled
 * alarm record is device state and is not backed up.
 */
@Serializable
internal data class DeliveredMarkV1(
    val taskId: String,
    val reminderAt: String,
)

/**
 * Everything a backup holds: every Room table and the reminder delivery record. The property names are the payload's
 * section names ([BackupSection]). The backup does not include scheduled alarms, notification or alarm permissions,
 * permission-request bookkeeping or in-memory screen state.
 */
@Serializable
internal data class BackupSnapshotV1(
    val tasks: List<TaskRecordV1>,
    val taskSeries: List<SeriesRecordV1>,
    val taskChecklistItems: List<TaskChecklistItemRecordV1>,
    val seriesChecklistItems: List<SeriesChecklistItemRecordV1>,
    val lists: List<ListRecordV1>,
    val listItems: List<ListItemRecordV1>,
    val legacyChecklistTrips: List<TripRecordV1>,
    val legacyChecklistTripItems: List<TripItemRecordV1>,
    val editorDraft: EditorDraftSectionV1,
    val reminderDelivery: List<DeliveredMarkV1>,
)

/** The version 1 envelope counts. */
@Serializable
internal data class BackupFileCountsV1(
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
) {
    companion object {
        fun of(snapshot: BackupSnapshotV1) = BackupFileCountsV1(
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
        )
    }
}
