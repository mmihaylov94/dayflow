package app.dayflow.testing

import app.dayflow.goals.GoalId
import app.dayflow.data.TaskOperations
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemResult
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistProgress
import app.dayflow.task.ConversionAlreadySaved
import app.dayflow.task.ConversionSource
import app.dayflow.task.ConvertSubtaskResult
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeleteChecklistItemResult
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditContext
import app.dayflow.task.MergeOutcome
import app.dayflow.task.MergeRule
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskEditConflicts
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.keepsOwnScheduleAndRepeat
import app.dayflow.task.mergeTaskEdit
import app.dayflow.task.mergedScope
import app.dayflow.task.openSubtaskCount
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.MoveTasksResult
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskCompletedOrder
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskDueOrder
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.task.checklistStructure
import app.dayflow.task.contains
import app.dayflow.task.deadlineFitsWeek
import app.dayflow.task.draftReminderFitsTemplate
import app.dayflow.task.planCompletion
import app.dayflow.task.planReopen
import app.dayflow.task.planTick
import app.dayflow.task.reminderFitsSeriesBase
import app.dayflow.task.reminderMinute
import app.dayflow.task.reminderTemplateFor
import app.dayflow.task.repeatEndUntil
import app.dayflow.task.ruleConflicts
import app.dayflow.task.seriesStart
import app.dayflow.task.splitPlacement
import app.dayflow.task.splitReminder
import app.dayflow.task.splitsRecurringSeries
import app.dayflow.task.startReminder
import app.dayflow.task.shiftedReminder
import app.dayflow.task.takesReminderTemplateFromDraft
import app.dayflow.task.taskBaseline
import app.dayflow.task.validateTaskDraft
import app.dayflow.task.validateTaskInput
import app.dayflow.task.categoryPositions
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.taskReviewOrder
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus

/**
 * In-memory [TaskOperations] that honours the interface contract and mirrors [app.dayflow.data.TaskRepository]'s
 * outcomes. Tests can stall calls with gates, make them throw, script a rejection and inspect what was called.
 *
 * Recurrence is row-level only (F-10): a repeat puts the row in a synthetic series, "This and following" moves the row
 * to a new series or stops its series, [prepareOccurrences] generates nothing and [deleteTask] removes only the target
 * row. The row is placed as the repository places it (plan revision 003 sections A and B: [seriesStart] with the call's
 * `today` for a Daily or Choose-days create, add or restart, the split rule otherwise), moving its week, deadline and
 * reminder forward whole weeks when the rule does. Series reminder templates are not stored, but their window
 * precondition is checked, an undated one against the row's occurrence date. Series-wide effects are proved by the
 * repository tests.
 *
 * Plan 003 behaviour shared with the repository (parity-tested): the write boundary applies [validateTaskDraft] and
 * [moveTasks] applies the week rule with [shiftedReminder]; a checklist task keeps its items here, ticks and drafts go
 * through the pure planners ([planCompletion], [planTick], [planReopen]) and a save never writes a tick. Series
 * templates for checklists are not modelled (see above). A reopen leaves [Task.reopenedAt] unchanged here, as before.
 */
class FakeTaskOperations(private val clock: Clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))) : TaskOperations {
    private val store = MutableStateFlow<List<Task>>(emptyList())

    /** Items of every checklist task, keyed by task. A checklist task always has an entry, possibly empty. */
    private val checklists = MutableStateFlow<Map<TaskId, List<ChecklistItem>>>(emptyMap())

    /** What [observeChecklistTemplates] emits. [FakeListOperations] keeps it in step with its Checklist lists. */
    private val templates = MutableStateFlow<List<ChecklistTemplate>>(emptyList())

    /** What [observeWeek] collections see: [store], except while [holdEmissions] withholds changes. */
    private val published = MutableStateFlow<List<Task>>(emptyList())
    private var nextSeriesId = 0

    /** Every stored task, in insertion order. */
    val tasks: List<Task> get() = store.value

    /**
     * The category catalog this fake checks and orders by, as the repository reads the `categories` table: a create,
     * edit or convert naming an id not in it is rejected with [TaskInputError.CategoryUnknown], and [observeWeek] and
     * [observeUnfinishedBefore] order by its positions (unknown ids last). [TestCategories.all] by default;
     * [FakeCategoryOperations] points it at its own catalog when given this fake.
     */
    var categories: () -> List<Category> = { TestCategories.all }

    /**
     * Moves every task in category [from] to [to], as [FakeCategoryOperations.deleteCategory] does through the
     * repository's reassignment. Emits like any write.
     */
    fun reassignCategory(from: CategoryId, to: CategoryId) {
        write(store.value.map { if (it.categoryId == from) it.copy(categoryId = to) else it })
    }

    /** The unknown-category rejection of [categoryId] against [categories], or null when it is in the catalog. */
    private fun unknownCategory(categoryId: CategoryId?): TaskInputRejected? =
        if (categoryId == null || categories().any { it.id == categoryId }) {
            null
        } else {
            TaskInputRejected(listOf(TaskInputError.CategoryUnknown(categoryId)))
        }

    /**
     * While true, writes still change [tasks] and what the calls return, but running [observeWeek] collections keep
     * seeing the list from before. Setting it back to false emits the current list. Off by default.
     */
    var holdEmissions = false
        set(value) {
            field = value
            if (!value) published.value = store.value
        }

    /** Weeks passed to [observeWeek] collections, in subscription order. */
    val observedWeeks = mutableListOf<WeekStart>()

    /** Collections of [observeWeek] that are currently running. */
    var activeObservers = 0
        private set

    /** When set, every new [observeWeek] collection fails with it. */
    var failObserve: Throwable? = null

    /** Dates passed to [observeUnfinishedDueThrough] collections, in subscription order. */
    val observedDueDates = mutableListOf<LocalDate>()

    /** When set, every new [observeUnfinishedDueThrough] collection fails with it. */
    var failObserveDue: Throwable? = null

    private val weekGates = mutableMapOf<WeekStart, CompletableDeferred<Unit>>()

