package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ImportCandidateOrder
import app.dayflow.lists.ImportResult
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemResult
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListDeleted
import app.dayflow.lists.ListDetail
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
import app.dayflow.lists.Trip
import app.dayflow.lists.TripAlreadyActive
import app.dayflow.lists.TripFinished
import app.dayflow.lists.TripId
import app.dayflow.lists.TripItemId
import app.dayflow.lists.TripItemNotFound
import app.dayflow.lists.TripNotFound
import app.dayflow.lists.TripPhase
import app.dayflow.lists.TripResult
import app.dayflow.lists.TripStarted
import app.dayflow.lists.TripUnchanged
import app.dayflow.lists.TripUpdated
import app.dayflow.lists.validateListText
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The only entry point to stored lists, items and trips. Screens use it through [ListOperations] and never query
 * database tables. It shares the [DayflowDatabase] with [TaskRepository].
 *
 * - Every write runs in one immediate write transaction that reads what it needs first and reads the result back, so
 *   a stale screen cannot overwrite newer state. Preconditions ([IllegalArgumentException]) are checked before any
 *   text rejection, not-found result or write.
 * - A request that matches the stored state writes nothing and returns the `Unchanged` outcome.
 * - Storage exceptions propagate unchanged. It never reads a time zone.
 * - Only [scheduleItem] (inserts one task) and [setItemChecked] on a linked item (the planner's complete and reopen
 *   statements) write `tasks`. Trip operations never write `list_items`, so finishing a trip restores the reusable list
 *   by construction.
 */
class ListRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    private val newId: () -> String = { Uuid.random().toString() },
) : ListOperations {
    private val dao = database.listDao()
    private val taskDao = database.taskDao()

    override fun observeLists(): Flow<List<ListSummary>> =
        dao.observeSummaries()
            .map { rows -> rows.map { it.toSummary() } }
            .distinctUntilChanged()

    /**
     * Re-read in one read transaction whenever a list, item, trip or task table changes, so the list, its items (with
     * their linked tasks) and its trip are always one consistent snapshot.
     */
    override fun observeList(id: ListId): Flow<ListDetail?> =
        database.invalidationTracker.createFlow(*DETAIL_TABLES)
            .map { database.useReaderConnection { connection -> connection.deferredTransaction { readDetail(id) } } }
            .distinctUntilChanged()

    override fun observeImportCandidates(): Flow<List<Task>> =
        taskDao.observeAll()
            .map { rows -> rows.map { it.toTask() }.sortedWith(ImportCandidateOrder) }
            .distinctUntilChanged()

    override suspend fun createList(name: String, kind: ListKind): ListResult {
        val text = when (val result = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> result.text
        }
        val now = clock.nowForStorage().toStorage()
        val entity = ListEntity(id = newId(), name = text, kind = kind.id, createdAt = now, updatedAt = now)
        dao.insertList(entity)
        return ListCreated(entity.toItemList())
    }

    override suspend fun renameList(id: ListId, name: String): ListResult {
        val text = when (val result = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> result.text
        }
        return writeTransaction {
            if (dao.findList(id.value) == null) {
                ListNotFound(id)
            } else {
                val changed = dao.updateListName(id.value, text, clock.nowForStorage().toStorage())
                val stored = checkNotNull(dao.findList(id.value)).toItemList()
                if (changed > 0) ListUpdated(stored) else ListUnchanged(stored)
            }
        }
    }

    override suspend fun deleteList(id: ListId): ListResult = writeTransaction {
        if (dao.findList(id.value) == null) {
            ListNotFound(id)
        } else {
            dao.deleteTripItemsOfList(id.value)
            dao.deleteTripsOfList(id.value)
            dao.deleteItemsOfList(id.value)
            dao.deleteList(id.value)
            ListDeleted(id)
        }
    }

    override suspend fun addItem(listId: ListId, title: String): ItemResult = writeTransaction {
        val list = dao.findList(listId.value)
        if (list != null) requireNoTrip(list.id)
        when (val result = validateListText(title)) {
            is ListTextValidationResult.Invalid -> ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> if (list == null) {
                ListNotFound(listId)
            } else {
                val now = clock.nowForStorage().toStorage()
                val entity = newItem(list.id, result.text, dao.countItems(list.id), now)
                dao.insertItems(listOf(entity))
                ItemAdded(readItem(entity.id))
            }
        }
    }

    override suspend fun editItem(id: ListItemId, title: String): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row != null) requireNoTrip(row.item.listId)
        when (val result = validateListText(title)) {
            is ListTextValidationResult.Invalid -> ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> if (row == null) {
                ItemNotFound(id)
            } else {
                val changed = dao.updateItemTitle(id.value, result.text, clock.nowForStorage().toStorage())
                itemOutcome(id, changed)
            }
        }
    }

    override suspend fun deleteItem(id: ListItemId): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row == null) {
            ItemNotFound(id)
        } else {
            requireNoTrip(row.item.listId)
            dao.deleteItem(id.value)
            dao.shiftItems(
                listId = row.item.listId,
                from = row.item.position + 1,
                to = Int.MAX_VALUE,
                delta = -1,
                updatedAt = clock.nowForStorage().toStorage(),
            )
            ItemDeleted(id)
        }
    }

    override suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row == null) {
            ItemNotFound(id)
        } else {
            val listId = row.item.listId
            requireNoTrip(listId)
            val count = dao.countItems(listId)
            require(toIndex in 0 until count) { "Index $toIndex is outside 0 until $count" }
            val from = row.item.position
            if (from == toIndex) {
                ItemUnchanged(row.toListItem())
            } else {
                val now = clock.nowForStorage().toStorage()
                if (from < toIndex) {
                    dao.shiftItems(listId, from + 1, toIndex, delta = -1, updatedAt = now)
                } else {
                    dao.shiftItems(listId, toIndex, from - 1, delta = 1, updatedAt = now)
                }
                dao.updateItemPosition(id.value, toIndex, now)
                ItemUpdated(readItem(id.value))
            }
        }
    }

    override suspend fun setItemChecked(id: ListItemId, checked: Boolean): ItemResult = writeTransaction {
        val row = dao.findItem(id.value)
        if (row == null) {
            ItemNotFound(id)
        } else {
            requireKind(row.item.listId, ListKind.LIST) { "Only a List supports check-off" }
            val now = clock.nowForStorage().toStorage()
            val item = row.toListItem()
            val linkedTask = item.link?.taskId
            when {
                linkedTask != null -> {
                    val changed = if (checked) {
                        taskDao.markCompleted(linkedTask.value, now)
                    } else {
                        taskDao.markIncomplete(linkedTask.value, now)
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

    override suspend fun scheduleItem(id: ListItemId, category: Category, week: WeekStart): ScheduleResult =
        writeTransaction {
            val row = dao.findItem(id.value)
            if (row == null) {
                ItemNotFound(id)
            } else {
                requireKind(row.item.listId, ListKind.LIST) { "Only a List supports scheduling" }
                val item = row.toListItem()
                val linked = item.link?.let { taskDao.findWithSeriesById(it.taskId.value) }
                if (linked != null) {
                    AlreadyScheduled(item, linked.toTask())
                } else {
                    val input = validateTaskInput(item.title, category.id, notes = null)
                    check(input is TaskInputValidationResult.Valid) { "Item ${item.id} has an invalid title" }
                    val now = clock.nowForStorage().toStorage()
                    val task = TaskEntity(
                        id = newId(),
                        title = input.title,
                        categoryId = input.category.id,
                        notes = null,
                        weekStart = week.toStorage(),
                        createdAt = now,
                        updatedAt = now,
                        completedAt = null,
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
            requireNoTrip(list.id)
            val found = taskIds.mapNotNull { taskDao.findWithSeriesById(it.value)?.toTask() }
                .sortedWith(ImportCandidateOrder)
            val existing = dao.findItemTitles(list.id).toSet()
            val titles = found.map { it.title.trim() }.filter { it.isNotEmpty() }.distinct()
            val (skipped, toAdd) = titles.partition { it in existing }
            val now = clock.nowForStorage().toStorage()
            val start = dao.countItems(list.id)
            val entities = toAdd.mapIndexed { index, title -> newItem(list.id, title, start + index, now) }
            if (entities.isNotEmpty()) dao.insertItems(entities)
            ItemsImported(
                added = entities.map { readItem(it.id) },
                skippedDuplicates = skipped.size,
                missing = taskIds - found.mapTo(mutableSetOf()) { it.id },
            )
        }
    }

    override suspend fun startTrip(listId: ListId): TripResult = writeTransaction {
        val list = dao.findList(listId.value)
        if (list == null) {
            ListNotFound(listId)
        } else {
            require(list.toItemList().kind.supportsTrips) { "A List has no trips" }
            val existing = dao.findTripOfList(list.id)
            if (existing != null) {
                TripAlreadyActive(readTrip(existing.id))
            } else {
                val now = clock.nowForStorage().toStorage()
                val trip = ChecklistTripEntity(
                    id = newId(),
                    listId = list.id,
                    phase = TripPhase.PREPARING.id,
                    startedAt = now,
                    updatedAt = now,
                )
                dao.insertTrip(trip)
                val snapshot = dao.findItems(list.id).mapIndexed { index, row ->
                    ChecklistTripItemEntity(
                        id = newId(),
                        tripId = trip.id,
                        sourceItemId = row.item.id,
                        title = row.item.title,
                        position = index,
                        skipped = false,
                        boughtAt = null,
                    )
                }
                if (snapshot.isNotEmpty()) dao.insertTripItems(snapshot)
                TripStarted(readTrip(trip.id))
            }
        }
    }

    override suspend fun setTripItemSkipped(id: TripItemId, skipped: Boolean): TripResult = writeTransaction {
        val row = dao.findTripItem(id.value)
        when {
            row == null -> TripItemNotFound(id)
            row.skipped == skipped && (!skipped || row.boughtAt == null) -> TripUnchanged(readTrip(row.tripId))
            else -> {
                // Skip wins: a skipped row is never also bought.
                dao.updateTripItemState(id.value, skipped, if (skipped) null else row.boughtAt)
                touchAndReadTrip(row.tripId)
            }
        }
    }

    override suspend fun addTripExtra(tripId: TripId, title: String): TripResult {
        val text = when (val result = validateListText(title)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(result.error)
            is ListTextValidationResult.Valid -> result.text
        }
        return writeTransaction {
            if (dao.findTrip(tripId.value) == null) {
                TripNotFound(tripId)
            } else {
                val extra = ChecklistTripItemEntity(
                    id = newId(),
                    tripId = tripId.value,
                    sourceItemId = null,
                    title = text,
                    position = dao.countTripItems(tripId.value),
                    skipped = false,
                    boughtAt = null,
                )
                dao.insertTripItems(listOf(extra))
                touchAndReadTrip(tripId.value)
            }
        }
    }

    override suspend fun removeTripExtra(id: TripItemId): TripResult = writeTransaction {
        val row = dao.findTripItem(id.value)
        if (row == null) {
            TripItemNotFound(id)
        } else {
            require(row.sourceItemId == null) { "Trip item $id is not an extra" }
            dao.deleteTripItem(id.value)
            dao.closeTripItemGap(row.tripId, row.position)
            touchAndReadTrip(row.tripId)
        }
    }

    override suspend fun setTripPhase(tripId: TripId, phase: TripPhase): TripResult = writeTransaction {
        if (dao.findTrip(tripId.value) == null) {
            TripNotFound(tripId)
        } else {
            val changed = dao.updateTripPhase(tripId.value, phase.id, clock.nowForStorage().toStorage())
            val trip = readTrip(tripId.value)
            if (changed > 0) TripUpdated(trip) else TripUnchanged(trip)
        }
    }

    override suspend fun setTripItemBought(id: TripItemId, bought: Boolean): TripResult = writeTransaction {
        val row = dao.findTripItem(id.value)
        when {
            row == null -> TripItemNotFound(id)
            else -> {
                require(!bought || !row.skipped) { "Trip item $id is skipped and cannot be bought" }
                if ((row.boughtAt != null) == bought) {
                    TripUnchanged(readTrip(row.tripId))
                } else {
                    val now = clock.nowForStorage().toStorage()
                    dao.updateTripItemState(id.value, skipped = row.skipped, boughtAt = if (bought) now else null)
                    touchAndReadTrip(row.tripId, now)
                }
            }
        }
    }

    override suspend fun finishTrip(tripId: TripId): TripResult = writeTransaction {
        if (dao.findTrip(tripId.value) == null) {
            TripNotFound(tripId)
        } else {
            dao.deleteTripItems(tripId.value)
            dao.deleteTrip(tripId.value)
            TripFinished(tripId)
        }
    }

    /** Reads the list, its items and its trip inside the caller's transaction; null when the list is gone. */
    private suspend fun readDetail(id: ListId): ListDetail? {
        val list = dao.findList(id.value) ?: return null
        val trip = dao.findTripOfList(list.id)
        return ListDetail(
            list = list.toItemList(),
            items = dao.findItems(list.id).map { it.toListItem() },
            trip = trip?.toTrip(dao.findTripItems(trip.id)),
        )
    }

    private fun newItem(listId: String, title: String, position: Int, now: Long) = ListItemEntity(
        id = newId(),
        listId = listId,
        title = title,
        position = position,
        checkedAt = null,
        linkedTaskId = null,
        createdAt = now,
        updatedAt = now,
    )

    /** Reads the item back inside the caller's transaction; it exists because the caller found or wrote it there. */
    private suspend fun readItem(id: String): ListItem = checkNotNull(dao.findItem(id)).toListItem()

    private suspend fun itemOutcome(id: ListItemId, changedRows: Int): ItemResult {
        val item = readItem(id.value)
        return if (changedRows > 0) ItemUpdated(item) else ItemUnchanged(item)
    }

    private suspend fun readTrip(tripId: String): Trip =
        checkNotNull(dao.findTrip(tripId)).toTrip(dao.findTripItems(tripId))

    private suspend fun touchAndReadTrip(tripId: String, now: Long = clock.nowForStorage().toStorage()): TripResult {
        dao.touchTrip(tripId, now)
        return TripUpdated(readTrip(tripId))
    }

    /** The reusable items of a list are locked while it has an active trip (U-6). */
    private suspend fun requireNoTrip(listId: String) {
        require(dao.findTripOfList(listId) == null) { "List $listId has an active trip" }
    }

    private suspend fun requireKind(listId: String, kind: ListKind, message: () -> String) {
        val list = checkNotNull(dao.findList(listId)) { "Item of missing list $listId" }
        require(list.toItemList().kind == kind, message)
    }

    private suspend fun <R> writeTransaction(block: suspend () -> R): R =
        database.useWriterConnection { connection -> connection.immediateTransaction { block() } }

    private companion object {
        /** Every table a [ListDetail] reads, including `tasks` for linked items. */
        val DETAIL_TABLES = arrayOf("lists", "list_items", "checklist_trips", "checklist_trip_items", "tasks")
    }
}
