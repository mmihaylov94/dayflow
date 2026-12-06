package app.dayflow.testing

import app.dayflow.data.ListOperations
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ImportCandidateOrder
import app.dayflow.lists.ImportResult
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemList
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemResult
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.LinkedTask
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
import app.dayflow.lists.TripItem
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
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/**
 * In-memory [ListOperations] that honours the interface contract and mirrors [app.dayflow.data.ListRepository]'s
 * outcomes, including the trip lock (U-6), skip-clears-bought, the duplicate-scheduling guard, import deduplication and
 * the preconditions that throw [IllegalArgumentException] before any write. `ListOperationsParityTest` runs the same
 * scenarios against this fake and the real repository.
 *
 * Linked tasks live in [tasks]: scheduling creates the task there, checking a linked item completes or reopens it, and a
 * change made to the task through [tasks] is seen by the observers. Tests that also drive a planner pass the same
 * [FakeTaskOperations] to both. Limits: a linked task deleted through [tasks] reads as unlinked and unchecked (the
 * tolerant read); the repository additionally keeps the task's last completion state, which only the repository tests
 * prove. Tests can stall writes with [gate], make them throw with [failNext] and inspect [calls].
 */
class FakeListOperations(
    private val clock: Clock = TestClock(Instant.parse("2026-12-07T09:00:00Z")),
    val tasks: FakeTaskOperations = FakeTaskOperations(clock),
) : ListOperations {

    private data class ListRow(val list: ItemList)

    private data class ItemRow(
        val id: ListItemId,
        val listId: ListId,
        val title: String,
        val position: Int,
        val checkedAt: Instant?,
        val linkedTaskId: TaskId?,
    )

    private data class TripRow(val id: TripId, val listId: ListId, val phase: TripPhase)

    private data class TripItemRow(
        val id: TripItemId,
        val tripId: TripId,
        val sourceItemId: ListItemId?,
        val title: String,
        val position: Int,
        val skipped: Boolean,
        val boughtAt: Instant?,
    )

    private data class State(
        val lists: List<ListRow> = emptyList(),
        val items: List<ItemRow> = emptyList(),
        val trips: List<TripRow> = emptyList(),
        val tripItems: List<TripItemRow> = emptyList(),
    )

    private val state = MutableStateFlow(State())
    private var nextId = 0

    /** Names of the operations called, in call order, as the interface method names (for example "scheduleItem"). */
    val calls = mutableListOf<String>()

    /** (item, category, week) passed to [scheduleItem], in call order. */
    val scheduleRequests = mutableListOf<Triple<ListItemId, Category, WeekStart>>()

    /** (list, ids) passed to [addFromTasks], in call order. */
    val importRequests = mutableListOf<Pair<ListId, Set<TaskId>>>()

    /** When set, every new [observeLists] collection fails with it. */
    var failObserveLists: Throwable? = null

    /** When set, every new [observeList] collection fails with it. */
    var failObserveList: Throwable? = null

    /** When set, every new [observeImportCandidates] collection fails with it. */
    var failObserveCandidates: Throwable? = null

    /** Collections of [observeLists], [observeList] and [observeImportCandidates] that are currently running. */
    var activeObservers = 0
        private set

    private val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val failures = mutableMapOf<String, ArrayDeque<Throwable>>()

    /** Makes the next calls of the operation [op] (an interface method name) wait before doing anything else. */
    fun gate(op: String): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { gates[op] = it }

    /** Makes one call of [op] throw [error] after its gate and before any read or write. */
    fun failNext(op: String, error: Throwable) {
        failures.getOrPut(op) { ArrayDeque() }.addLast(error)
    }

    // Seeding: synchronous helpers that go through the same logic as the operations, without gates or call records.

    /** Creates a list with [titles] as items (a LIST kind item stays unchecked) and returns its id. */
    fun seedList(name: String, kind: ListKind, vararg titles: String): ListId {
        val list = (createListNow(name, kind) as ListCreated).list
        titles.forEach { addItemNow(list.id, it) }
        return list.id
    }

    /** The reusable items of [listId] in position order. */
    fun itemsOf(listId: ListId): List<ListItem> = detail(state.value, tasks.tasks, listId)?.items.orEmpty()

    /** The active trip of [listId], if any. */
    fun tripOf(listId: ListId): Trip? = detail(state.value, tasks.tasks, listId)?.trip

    /** Every list as stored, oldest first. */
    val storedLists: List<ItemList> get() = state.value.lists.map { it.list }

    // Observation. Linked-task changes arrive through the task fake's own observers: the union of the Inbox, the
    // completed tasks and every unfinished week-assigned task is every task.

    private fun allTasks(): Flow<List<Task>> = combine(
        tasks.observeInbox(),
        tasks.observeCompleted(),
        tasks.observeUnfinishedBefore(FarFuture),
    ) { inbox, completed, unfinished -> (inbox + completed + unfinished).distinctBy { it.id } }

    override fun observeLists(): Flow<List<ListSummary>> = flow {
        activeObservers++
        try {
            failObserveLists?.let { throw it }
            state.map { s ->
                s.lists.sortedWith(compareBy({ it.list.createdAt }, { it.list.id.value })).map { row ->
                    ListSummary(
                        list = row.list,
                        itemCount = s.items.count { it.listId == row.list.id },
                        tripPhase = s.trips.firstOrNull { it.listId == row.list.id }?.phase,
                    )
                }
            }.distinctUntilChanged().collect { emit(it) }
        } finally {
            activeObservers--
        }
    }

    override fun observeList(id: ListId): Flow<ListDetail?> = flow {
        activeObservers++
        try {
            failObserveList?.let { throw it }
            combine(state, allTasks()) { s, all -> detail(s, all, id) }.distinctUntilChanged().collect { emit(it) }
        } finally {
            activeObservers--
        }
    }

    override fun observeImportCandidates(): Flow<List<Task>> = flow {
        activeObservers++
        try {
            failObserveCandidates?.let { throw it }
            allTasks().map { it.sortedWith(ImportCandidateOrder) }.distinctUntilChanged().collect { emit(it) }
        } finally {
            activeObservers--
        }
    }

    // Lists

    override suspend fun createList(name: String, kind: ListKind): ListResult = write("createList") { createListNow(name, kind) }

    override suspend fun renameList(id: ListId, name: String): ListResult = write("renameList") {
        val text = when (val valid = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return@write ListTextRejected(valid.error)
            is ListTextValidationResult.Valid -> valid.text
        }
        val row = state.value.lists.firstOrNull { it.list.id == id } ?: return@write ListNotFound(id)
        if (row.list.name == text) return@write ListUnchanged(row.list)
        val renamed = row.list.copy(name = text, updatedAt = clock.now())
        update { it.copy(lists = it.lists.map { r -> if (r.list.id == id) ListRow(renamed) else r }) }
        ListUpdated(renamed)
    }

    override suspend fun deleteList(id: ListId): ListResult = write("deleteList") {
        if (state.value.lists.none { it.list.id == id }) return@write ListNotFound(id)
        update { s ->
            val tripIds = s.trips.filter { it.listId == id }.map { it.id }.toSet()
            s.copy(
                lists = s.lists.filterNot { it.list.id == id },
                items = s.items.filterNot { it.listId == id },
                trips = s.trips.filterNot { it.listId == id },
                tripItems = s.tripItems.filterNot { it.tripId in tripIds },
            )
        }
        ListDeleted(id)
    }

    // Items

    override suspend fun addItem(listId: ListId, title: String): ItemResult = write("addItem") { addItemNow(listId, title) }

    override suspend fun editItem(id: ListItemId, title: String): ItemResult = write("editItem") {
        val item = state.value.items.firstOrNull { it.id == id }
        if (item != null) requireNoTrip(item.listId)
        val text = when (val valid = validateListText(title)) {
            is ListTextValidationResult.Invalid -> return@write ListTextRejected(valid.error)
            is ListTextValidationResult.Valid -> valid.text
        }
        if (item == null) return@write ItemNotFound(id)
        if (item.title == text) return@write ItemUnchanged(readItem(item))
        replaceItem(item.copy(title = text))
        ItemUpdated(readItem(item.copy(title = text)))
    }

    override suspend fun deleteItem(id: ListItemId): ItemResult = write("deleteItem") {
        val item = state.value.items.firstOrNull { it.id == id }
        if (item != null) requireNoTrip(item.listId)
        if (item == null) return@write ItemNotFound(id)
        update { s -> s.copy(items = renumber(s.items.filterNot { it.id == id }, item.listId)) }
        ItemDeleted(id)
    }

    override suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult = write("moveItem") {
        val item = state.value.items.firstOrNull { it.id == id }
        if (item != null) {
            requireNoTrip(item.listId)
            val count = state.value.items.count { it.listId == item.listId }
            require(toIndex in 0 until count) { "Index $toIndex is outside 0 until $count" }
        }
        if (item == null) return@write ItemNotFound(id)
        if (item.position == toIndex) return@write ItemUnchanged(readItem(item))
        update { s ->
            val ordered = s.items.filter { it.listId == item.listId }.sortedBy { it.position }.toMutableList()
            ordered.removeAt(item.position)
            ordered.add(toIndex, item)
            val numbered = ordered.mapIndexed { index, row -> row.copy(position = index) }
            s.copy(items = s.items.filterNot { it.listId == item.listId } + numbered)
        }
        ItemUpdated(readItem(checkNotNull(state.value.items.firstOrNull { it.id == id })))
    }

    override suspend fun setItemChecked(id: ListItemId, checked: Boolean): ItemResult = write("setItemChecked") {
        val item = state.value.items.firstOrNull { it.id == id } ?: return@write ItemNotFound(id)
        require(kindOf(item.listId) == ListKind.LIST) { "Only a List supports check-off" }
        val task = item.linkedTaskId?.let { taskId -> tasks.tasks.firstOrNull { it.id == taskId } }
        if (task != null) {
            val result: TaskChangeResult = if (checked) tasks.completeTask(task.id) else tasks.reopenTask(task.id)
            return@write when (result) {
                is TaskUpdated -> ItemUpdated(readItem(item))
                is TaskUnchanged -> ItemUnchanged(readItem(item))
                is TaskNotFound -> error("Task ${task.id} vanished")
            }
        }
        // Unlinked, or linked to a task that no longer exists: the item's own check-off, and the stale link is cleared.
        if (readItem(item).isChecked == checked) return@write ItemUnchanged(readItem(item))
        val changed = item.copy(checkedAt = if (checked) clock.now() else null, linkedTaskId = null)
        replaceItem(changed)
        ItemUpdated(readItem(changed))
    }

    override suspend fun scheduleItem(id: ListItemId, category: Category, week: WeekStart): ScheduleResult {
        scheduleRequests += Triple(id, category, week)
        return write("scheduleItem") {
            val item = state.value.items.firstOrNull { it.id == id } ?: return@write ItemNotFound(id)
            require(kindOf(item.listId) == ListKind.LIST) { "Only a List can schedule an item" }
            val existing = item.linkedTaskId?.let { taskId -> tasks.tasks.firstOrNull { it.id == taskId } }
            if (existing != null) return@write AlreadyScheduled(readItem(item), existing)
            val created = tasks.createTask(TaskDraft(item.title, category.id, null, week))
            val task = checkNotNull((created as? TaskCreated)?.task) { "Scheduling created no task: $created" }
            val linked = item.copy(linkedTaskId = task.id, checkedAt = null)
            replaceItem(linked)
            ItemScheduled(readItem(linked), task)
        }
    }

    override suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult {
        importRequests += listId to taskIds
        return write("addFromTasks") {
            val list = state.value.lists.firstOrNull { it.list.id == listId } ?: return@write ListNotFound(listId)
            requireNoTrip(list.list.id)
            val stored = tasks.tasks.associateBy { it.id }
            val found = taskIds.mapNotNull { stored[it] }.sortedWith(ImportCandidateOrder)
            val onList = state.value.items.filter { it.listId == listId }.map { it.title }.toSet()
            val titles = found.map { it.title.trim() }.distinct()
            val fresh = titles.filterNot { it in onList }
            val added = fresh.map { appendItem(listId, it) }
            ItemsImported(added.map(::readItem), titles.size - fresh.size, taskIds - found.map { it.id }.toSet())
        }
    }

    // Trips

    override suspend fun startTrip(listId: ListId): TripResult = write("startTrip") {
        val list = state.value.lists.firstOrNull { it.list.id == listId } ?: return@write ListNotFound(listId)
        require(list.list.kind.supportsTrips) { "A ${list.list.kind.id} list has no trips" }
        state.value.trips.firstOrNull { it.listId == listId }?.let { return@write TripAlreadyActive(tripOf(it, state.value)) }
        val trip = TripRow(TripId(newId("trip")), listId, TripPhase.PREPARING)
        update { s ->
            val snapshot = s.items.filter { it.listId == listId }.sortedBy { it.position }.mapIndexed { index, item ->
                TripItemRow(TripItemId(newId("trip-item")), trip.id, item.id, item.title, index, skipped = false, boughtAt = null)
            }
            s.copy(trips = s.trips + trip, tripItems = s.tripItems + snapshot)
        }
        TripStarted(tripOf(trip, state.value))
    }

    override suspend fun setTripItemSkipped(id: TripItemId, skipped: Boolean): TripResult = write("setTripItemSkipped") {
        val row = state.value.tripItems.firstOrNull { it.id == id } ?: return@write TripItemNotFound(id)
        if (row.skipped == skipped) return@write TripUnchanged(tripById(row.tripId))
        // Skip wins over bought: a skipped row is never also bought.
        replaceTripItem(row.copy(skipped = skipped, boughtAt = if (skipped) null else row.boughtAt))
        TripUpdated(tripById(row.tripId))
    }

    override suspend fun addTripExtra(tripId: TripId, title: String): TripResult = write("addTripExtra") {
        val text = when (val valid = validateListText(title)) {
            is ListTextValidationResult.Invalid -> return@write ListTextRejected(valid.error)
            is ListTextValidationResult.Valid -> valid.text
        }
        if (state.value.trips.none { it.id == tripId }) return@write TripNotFound(tripId)
        update { s ->
            val position = s.tripItems.filter { it.tripId == tripId }.maxOfOrNull { it.position + 1 } ?: 0
            s.copy(
                tripItems = s.tripItems +
                    TripItemRow(TripItemId(newId("trip-item")), tripId, null, text, position, skipped = false, boughtAt = null),
            )
        }
        TripUpdated(tripById(tripId))
    }

    override suspend fun removeTripExtra(id: TripItemId): TripResult = write("removeTripExtra") {
        val row = state.value.tripItems.firstOrNull { it.id == id } ?: return@write TripItemNotFound(id)
        require(row.sourceItemId == null) { "Only a one-off extra can be removed from a trip" }
        update { s -> s.copy(tripItems = s.tripItems.filterNot { it.id == id }) }
        TripUpdated(tripById(row.tripId))
    }

    override suspend fun setTripPhase(tripId: TripId, phase: TripPhase): TripResult = write("setTripPhase") {
        val trip = state.value.trips.firstOrNull { it.id == tripId } ?: return@write TripNotFound(tripId)
        if (trip.phase == phase) return@write TripUnchanged(tripById(tripId))
        update { s -> s.copy(trips = s.trips.map { if (it.id == tripId) it.copy(phase = phase) else it }) }
        TripUpdated(tripById(tripId))
    }

    override suspend fun setTripItemBought(id: TripItemId, bought: Boolean): TripResult = write("setTripItemBought") {
        val row = state.value.tripItems.firstOrNull { it.id == id } ?: return@write TripItemNotFound(id)
        require(!(bought && row.skipped)) { "A skipped trip item cannot be bought" }
        if ((row.boughtAt != null) == bought) return@write TripUnchanged(tripById(row.tripId))
        replaceTripItem(row.copy(boughtAt = if (bought) clock.now() else null))
        TripUpdated(tripById(row.tripId))
    }

    override suspend fun finishTrip(tripId: TripId): TripResult = write("finishTrip") {
        if (state.value.trips.none { it.id == tripId }) return@write TripNotFound(tripId)
        update { s ->
            s.copy(trips = s.trips.filterNot { it.id == tripId }, tripItems = s.tripItems.filterNot { it.tripId == tripId })
        }
        TripFinished(tripId)
    }

    // Internals

    /** Records the call, honours its gate and queued failure, then runs [block]. */
    private suspend fun <T> write(op: String, block: suspend () -> T): T {
        calls += op
        gates[op]?.await()
        failures[op]?.removeFirstOrNull()?.let { throw it }
        return block()
    }

    private fun update(change: (State) -> State) {
        state.value = change(state.value)
    }

    private fun newId(prefix: String): String = "$prefix-${(++nextId).toString().padStart(4, '0')}"

    private fun kindOf(listId: ListId): ListKind? = state.value.lists.firstOrNull { it.list.id == listId }?.list?.kind

    /** The trip lock (U-6): reusable items of a list with an active trip cannot change. */
    private fun requireNoTrip(listId: ListId) {
        require(state.value.trips.none { it.listId == listId }) { "The list has an active trip" }
    }

    private fun createListNow(name: String, kind: ListKind): ListResult {
        val text = when (val valid = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(valid.error)
            is ListTextValidationResult.Valid -> valid.text
        }
        val now = clock.now()
        val list = ItemList(ListId(newId("list")), text, kind, now, now)
        update { it.copy(lists = it.lists + ListRow(list)) }
        return ListCreated(list)
    }

    private fun addItemNow(listId: ListId, title: String): ItemResult {
        val list = state.value.lists.firstOrNull { it.list.id == listId }
        if (list != null) requireNoTrip(listId)
        val text = when (val valid = validateListText(title)) {
            is ListTextValidationResult.Invalid -> return ListTextRejected(valid.error)
            is ListTextValidationResult.Valid -> valid.text
        }
        if (list == null) return ListNotFound(listId)
        return ItemAdded(readItem(appendItem(listId, text)))
    }

    private fun appendItem(listId: ListId, title: String): ItemRow {
        val position = state.value.items.count { it.listId == listId }
        val row = ItemRow(ListItemId(newId("item")), listId, title, position, checkedAt = null, linkedTaskId = null)
        update { it.copy(items = it.items + row) }
        return row
    }

    private fun replaceItem(row: ItemRow) {
        update { s -> s.copy(items = s.items.map { if (it.id == row.id) row else it }) }
    }

    private fun replaceTripItem(row: TripItemRow) {
        update { s -> s.copy(tripItems = s.tripItems.map { if (it.id == row.id) row else it }) }
    }

    private fun renumber(items: List<ItemRow>, listId: ListId): List<ItemRow> {
        val rest = items.filter { it.listId != listId }
        val numbered = items.filter { it.listId == listId }.sortedBy { it.position }.mapIndexed { i, row -> row.copy(position = i) }
        return rest + numbered
    }

    private fun readItem(row: ItemRow): ListItem = readItem(row, tasks.tasks)

    private fun readItem(row: ItemRow, all: List<Task>): ListItem {
        val task = row.linkedTaskId?.let { taskId -> all.firstOrNull { it.id == taskId } }
        return ListItem(
            id = row.id,
            title = row.title,
            position = row.position,
            checkedAt = if (task == null) row.checkedAt else null,
            link = task?.let { LinkedTask(it.id, it.weekStart, it.completedAt) },
        )
    }

    private fun detail(s: State, all: List<Task>, id: ListId): ListDetail? {
        val list = s.lists.firstOrNull { it.list.id == id } ?: return null
        val items = s.items.filter { it.listId == id }.sortedBy { it.position }.map { readItem(it, all) }
        return ListDetail(list.list, items, s.trips.firstOrNull { it.listId == id }?.let { tripOf(it, s) })
    }

    private fun tripOf(row: TripRow, s: State): Trip = Trip(
        id = row.id,
        phase = row.phase,
        items = s.tripItems.filter { it.tripId == row.id }.sortedBy { it.position }.map {
            TripItem(it.id, it.sourceItemId, it.title, it.skipped, it.boughtAt)
        },
    )

    private fun tripById(id: TripId): Trip = tripOf(checkNotNull(state.value.trips.firstOrNull { it.id == id }), state.value)

    private companion object {
        /** A week after every week a test uses, to read every unfinished week-assigned task. */
        val FarFuture: WeekStart = WeekStart.containing(LocalDate.parse("2999-01-04"))
    }
}