    var createCalls = 0
        private set
    var editCalls = 0
        private set
    var completeCalls = 0
        private set
    var reopenCalls = 0
        private set
    var deleteCalls = 0
        private set
    var moveCalls = 0
        private set

    /** The choices passed to [completeTask], in call order. */
    val completeChoices = mutableListOf<OpenSubtaskChoice?>()

    /** Calls of [convertSubtaskToTask], and its (source, id) requests in call order. */
    var convertCalls = 0
        private set
    val convertRequests = mutableListOf<Pair<ConversionSource, TaskId>>()

    /** (source, new id) passed to [cloneChecklistItem], in call order. */
    val cloneItemRequests = mutableListOf<Pair<ChecklistItemId, ChecklistItemId>>()

    /** Ids passed to [deleteChecklistItem], in call order. */
    val deleteItemRequests = mutableListOf<ChecklistItemId>()

    /** Deleted subtasks passed to [restoreChecklistItem], in call order. */
    val restoreRequests = mutableListOf<DeletedSubtask>()

    /** When set, [cloneChecklistItem], [deleteChecklistItem] and [restoreChecklistItem] wait for it first. */
    var subtaskActionGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by the subtask actions after their gate and before any read or write. */
    val subtaskActionFailures = ArrayDeque<Throwable>()

    /** (ids, week) passed to [moveTasks], in call order. */
    val moveRequests = mutableListOf<Pair<Set<TaskId>, WeekStart?>>()

    /** The deadline choices passed to [moveTasks], in call order. */
    val moveDeadlineRequests = mutableListOf<Map<TaskId, DeadlineChoice>>()

    /** Calls and (id, checked) requests of [setChecklistItemChecked], in call order. */
    var tickCalls = 0
        private set
    val tickRequests = mutableListOf<Pair<ChecklistItemId, Boolean>>()

    /** When set, [setChecklistItemChecked] waits for it before doing anything else. */
    var tickGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by [setChecklistItemChecked] after its gate and before any read or write. */
    val tickFailures = ArrayDeque<Throwable>()

    /** When set, each collection of [observeTaskChecklist] waits for it before emitting, so the checklist stays loading. */
    var checklistLoadGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per collection, by [observeTaskChecklist] before it emits: the checklist fails to load. */
    val checklistLoadFailures = ArrayDeque<Throwable>()

    /** When set, [moveTasks] waits for it before doing anything else. */
    var moveGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by [moveTasks] after its gate and before any read or write. */
    val moveFailures = ArrayDeque<Throwable>()

    /** Ids passed to [deleteTask], in call order. */
    val deletedIds = mutableListOf<TaskId>()

    /** Drafts passed to [createTask] and [editTask], in call order. */
    val savedDrafts = mutableListOf<TaskDraft>()

    /** Scopes passed to [editTask], in call order. */
    val editScopes = mutableListOf<ChangeScope>()

    /** The `today` passed to [createTask] and [editTask], in call order. */
    val saveTodays = mutableListOf<LocalDate>()

    /** The ids passed to [createTask], in call order. */
    val createIds = mutableListOf<TaskId>()

    /** Scopes passed to [deleteTask], in call order. */
    val deleteScopes = mutableListOf<ChangeScope>()

    /** (today, through) passed to [prepareOccurrences], in call order. */
    val preparedRequests = mutableListOf<Pair<LocalDate, LocalDate>>()

    /** When set, [prepareOccurrences] waits for it before doing anything else. */
    var prepareGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by [prepareOccurrences]. */
    val prepareFailures = ArrayDeque<Throwable>()

    /** When set, [createTask] and [editTask] wait for it before doing anything else. */
    var saveGate: CompletableDeferred<Unit>? = null

    /** When set, [completeTask] and [reopenTask] wait for it before doing anything else. */
    var changeGate: CompletableDeferred<Unit>? = null

    /** When set, [deleteTask] waits for it before doing anything else. */
    var deleteGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by [deleteTask]. */
    val deleteFailures = ArrayDeque<Throwable>()

    /** Thrown, one per call, by [createTask] and [editTask]. */
    val saveFailures = ArrayDeque<Throwable>()

    /** Thrown, one per call, by [completeTask] and [reopenTask]. */
    val changeFailures = ArrayDeque<Throwable>()

    /** Returned, one per call, by [createTask] and [editTask] instead of validating. */
    val scriptedRejections = ArrayDeque<TaskInputRejected>()

    fun seed(vararg tasks: Task) {
        write(store.value + tasks)
    }

    /**
     * Every stored task as observers see it (V2 section 4: the goal fakes read links and candidates from here). Unlike
     * the repository, the fake never checks that a draft's goal exists: it stores [TaskDraft.goalId] as given.
     */
    fun observeAll(): Flow<List<Task>> = published

    /** Sets [id]'s goal link to [goalId] (null unlinks); returns the task as stored, or null when it is missing. */
    fun setGoalLink(id: TaskId, goalId: GoalId?): Task? {
        val task = find(id) ?: return null
        if (task.goalId == goalId) return task
        return replace(task.copy(goalId = goalId, updatedAt = clock.now()))
    }

    /** Clears every link to [goalId] without touching the tasks otherwise (a goal deletion). */
    fun clearGoalLinks(goalId: GoalId) {
        write(store.value.map { if (it.goalId == goalId) it.copy(goalId = null) else it })
    }

    /** Seeds [task] as a checklist task with [items] (positions are renumbered in the order given). */
    fun seedChecklistTask(task: Task, items: List<ChecklistItem>) {
        checklists.value = checklists.value + (task.id to items.mapIndexed { index, item -> item.copy(position = index) })
        seed(task.copy(contentMode = TaskContentMode.CHECKLIST))
    }

    /** The checklist items of [id] in position order; empty for a notes task or a missing one. */
    /**
     * Every published task (as [observeWeek] sees them, so [holdEmissions] applies) with its subtask titles in position
     * order; [FakeTaskSearch] matches against it.
     */
    fun observeAllWithSubtaskTitles(): Flow<List<Pair<Task, List<String>>>> =
        combine(published, checklists) { all, items ->
            all.map { task -> task to items[task.id].orEmpty().sortedBy { it.position }.map { it.title } }
        }.distinctUntilChanged()

