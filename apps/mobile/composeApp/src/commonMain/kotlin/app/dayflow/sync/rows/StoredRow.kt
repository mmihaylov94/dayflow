package app.dayflow.sync.rows

import app.dayflow.data.CategoryEntity
import app.dayflow.data.CategorySeed
import app.dayflow.data.GoalEntity
import app.dayflow.data.ListEntity
import app.dayflow.data.ListItemEntity
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.SeriesChecklistItemEntity
import app.dayflow.data.ServerRowDao
import app.dayflow.data.SyncSchema
import app.dayflow.data.TaskChecklistItemEntity
import app.dayflow.data.TaskEntity
import app.dayflow.data.TaskSeriesEntity
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.wire.UnconvertibleValueException
import app.dayflow.sync.wire.WireColumnCodec
import app.dayflow.sync.wire.addedDefault
import app.dayflow.sync.wire.isAdded
import app.dayflow.task.categoryNameKey
import app.dayflow.task.searchKey
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A planner row as the capture triggers write it: every captured and create-only column as text. Working on the text keeps
 * a local value that the wire has no form for. Derived columns are computed when the row is written.
 */
internal class StoredRow(val values: Map<String, String?>, val updatedAt: Long) {
    operator fun get(column: String): String? = values[column]

    fun with(changes: Map<String, String?>) = StoredRow(values + changes, updatedAt)

    fun with(vararg changes: Pair<String, String?>) = with(changes.toMap())
}

/** The synchronized columns of each entity, as in a row image. */
private val COLUMNS: Map<SyncEntity, List<String>> =
    SyncEntity.entries.associateWith { entity -> SyncSchema.tables.single { it.entity == entity.wire }.imageColumns }

/**
 * The wire form of [values]. A value without one stays as its text, so nothing is lost and a rule that reads it fails. A
 * column that did not exist when [values] were stored is left out, so a change queued by 3.0.0 is sent as 3.0.0 built it.
 */
internal fun wireOf(entity: SyncEntity, values: Map<String, String?>): WireValues =
    JsonObject(COLUMNS.getValue(entity).filter { it in values || !isAdded(entity, it) }.associateWith { wireOf(entity, it, values[it]) })

internal fun wireOf(entity: SyncEntity, column: String, stored: String?): JsonElement = try {
    WireColumnCodec.toWire(entity, column, stored)
} catch (e: UnconvertibleValueException) {
    JsonPrimitive(stored)
}

/**
 * The text of a server row, or null when a column is missing or this version cannot store its value. A row from before a
 * column existed has its default.
 */
internal fun storedOf(entity: SyncEntity, values: WireValues): Map<String, String?>? = try {
    COLUMNS.getValue(entity).associateWith { column ->
        val value = values[column]
        if (value == null && isAdded(entity, column)) addedDefault(entity, column)
        else WireColumnCodec.toStored(entity, column, value ?: return null)
    }
} catch (e: UnconvertibleValueException) {
    null
}

/** Whether another device can hold [key] without having seen this one's row: a generated ID (UUIDv5) or a seed category. */
internal fun isDeterministic(key: RowKey): Boolean = when (key.entity) {
    SyncEntity.TASK, SyncEntity.TASK_ITEM -> key.id.length == UUID_LENGTH && key.id[UUID_VERSION_INDEX] == '5'
    SyncEntity.CATEGORY -> CategorySeed.defaults.any { (id) -> id == key.id }
    else -> false
}

private const val UUID_LENGTH = 36
private const val UUID_VERSION_INDEX = 14

internal suspend fun ServerRowDao.findRows(entity: SyncEntity, ids: Collection<String>): Map<String, StoredRow> =
    ids.distinct().chunked(MAX_BOUND_IDS).flatMap { chunk ->
        when (entity) {
            SyncEntity.CATEGORY -> findCategoryRows(chunk).map { it.id to it.stored() }
            SyncEntity.GOAL -> findGoalRows(chunk).map { it.id to it.stored() }
            SyncEntity.LIST -> findListRows(chunk).map { it.id to it.stored() }
            SyncEntity.TASK_SERIES -> findSeriesRows(chunk).map { it.id to it.stored() }
            SyncEntity.SERIES_ITEM -> findSeriesItemRows(chunk).map { it.id to it.stored() }
            SyncEntity.TASK -> findTaskRows(chunk).map { it.id to it.stored() }
            SyncEntity.TASK_ITEM -> findTaskItemRows(chunk).map { it.id to it.stored() }
            SyncEntity.LIST_ITEM -> findListItemRows(chunk).map { it.id to it.stored() }
        }
    }.toMap()

