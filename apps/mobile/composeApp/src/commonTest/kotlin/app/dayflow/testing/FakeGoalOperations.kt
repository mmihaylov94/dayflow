package app.dayflow.testing

import app.dayflow.data.GoalOperations
import app.dayflow.goals.Goal
import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalEditConflicts
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanged
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalLinkGoalMissing
import app.dayflow.goals.GoalLinkResult
import app.dayflow.goals.GoalLinkTaskMissing
import app.dayflow.goals.GoalLinkUnchanged
import app.dayflow.goals.GoalNotFound
import app.dayflow.goals.GoalRejected
import app.dayflow.goals.GoalSaved
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.goals.GoalUnchanged
import app.dayflow.goals.GoalValidation
import app.dayflow.goals.GoalWriteResult
import app.dayflow.goals.goalFrom
import app.dayflow.goals.goalKindMayChange
import app.dayflow.goals.mergeGoalEdit
import app.dayflow.goals.validateGoalDraft
import app.dayflow.task.EditContext
import app.dayflow.task.MergeOutcome
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.LocalDate

/**
 * In-memory [GoalOperations] mirroring [app.dayflow.data.GoalRepository]'s outcomes. Links
 * live on the tasks of [tasks] (`Task.goalId`), so completing, reopening or deleting a task through the same fake
 * changes the counts as in the repository. Tests can stall writes with [gate], make them throw with [failNext] or make
 * an observation throw with [failObserve].
 */