    fun checklistOf(id: TaskId): List<ChecklistItem> =checklists.value[id].orEmpty().sortedBy { it.position }

    /** Replaces the templates [observeChecklistTemplates] emits. */
    fun setTemplates(value: List<ChecklistTemplate>) {
        templates.value = value
    }

    /** Makes new collections of [week] wait before their first emission until the returned gate completes. */
    fun gateWeek(week: WeekStart): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { weekGates[week] = it }

    override fun observeWeek(weekStart: WeekStart): Flow<List<Task>> = flow {
        observedWeeks += weekStart
        activeObservers++
        try {
            failObserve?.let { throw it }
            weekGates[weekStart]?.await()
            emitAll(
                published.map { all -> all.filter { it.weekStart == weekStart }.sortedWith(taskDisplayOrder(categories().categoryPositions())) }
                    .distinctUntilChanged(),
            )
        } finally {
            activeObservers--
        }
    }

    override fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>> = flow {
        observedDueDates += date
        failObserveDue?.let { throw it }
        emitAll(
            published.map { all ->
                all.filter { task -> !task.isCompleted && task.dueDate.let { it != null && it <= date } }
                    .sortedWith(TaskDueOrder)
            }.distinctUntilChanged(),
        )
    }

    override fun observeInbox(): Flow<List<Task>> =
        published.map { all -> all.filter { it.weekStart == null }.sortedWith(TaskInboxOrder) }.distinctUntilChanged()

    override fun observeUnfinishedBefore(week: WeekStart): Flow<List<Task>> =
        published.map { all ->
            all.filter { task -> !task.isCompleted && task.weekStart.let { it != null && it < week } }
                .sortedWith(taskReviewOrder(categories().categoryPositions()))
        }.distinctUntilChanged()

    override fun observeCompleted(): Flow<List<Task>> =
        published.map { all -> all.filter { it.isCompleted }.sortedWith(TaskCompletedOrder) }.distinctUntilChanged()

    /** When set, [getTask] waits for it before reading. */
    var getTaskGate: CompletableDeferred<Unit>? = null

    override suspend fun getTask(id: TaskId): Task? {
        getTaskGate?.await()
        return find(id)
    }

    override suspend fun moveTasks(
        ids: Set<TaskId>,
        week: WeekStart?,
        deadlines: Map<TaskId, DeadlineChoice>,
    ): MoveTasksResult {
        moveCalls++
        moveRequests += ids to week
        moveDeadlineRequests += deadlines
        moveGate?.await()
        moveFailures.removeFirstOrNull()?.let { throw it }
        val found = ids.sortedBy { it.value }.mapNotNull(::find)
        if (week == null) found.forEach(::requireMayLeaveWeek)
        val missing = ids - found.mapTo(mutableSetOf()) { it.id }
        // Plan 003 section 9: a task whose week changes needs a deadline inside the destination week. A move to the Inbox
        // never conflicts. A choice is valid when it is SetTo a date inside the week, or Clear for a task outside a series.
        // As the repository applies it, a choice applies to every moving row, not only one that needs it: SetTo must name
        // a date in the week, Clear is not allowed for a series row, and a row without a choice must already fit.
        val choices = if (week == null) emptyMap() else deadlines
        val toMove = found.filter { it.weekStart != week }
        val unresolved = if (week == null) {
            emptyList()
        } else {
            toMove.filter { task ->
                when (val choice = choices[task.id]) {
                    null -> !deadlineFitsWeek(week, task.dueDate)
                    is DeadlineChoice.SetTo -> !week.contains(choice.date)
                    DeadlineChoice.Clear -> task.occurrence != null
                }
            }
        }
        if (unresolved.isNotEmpty()) return DeadlineConflicts(unresolved, missing)
        val now = clock.now()
        val moved = found.map { task ->
            if (task.weekStart == week) return@map task
            val moveTo = task.copy(weekStart = week, updatedAt = now)
            when (val choice = choices[task.id]) {
                is DeadlineChoice.SetTo ->
                    moveTo.copy(dueDate = choice.date, reminderAt = shiftedReminder(task.reminderAt, task.dueDate, choice.date))
                // V2 B3: clearing the planned day clears its time; SetTo keeps it.
                DeadlineChoice.Clear -> moveTo.copy(dueDate = null, plannedTime = null)
                null -> moveTo
            }
        }
        if (moved != found) write(store.value.map { task -> moved.firstOrNull { it.id == task.id } ?: task })
        return TasksMoved(moved.map { find(it.id) ?: it }, missing)
    }

    override fun observeTaskChecklist(id: TaskId): Flow<TaskChecklist?> = flow {
        checklistLoadGate?.await()
        checklistLoadFailures.removeFirstOrNull()?.let { throw it }
        emitAll(
            combine(published, checklists) { all, items ->
                all.firstOrNull { it.id == id }?.let { TaskChecklist(id, items[id].orEmpty().sortedBy { item -> item.position }) }
            }.distinctUntilChanged(),
        )
    }

    override fun observeChecklistTemplates(): Flow<List<ChecklistTemplate>> = templates

    override suspend fun setChecklistItemChecked(id: ChecklistItemId, checked: Boolean): ChecklistItemResult {
        tickCalls++
        tickRequests += id to checked
        tickGate?.await()
        tickFailures.removeFirstOrNull()?.let { throw it }
        val (taskId, items) = checklists.value.entries.firstOrNull { (_, list) -> list.any { it.id == id } }
            ?: return ChecklistItemNotFound(id)
        val task = checkNotNull(find(taskId)) { "Checklist of missing task $taskId" }
        val plan = planTick(items, id, checked, clock.now())
        // As the repository does: on a task that is already completed the item is not flagged as ticked by completion.
        val completes = plan.completes && !task.isCompleted
        val after = if (plan.completes && !completes) {
            plan.items.map { if (it.id == id) it.copy(checkedByCompletion = false) else it }
        } else {
            plan.items
        }
        if (after == items) return ChecklistItemUnchanged(task, items.first { it.id == id })
        setItems(taskId, after)
        var result = task
        if (completes) result = replace(task.copy(completedAt = clock.now(), updatedAt = clock.now()))
        if (plan.reopens && task.isCompleted) result = replace(task.copy(completedAt = null, updatedAt = clock.now()))
        if (result == task) result = replace(task) // progress changed
        return ChecklistItemUpdated(result, after.first { it.id == id })
    }