internal suspend fun ServerRowDao.deleteRow(key: RowKey) {
    when (key.entity) {
        SyncEntity.CATEGORY -> deleteCategoryRow(key.id)
        SyncEntity.GOAL -> deleteGoalRow(key.id)
        SyncEntity.LIST -> deleteListRow(key.id)
        SyncEntity.TASK_SERIES -> deleteSeriesRow(key.id)
        SyncEntity.SERIES_ITEM -> deleteSeriesItemRow(key.id)
        SyncEntity.TASK -> deleteTaskRow(key.id)
        SyncEntity.TASK_ITEM -> deleteTaskItemRow(key.id)
        SyncEntity.LIST_ITEM -> deleteListItemRow(key.id)
    }
}

/** Inserts [row], or updates it when it [exists]. */
internal suspend fun ServerRowDao.writeRow(key: RowKey, row: StoredRow, exists: Boolean) {
    when (key.entity) {
        SyncEntity.CATEGORY -> row.category(key.id).let { if (exists) updateCategoryRow(it) else insertCategoryRow(it) }
        SyncEntity.GOAL -> row.goal(key.id).let { if (exists) updateGoalRow(it) else insertGoalRow(it) }
        SyncEntity.LIST -> row.list(key.id).let { if (exists) updateListRow(it) else insertListRow(it) }
        SyncEntity.TASK_SERIES -> row.series(key.id).let { if (exists) updateSeriesRow(it) else insertSeriesRow(it) }
        SyncEntity.SERIES_ITEM -> row.seriesItem(key.id).let { if (exists) updateSeriesItemRow(it) else insertSeriesItemRow(it) }
        SyncEntity.TASK -> row.task(key.id).let { if (exists) updateTaskRow(it) else insertTaskRow(it) }
        SyncEntity.TASK_ITEM -> row.taskItem(key.id).let { if (exists) updateTaskItemRow(it) else insertTaskItemRow(it) }
        SyncEntity.LIST_ITEM -> row.listItem(key.id).let { if (exists) updateListItemRow(it) else insertListItemRow(it) }
    }
}

internal fun CategoryEntity.stored() = StoredRow(
    mapOf("name" to name, "icon" to icon, "color" to color, "sort_key" to sortKey, "created_at" to createdAt.toString()),
    updatedAt,
)

internal fun GoalEntity.stored() = StoredRow(
    mapOf(
        "name" to name,
        "kind" to kind,
        "target_hundredths" to targetHundredths.toString(),
        "current_hundredths" to currentHundredths.toString(),
        "unit" to unit,
        "status" to status,
        "description" to description,
        "plan" to plan,
        "start_date" to startDate,
        "target_date" to targetDate,
        "created_at" to createdAt.toString(),
    ),
    updatedAt,
)

internal fun ListEntity.stored() = StoredRow(mapOf("name" to name, "kind" to kind, "created_at" to createdAt.toString()), updatedAt)

internal fun TaskSeriesEntity.stored() = StoredRow(
    mapOf(
        "title" to title,
        "category_id" to categoryId,
        "priority" to priority,
        "content_mode" to contentMode,
        "notes" to notes,
        "repeat_rule" to repeatRule,
        "weekdays" to weekdays,
        "anchor_date" to anchorDate,
        "start_date" to startDate,
        "until_date" to untilDate,
        "end_count" to endCount?.toString(),
        "due_offset_days" to dueOffsetDays?.toString(),
        "planned_time" to plannedTime,
        "reminder_offset_days" to reminderOffsetDays?.toString(),
        "reminder_time" to reminderTime,
        "generated_through" to generatedThrough,
        "chain_id" to chainId,
        "created_at" to createdAt.toString(),
    ),
    updatedAt,
)

internal fun SeriesChecklistItemEntity.stored() = StoredRow(
    mapOf(
        "series_id" to seriesId,
        "title" to title,
        "sort_key" to sortKey,
        "source_list_id" to sourceListId,
        "source_item_id" to sourceItemId,
        "created_at" to createdAt.toString(),
    ),
    updatedAt,
)

internal fun TaskEntity.stored() = StoredRow(
    mapOf(
        "title" to title,
        "category_id" to categoryId,
        "priority" to priority,
        "content_mode" to contentMode,
        "notes" to notes,
        "week_start" to weekStart,
        "due_date" to dueDate,
        "planned_time" to plannedTime,
        "series_id" to seriesId,
        "occurrence_date" to occurrenceDate,
        "completed_at" to completedAt?.toString(),
        "reopened_at" to reopenedAt?.toString(),
        "reminder_at" to reminderAt,
        "goal_id" to goalId,
        "created_at" to createdAt.toString(),
    ),
    updatedAt,
)