class FakeGoalOperations(
    private val clock: Clock = TestClock(Instant.parse("2026-12-07T09:00:00Z")),
    val tasks: FakeTaskOperations = FakeTaskOperations(clock),
) : GoalOperations {
    private val goals = MutableStateFlow<List<Goal>>(emptyList())

    /** Awaited by every write before it runs, when set. */
    var gate: CompletableDeferred<Unit>? = null

    /** Thrown by the next writes, one per write. */
    val failNext = ArrayDeque<Throwable>()

    /** Thrown by new collections of [observeGoals] and [observeGoal] when set. */
    var failObserve: Throwable? = null

    var createCalls = 0
    var deleteCalls = 0
    val linkCalls = mutableListOf<Pair<GoalId?, TaskId>>()

    val stored: List<Goal> get() = goals.value

    fun seed(vararg goal: Goal) {
        goals.value = goals.value + goal
    }

    override fun observeGoals(): Flow<List<GoalSummary>> = flow {
        failObserve?.let { throw it }
        emitAll(
            combine(goals, tasks.observeAll()) { all, tasks -> all.map { summaryOf(it, tasks) } }.distinctUntilChanged(),
        )
    }

    override fun observeGoal(id: GoalId): Flow<GoalDetail?> = flow {
        failObserve?.let { throw it }
        emitAll(
            combine(goals, tasks.observeAll()) { all, tasks ->
                all.firstOrNull { it.id == id }?.let { goal ->
                    GoalDetail(summaryOf(goal, tasks), tasks.filter { it.goalId == id }.sortedWith(TaskInboxOrder))
                }
            }.distinctUntilChanged(),
        )
    }

    override suspend fun createGoal(draft: GoalDraft, id: GoalId, links: GoalLinkChanges): GoalWriteResult {
        createCalls++
        val valid = when (val result = validateGoalDraft(draft)) {
            is GoalValidation.Invalid -> return GoalRejected(result.errors)
            is GoalValidation.Valid -> result
        }
        beforeWrite()
        goals.value.firstOrNull { it.id == id }?.let { return GoalSaved(it) }
        val now = clock.now()
        val goal = Goal(id, valid.name, valid.kind, valid.target, valid.current, valid.unit, now, now, valid.status,
            valid.description, valid.plan, valid.startDate, valid.targetDate)
        goals.value = goals.value + goal
        applyLinks(id, links)
        return GoalSaved(goal)
    }

    override suspend fun editGoal(id: GoalId, draft: GoalDraft, edit: EditContext<Goal>?, links: GoalLinkChanges): GoalWriteResult {
        val valid = when (val result = validateGoalDraft(draft)) {
            is GoalValidation.Invalid -> return GoalRejected(result.errors)
            is GoalValidation.Valid -> result
        }
        beforeWrite()
        val stored = goals.value.firstOrNull { it.id == id } ?: return GoalNotFound(id)
        if (!goalKindMayChange(stored.kind, valid.kind)) return GoalRejected(listOf(GoalInputError.KindFixed))
        val edited = when (val merge = edit?.let { mergeGoalEdit(it, valid, stored) }) {
            null -> goalFrom(stored, valid)
            is MergeOutcome.Merged -> merge.value
            is MergeOutcome.Conflicts -> return GoalEditConflicts(merge.units, goalFrom(edit.baseline, valid), stored)
        }
        applyLinks(id, links)
        if (edited == stored) return GoalUnchanged(stored)
        val saved = edited.copy(updatedAt = clock.now())
        goals.value = goals.value.map { if (it.id == id) saved else it }
        return GoalSaved(saved)
    }

    override suspend fun setGoalStatus(id: GoalId, status: GoalStatus): GoalWriteResult {
        beforeWrite()
        val stored = goals.value.firstOrNull { it.id == id } ?: return GoalNotFound(id)
        if (stored.kind != GoalKind.OUTCOME) return GoalRejected(listOf(GoalInputError.NotAnOutcome))
        if (stored.status == status) return GoalUnchanged(stored)
        val saved = stored.copy(status = status, updatedAt = clock.now())
        goals.value = goals.value.map { if (it.id == id) saved else it }
        return GoalSaved(saved)
    }

    override suspend fun deleteGoal(id: GoalId): Boolean {
        deleteCalls++
        beforeWrite()
        if (goals.value.none { it.id == id }) return false
        tasks.clearGoalLinks(id)
        goals.value = goals.value.filterNot { it.id == id }
        return true
    }

    override suspend fun linkTask(goalId: GoalId, taskId: TaskId): GoalLinkResult {
        linkCalls += goalId to taskId
        beforeWrite()
        if (goals.value.none { it.id == goalId }) return GoalLinkGoalMissing(goalId)
        return setLink(taskId, goalId)
    }

    override suspend fun unlinkTask(taskId: TaskId): GoalLinkResult {
        linkCalls += null to taskId
        beforeWrite()
        return setLink(taskId, null)
    }

    private fun applyLinks(id: GoalId, links: GoalLinkChanges) {
        links.linked.forEach { setLink(it, id) }
        links.unlinked.filter { gone -> tasks.tasks.any { it.id == gone && it.goalId == id } }.forEach { setLink(it, null) }
    }

    private fun setLink(taskId: TaskId, goalId: GoalId?): GoalLinkResult {
        val before = tasks.tasks.firstOrNull { it.id == taskId } ?: return GoalLinkTaskMissing(taskId)
        val after = checkNotNull(tasks.setGoalLink(taskId, goalId))
        return if (before.goalId == goalId) GoalLinkUnchanged(after) else GoalLinkChanged(after)
    }

    private suspend fun beforeWrite() {
        gate?.await()
        failNext.removeFirstOrNull()?.let { throw it }
    }

    private fun summaryOf(goal: Goal, all: List<Task>): GoalSummary {
        val linked = all.filter { it.goalId == goal.id }
        return GoalSummary(goal, linked.size, linked.count { it.isCompleted })
    }
}

/** Builds a stored [Goal] for tests from whole or decimal text amounts ("12.5"). */
fun testGoal(
    id: String,
    name: String = "Goal $id",
    kind: GoalKind = GoalKind.LINKED_TASKS,
    target: String = "3",
    current: String = "0",
    unit: String? = null,
    createdAt: Instant = Instant.parse("2026-12-07T08:00:00Z"),
): Goal = Goal(
    id = GoalId(id),
    name = name,
    kind = kind,
    target = checkNotNull(app.dayflow.goals.parseGoalAmount(target)),
    current = checkNotNull(app.dayflow.goals.parseGoalAmount(current)),
    unit = unit,
    createdAt = createdAt,
    updatedAt = createdAt,
)

/** Builds a stored outcome for tests. */
fun testOutcome(
    id: String,
    name: String = "Goal $id",
    status: GoalStatus = GoalStatus.ACTIVE,
    description: String? = null,
    plan: String? = null,
    startDate: LocalDate? = null,
    targetDate: LocalDate? = null,
): Goal = testGoal(id, name, GoalKind.OUTCOME, target = "0")
    .copy(status = status, description = description, plan = plan, startDate = startDate, targetDate = targetDate)