    /**
     * Completes [id] for a linked List item ([FakeListOperations]) exactly as [completeTask] does with [choice], but
     * without counting as a planner call, without the planner's gate and without its queued failures.
     */
    internal fun completeLinked(id: TaskId, choice: OpenSubtaskChoice?): TaskChangeResult = completeNow(id, choice)

    /** Reopens [id] for a linked List item ([FakeListOperations]); see [completeLinked]. */
    internal fun reopenLinked(id: TaskId): TaskChangeResult = applyChange(id, ::reopened)

    /** Replaces the templates [observeChecklistTemplates] emits; used by [FakeListOperations]. */
    internal fun publishTemplates(value: List<ChecklistTemplate>) = setTemplates(value)

    private fun completed(stored: Task, choice: OpenSubtaskChoice): Task? {
        if (stored.isCompleted) return null
        setItems(stored.id, planCompletion(checklists.value[stored.id].orEmpty(), clock.now(), choice))
        return stored.copy(completedAt = clock.now(), updatedAt = clock.now())
    }

    /** [items] with positions 0..n-1 in the order given. */
    private fun renumbered(items: List<ChecklistItem>): List<ChecklistItem> =
        items.mapIndexed { index, item -> item.copy(position = index) }

    /** The task whose checklist holds item [id], with its items in position order; null when no task has it. */
    private fun ownerOf(id: ChecklistItemId): Pair<TaskId, List<ChecklistItem>>? =
        checklists.value.entries.firstOrNull { (_, list) -> list.any { it.id == id } }
            ?.let { (taskId, list) -> taskId to list.sortedBy { it.position } }

    /** Records a subtask action, then honours [subtaskActionGate] and [subtaskActionFailures]. */
    private suspend fun beginSubtaskAction() {
        subtaskActionGate?.await()
        subtaskActionFailures.removeFirstOrNull()?.let { throw it }
    }

    override suspend fun cloneChecklistItem(id: ChecklistItemId, newId: ChecklistItemId): ChecklistItemResult {
        cloneItemRequests += id to newId
        beginSubtaskAction()
        ownerOf(newId)?.let { (taskId, items) ->
            return ChecklistItemUnchanged(checkNotNull(find(taskId)), items.first { it.id == newId })
        }
        val (taskId, items) = ownerOf(id) ?: return ChecklistItemNotFound(id)
        val index = items.indexOfFirst { it.id == id } + 1
        val copy = items[index - 1].copy(
            id = newId,
            checkedAt = null,
            checkedByCompletion = false,
            sourceListId = null,
            sourceItemId = null,
        )
        val after = renumbered(items.subList(0, index) + copy + items.subList(index, items.size))
        setItems(taskId, after)
        val task = replace(checkNotNull(find(taskId)))
        return ChecklistItemUpdated(task, after.first { it.id == newId })
    }

    override suspend fun deleteChecklistItem(id: ChecklistItemId): DeleteChecklistItemResult {
        deleteItemRequests += id
        beginSubtaskAction()
        val (taskId, items) = ownerOf(id) ?: return ChecklistItemNotFound(id)
        val task = checkNotNull(find(taskId))
        val item = items.first { it.id == id }
        setItems(taskId, renumbered(items.filterNot { it.id == id }))
        return ChecklistItemDeleted(replace(task), DeletedSubtask(taskId, item, task.completedAt))
    }

    override suspend fun restoreChecklistItem(deleted: DeletedSubtask): ChecklistItemResult {
        restoreRequests += deleted
        beginSubtaskAction()
        val item = deleted.item
        ownerOf(item.id)?.let { (taskId, items) ->
            return ChecklistItemUnchanged(checkNotNull(find(taskId)), items.first { it.id == item.id })
        }
        val task = find(deleted.taskId) ?: return ChecklistItemNotFound(item.id)
        val items = checklistOf(task.id)
        val index = item.position.coerceIn(0, items.size)
        // M3: the flag comes back only while the task is completed with the very completion the delete saw.
        val flagged = item.checkedByCompletion && task.completedAt != null && task.completedAt == deleted.parentCompletedAt
        val restored = item.copy(checkedByCompletion = flagged)
        val after = renumbered(items.subList(0, index) + restored + items.subList(index, items.size))
        checklists.value = checklists.value + (task.id to after)
        return ChecklistItemUpdated(replace(task), after.first { it.id == item.id })
    }

    private fun reopened(stored: Task): Task? {
        if (!stored.isCompleted) return null
        setItems(stored.id, planReopen(checklists.value[stored.id].orEmpty()))
        return stored.copy(completedAt = null, updatedAt = clock.now())
    }

    private fun setItems(taskId: TaskId, items: List<ChecklistItem>) {
        if (taskId !in checklists.value) return
        checklists.value = checklists.value + (taskId to items)
    }

    override suspend fun prepareOccurrences(today: LocalDate, through: LocalDate) {
        preparedRequests += today to through
        prepareGate?.await()
        prepareFailures.removeFirstOrNull()?.let { throw it }
    }

    override suspend fun createTask(draft: TaskDraft, today: LocalDate, id: TaskId): CreateTaskResult {
        createCalls++
        savedDrafts += draft
        saveTodays += today
        createIds += id
        val placement = createPreconditions(draft, today)
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        scriptedRejections.removeFirstOrNull()?.let { return it }
        return createValidated(draft, placement, id)
    }

