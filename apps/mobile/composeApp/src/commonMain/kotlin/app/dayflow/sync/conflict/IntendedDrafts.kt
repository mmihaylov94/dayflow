package app.dayflow.sync.conflict

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.findTaskWithEnd
import app.dayflow.data.TaskChecklistItemEntity
import app.dayflow.goals.GoalId
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.REMINDER
import app.dayflow.sync.push.SCHEDULE
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.date
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import app.dayflow.sync.rules.time
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Keyed
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SortKeyOrder
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import kotlin.uuid.Uuid
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/*
 * The task editor's draft of a change that did not stay. What the user changed comes from the change; everything else is
 * the task as it is now, so applying the change again never takes back what another device did meanwhile.
 */

internal val JsonObject.scope: ChangeScope?
    get() = when (text("scope")) {
        "this_occurrence" -> ChangeScope.THIS_OCCURRENCE
        "this_and_following" -> ChangeScope.THIS_AND_FOLLOWING
        else -> null
    }

private fun String.dateTime(): LocalDateTime? = LocalDateTime.Formats.ISO.parseOrNull(this)

private fun WireValues.week(column: String): WeekStart? = date(column)?.let { WeekStart.containing(it) }

/** The draft in a `WriteIntent` (`putDraft`), without its subtasks. Null when there is none. */
internal fun declaredDraft(intent: JsonObject?): TaskDraft? {
    val json = intent?.get("draft") as? JsonObject ?: return null
    val repeat = (json["repeat"] as? JsonObject)?.let(::repeatOf)
    return TaskDraft(
        title = json.text("title").orEmpty(),
        categoryId = json.text("categoryId")?.let(::CategoryId),
        notes = json.text("notes"),
        weekStart = json.week("weekStart"),
        dueDate = json.date("dueDate"),
        repeat = repeat,
        reminderAt = json.text("reminderAt")?.dateTime(),
        contentMode = json.text("contentMode")?.let(TaskContentMode::fromId) ?: TaskContentMode.NOTES,
        priority = json.text("priority")?.let(TaskPriority::fromId) ?: TaskPriority.MEDIUM,
        plannedTime = json.time("plannedTime"),
        repeatEnd = (json["repeatEnd"] as? JsonObject)?.takeIf { repeat != null }?.let(::repeatEndOf) ?: RepeatEnd.Never,
        goalId = json.text("goalId")?.let(::GoalId),
    )
}

