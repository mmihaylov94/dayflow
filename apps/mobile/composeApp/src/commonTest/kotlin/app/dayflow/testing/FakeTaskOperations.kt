package app.dayflow.testing

import app.dayflow.data.TaskOperations
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.MoveTasksResult
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskCompletedOrder
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskDueOrder
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskReviewOrder
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.draftReminderFitsTemplate
import app.dayflow.task.reminderMinute
import app.dayflow.task.takesReminderTemplateFromDraft
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/**
 * In-memory [TaskOperations] that honours the interface contract and mirrors [app.dayflow.data.TaskRepository]'s
 * outcomes. Tests can stall calls with gates, make them throw, script a rejection and inspect what was called.
 *
 * Recurrence is row-level only (F-10): a repeat puts the row in a synthetic series, "This and following" moves the row
 * to a new series or stops its series, [prepareOccurrences] generates nothing and [deleteTask] removes only the target
 * row. Series reminder templates are not stored, but their window precondition is checked. Series-wide effects are
 * proved by the repository tests.
 */
class FakeTaskOperations(private val clock: Clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))) : TaskOperations {
    private val store = MutableStateFlow<List<Task>>(emptyList())

    /** What [observeWeek] collections see: [store], except while [holdEmissions] withholds changes. */
    private val published = MutableStateFlow<List<Task>>(emptyList())
    private var nextId = 0
    private var nextSeriesId = 0

    /** Every stored task, in insertion order. */
    val tasks: List<Task> get() = store.value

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

    /** (ids, week) passed to [moveTasks], in call order. */
    val moveRequests = mutableListOf<Pair<Set<TaskId>, WeekStart?>>()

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

    /** Makes new collections of [week] wait before their first emission until the returned gate completes. */
    fun gateWeek(week: WeekStart): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { weekGates[week] = it }