    /**
     * As the repository's conversion (m7): [createTask]'s preconditions, then [saveGate] and [saveFailures]; an [id] that
     * already exists returns [ConversionAlreadySaved] before anything else; then [scriptedRejections] and validation; then
     * the task is created and the source item removed from its parent's checklist only while it is still there, in one
     * step. Never changes the parent's completion.
     */
    override suspend fun convertSubtaskToTask(
        source: ConversionSource,
        draft: TaskDraft,
        today: LocalDate,
        id: TaskId,
    ): ConvertSubtaskResult {
        convertCalls++
        convertRequests += source to id
        savedDrafts += draft
        saveTodays += today
        val placement = createPreconditions(draft, today)
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        find(id)?.let { return ConversionAlreadySaved(it) }
        scriptedRejections.removeFirstOrNull()?.let { return it }
        when (val created = createValidated(draft, placement, id)) {
            is TaskInputRejected -> return created
            is TaskCreated -> Unit
        }
        val parentItems = checklists.value[source.parentTaskId]
        val removes = parentItems?.any { it.id == source.itemId } == true
        if (removes) {
            setItems(source.parentTaskId, renumbered(parentItems.orEmpty().filterNot { it.id == source.itemId }))
            find(source.parentTaskId)?.let(::replace)
        }
        return SubtaskConverted(checkNotNull(find(id)), sourceRemoved = removes)
    }

    /** The preconditions [createTask] checks before its gate, and the row's placement in a new series (null: none). */
    private fun createPreconditions(draft: TaskDraft, today: LocalDate): Placement? {
        requireRepeatHasWeek(draft)
        requireV2Preconditions(draft)
        requireTemplateInWindow(null, draft, ChangeScope.THIS_OCCURRENCE)
        val placement = draft.repeat?.let { startPlacement(it, draft, today, current = null, storedReminder = null) }
        if (placement != null) requireTemplateInWindowOf(placement)
        return placement
    }

    /** Validates [draft] and stores it as task [id] at [placement]: [TaskCreated], or [TaskInputRejected]. */
    private fun createValidated(draft: TaskDraft, placement: Placement?, id: TaskId): CreateTaskResult {
        val placed = if (placement == null) draft else draft.shiftedByWeeks(placement.weekShift, placement.reminderAt)
        // Notes are validated only in Notes mode (U-2); the repository does the same.
        val result = validateTaskInput(draft.title, draft.categoryId, notesToValidate(draft))
        rejection((result as? TaskInputValidationResult.Invalid)?.errors.orEmpty(), draft, null, placement?.date)
            ?.let { return it }
        val input = result as TaskInputValidationResult.Valid
        unknownCategory(input.categoryId)?.let { return it }
        // As the repository's primary key: an id that already exists fails as a storage error and stores nothing.
        check(find(id) == null) { "Task $id already exists" }
        val isChecklist = draft.contentMode == TaskContentMode.CHECKLIST
        val now = clock.now()
        val task = Task(
            id = id,
            title = input.title,
            categoryId = input.categoryId,
            notes = if (isChecklist) null else input.notes,
            weekStart = placed.weekStart,
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            dueDate = placed.dueDate,
            occurrence = draft.repeat?.let { schedule -> newOccurrence(placement!!.date, schedule, draft.repeatEnd) },
            reminderAt = placed.reminderAt?.let(::reminderMinute),
            contentMode = draft.contentMode,
            priority = draft.priority,
            plannedTime = draft.plannedTime?.let(::minuteOf),
            goalId = draft.goalId,
        )
        // Atomic like the repository: a reused item id fails before anything is stored.
        val items = if (isChecklist) itemsFor(task.id, draft.checklist, emptyList()) else null
        if (items != null) checklists.value = checklists.value + (task.id to items)
        write(store.value + task)
        return TaskCreated(find(task.id)!!)
    }

    private fun notesToValidate(draft: TaskDraft): String? = if (draft.contentMode == TaskContentMode.CHECKLIST) null else draft.notes

    /**
     * The input, week-rule and V2 repeat-end errors of [draft], sorted by field. [validateTaskDraft] reports an "After"
     * count outside 1..999 ([TaskInputError.RepeatCountOutOfRange]) once, as in the repository. [first] is the first slot
     * of the piece the save would start (null when it starts none): an "On date" end before it is
     * [TaskInputError.RepeatEndBeforeFirst], which needs that slot, so it is checked here.
     */
    private fun rejection(
        inputErrors: List<TaskInputError>,
        draft: TaskDraft,
        stored: Task?,
        first: LocalDate? = null,
    ): TaskInputRejected? {
        val end = draft.repeatEnd
        val endErrors = buildList {
            if (first != null && end is RepeatEnd.OnDate && end.date < first) add(TaskInputError.RepeatEndBeforeFirst(first))
        }
        val errors = (inputErrors + validateTaskDraft(draft, stored) + endErrors).sortedBy { it.field.ordinal }
        return errors.takeIf { it.isNotEmpty() }?.let(::TaskInputRejected)
    }

    /**
     * The items a save stores for [taskId]: new ids are inserted unchecked, existing ids keep their tick and flag and
     * take only the new title and position. Throws, writing nothing, when an id repeats in the draft or belongs to
     * another task (the repository's ABORT on a reused id).
     */
    private fun itemsFor(
        taskId: TaskId,
        draft: List<ChecklistDraftItem>,
        current: List<ChecklistItem>,
    ): List<ChecklistItem> {
        check(draft.map { it.id }.toSet().size == draft.size) { "Duplicate checklist item id in the draft" }
        val others = checklists.value.filterKeys { it != taskId }.values.flatten().map { it.id }.toSet()
        check(draft.none { it.id in others }) { "Checklist item id already belongs to another task" }
        val byId = current.associateBy { it.id }
        return draft.mapIndexed { index, item ->
            val existing = byId[item.id]
            existing?.copy(title = item.title.trim(), position = index)
                ?: ChecklistItem(item.id, item.title.trim(), index, null, false, item.sourceListId, item.sourceItemId)
        }
    }

