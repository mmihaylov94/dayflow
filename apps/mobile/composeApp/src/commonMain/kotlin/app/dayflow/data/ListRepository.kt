package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.CategoryUnknown
import app.dayflow.lists.ImportCandidateOrder
import app.dayflow.lists.ImportResult
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemNeedsSubtaskChoice
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemResult
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListDeleted
import app.dayflow.lists.ListDetail
import app.dayflow.lists.ListEditConflicts
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListNotFound
import app.dayflow.lists.ListResult
import app.dayflow.lists.ListSummary
import app.dayflow.lists.ListTextRejected
import app.dayflow.lists.ListTextValidationResult
import app.dayflow.lists.ListUnchanged
import app.dayflow.lists.ListUpdated
import app.dayflow.lists.ScheduleResult
import app.dayflow.lists.validateListText
import app.dayflow.sync.SyncEntity
import app.dayflow.task.CategoryId
import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.Keyed
import app.dayflow.task.MergeOutcome
import app.dayflow.task.mergeText
import app.dayflow.task.searchKey
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SortKeys
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.WeekStart
import app.dayflow.task.openSubtaskCount
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The only entry point to stored lists and items. Screens use it through [ListOperations] and never query database
 * tables. It shares the [DayflowDatabase] with [TaskRepository].
 *
 * - Every write runs in one immediate write transaction that reads what it needs first and reads the result back, so
 *   a stale screen cannot overwrite newer state. Preconditions ([IllegalArgumentException]) are checked before any
 *   text rejection, not-found result or write.
 * - A request that matches the stored state writes nothing and returns the `Unchanged` outcome.
 * - Storage exceptions propagate unchanged. It never reads a time zone.
 * - Only [scheduleItem] (inserts one task) and [setItemChecked] on a linked item write `tasks`; the latter completes or
 *   reopens the task through [TaskCompletionWriter], so its checklist follows (U-1) and the user's completion choice
 *   for open subtasks (D-91).
 * - The trip tables kept from schema v5 are never read or written (C-2), not even by [deleteList], so a retained trip
 *   row of a deleted list stays as an orphan.
 * - An import, or a move between equal sort keys, that changes more rows than [TransactionBudget] allows is one `edit` group.
 */
class ListRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    epoch: DataEpochCounter = DataEpochCounter(),
    private val budget: TransactionBudget = TransactionBudget(),
    private val newId: () -> String = { Uuid.random().toString() },
) : ListOperations {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.listDao()
    private val taskDao = database.taskDao()
    private val categoryDao = database.categoryDao()
    private val checklistDao = database.taskChecklistDao()
    private val completion = TaskCompletionWriter(database)

    override fun observeLists(): Flow<List<ListSummary>> =
        dao.observeSummaries()
            .map { rows -> rows.map { it.toSummary() } }
            .distinctUntilChanged()

    /**
     * Re-read in one read transaction whenever a list, item or task table changes, so the list and its items (with
     * their linked tasks) are always one consistent snapshot.
     */
    override fun observeList(id: ListId): Flow<ListDetail?> =
        database.invalidationTracker.createFlow(*DETAIL_TABLES)
            .map { database.useReaderConnection { connection -> connection.deferredTransaction { readDetail(id) } } }
            .distinctUntilChanged()

    /**
     * Every task in [ImportCandidateOrder], each with the repeat end [TaskRepository] gives it ([toTasksWithEnds]):
     * re-read in one read transaction whenever a table a task row reads changes ([TASK_READ_TABLES]), so a counted
     * end always matches the chain pieces read with it. Equal lists are not re-emitted.
     */
    override fun observeImportCandidates(): Flow<List<Task>> =
        database.invalidationTracker.createFlow(*TASK_READ_TABLES)
            .map {
                database.useReaderConnection { connection ->
                    connection.deferredTransaction { taskDao.toTasksWithEnds(taskDao.findAll()) }
                }.sortedWith(ImportCandidateOrder)
            }
            .distinctUntilChanged()

    override suspend fun createList(name: String, kind: ListKind): ListResult {
        val text = when (val result = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> result.text
        }
        // Inside the write helper, so a stale data epoch (a restore committed since) writes nothing (D-147).
        val entity = writeTransaction {
            val now = clock.nowForStorage().toStorage()
            ListEntity(id = newId(), name = text, kind = kind.id, createdAt = now, updatedAt = now)
                .also { dao.insertList(it) }
        }
        return ListCreated(entity.toItemList())
    }

    override suspend fun renameList(id: ListId, name: String, edit: EditContext<String>?): ListResult {
        val text = when (val result = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> result.text
        }
        return writeTransaction {
            val before = dao.findList(id.value)
            val merge = if (before == null || edit == null) null else mergeText(EditUnit.NAME, edit, text, before.name)
            if (before == null) {
                ListNotFound(id)
            } else if (merge is MergeOutcome.Conflicts) {
                ListEditConflicts(merge.units)
            } else {
                val name = (merge as? MergeOutcome.Merged)?.value ?: text
                val changed = dao.updateListName(id.value, name, clock.nowForStorage().toStorage())
                val stored = checkNotNull(dao.findList(id.value)).toItemList()
                if (changed > 0) ListUpdated(stored) else ListUnchanged(stored)
            }
        }
    }

    override suspend fun deleteList(id: ListId): ListResult = writeTransaction {
        if (dao.findList(id.value) == null) {
            ListNotFound(id)
        } else {
            group(WriteIntent(GroupKind.DELETE, "list_delete") { put("listId", id.value) })
            dao.deleteItemsOfList(id.value)
            dao.deleteList(id.value)
            ListDeleted(id)
        }
    }

    override suspend fun addItem(listId: ListId, title: String): ItemResult = writeTransaction {
        val list = dao.findList(listId.value)
        when (val result = validateListText(title)) {
            is ListTextValidationResult.Invalid -> ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> if (list == null) {
                ListNotFound(listId)
            } else {
                val now = clock.nowForStorage().toStorage()
                val entity = newItem(list.id, result.text, SortKeys.between(dao.lastItemKey(list.id), null), now)
                dao.insertItems(listOf(entity))
                ItemAdded(readItem(entity.id))
            }
        }
    }

    override suspend fun editItem(id: ListItemId, title: String, edit: EditContext<String>?): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        when (val result = validateListText(title)) {
            is ListTextValidationResult.Invalid -> ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> if (row == null) {
                ItemNotFound(id)
            } else {
                when (val merge = edit?.let { mergeText(EditUnit.TITLE, it, result.text, row.item.title) }) {
                    is MergeOutcome.Conflicts -> ListEditConflicts(merge.units)
                    else -> {
                        val text = (merge as? MergeOutcome.Merged)?.value ?: result.text
                        itemOutcome(id, dao.updateItemTitle(id.value, text, clock.nowForStorage().toStorage()))
                    }
                }
            }
        }
    }

    override suspend fun deleteItem(id: ListItemId): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row == null) {
            ItemNotFound(id)
        } else {
            dao.deleteItem(id.value)
            ItemDeleted(id)
        }
    }

    override suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row == null) {
            ItemNotFound(id)
        } else {
            val items = dao.findItems(row.item.listId).map { it.item }
            require(toIndex in items.indices) { "Index $toIndex is outside 0 until ${items.size}" }
            val from = items.indexOfFirst { it.id == id.value }
            if (from == toIndex) {
                ItemUnchanged(row.toListItem(from))
            } else {
                val now = clock.nowForStorage().toStorage()
                val keys = SortKeys.move(items.map { Keyed(it.id, it.sortKey) }, from, toIndex)
                budget.groupIfOver(this, WireChanges().add(SyncEntity.LIST_ITEM, keys.keys), "reorder") {
                    put("itemId", id.value)
                    put("toIndex", toIndex)
                }
                keys.forEach { (item, key) -> dao.updateItemSortKey(item, key, now) }
                ItemUpdated(readItem(id.value))
            }
        }
    }

    /**
     * On an item linked to an existing task, checking completes the task and unchecking reopens it through
     * [TaskCompletionWriter]. Checking it while the task is not completed and has open checklist items needs [choice]
     * (D-91): without one nothing is written and [ItemNeedsSubtaskChoice] is returned (m2: only for an existing,
     * unfinished task). An unlinked item, or one whose link dangles, sets or clears its own check-off as before.
     */
    override suspend fun setItemChecked(
        id: ListItemId,
        checked: Boolean,
        choice: OpenSubtaskChoice?,
    ): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row == null) {
            ItemNotFound(id)
        } else {
            requireKind(row.item.listId, ListKind.LIST) { "Only a List supports check-off" }
            val now = clock.nowForStorage().toStorage()
            val item = row.toListItem(dao.itemRank(row.item.id))
            val linkedTask = item.link?.taskId
            when {
                linkedTask != null -> {
                    if (checked && choice == null && item.link?.completedAt == null) {
                        val items = checklistDao.findItems(linkedTask.value).toChecklistItems()
                        val open = openSubtaskCount(items)
                        if (open > 0) return@writeTransaction ItemNeedsSubtaskChoice(item, linkedTask, open, items.size)
                    }
                    val changed = if (checked) {
                        completion.complete(this, linkedTask.value, now, choice ?: OpenSubtaskChoice.COMPLETE_ALL)
                    } else {
                        completion.reopen(this, linkedTask.value, now)
                    }
                    itemOutcome(id, changed)
                }
                item.isChecked == checked -> ItemUnchanged(item)
                else -> {
                    // Also drops a link to a task that no longer exists.
                    dao.updateItemChecked(id.value, if (checked) now else null, now)
                    ItemUpdated(readItem(id.value))
                }
            }
        }
    }

    override suspend fun scheduleItem(id: ListItemId, category: CategoryId, week: WeekStart): ScheduleResult =
        writeTransaction {
            val row = dao.findItem(id.value)
            if (row == null) {
                ItemNotFound(id)
            } else {
                requireKind(row.item.listId, ListKind.LIST) { "Only a List supports scheduling" }
                val item = row.toListItem(dao.itemRank(row.item.id))
                val linked = item.link?.let { taskDao.findTaskWithEnd(it.taskId.value) }
                if (linked != null) {
                    AlreadyScheduled(item, linked)
                } else if (!categoryDao.exists(category.value)) {
                    CategoryUnknown(id, category)
                } else {
                    val input = validateTaskInput(item.title, category, notes = null)
                    check(input is TaskInputValidationResult.Valid) { "Item ${item.id} has an invalid title" }
                    val now = clock.nowForStorage().toStorage()
                    val task = TaskEntity(
                        id = newId(),
                        title = input.title,
                        titleKey = searchKey(input.title),
                        categoryId = input.categoryId.value,
                        notes = null,
                        notesKey = null,
                        weekStart = week.toStorage(),
                        createdAt = now,
                        updatedAt = now,
                        completedAt = null,
                    )
                    group(
                        WriteIntent(GroupKind.SCHEDULE, "item_schedule") {
                            put("itemId", id.value)
                            put("taskId", task.id)
                            put("title", task.title)
                            put("categoryId", task.categoryId)
                            put("weekStart", task.weekStart)
                        },
                    )
                    taskDao.insert(task)
                    dao.linkItem(id.value, task.id, now)
                    ItemScheduled(readItem(id.value), task.toTask())
                }
            }
        }

    override suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult = writeTransaction {
        val list = dao.findList(listId.value)
        if (list == null) {
            ListNotFound(listId)
        } else {
            val found = taskIds.mapNotNull { taskDao.findTaskWithEnd(it.value) }
                .sortedWith(ImportCandidateOrder)
            val existing = dao.findItemTitles(list.id).toSet()
            val seen = mutableSetOf<String>()
            var alreadyOnList = 0
            var repeated = 0
            val toAdd = mutableListOf<Task>()
            found.forEach { task ->
                val title = task.title.trim()
                when {
                    title in existing -> alreadyOnList++
                    !seen.add(title) -> repeated++
                    else -> toAdd += task
                }
            }
            val now = clock.nowForStorage().toStorage()
            var last = dao.lastItemKey(list.id)
            val entities = toAdd.map { task ->
                val key = SortKeys.between(last, null)
                last = key
                newItem(list.id, task.title.trim(), key, now)
            }
            budget.groupIfOver(this, WireChanges().add(SyncEntity.LIST_ITEM, entities.map { it.id }), "items_import") {
                put("listId", list.id)
                if (toAdd.size <= MAX_INTENT_TASKS) putJsonArray("taskIds") { toAdd.forEach { add(it.id.value) } }
            }
            if (entities.isNotEmpty()) dao.insertItems(entities)
            val addedIds = entities.mapTo(mutableSetOf()) { it.id }
            ItemsImported(
                added = checkNotNull(readDetail(listId)).items.filter { it.id.value in addedIds },
                skippedAlreadyOnList = alreadyOnList,
                skippedRepeatedInSelection = repeated,
                missing = taskIds - found.mapTo(mutableSetOf()) { it.id },
            )
        }
    }

    /** Reads the list and its items inside the caller's transaction; null when the list is gone. */
    private suspend fun readDetail(id: ListId): ListDetail? {
        val list = dao.findList(id.value) ?: return null
        return ListDetail(list = list.toItemList(), items = dao.findItems(list.id).mapIndexed { i, row -> row.toListItem(i) })
    }

    private fun newItem(listId: String, title: String, sortKey: String, now: Long) = ListItemEntity(
        id = newId(),
        listId = listId,
        title = title,
        sortKey = sortKey,
        checkedAt = null,
        linkedTaskId = null,
        createdAt = now,
        updatedAt = now,
    )

    /** Reads the item back inside the caller's transaction; it exists because the caller found or wrote it there. */
    private suspend fun readItem(id: String): ListItem = checkNotNull(dao.findItem(id)).toListItem(dao.itemRank(id))

    private suspend fun itemOutcome(id: ListItemId, changedRows: Int): ItemResult {
        val item = readItem(id.value)
        return if (changedRows > 0) ItemUpdated(item) else ItemUnchanged(item)
    }

    private suspend fun requireKind(listId: String, kind: ListKind, message: () -> String) {
        val list = checkNotNull(dao.findList(listId)) { "Item of missing list $listId" }
        require(list.toItemList().kind == kind, message)
    }

    private suspend fun <R> writeTransaction(block: suspend WriteScope.() -> R): R = writer.write(block = block)

    private companion object {
        /** Every table a [ListDetail] reads, including `tasks` for linked items. */
        val DETAIL_TABLES = arrayOf("lists", "list_items", "tasks")

        /**
         * The most task IDs an import's intent names, so it stays below the server's 64 KiB with IDs of 64 characters. A
         * larger import names only its list; its items keep their titles in their row images.
         */
        const val MAX_INTENT_TASKS = 900
    }
}
