package app.dayflow.testing

import app.dayflow.data.ListOperations
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.CategoryUnknown
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ImportCandidateOrder
import app.dayflow.lists.ImportResult
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemList
import app.dayflow.lists.ItemNeedsSubtaskChoice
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
import app.dayflow.lists.TemplateItem
import app.dayflow.lists.validateListText
import app.dayflow.task.CategoryId
import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.MergeOutcome
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.mergeText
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
 * outcomes, including the duplicate-scheduling guard, import classification and the preconditions that throw [IllegalArgumentException] before any write. `ListOperationsParityTest` runs the same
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

    private data class State(
        val lists: List<ListRow> = emptyList(),
        val items: List<ItemRow> = emptyList(),
    )

    private val state = MutableStateFlow(State())
    private var nextId = 0

    /** Names of the operations called, in call order, as the interface method names (for example "scheduleItem"). */
    val calls = mutableListOf<String>()

    /** (item, checked, choice) passed to [setItemChecked], in call order, recorded before its gate and failures. */
    val checkChoices = mutableListOf<Triple<ListItemId, Boolean, OpenSubtaskChoice?>>()

    /** (item, category, week) passed to [scheduleItem], in call order. */
    val scheduleRequests = mutableListOf<Triple<ListItemId, CategoryId, WeekStart>>()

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

    override suspend fun renameList(id: ListId, name: String, edit: EditContext<String>?): ListResult = write("renameList") {
        val valid = when (val checked = validateListText(name)) {
            is ListTextValidationResult.Invalid -> return@write ListTextRejected(checked.error)
            is ListTextValidationResult.Valid -> checked.text
        }
        val row = state.value.lists.firstOrNull { it.list.id == id } ?: return@write ListNotFound(id)
        val text = when (val merge = edit?.let { mergeText(EditUnit.NAME, it, valid, row.list.name) }) {
            null -> valid
            is MergeOutcome.Merged -> merge.value
            is MergeOutcome.Conflicts -> return@write ListEditConflicts(merge.units)
        }
        if (row.list.name == text) return@write ListUnchanged(row.list)
        val renamed = row.list.copy(name = text, updatedAt = clock.now())
        update { it.copy(lists = it.lists.map { r -> if (r.list.id == id) ListRow(renamed) else r }) }
        ListUpdated(renamed)
    }

    override suspend fun deleteList(id: ListId): ListResult = write("deleteList") {
        if (state.value.lists.none { it.list.id == id }) return@write ListNotFound(id)
        update { s -> s.copy(lists = s.lists.filterNot { it.list.id == id }, items = s.items.filterNot { it.listId == id }) }
        ListDeleted(id)
    }

    // Items

    override suspend fun addItem(listId: ListId, title: String): ItemResult = write("addItem") { addItemNow(listId, title) }

    override suspend fun editItem(id: ListItemId, title: String, edit: EditContext<String>?): ItemResult = write("editItem") {
        val item = state.value.items.firstOrNull { it.id == id }
        val valid = when (val checked = validateListText(title)) {
            is ListTextValidationResult.Invalid -> return@write ListTextRejected(checked.error)
            is ListTextValidationResult.Valid -> checked.text
        }
        if (item == null) return@write ItemNotFound(id)
        val text = when (val merge = edit?.let { mergeText(EditUnit.TITLE, it, valid, item.title) }) {
            null -> valid
            is MergeOutcome.Merged -> merge.value
            is MergeOutcome.Conflicts -> return@write ListEditConflicts(merge.units)
        }
        if (item.title == text) return@write ItemUnchanged(readItem(item))
        replaceItem(item.copy(title = text))
        ItemUpdated(readItem(item.copy(title = text)))
    }

    override suspend fun deleteItem(id: ListItemId): ItemResult = write("deleteItem") {
        val item = state.value.items.firstOrNull { it.id == id } ?: return@write ItemNotFound(id)
        update { s -> s.copy(items = renumber(s.items.filterNot { it.id == id }, item.listId)) }
        ItemDeleted(id)
    }

    override suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult = write("moveItem") {
        val item = state.value.items.firstOrNull { it.id == id }
        if (item != null) {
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

    override suspend fun setItemChecked(
        id: ListItemId,
        checked: Boolean,
        choice: OpenSubtaskChoice?,
    ): ItemResult {
        checkChoices += Triple(id, checked, choice)
        return checkItem(id, checked, choice)
    }

    private suspend fun checkItem(
        id: ListItemId,
        checked: Boolean,
        choice: OpenSubtaskChoice?,
    ): ItemResult = write("setItemChecked") {
        val item = state.value.items.firstOrNull { it.id == id } ?: return@write ItemNotFound(id)
        require(kindOf(item.listId) == ListKind.LIST) { "Only a List supports check-off" }
        val task = item.linkedTaskId?.let { taskId -> tasks.tasks.firstOrNull { it.id == taskId } }
        if (task != null) {
            // The shared completion path (plan 003 section 13): the task fake plans the checklist ticks (U-1), not the planner
            // call. D-91: with open subtasks and no choice it writes nothing and asks.
            val result: TaskChangeResult = if (checked) tasks.completeLinked(task.id, choice) else tasks.reopenLinked(task.id)
            return@write when (result) {
                is TaskUpdated -> ItemUpdated(readItem(item))
                is TaskUnchanged -> ItemUnchanged(readItem(item))
                is TaskNeedsSubtaskChoice -> ItemNeedsSubtaskChoice(readItem(item), task.id, result.open, result.total)
                is TaskNotFound -> error("Task ${task.id} vanished")
            }
        }
        // Unlinked, or linked to a task that no longer exists: the item's own check-off, and the stale link is cleared.
        if (readItem(item).isChecked == checked) return@write ItemUnchanged(readItem(item))
        val changed = item.copy(checkedAt = if (checked) clock.now() else null, linkedTaskId = null)
        replaceItem(changed)
        ItemUpdated(readItem(changed))
    }

    override suspend fun scheduleItem(id: ListItemId, category: CategoryId, week: WeekStart): ScheduleResult {
        scheduleRequests += Triple(id, category, week)
        return write("scheduleItem") {
            val item = state.value.items.firstOrNull { it.id == id } ?: return@write ItemNotFound(id)
            require(kindOf(item.listId) == ListKind.LIST) { "Only a List can schedule an item" }
            val existing = item.linkedTaskId?.let { taskId -> tasks.tasks.firstOrNull { it.id == taskId } }
            if (existing != null) return@write AlreadyScheduled(readItem(item), existing)
            // As the repository: a category not in the catalog creates nothing and links nothing.
            if (tasks.categories().none { it.id == category }) return@write CategoryUnknown(id, category)
            val created = tasks.createTask(TaskDraft(item.title, category, null, week), clock.today(), TaskId.random())
            val task = checkNotNull((created as? TaskCreated)?.task) { "Scheduling created no task: $created" }
            val linked = item.copy(linkedTaskId = task.id, checkedAt = null)
            replaceItem(linked)
            ItemScheduled(readItem(linked), task)
        }
    }

    override suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult {
        importRequests += listId to taskIds
        return write("addFromTasks") {
            if (state.value.lists.none { it.list.id == listId }) return@write ListNotFound(listId)
            val stored = tasks.tasks.associateBy { it.id }
            val found = taskIds.mapNotNull { stored[it] }.sortedWith(ImportCandidateOrder)
            val onList = state.value.items.filter { it.listId == listId }.map { it.title }.toSet()
            val seen = mutableSetOf<String>()
            val titles = found.map { it.title.trim() }
            val alreadyOnList = titles.count { it in onList }
            val fresh = titles.filter { it !in onList && seen.add(it) }
            val repeated = titles.size - alreadyOnList - fresh.size
            val added = fresh.map { appendItem(listId, it) }
            ItemsImported(added.map(::readItem), alreadyOnList, repeated, taskIds - found.map { it.id }.toSet())
        }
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
        publishTemplates()
    }

    /** Mirrors the repository: every Checklist-kind list, oldest first, is a template for the task editor. */
    private fun publishTemplates() {
        val s = state.value
        tasks.publishTemplates(
            s.lists.filter { it.list.kind == ListKind.CHECKLIST }
                .sortedWith(compareBy({ it.list.createdAt }, { it.list.id.value }))
                .map { row ->
                    ChecklistTemplate(
                        listId = row.list.id,
                        name = row.list.name,
                        items = s.items.filter { it.listId == row.list.id }.sortedBy { it.position }
                            .map { TemplateItem(it.id, it.title) },
                    )
                },
        )
    }

    private fun newId(prefix: String): String = "$prefix-${(++nextId).toString().padStart(4, '0')}"

    private fun kindOf(listId: ListId): ListKind? = state.value.lists.firstOrNull { it.list.id == listId }?.list?.kind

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
        return ListDetail(list.list, items)
    }

    private companion object {
        /** A week after every week a test uses, to read every unfinished week-assigned task. */
        val FarFuture: WeekStart = WeekStart.containing(LocalDate.parse("2999-01-04"))
    }
}