    /** The merge of the repository's `editTask` with its rule checks, over [editNow]. */
    override suspend fun editTask(
        id: TaskId,
        draft: TaskDraft,
        scope: ChangeScope,
        today: LocalDate,
        edit: EditContext<TaskBaseline>?,
    ): EditTaskResult {
        editContexts += edit
        val stored = find(id)
        val invalid = validateTaskInput(draft.title, draft.categoryId, notesToValidate(draft)) is TaskInputValidationResult.Invalid
        if (edit == null || stored == null || invalid) return editNow(id, draft, scope, today)
        val items = checklistOf(id)
        val merged = when (val outcome = mergeTaskEdit(edit, draft, stored, items)) {
            is MergeOutcome.Merged -> outcome.value
            is MergeOutcome.Conflicts -> return unwritten(draft, scope, today) {
                TaskEditConflicts(outcome.units, taskBaseline(draft), taskBaseline(stored, items), stored.isRecurring)
            }
        }
        val mergedScope = mergedScope(edit.baseline, merged, stored, scope)
        val rule = when {
            merged.weekStart == null && (merged.repeat != null || stored.occurrence != null) -> MergeRule.RepeatNeedsWeek
            !reminderFitsSeriesBase(stored, merged, mergedScope, today) -> MergeRule.ReminderOutsideWindow
            else -> null
        }
        if (rule == MergeRule.RepeatNeedsWeek && keepsOwnScheduleAndRepeat(edit.resolutions, draft, merged, stored, items)) {
            return unwritten(draft, scope, today) { TaskInputRejected(listOf(TaskInputError.RepeatNeedsWeek)) }
        }
        rule?.let { ruleConflicts(it, draft, merged, stored, items) }?.let { return unwritten(draft, scope, today) { it } }
        return editNow(id, merged, mergedScope, today)
    }

    /** A save that ends in a question or a rejection still counts, waits and fails as any other. */
    private suspend fun unwritten(draft: TaskDraft, scope: ChangeScope, today: LocalDate, result: () -> EditTaskResult): EditTaskResult {
        editCalls++
        savedDrafts += draft
        editScopes += scope
        saveTodays += today
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        return result()
    }

    /** The `edit` of every [editTask] call, in order. */
    val editContexts = mutableListOf<EditContext<TaskBaseline>?>()

    private suspend fun editNow(id: TaskId, draft: TaskDraft, scope: ChangeScope, today: LocalDate): EditTaskResult {
        editCalls++
        savedDrafts += draft
        editScopes += scope
        saveTodays += today
        requireRepeatHasWeek(draft)
        requireV2Preconditions(draft)
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        val stored = find(id)
        val repeat = draft.repeat
        // Null when the task does not repeat: no series, or its series stopped at or before this row (F-5).
        val repeating = stored?.occurrence?.takeIf { it.repeatsAfter }
        // C-8: this precondition is reported as soon as the stored row exists, ahead of scripted rejections and validation.
        require(repeating == null || scope != ChangeScope.THIS_OCCURRENCE || repeat == repeating.schedule) {
            "This occurrence cannot change the repeat"
        }
        // V2 B12: nor its end.
        require(repeating == null || scope != ChangeScope.THIS_OCCURRENCE || draft.repeatEnd == repeating.end) {
            "This occurrence cannot change the repeat end"
        }
        if (stored != null) {
            if (draft.weekStart == null) requireMayLeaveWeek(stored)
            requireTemplateInWindow(stored, draft, scope)
        }
        scriptedRejections.removeFirstOrNull()?.let { return it }
        val result = validateTaskInput(draft.title, draft.categoryId, notesToValidate(draft))
        val inputErrors = (result as? TaskInputValidationResult.Invalid)?.errors.orEmpty()
        // A task deleted elsewhere is not found; the week rule needs the stored row, so with valid input it never runs
        // for a missing row. Invalid input is still rejected, with the week rule judged against no stored row.
        if (stored == null && inputErrors.isEmpty()) return TaskNotFound(id)
        rejection(inputErrors, draft, stored)?.let { return it }
        val input = result as TaskInputValidationResult.Valid
        checkNotNull(stored)
        unknownCategory(input.categoryId)?.let { return it }
        val isChecklist = draft.contentMode == TaskContentMode.CHECKLIST
        val currentItems = checklistOf(id)
        // D-91 (I5 withdrawn): a save that adds items to a completed task keeps it completed, the new items open.
        val storedItems = if (isChecklist) itemsFor(id, draft.checklist, currentItems) else emptyList()
        val structureChanged = stored.contentMode != draft.contentMode ||
            checklistStructure(storedItems) != checklistStructure(currentItems)
        val fields = stored.copy(
            title = input.title,
            categoryId = input.categoryId,
            notes = if (isChecklist) null else input.notes,
            weekStart = draft.weekStart,
            dueDate = draft.dueDate,
            reminderAt = draft.reminderAt?.let(::reminderMinute),
            contentMode = draft.contentMode,
            priority = draft.priority,
            plannedTime = draft.plannedTime?.let(::minuteOf),
            goalId = draft.goalId,
        )
        // A new piece's first slot decides whether an "On date" end is before it (V2 B11, AC 15).
        val first = when {
            repeat == null -> null
            repeating == null -> startPlacement(repeat, draft, today, stored.occurrence?.occurrenceDate, stored.reminderAt).date
            scope == ChangeScope.THIS_OCCURRENCE -> null
            else -> placeSplit(repeat, draft, stored, repeating.occurrenceDate).date
        }
        rejection(emptyList(), draft, stored, first)?.let { return it }
        val edited = when {
            // Plain update (a stopped series link is kept as history), or the task becomes recurring: a new series, or a
            // restart at the row's chain position, placed by the series-start rule.
            repeating == null ->
                if (repeat == null) {
                    fields
                } else {
                    val previous = stored.occurrence?.occurrenceDate
                    val placement = startPlacement(repeat, draft, today, previous, storedReminder = stored.reminderAt)
                    placedInSeries(fields, draft, placement, repeat, takesTemplate = true)
                }
            scope == ChangeScope.THIS_OCCURRENCE -> fields
            // "This and following" with no series-wide change (at most the week changed) only updates the row.
            fields.title == stored.title && fields.categoryId == stored.categoryId && fields.notes == stored.notes &&
                fields.dueDate == stored.dueDate && fields.reminderAt == stored.reminderAt && !structureChanged &&
                fields.priority == stored.priority && fields.plannedTime == stored.plannedTime &&
                repeat == repeating.schedule && draft.repeatEnd == repeating.end -> fields
            // Split (plan revision 003 section B): Once per week anchors at the occurrence date when the due date is
            // unchanged or removed (R-4), else at the new due date; Daily and Choose days place the row on a slot.
            repeat != null -> placedInSeries(
                fields,
                draft,
                placeSplit(repeat, draft, stored, repeating.occurrenceDate),
                repeat,
                takesTemplate = takesReminderTemplateFromDraft(stored, draft, scope),
            )
            // Stop: the series ends at this occurrence, which reads as a date end there.
            else -> fields.copy(
                occurrence = repeating.copy(
                    seriesUntil = repeating.occurrenceDate,
                    end = RepeatEnd.OnDate(repeating.occurrenceDate),
                    endDate = repeating.occurrenceDate,
                ),
            )
        }
        // A checklist-mode edit that only renames or reorders items is still a change; a notes task has no items.
        val itemsChanged = storedItems != currentItems
        if (edited.copy(checklistProgress = stored.checklistProgress) == stored && !itemsChanged) return TaskUnchanged(stored)
        if (isChecklist) {
            checklists.value = checklists.value + (id to storedItems)
        } else {
            checklists.value = checklists.value - id
        }
        return TaskUpdated(replace(edited.copy(updatedAt = clock.now(), checklistProgress = null)))
    }