    override fun observeWeek(weekStart: WeekStart): Flow<List<Task>> = flow {
        observedWeeks += weekStart
        activeObservers++
        try {
            failObserve?.let { throw it }
            weekGates[weekStart]?.await()
            emitAll(
                published.map { all -> all.filter { it.weekStart == weekStart }.sortedWith(TaskDisplayOrder) }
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
                .sortedWith(TaskReviewOrder)
        }.distinctUntilChanged()

    override fun observeCompleted(): Flow<List<Task>> =
        published.map { all -> all.filter { it.isCompleted }.sortedWith(TaskCompletedOrder) }.distinctUntilChanged()

    override suspend fun getTask(id: TaskId): Task? = find(id)

    override suspend fun moveTasks(ids: Set<TaskId>, week: WeekStart?): MoveTasksResult {
        moveCalls++
        moveRequests += ids to week
        moveGate?.await()
        moveFailures.removeFirstOrNull()?.let { throw it }
        val found = ids.sortedBy { it.value }.mapNotNull(::find)
        if (week == null) found.forEach(::requireMayLeaveWeek)
        val now = clock.now()
        val moved = found.map { if (it.weekStart == week) it else it.copy(weekStart = week, updatedAt = now) }
        if (moved != found) write(store.value.map { task -> moved.firstOrNull { it.id == task.id } ?: task })
        return MoveTasksResult(moved, ids - found.mapTo(mutableSetOf()) { it.id })
    }

    override suspend fun prepareOccurrences(today: LocalDate, through: LocalDate) {
        preparedRequests += today to through
        prepareGate?.await()
        prepareFailures.removeFirstOrNull()?.let { throw it }
    }

    override suspend fun createTask(draft: TaskDraft): CreateTaskResult {
        createCalls++
        savedDrafts += draft
        requireRepeatHasDueDate(draft)
        requireTemplateInWindow(null, draft, ChangeScope.THIS_OCCURRENCE)
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        scriptedRejections.removeFirstOrNull()?.let { return it }
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> return TaskInputRejected(result.errors)
            is TaskInputValidationResult.Valid -> result
        }
        val now = clock.now()
        val task = Task(
            id = TaskId("task-${(++nextId).toString().padStart(4, '0')}"),
            title = input.title,
            category = input.category,
            notes = input.notes,
            weekStart = draft.weekStart,
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            dueDate = draft.dueDate,
            occurrence = draft.repeat?.let { rule -> newOccurrence(draft.dueDate!!, rule) },
            reminderAt = draft.reminderAt?.let(::reminderMinute),
        )
        write(store.value + task)
        return TaskCreated(task)
    }

    override suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope): EditTaskResult {
        editCalls++
        savedDrafts += draft
        editScopes += scope
        requireRepeatHasDueDate(draft)
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        val stored = find(id)
        val repeat = draft.repeat
        // Null when the task does not repeat: no series, or its series stopped at or before this row (F-5).
        val repeating = stored?.occurrence?.takeIf { it.repeatsAfter }
        // C-8: this precondition is reported as soon as the stored row exists, ahead of scripted rejections and validation.
        require(repeating == null || scope != ChangeScope.THIS_OCCURRENCE || repeat == repeating.rule) {
            "This occurrence cannot change the repeat"
        }
        if (stored != null) {
            if (draft.weekStart == null) requireMayLeaveWeek(stored)
            requireTemplateInWindow(stored, draft, scope)
        }
        scriptedRejections.removeFirstOrNull()?.let { return it }
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> return TaskInputRejected(result.errors)
            is TaskInputValidationResult.Valid -> result
        }
        if (stored == null) return TaskNotFound(id)
        val fields = stored.copy(
            title = input.title,
            category = input.category,
            notes = input.notes,
            weekStart = draft.weekStart,
            dueDate = draft.dueDate,
            reminderAt = draft.reminderAt?.let(::reminderMinute),
        )
        val edited = when {
            // Plain update (a stopped series link is kept as history), or the task becomes recurring.
            repeating == null ->
                if (repeat == null) fields else fields.copy(occurrence = newOccurrence(draft.dueDate!!, repeat))
            scope == ChangeScope.THIS_OCCURRENCE -> fields
            // "This and following" with no series-wide change (at most the week changed) only updates the row.
            fields.title == stored.title && fields.category == stored.category && fields.notes == stored.notes &&
                fields.dueDate == stored.dueDate && fields.reminderAt == stored.reminderAt &&
                repeat == repeating.rule -> fields
            // Split: the row moves to a new series anchored at its occurrence date when the due date is unchanged (R-4;
            // the row keeps its own due date), else at the new due date.
            repeat != null -> {
                val anchor = if (draft.dueDate == stored.dueDate) repeating.occurrenceDate else draft.dueDate!!
                fields.copy(occurrence = newOccurrence(anchor, repeat))
            }
            // Stop: the series ends at this occurrence.
            else -> fields.copy(occurrence = repeating.copy(seriesUntil = repeating.occurrenceDate))
        }
        if (edited == stored) return TaskUnchanged(stored)
        return TaskUpdated(replace(edited.copy(updatedAt = clock.now())))
    }

    override suspend fun completeTask(id: TaskId): TaskChangeResult {
        completeCalls++
        return change(id) { stored ->
            if (stored.isCompleted) null else stored.copy(completedAt = clock.now(), updatedAt = clock.now())
        }
    }

    override suspend fun reopenTask(id: TaskId): TaskChangeResult {
        reopenCalls++
        return change(id) { stored ->
            if (!stored.isCompleted) null else stored.copy(completedAt = null, updatedAt = clock.now())
        }
    }

    override suspend fun deleteTask(id: TaskId, scope: ChangeScope): DeleteTaskResult {
        deleteCalls++
        deletedIds += id
        deleteScopes += scope
        deleteGate?.await()
        deleteFailures.removeFirstOrNull()?.let { throw it }
        find(id) ?: return TaskNotFound(id)
        write(store.value.filterNot { it.id == id })
        return TaskDeleted(id)
    }

    /** Applies [update] (null means no-op) after the gate and queued failure, with D-17 no-op semantics. */
    private suspend fun change(id: TaskId, update: (Task) -> Task?): TaskChangeResult {
        changeGate?.await()
        changeFailures.removeFirstOrNull()?.let { throw it }
        val stored = find(id) ?: return TaskNotFound(id)
        val changed = update(stored) ?: return TaskUnchanged(stored)
        return TaskUpdated(replace(changed))
    }

    private fun write(list: List<Task>) {
        store.value = list
        if (!holdEmissions) published.value = list
    }

    private fun find(id: TaskId): Task? = store.value.firstOrNull { it.id == id }

    private fun newOccurrence(anchor: LocalDate, rule: RepeatRule): Occurrence =
        Occurrence(SeriesId("series-${(++nextSeriesId).toString().padStart(4, '0')}"), anchor, rule, null)

    private fun requireRepeatHasDueDate(draft: TaskDraft) {
        require(draft.repeat == null || draft.dueDate != null) { "A repeat needs a due date" }
        require(draft.repeat == null || draft.weekStart != null) { "A repeating task needs a week" }
    }

    private fun requireMayLeaveWeek(task: Task) {
        require(task.occurrence == null) { "Task ${task.id} belongs to a series and needs a week" }
    }

    private fun requireTemplateInWindow(stored: Task?, draft: TaskDraft, scope: ChangeScope) {
        require(!takesReminderTemplateFromDraft(stored, draft, scope) || draftReminderFitsTemplate(draft)) {
            "A repeating task's reminder must be within 6 days of its due date"
        }
    }

    private fun replace(task: Task): Task {
        write(store.value.map { if (it.id == task.id) task else it })
        return task
    }
}

/** Builds a stored [Task] for tests; [createdAt] doubles as [Task.updatedAt]. */
fun testTask(
    id: String,
    title: String = "Task $id",
    category: Category = Category.WORK_TASKS,
    weekStart: WeekStart?,
    notes: String? = null,
    createdAt: Instant = Instant.parse("2026-12-07T08:00:00Z"),
    completedAt: Instant? = null,
    dueDate: LocalDate? = null,
    occurrence: Occurrence? = null,
    reminderAt: LocalDateTime? = null,
): Task = Task(
    id = TaskId(id),
    title = title,
    category = category,
    notes = notes,
    weekStart = weekStart,
    createdAt = createdAt,
    updatedAt = completedAt ?: createdAt,
    completedAt = completedAt,
    dueDate = dueDate,
    occurrence = occurrence,
    reminderAt = reminderAt,
)