internal fun TaskChecklistItemEntity.stored() = StoredRow(
    mapOf(
        "task_id" to taskId,
        "title" to title,
        "sort_key" to sortKey,
        "checked_at" to checkedAt?.toString(),
        "checked_by_completion" to if (checkedByCompletion) "1" else "0",
        "source_list_id" to sourceListId,
        "source_item_id" to sourceItemId,
        "created_at" to createdAt.toString(),
    ),
    updatedAt,
)

internal fun ListItemEntity.stored() = StoredRow(
    mapOf(
        "list_id" to listId,
        "title" to title,
        "sort_key" to sortKey,
        "linked_task_id" to linkedTaskId,
        "checked_at" to checkedAt?.toString(),
        "created_at" to createdAt.toString(),
    ),
    updatedAt,
)

/** The value of a column that is never null. The message names the column only. */
private fun StoredRow.required(column: String): String = checkNotNull(values[column]) { "Column $column is empty" }

private fun StoredRow.instant(column: String): Long? = values[column]?.toLong()

private fun StoredRow.category(id: String) = CategoryEntity(
    id = id,
    name = required("name"),
    nameKey = categoryNameKey(required("name")),
    icon = required("icon"),
    sortKey = required("sort_key"),
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
    color = required("color"),
)

private fun StoredRow.goal(id: String) = GoalEntity(
    id = id,
    name = required("name"),
    kind = required("kind"),
    targetHundredths = required("target_hundredths").toLong(),
    currentHundredths = required("current_hundredths").toLong(),
    unit = values["unit"],
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
    status = required("status"),
    description = values["description"],
    plan = values["plan"],
    startDate = values["start_date"],
    targetDate = values["target_date"],
)

private fun StoredRow.list(id: String) = ListEntity(
    id = id,
    name = required("name"),
    kind = required("kind"),
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
)

private fun StoredRow.series(id: String) = TaskSeriesEntity(
    id = id,
    chainId = required("chain_id"),
    title = required("title"),
    categoryId = required("category_id"),
    notes = values["notes"],
    repeatRule = required("repeat_rule"),
    anchorDate = required("anchor_date"),
    startDate = required("start_date"),
    untilDate = values["until_date"],
    generatedThrough = required("generated_through"),
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
    reminderOffsetDays = values["reminder_offset_days"]?.toInt(),
    reminderTime = values["reminder_time"],
    contentMode = required("content_mode"),
    weekdays = values["weekdays"],
    dueOffsetDays = values["due_offset_days"]?.toInt(),
    priority = required("priority"),
    plannedTime = values["planned_time"],
    endCount = values["end_count"]?.toInt(),
)

private fun StoredRow.seriesItem(id: String) = SeriesChecklistItemEntity(
    id = id,
    seriesId = required("series_id"),
    title = required("title"),
    sortKey = required("sort_key"),
    sourceListId = values["source_list_id"],
    sourceItemId = values["source_item_id"],
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
)

private fun StoredRow.task(id: String) = TaskEntity(
    id = id,
    title = required("title"),
    titleKey = searchKey(required("title")),
    categoryId = required("category_id"),
    notes = values["notes"],
    notesKey = values["notes"]?.let(::searchKey),
    weekStart = values["week_start"],
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
    completedAt = instant("completed_at"),
    dueDate = values["due_date"],
    seriesId = values["series_id"],
    occurrenceDate = values["occurrence_date"],
    reminderAt = values["reminder_at"],
    reopenedAt = instant("reopened_at"),
    contentMode = required("content_mode"),
    priority = required("priority"),
    plannedTime = values["planned_time"],
    goalId = values["goal_id"],
)

private fun StoredRow.taskItem(id: String) = TaskChecklistItemEntity(
    id = id,
    taskId = required("task_id"),
    title = required("title"),
    titleKey = searchKey(required("title")),
    sortKey = required("sort_key"),
    checkedAt = instant("checked_at"),
    checkedByCompletion = required("checked_by_completion") == "1",
    sourceListId = values["source_list_id"],
    sourceItemId = values["source_item_id"],
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
)

private fun StoredRow.listItem(id: String) = ListItemEntity(
    id = id,
    listId = required("list_id"),
    title = required("title"),
    sortKey = required("sort_key"),
    checkedAt = instant("checked_at"),
    linkedTaskId = values["linked_task_id"],
    createdAt = required("created_at").toLong(),
    updatedAt = updatedAt,
)