    /**
     * As the repository (D-91): missing is [TaskNotFound], completed [TaskUnchanged]; with [choice] null and open items it
     * writes nothing and returns [TaskNeedsSubtaskChoice]; otherwise it completes with [choice] (Complete all when null).
     */
    override suspend fun completeTask(id: TaskId, choice: OpenSubtaskChoice?): TaskChangeResult {
        completeCalls++
        completeChoices += choice
        changeGate?.await()
        changeFailures.removeFirstOrNull()?.let { throw it }
        return completeNow(id, choice)
    }

    private fun completeNow(id: TaskId, choice: OpenSubtaskChoice?): TaskChangeResult {
        val stored = find(id) ?: return TaskNotFound(id)
        if (stored.isCompleted) return TaskUnchanged(stored)
        val items = checklists.value[id].orEmpty()
        val open = openSubtaskCount(items)
        if (choice == null && open > 0) return TaskNeedsSubtaskChoice(stored, open, items.size)
        return applyChange(id) { completed(it, choice ?: OpenSubtaskChoice.COMPLETE_ALL) }
    }

    override suspend fun reopenTask(id: TaskId): TaskChangeResult {
        reopenCalls++
        changeGate?.await()
        changeFailures.removeFirstOrNull()?.let { throw it }
        return applyChange(id, ::reopened)
    }

    override suspend fun deleteTask(id: TaskId, scope: ChangeScope): DeleteTaskResult {
        deleteCalls++
        deletedIds += id
        deleteScopes += scope
        deleteGate?.await()
        deleteFailures.removeFirstOrNull()?.let { throw it }
        find(id) ?: return TaskNotFound(id)
        checklists.value = checklists.value - id // no orphan items
        write(store.value.filterNot { it.id == id })
        return TaskDeleted(id)
    }

    /** Applies [update] (null means no-op) with D-17 no-op semantics. */
    private fun applyChange(id: TaskId, update: (Task) -> Task?): TaskChangeResult {
        val stored = find(id) ?: return TaskNotFound(id)
        val changed = update(stored) ?: return TaskUnchanged(stored)
        return TaskUpdated(replace(changed))
    }

    /** A checklist task's progress follows its items; tasks without an items entry are stored as given. */
    private fun withProgress(task: Task): Task {
        val items = checklists.value[task.id] ?: return task
        return task.copy(checklistProgress = ChecklistProgress(items.count { it.isChecked }, items.size))
    }

    private fun write(list: List<Task>) {
        val withProgress = list.map(::withProgress)
        store.value = withProgress
        if (!holdEmissions) published.value = withProgress
    }

    private fun find(id: TaskId): Task? = store.value.firstOrNull { it.id == id }

    /**
     * A new piece from its first slot [date] with [end] (V2): the until is [repeatEndUntil] counted from [date] (U2: a
     * limited series starts at this slot), and the occurrence reads the end as seen from that first slot.
     */
    private fun newOccurrence(date: LocalDate, schedule: RepeatSchedule, end: RepeatEnd = RepeatEnd.Never): Occurrence {
        val until = repeatEndUntil(schedule, date, end)
        return Occurrence(
            SeriesId("series-${(++nextSeriesId).toString().padStart(4, '0')}"),
            date,
            schedule.rule,
            until,
            weekdays = schedule.weekdays,
            end = when (end) {
                RepeatEnd.Never -> RepeatEnd.Never
                is RepeatEnd.OnDate -> end
                is RepeatEnd.AfterCount -> end
            },
            endDate = until,
        )
    }

    /** As the repository's V2 preconditions: a time needs a day, and an end needs a repeat. */
    private fun requireV2Preconditions(draft: TaskDraft) {
        require(draft.plannedTime == null || draft.dueDate != null) { "A planned time needs a planned day" }
        require(draft.repeat != null || draft.repeatEnd == RepeatEnd.Never) { "A repeat end needs a repeat" }
    }

    private fun minuteOf(time: LocalTime): LocalTime = LocalTime(time.hour, time.minute)

    /**
     * Where the row goes ([date]), how many whole weeks its week and deadline move ([weekShift]), its reminder there
     * ([reminderAt], from the shared [startReminder] or [splitReminder]) and the date a draft template is measured from
     * ([reminderBase]: the moved deadline, or [date] when undated).
     */
    private class Placement(val date: LocalDate, val weekShift: Int, val reminderAt: LocalDateTime?, val reminderBase: LocalDate)

