package app.dayflow.sync.conflict

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.TaskRepository
import app.dayflow.goals.GoalId
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rules.date
import app.dayflow.sync.rules.isSet
import app.dayflow.sync.rules.isTrue
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SortKeys
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The repositories through which a resolution changes the planner, on one database and data epoch. */
internal class PlannerRepositories(
    val tasks: TaskRepository,
    val lists: ListRepository,
    val categories: CategoryRepository,
    val goals: GoalRepository,
)

/** The code of a series change that lost against another change of the same chain (M13). */
private const val CHAIN_CHANGED = "chain_changed"

/** The requests that [ChangeReplay] repeats with their repository operation. Every other one is repeated from its operations. */
internal val REPEATED_BY_REQUEST = setOf(
    "task_create", "series_create", "subtask_convert", "task_save", "content_switch", "series_enable", "series_split", "series_stop",
    "series_delete_following", "task_delete", "list_delete", "goal_delete", "category_delete", "complete", "reopen", "item_schedule", "items_import",
    "items_untick", "reorder", "occurrence_generate",
)

/**
 * Makes a change again that did not stay: with the repository operation it came from, on the rows as they are now. Runs
 * inside the resolver's transaction and returns [ResolveOutcome.Done] only for a change that was made.
 */
internal class ChangeReplay(
    database: DayflowDatabase,
    private val repositories: PlannerRepositories,
    private val rows: PlannerRows,
    private val today: () -> LocalDate,
) {
    private val categoryDao = database.categoryDao()
    private val taskDao = database.taskDao()
    private val listDao = database.listDao()
    val drafts = IntendedDrafts(database, rows)

    suspend fun replay(entry: ConflictEntry, change: IntendedChange, choice: OpenSubtaskChoice?): ResolveOutcome {
        val intent = change.declared
        val taskId = intent?.text("taskId").orEmpty()
        val itemId = intent?.text("itemId").orEmpty()
        return when (val type = intent?.text("type")) {
            "task_create", "series_create" -> create(entry, change, taskId, source = null)
            "subtask_convert" -> {
                val parent = intent.text("sourceTaskId") ?: intent.text("parentTaskId").orEmpty()
                create(entry, change, taskId, ConversionSource(ChecklistItemId(itemId), TaskId(parent)))
            }
            "task_save", "content_switch" -> edit(entry, change, taskId, ChangeScope.THIS_OCCURRENCE)
            "series_enable", "series_split", "series_stop" -> series(entry, change, taskId, type)
            "series_delete_following" ->
                // Without this one, nothing says which are the following ones.
                if (rows.exists(RowKey(SyncEntity.TASK, taskId))) deleteTask(taskId, ChangeScope.THIS_AND_FOLLOWING) else ResolveOutcome.RowMissing
            "task_delete" -> deleteTask(taskId, ChangeScope.THIS_OCCURRENCE)
            "list_delete" -> delete(RowKey(SyncEntity.LIST, intent.text("listId").orEmpty()))
            "goal_delete" -> delete(RowKey(SyncEntity.GOAL, intent.text("goalId").orEmpty()))
            "category_delete" -> deleteCategory(intent.text("categoryId").orEmpty(), intent.text("replacementId") ?: intent.text("fallbackId"))
            "complete" -> complete(taskId, choice)
            "reopen" -> reopen(taskId)
            "item_schedule" -> schedule(intent, itemId)
            "items_import" -> importItems(change, intent)
            "items_untick" -> when (repositories.tasks.setChecklistItemChecked(ChecklistItemId(itemId), checked = false)) {
                is ChecklistItemNotFound -> ResolveOutcome.RowMissing
                else -> ResolveOutcome.Done
            }
            "reorder" -> reorder(entry, change, intent)
            "occurrence_generate" -> {
                if (!rows.exists(RowKey(SyncEntity.TASK_SERIES, intent.text("seriesId").orEmpty()))) return ResolveOutcome.RowMissing
                val date = intent.date("occurrenceDate") ?: return ResolveOutcome.Refused(null)
                // Generation itself decides whether the date is still due; one that is covered needs nothing.
                repositories.tasks.prepareOccurrences(today(), date)
                ResolveOutcome.Done
            }
            else -> write(entry, change)
        }
    }

    /** Makes a change without an operation of its own: the user's values on the current rows. */
    suspend fun write(entry: ConflictEntry, change: IntendedChange): ResolveOutcome {
        if (change.ops.isEmpty()) return ResolveOutcome.Refused(null)
        return try {
            rows.apply(change.ops)
            ResolveOutcome.Done
        } catch (e: MissingRowException) {
            ResolveOutcome.RowMissing
        } catch (e: UnfitChangeException) {
            editor(entry, change, e.rule) ?: ResolveOutcome.Refused(e.rule)
        }
    }

    /** The editor for a change of one task alone. */
    private suspend fun editor(entry: ConflictEntry, change: IntendedChange, rule: String?): ResolveOutcome.OpenEditor? {
        val tasks = change.ops.map { op ->
            when (op.key.entity) {
                SyncEntity.TASK -> op.key.id
                SyncEntity.TASK_ITEM -> (op.values ?: op.base)?.text("task_id") ?: rows.row(op.key)?.get("task_id")
                else -> null
            }
        }
        val task = tasks.distinct().singleOrNull() ?: return null
        drafts.edited(task, change)?.let { return ResolveOutcome.OpenEditor(entry.id, task, it, rule = rule) }
        return drafts.created(task, change)?.let { ResolveOutcome.OpenEditor(entry.id, null, it, rule = rule) }
    }

    // Tasks

    private suspend fun create(entry: ConflictEntry, change: IntendedChange, taskId: String, source: ConversionSource?): ResolveOutcome {
        val draft = drafts.created(taskId, change) ?: return ResolveOutcome.Refused(null)
        val from = source?.takeIf { rows.row(RowKey(SyncEntity.TASK_ITEM, it.itemId.value))?.get("task_id") == it.parentTaskId.value }
        val id = TaskId(rows.freeId(RowKey(SyncEntity.TASK, taskId)))
        val result = attempt {
            if (from == null) repositories.tasks.createTask(draft, today(), id)
            else repositories.tasks.convertSubtaskToTask(from, draft, today(), id)
        }
        if (result !is TaskCreated && result !is SubtaskConverted) return ResolveOutcome.OpenEditor(entry.id, null, draft, source = from)
        carryProgress(taskId, change, id, draft)
        return ResolveOutcome.Done
    }

    /** What the user had done with the created task before the change was refused. A draft holds none of it. */
    private suspend fun carryProgress(taskId: String, change: IntendedChange, id: TaskId, draft: TaskDraft) {
        fun valuesOf(entity: SyncEntity, of: String): WireValues? = change.ops.firstOrNull { it.key == RowKey(entity, of) }?.values
        drafts.createdItems(taskId, change).zip(draft.checklist).forEach { (before, now) ->
            val values = valuesOf(SyncEntity.TASK_ITEM, before.id.value) ?: return@forEach
            if (values.isSet("checked_at") && !values.isTrue("checked_by_completion")) repositories.tasks.setChecklistItemChecked(now.id, checked = true)
        }
        if (valuesOf(SyncEntity.TASK, taskId)?.isSet("completed_at") != true) return
        val allChecked = change.ops.filter { it.key.entity == SyncEntity.TASK_ITEM && it.values?.text("task_id") == taskId }
            .all { it.values?.isSet("checked_at") == true }
        repositories.tasks.completeTask(id, if (allChecked) OpenSubtaskChoice.COMPLETE_ALL else OpenSubtaskChoice.KEEP_OPEN)
    }

    /**
     * After another change of the chain, or when the task no longer repeats as it did, only the user can say what the change
     * means now, so the editor opens. Saving at once could take back the other device's repeat.
     */
    private suspend fun series(entry: ConflictEntry, change: IntendedChange, taskId: String, type: String): ResolveOutcome {
        val scope = change.declared?.scope ?: ChangeScope.THIS_AND_FOLLOWING
        val task = repositories.tasks.getTask(TaskId(taskId)) ?: return ResolveOutcome.RowMissing
        if (entry.code == CHAIN_CHANGED || task.isRecurring == (type == "series_enable")) {
            val draft = drafts.edited(taskId, change) ?: return ResolveOutcome.RowMissing
            return ResolveOutcome.OpenEditor(entry.id, taskId, draft, scope)
        }
        return edit(entry, change, taskId, scope)
    }

    private suspend fun edit(entry: ConflictEntry, change: IntendedChange, taskId: String, scope: ChangeScope): ResolveOutcome {
        val draft = drafts.edited(taskId, change) ?: return ResolveOutcome.RowMissing
        return when (attempt { repositories.tasks.editTask(TaskId(taskId), draft, scope, today()) }) {
            is TaskUpdated, is TaskUnchanged -> ResolveOutcome.Done
            is TaskNotFound -> ResolveOutcome.RowMissing
            else -> ResolveOutcome.OpenEditor(entry.id, taskId, draft, scope, rule = entry.code.takeIf { entry.kind == ConflictKind.INVARIANT })
        }
    }

    /** Null for input that breaks a precondition of the repository, which then wrote nothing. */
    private suspend fun <R> attempt(block: suspend () -> R): R? = try {
        block()
    } catch (e: IllegalArgumentException) {
        null
    }

    suspend fun complete(taskId: String, choice: OpenSubtaskChoice?): ResolveOutcome =
        when (val result = repositories.tasks.completeTask(TaskId(taskId), choice)) {
            is TaskNotFound -> ResolveOutcome.RowMissing
            is TaskNeedsSubtaskChoice -> ResolveOutcome.NeedsSubtaskChoice(result.open, result.total)
            else -> ResolveOutcome.Done
        }

    suspend fun reopen(taskId: String): ResolveOutcome =
        if (repositories.tasks.reopenTask(TaskId(taskId)) is TaskNotFound) ResolveOutcome.RowMissing else ResolveOutcome.Done

    // Deletes. A row that is gone already is what the user asked for.

    suspend fun delete(key: RowKey): ResolveOutcome {
        when (key.entity) {
            SyncEntity.TASK -> return deleteTask(key.id, ChangeScope.THIS_OCCURRENCE)
            SyncEntity.CATEGORY -> return deleteCategory(key.id, chosen = null)
            SyncEntity.LIST -> repositories.lists.deleteList(ListId(key.id))
            SyncEntity.GOAL -> repositories.goals.deleteGoal(GoalId(key.id))
            SyncEntity.TASK_ITEM -> repositories.tasks.deleteChecklistItem(ChecklistItemId(key.id))
            SyncEntity.LIST_ITEM -> repositories.lists.deleteItem(ListItemId(key.id))
            // No operation of the app deletes these alone.
            SyncEntity.TASK_SERIES, SyncEntity.SERIES_ITEM -> return ResolveOutcome.Refused(null)
        }
        return ResolveOutcome.Done
    }

    private suspend fun deleteTask(id: String, scope: ChangeScope): ResolveOutcome {
        repositories.tasks.deleteTask(TaskId(id), scope)
        return ResolveOutcome.Done
    }

    /** [chosen] may be deleted itself by now; then the category that stands for it takes over. */
    private suspend fun deleteCategory(id: String, chosen: String?): ResolveOutcome {
        val usage = repositories.categories.categoryUsage(CategoryId(id)) ?: return ResolveOutcome.Done
        val replacement = chosen?.let { rows.liveCategory(it) }?.takeIf { it != id }
            ?: categoryDao.findAll().firstOrNull { it.id != id }?.id
            ?: return ResolveOutcome.Refused(null)
        val target = CategoryId(replacement).takeIf { usage.isUsed }
        return when (repositories.categories.deleteCategory(CategoryId(id), usage, target)) {
            is DeleteCategoryResult.CategoryDeleted -> ResolveOutcome.Done
            else -> ResolveOutcome.Refused(null)
        }
    }

    // Lists and orders

    private suspend fun schedule(intent: JsonObject, itemId: String): ResolveOutcome {
        val category = intent.text("categoryId")?.let { rows.liveCategory(it) } ?: return ResolveOutcome.Refused(null)
        val week = intent.date("weekStart")?.let(WeekStart::containing) ?: return ResolveOutcome.Refused(null)
        return when (repositories.lists.scheduleItem(ListItemId(itemId), CategoryId(category), week)) {
            is ItemScheduled -> ResolveOutcome.Done
            // Another device scheduled it. A second task is not what the user asked for.
            is AlreadyScheduled -> ResolveOutcome.Refused(null)
            else -> ResolveOutcome.RowMissing
        }
    }

    /** From the tasks while all of them exist, otherwise with the titles the items had. */
    private suspend fun importItems(change: IntendedChange, intent: JsonObject): ResolveOutcome {
        val listId = intent.text("listId").orEmpty()
        if (!rows.exists(RowKey(SyncEntity.LIST, listId))) return ResolveOutcome.RowMissing
        val ids = (intent["taskIds"] as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { it.text }
        val created = change.ops.filter { it.key.entity == SyncEntity.LIST_ITEM && it.kind == CREATE }
        if (ids.isNotEmpty() && (created.isEmpty() || ids.all { taskDao.findById(it) != null })) {
            val result = repositories.lists.addFromTasks(ListId(listId), ids.mapTo(LinkedHashSet(), ::TaskId))
            return if (result is ItemsImported) ResolveOutcome.Done else ResolveOutcome.RowMissing
        }
        if (created.isEmpty()) return ResolveOutcome.Refused(null)
        val present = listDao.findItemTitles(listId).toHashSet()
        var last = listDao.lastItemKey(listId)
        val items = LinkedHashMap<RowKey, WireValues>()
        created.sortedBy { it.values?.text("sort_key") }.forEach { op ->
            val values = checkNotNull(op.values)
            if (!present.add(values.text("title").orEmpty())) return@forEach
            val key = SortKeys.between(last, null)
            last = key
            items[op.key] = JsonObject(values + mapOf("sort_key" to JsonPrimitive(key), "linked_task_id" to JsonNull))
        }
        return try {
            rows.insert(rows.asNew(items, oneOff = false))
            ResolveOutcome.Done
        } catch (e: UnfitChangeException) {
            ResolveOutcome.Refused(e.rule)
        }
    }

    /** A new order of categories or list items, or a subtask that was put between others. */
    private suspend fun reorder(entry: ConflictEntry, change: IntendedChange, intent: JsonObject): ResolveOutcome {
        val index = intent.number("toIndex")?.toInt()?.coerceAtLeast(0) ?: return ResolveOutcome.Refused(null)
        intent.text("categoryId")?.let { id ->
            val all = categoryDao.findAll()
            if (all.none { it.id == id }) return ResolveOutcome.RowMissing
            repositories.categories.moveCategory(CategoryId(id), index.coerceAtMost(all.lastIndex))
            return ResolveOutcome.Done
        }
        val itemId = intent.text("itemId").orEmpty()
        val taskId = intent.text("taskId")
        if (taskId == null) {
            val list = listDao.findItem(itemId)?.item?.listId ?: return ResolveOutcome.RowMissing
            repositories.lists.moveItem(ListItemId(itemId), index.coerceAtMost(listDao.findItems(list).lastIndex))
            return ResolveOutcome.Done
        }
        val values = change.ops.firstOrNull { it.key == RowKey(SyncEntity.TASK_ITEM, itemId) }?.values ?: return ResolveOutcome.Refused(null)
        val task = repositories.tasks.getTask(TaskId(taskId)) ?: return ResolveOutcome.RowMissing
        val title = values.text("title").orEmpty()
        if (validateTaskInput(title, task.categoryId, notes = null) !is TaskInputValidationResult.Valid) return ResolveOutcome.Refused(null)
        val stored = rows.asNew(mapOf(RowKey(SyncEntity.TASK_ITEM, itemId) to values), oneOff = false).entries.single()
        val item = ChecklistItem(
            id = ChecklistItemId(stored.key.id),
            title = title,
            position = index,
            checkedAt = stored.value["checked_at"]?.toLong()?.let { Instant.fromEpochMilliseconds(it) },
            checkedByCompletion = false,
            sourceListId = values.text("source_list_id"),
            sourceItemId = values.text("source_item_id"),
        )
        // A subtask cannot go into a task that holds notes now; the editor shows both.
        if (task.contentMode != TaskContentMode.CHECKLIST) return editor(entry, change, null) ?: ResolveOutcome.Refused(null)
        repositories.tasks.restoreChecklistItem(DeletedSubtask(TaskId(taskId), item, parentCompletedAt = null))
        return ResolveOutcome.Done
    }
}
