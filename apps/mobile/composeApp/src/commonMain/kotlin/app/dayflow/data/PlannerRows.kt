package app.dayflow.data

import app.dayflow.backup.AppPreferenceRecord
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.CollapsedCategoryRecord
import app.dayflow.backup.EditorDraftSection
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rows.stored
import app.dayflow.task.Keyed

/** The rows of the synchronized tables by entity and ID, in the order they were read. */
internal typealias SyncedRows = Map<SyncEntity, Map<String, StoredRow>>

/** Every backed-up table as one transaction has read it. */
internal class PlannerRows(
    val tasks: List<TaskEntity>,
    val series: List<TaskSeriesEntity>,
    val taskItems: List<TaskChecklistItemEntity>,
    val seriesItems: List<SeriesChecklistItemEntity>,
    val lists: List<ListEntity>,
    val listItems: List<ListItemEntity>,
    val trips: List<ChecklistTripEntity>,
    val tripItems: List<ChecklistTripItemEntity>,
    val drafts: List<EditorDraftEntity>,
    val draftItems: List<EditorDraftItemEntity>,
    val draftRemovedItems: List<EditorDraftRemovedItemEntity>,
    val categories: List<CategoryEntity>,
    val collapsedCategories: List<CollapsedCategoryEntity>,
    val preferences: List<AppPreferenceEntity>,
    val goals: List<GoalEntity>,
)

/** Only inside a transaction, so that the tables belong together. */
internal suspend fun BackupDao.readPlanner() = PlannerRows(
    tasks(), series(), taskChecklistItems(), seriesChecklistItems(), lists(), listItems(), trips(), tripItems(), drafts(), draftItems(),
    draftRemovedItems(), categories(), collapsedCategories(), appPreferences(), goals(),
)

/** What a backup of these rows holds. The delivered reminder marks are not in the database. */
internal fun PlannerRows.toSnapshot(): BackupSnapshot {
    val taskItemRanks = ranks(taskItems, { it.taskId }) { Keyed(it.id, it.sortKey) }
    val seriesItemRanks = ranks(seriesItems, { it.seriesId }) { Keyed(it.id, it.sortKey) }
    val listItemRanks = ranks(listItems, { it.listId }) { Keyed(it.id, it.sortKey) }
    return BackupSnapshot(
        tasks = tasks.map { it.toRecord() },
        taskSeries = series.map { it.toRecord() },
        taskChecklistItems = taskItems.map { it.toRecord(taskItemRanks.getValue(it.id)) },
        seriesChecklistItems = seriesItems.map { it.toRecord(seriesItemRanks.getValue(it.id)) },
        lists = lists.map { it.toRecord() },
        listItems = listItems.map { it.toRecord(listItemRanks.getValue(it.id)) },
        legacyChecklistTrips = trips.map { it.toRecord() },
        legacyChecklistTripItems = tripItems.map { it.toRecord() },
        editorDraft = EditorDraftSection(
            draft = drafts.singleOrNull()?.toRecord(),
            items = draftItems.map { it.toRecord() },
            removedItems = draftRemovedItems.map { it.toRecord() },
        ),
        reminderDelivery = emptyList(),
        categories = categories.mapIndexed { position, row -> row.toRecord(position) },
        collapsedCategories = collapsedCategories.map { CollapsedCategoryRecord(it.categoryId) },
        appPreferences = preferences.filter { it.key in BACKED_UP_PREFERENCE_KEYS }.map { AppPreferenceRecord(it.key, it.value) },
        goals = goals.map { it.toRecord() },
    )
}

/** The part of these rows that an account holds. */
internal fun PlannerRows.synced(): SyncedRows = syncedRows(categories, goals, lists, series, seriesItems, tasks, taskItems, listItems)

/** The rows that a restore of this backup would write into the synchronized tables. */
internal fun BackupSnapshot.synced(): SyncedRows {
    val categoryKeys = sortKeys(categories, { }, { it.position }) { it.id }
    val seriesItemKeys = sortKeys(seriesChecklistItems, { it.seriesId }, { it.position }) { it.id }
    val taskItemKeys = sortKeys(taskChecklistItems, { it.taskId }, { it.position }) { it.id }
    val listItemKeys = sortKeys(listItems, { it.listId }, { it.position }) { it.id }
    return syncedRows(
        categories.map { it.toEntity(categoryKeys.getValue(it.id)) }, goals.map { it.toEntity() }, lists.map { it.toEntity() },
        taskSeries.map { it.toEntity() }, seriesChecklistItems.map { it.toEntity(seriesItemKeys.getValue(it.id)) }, tasks.map { it.toEntity() },
        taskChecklistItems.map { it.toEntity(taskItemKeys.getValue(it.id)) }, listItems.map { it.toEntity(listItemKeys.getValue(it.id)) },
    )
}

private fun syncedRows(
    categories: List<CategoryEntity>,
    goals: List<GoalEntity>,
    lists: List<ListEntity>,
    series: List<TaskSeriesEntity>,
    seriesItems: List<SeriesChecklistItemEntity>,
    tasks: List<TaskEntity>,
    taskItems: List<TaskChecklistItemEntity>,
    listItems: List<ListItemEntity>,
): SyncedRows = mapOf(
    SyncEntity.CATEGORY to categories.associate { it.id to it.stored() },
    SyncEntity.GOAL to goals.associate { it.id to it.stored() },
    SyncEntity.LIST to lists.associate { it.id to it.stored() },
    SyncEntity.TASK_SERIES to series.associate { it.id to it.stored() },
    SyncEntity.SERIES_ITEM to seriesItems.associate { it.id to it.stored() },
    SyncEntity.TASK to tasks.associate { it.id to it.stored() },
    SyncEntity.TASK_ITEM to taskItems.associate { it.id to it.stored() },
    SyncEntity.LIST_ITEM to listItems.associate { it.id to it.stored() },
)