    /**
     * As the repository's series start (plan revision 003 section A): Once per week at the deadline, else at [current]
     * (a restart), else the week's Monday; Daily and Choose days at [seriesStart]'s slot. The reminder is placed by the
     * shared [startReminder] ([storedReminder] null on create).
     */
    private fun startPlacement(
        schedule: RepeatSchedule,
        draft: TaskDraft,
        today: LocalDate,
        current: LocalDate?,
        storedReminder: LocalDateTime?,
    ): Placement {
        val week = draft.weekStart!!
        val deadline = draft.dueDate
        val (date, weekShift) = if (schedule.rule == RepeatRule.WEEKLY) {
            (deadline ?: current ?: week.date) to 0
        } else {
            seriesStart(schedule, week, today, deadline, position = current).let { it.slot to it.weekShift }
        }
        val reminder = startReminder(weekShift, deadline, draft.reminderAt, storedReminder)
        return Placement(date, weekShift, reminder, deadline?.plus(weekShift * 7, DateTimeUnit.DAY) ?: date)
    }

    /**
     * As the repository's split: the shared [splitPlacement] (plan revision 003 section B, decisions 003 to 005) and
     * [splitReminder] (F001 FU1).
     */
    private fun placeSplit(schedule: RepeatSchedule, draft: TaskDraft, stored: Task, date: LocalDate): Placement {
        val placement = splitPlacement(date, stored.occurrence!!.schedule, stored.weekStart, stored.dueDate, schedule, draft.weekStart!!, draft.dueDate)
        val reminder = splitReminder(placement, date, draft.dueDate, draft.reminderAt, stored.reminderAt)
        return Placement(placement.slot, placement.weekShift, reminder, placement.reminderBase)
    }

    /**
     * [fields] in a new series at [placement]: the draft's week and deadline moved forward [Placement.weekShift] weeks and
     * the placed reminder. When the save [takesTemplate] from the draft, that reminder must be within the window of
     * [Placement.reminderBase], as in the repository.
     */
    private fun placedInSeries(
        fields: Task,
        draft: TaskDraft,
        placement: Placement,
        schedule: RepeatSchedule,
        takesTemplate: Boolean,
    ): Task {
        val placed = draft.shiftedByWeeks(placement.weekShift, placement.reminderAt)
        if (takesTemplate) requireTemplateInWindowOf(placement)
        return fields.copy(
            weekStart = placed.weekStart,
            dueDate = placed.dueDate,
            reminderAt = placed.reminderAt,
            occurrence = newOccurrence(placement.date, schedule, draft.repeatEnd),
        )
    }

    private fun TaskDraft.shiftedByWeeks(weeks: Int, reminder: LocalDateTime?): TaskDraft = copy(
        weekStart = weekStart?.let { WeekStart.containing(it.date.plus(weeks * 7, DateTimeUnit.DAY)) },
        dueDate = dueDate?.plus(weeks * 7, DateTimeUnit.DAY),
        reminderAt = reminder,
    )

    /** A series template is measured from [Placement.reminderBase] for the placed reminder. */
    private fun requireTemplateInWindowOf(placement: Placement) {
        val reminder = placement.reminderAt ?: return
        require(reminderTemplateFor(placement.reminderBase, reminder) != null) {
            "A repeating task's reminder must be within 6 days of its due date or, without one, its occurrence date"
        }
    }

    private fun requireRepeatHasWeek(draft: TaskDraft) {
        require(draft.repeat == null || draft.weekStart != null) { "A repeating task needs a week" }
    }

    private fun requireMayLeaveWeek(task: Task) {
        require(task.occurrence == null) { "Task ${task.id} belongs to a series and needs a week" }
    }

    /**
     * As the repository: the draft's deadline window, except for a split ([splitsRecurringSeries], F002 G1), which
     * [placedInSeries] measures from [Placement.reminderBase] (the deadline moved k weeks, or S) before anything is stored.
     */
    private fun requireTemplateInWindow(stored: Task?, draft: TaskDraft, scope: ChangeScope) {
        require(
            !takesReminderTemplateFromDraft(stored, draft, scope) || splitsRecurringSeries(stored, draft, scope) ||
                draftReminderFitsTemplate(draft),
        ) {
            "A repeating task's reminder must be within 6 days of its due date"
        }
    }

    private fun replace(task: Task): Task {
        write(store.value.map { if (it.id == task.id) task else it })
        return find(task.id) ?: task
    }
}

/** Builds a stored checklist item for tests; [position] is renumbered by [FakeTaskOperations.seedChecklistTask]. */
fun testChecklistItem(
    id: String,
    title: String = "Item $id",
    position: Int = 0,
    checkedAt: Instant? = null,
    checkedByCompletion: Boolean = false,
    sourceListId: String? = null,
    sourceItemId: String? = null,
): ChecklistItem = ChecklistItem(ChecklistItemId(id), title, position, checkedAt, checkedByCompletion, sourceListId, sourceItemId)

/** Builds a stored [Task] for tests; [createdAt] doubles as [Task.updatedAt]. */
fun testTask(
    id: String,
    title: String = "Task $id",
    category: Category = TestCategories.WORK_TASKS,
    weekStart: WeekStart?,
    notes: String? = null,
    createdAt: Instant = Instant.parse("2026-12-07T08:00:00Z"),
    completedAt: Instant? = null,
    dueDate: LocalDate? = null,
    occurrence: Occurrence? = null,
    reminderAt: LocalDateTime? = null,
    reopenedAt: Instant? = null,
    contentMode: TaskContentMode = TaskContentMode.NOTES,
    checklistProgress: ChecklistProgress? = null,
    priority: TaskPriority = TaskPriority.MEDIUM,
    plannedTime: LocalTime? = null,
    goalId: GoalId? = null,
): Task = Task(
    id = TaskId(id),
    title = title,
    categoryId = category.id,
    notes = notes,
    weekStart = weekStart,
    createdAt = createdAt,
    updatedAt = completedAt ?: createdAt,
    completedAt = completedAt,
    dueDate = dueDate,
    occurrence = occurrence,
    reminderAt = reminderAt,
    reopenedAt = reopenedAt,
    contentMode = contentMode,
    checklistProgress = checklistProgress,
    priority = priority,
    plannedTime = plannedTime,
    goalId = goalId,
)
