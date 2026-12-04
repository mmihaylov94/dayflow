package app.dayflow.testing

import app.dayflow.data.TaskOperations
import app.dayflow.task.Category
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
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

/**
 * In-memory [TaskOperations] that honours the interface contract and mirrors [app.dayflow.data.TaskRepository]'s
 * outcomes. Tests can stall calls with gates, make them throw, script a rejection and inspect what was called.
 */
class FakeTaskOperations(private val clock: Clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))) : TaskOperations {
    private val store = MutableStateFlow<List<Task>>(emptyList())

    /** What [observeWeek] collections see: [store], except while [holdEmissions] withholds changes. */
    private val published = MutableStateFlow<List<Task>>(emptyList())
    private var nextId = 0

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

    /** Ids passed to [deleteTask], in call order. */
    val deletedIds = mutableListOf<TaskId>()

    /** Drafts passed to [createTask] and [editTask], in call order. */
    val savedDrafts = mutableListOf<TaskDraft>()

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

    override suspend fun createTask(draft: TaskDraft): CreateTaskResult {
        createCalls++
        savedDrafts += draft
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
        )
        write(store.value + task)
        return TaskCreated(task)
    }

    override suspend fun editTask(id: TaskId, draft: TaskDraft): EditTaskResult {
        editCalls++
        savedDrafts += draft
        saveGate?.await()
        saveFailures.removeFirstOrNull()?.let { throw it }
        scriptedRejections.removeFirstOrNull()?.let { return it }
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> return TaskInputRejected(result.errors)
            is TaskInputValidationResult.Valid -> result
        }
        val stored = find(id) ?: return TaskNotFound(id)
        val edited = stored.copy(
            title = input.title,
            category = input.category,
            notes = input.notes,
            weekStart = draft.weekStart,
        )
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

    override suspend fun deleteTask(id: TaskId): DeleteTaskResult {
        deleteCalls++
        deletedIds += id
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
    weekStart: WeekStart,
    notes: String? = null,
    createdAt: Instant = Instant.parse("2026-12-07T08:00:00Z"),
    completedAt: Instant? = null,
): Task = Task(
    id = TaskId(id),
    title = title,
    category = category,
    notes = notes,
    weekStart = weekStart,
    createdAt = createdAt,
    updatedAt = completedAt ?: createdAt,
    completedAt = completedAt,
)