private fun repeatOf(json: JsonObject): RepeatSchedule? {
    val rule = json.text("rule")?.let(RepeatRule::fromId) ?: return null
    val days = (json["weekdays"] as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { day ->
        (day as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..7 }?.let { DayOfWeek(it) }
    }
    return if ((rule == RepeatRule.WEEKDAYS) == days.isNotEmpty()) RepeatSchedule(rule, days) else null
}

private fun repeatEndOf(json: JsonObject): RepeatEnd? = when (json.text("kind")?.let(RepeatEndKind::fromId)) {
    RepeatEndKind.UNTIL -> json.date("until")?.let(RepeatEnd::OnDate)
    RepeatEndKind.COUNT -> json.number("count")?.let { RepeatEnd.AfterCount(it.toInt()) }
    RepeatEndKind.NEVER, null -> null
}

/** The task as its editor opens with it. */
private fun draftOf(task: Task, items: List<ChecklistDraftItem>): TaskDraft {
    val repeating = task.occurrence?.takeIf { it.repeatsAfter }
    return TaskDraft(
        title = task.title,
        categoryId = task.categoryId,
        notes = task.notes,
        weekStart = task.weekStart,
        dueDate = task.dueDate,
        repeat = repeating?.schedule,
        reminderAt = task.reminderAt,
        contentMode = task.contentMode,
        checklist = items,
        priority = task.priority,
        plannedTime = task.plannedTime,
        repeatEnd = repeating?.end ?: RepeatEnd.Never,
        goalId = task.goalId,
    )
}

/** This draft with the [units] of the user's change, each as [declared] has it or else as sent. */
private fun TaskDraft.withUnits(units: Map<String, JsonElement>, declared: TaskDraft?): TaskDraft = units.entries.fold(this) { draft, (unit, value) ->
    val columns = value as? JsonObject
    when (unit) {
        "title" -> draft.copy(title = declared?.title ?: value.text ?: draft.title)
        "category_id" -> draft.copy(categoryId = if (declared != null) declared.categoryId else value.text?.let(::CategoryId))
        "priority" -> draft.copy(priority = declared?.priority ?: value.text?.let(TaskPriority::fromId) ?: draft.priority)
        "goal_id" -> draft.copy(goalId = if (declared != null) declared.goalId else value.text?.let(::GoalId))
        REMINDER -> draft.copy(reminderAt = if (declared != null) declared.reminderAt else value.text?.dateTime())
        SCHEDULE -> if (declared != null) {
            draft.copy(weekStart = declared.weekStart, dueDate = declared.dueDate, plannedTime = declared.plannedTime)
        } else if (columns != null) {
            draft.copy(weekStart = columns.week("week_start"), dueDate = columns.date("due_date"), plannedTime = columns.time("planned_time"))
        } else {
            draft
        }
        "content" -> if (declared != null) {
            draft.copy(contentMode = declared.contentMode, notes = declared.notes)
        } else {
            draft.copy(
                contentMode = columns?.text("content_mode")?.let(TaskContentMode::fromId) ?: draft.contentMode,
                notes = columns?.text("notes"),
            )
        }
        else -> draft
    }
}

/** A subtask of a draft with its place. */
private class PlacedItem(val item: ChecklistDraftItem, val sortKey: String?)

private fun TaskChecklistItemEntity.placed() =
    PlacedItem(ChecklistDraftItem(ChecklistItemId(id), title, sourceListId, sourceItemId), sortKey)

private fun WireValues.placed(id: String) =
    PlacedItem(ChecklistDraftItem(ChecklistItemId(id), text("title").orEmpty(), text("source_list_id"), text("source_item_id")), text("sort_key"))

private fun Collection<PlacedItem>.inOrder(): List<ChecklistDraftItem> =
    sortedWith(compareBy(SortKeyOrder) { Keyed(it.item.id.value, it.sortKey) }).map { it.item }

/** Reads the current rows, so it runs inside the transaction that applies the draft. */
internal class IntendedDrafts(database: DayflowDatabase, private val rows: PlannerRows) {
    private val tasks = database.taskDao()
    private val dao = database.serverRowDao()

    /** Task [taskId] with [change] made to it, or null when it does not exist. */
    suspend fun edited(taskId: String, change: IntendedChange): TaskDraft? {
        val task = tasks.findTaskWithEnd(taskId) ?: return null
        val declared = declaredDraft(change.declared)
        val current = dao.findItemsOfTask(taskId).associate { it.id to it.placed() }
        val units = change.ops.firstOrNull { it.key == RowKey(SyncEntity.TASK, taskId) }?.units.orEmpty().mapValues { it.value.to }
        val itemOps = change.ops.filter { op ->
            op.key.entity == SyncEntity.TASK_ITEM && (op.key.id in current || (op.values ?: op.base)?.text("task_id") == taskId)
        }
        var draft = draftOf(task, current.values.inOrder()).withUnits(units, declared)
        if (itemOps.isNotEmpty()) {
            draft = draft.copy(checklist = checklist(current, itemOps))
            if (draft.checklist.isNotEmpty() && itemOps.any { it.kind != DELETE }) draft = draft.copy(contentMode = TaskContentMode.CHECKLIST)
        }
        if (declared != null && change.declared?.text("type").orEmpty().startsWith("series_")) {
            draft = draft.copy(repeat = declared.repeat, repeatEnd = declared.repeatEnd)
        }
        return linked(draft)
    }

    /** The new task [taskId] of [change] with free subtask IDs, or null when the change does not say what it was. */
    suspend fun created(taskId: String, change: IntendedChange): TaskDraft? {
        val values = change.ops.firstOrNull { it.key == RowKey(SyncEntity.TASK, taskId) }?.values
        val declared = declaredDraft(change.declared)
        val draft = declared ?: values?.let { row ->
            val units = MergeUnits.of(SyncEntity.TASK).filter { unit -> unit.columns.all { it in row } }.associate { it.name to it.valueIn(row) }
            TaskDraft(title = "", categoryId = null, notes = null, weekStart = null).withUnits(units, declared = null)
        } ?: return null
        return linked(draft.copy(checklist = createdItems(taskId, change).map { it.copy(id = ChecklistItemId(rows.freeId(RowKey(SyncEntity.TASK_ITEM, it.id.value)))) }))
    }

    /** The subtasks [change] created with [taskId], in order, with their original IDs. */
    fun createdItems(taskId: String, change: IntendedChange): List<ChecklistDraftItem> =
        change.ops.filter { it.key.entity == SyncEntity.TASK_ITEM && it.kind == CREATE && it.values?.text("task_id") == taskId }
            .map { checkNotNull(it.values).placed(it.key.id) }.inOrder()

    private fun checklist(current: Map<String, PlacedItem>, ops: List<IntendedOp>): List<ChecklistDraftItem> {
        val items = LinkedHashMap(current)
        ops.forEach { op ->
            val id = op.key.id
            val before = items[id]
            when {
                op.kind == DELETE -> items -= id
                op.values != null -> items[id] = op.values.placed(id)
                before != null -> items[id] = PlacedItem(
                    before.item.copy(title = op.units["title"]?.to?.text ?: before.item.title),
                    op.units["sort_key"]?.to?.text ?: before.sortKey,
                )
            }
        }
        return items.values.inOrder()
    }

    /** With the category that is valid now, and without a goal that is gone. */
    private suspend fun linked(draft: TaskDraft): TaskDraft = draft.copy(
        categoryId = draft.categoryId?.let { rows.liveCategory(it.value) }?.let(::CategoryId),
        goalId = draft.goalId?.takeIf { rows.exists(RowKey(SyncEntity.GOAL, it.value)) },
    )
}

internal fun newId(): String = Uuid.random().toString()
