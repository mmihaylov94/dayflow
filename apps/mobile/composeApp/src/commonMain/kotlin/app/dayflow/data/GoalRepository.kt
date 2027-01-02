package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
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
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.put

/** The tables a goal read depends on: the goal rows and every table a linked task row reads. */
private val GOAL_READ_TABLES = arrayOf("goals", *TASK_READ_TABLES)

/**
 * The only entry point to stored goals and goal links (V2 section 4); screens use it through [GoalOperations]. It
 * shares the database with [TaskRepository]; the editor's goal choice is saved by [TaskRepository] with the task (same
 * `tasks.goal_id` column), never here.
 *
 * Every write runs in one immediate write transaction that reads first; a change that matches the stored state writes
 * nothing. Links touch only `tasks.goal_id` and `tasks.updated_at` of the one task; deleting a goal clears its links
 * without touching any other task column (its tasks keep their `updated_at` and completion history).
 */
class GoalRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    epoch: DataEpochCounter = DataEpochCounter(),
) : GoalOperations {
    private val writer = PlannerWriter(database, epoch)
    private val goalDao = database.goalDao()
    private val taskDao = database.taskDao()

    override fun observeGoals(): Flow<List<GoalSummary>> =
        database.invalidationTracker.createFlow(*GOAL_READ_TABLES)
            .map { read { goalDao.findAllWithCounts().map { it.toSummary() } } }
            .distinctUntilChanged()

    override fun observeGoal(id: GoalId): Flow<GoalDetail?> =
        database.invalidationTracker.createFlow(*GOAL_READ_TABLES)
            .map {
                read {
                    goalDao.findWithCounts(id.value)?.let { goal ->
                        GoalDetail(goal.toSummary(), taskDao.toTasksWithEnds(taskDao.findByGoal(id.value)).sortedWith(TaskInboxOrder))
                    }
                }
            }
            .distinctUntilChanged()

    override suspend fun createGoal(draft: GoalDraft, id: GoalId, links: GoalLinkChanges): GoalWriteResult {
        val valid = when (val result = validateGoalDraft(draft)) {
            is GoalValidation.Invalid -> return GoalRejected(result.errors)
            is GoalValidation.Valid -> result
        }
        return write {
            goalDao.findById(id.value)?.let { return@write GoalSaved(it.toGoal()) }
            val now = clock.nowForStorage().toStorage()
            val entity = GoalEntity(
                id = id.value,
                name = valid.name,
                kind = valid.kind.id,
                targetHundredths = valid.target.hundredths,
                currentHundredths = valid.current.hundredths,
                unit = valid.unit,
                createdAt = now,
                updatedAt = now,
                status = valid.status.id,
                description = valid.description,
                plan = valid.plan,
                startDate = valid.startDate?.toStorage(),
                targetDate = valid.targetDate?.toStorage(),
            )
            goalDao.insert(entity)
            applyLinks(id, links)
            GoalSaved(entity.toGoal())
        }
    }

    override suspend fun editGoal(id: GoalId, draft: GoalDraft, edit: EditContext<Goal>?, links: GoalLinkChanges): GoalWriteResult {
        val valid = when (val result = validateGoalDraft(draft)) {
            is GoalValidation.Invalid -> return GoalRejected(result.errors)
            is GoalValidation.Valid -> result
        }
        return write {
            val stored = goalDao.findById(id.value) ?: return@write GoalNotFound(id)
            val before = stored.toGoal()
            if (!goalKindMayChange(before.kind, valid.kind)) return@write GoalRejected(listOf(GoalInputError.KindFixed))
            val edited = when (val merge = edit?.let { mergeGoalEdit(it, valid, before) }) {
                null -> goalFrom(before, valid)
                is MergeOutcome.Merged -> merge.value
                is MergeOutcome.Conflicts -> return@write GoalEditConflicts(merge.units, goalFrom(edit.baseline, valid), before)
            }
            val changed = goalDao.update(
                id = id.value,
                name = edited.name,
                kind = edited.kind.id,
                target = edited.target.hundredths,
                current = edited.current.hundredths,
                unit = edited.unit,
                status = edited.status.id,
                description = edited.description,
                plan = edited.plan,
                startDate = edited.startDate?.toStorage(),
                targetDate = edited.targetDate?.toStorage(),
                updatedAt = clock.nowForStorage().toStorage(),
            )
            applyLinks(id, links)
            val goal = checkNotNull(goalDao.findById(id.value)).toGoal()
            if (changed > 0) GoalSaved(goal) else GoalUnchanged(goal)
        }
    }

    /** The [links] of a form for goal [id], inside the caller's transaction and after the goal itself. */
    private suspend fun applyLinks(id: GoalId, links: GoalLinkChanges) {
        for (task in links.linked) setLink(task, id)
        for (task in links.unlinked) if (taskDao.findById(task.value)?.goalId == id.value) setLink(task, null)
    }

    override suspend fun setGoalStatus(id: GoalId, status: GoalStatus): GoalWriteResult = write {
        val stored = goalDao.findById(id.value) ?: return@write GoalNotFound(id)
        if (stored.kind != GoalKind.OUTCOME.id) return@write GoalRejected(listOf(GoalInputError.NotAnOutcome))
        val changed = goalDao.updateStatus(id.value, status.id, clock.nowForStorage().toStorage())
        val goal = checkNotNull(goalDao.findById(id.value)).toGoal()
        if (changed > 0) GoalSaved(goal) else GoalUnchanged(goal)
    }

    override suspend fun deleteGoal(id: GoalId): Boolean = write {
        if (!goalDao.exists(id.value)) return@write false
        group(WriteIntent(GroupKind.DELETE, "goal_delete") { put("goalId", id.value) })
        taskDao.clearGoal(id.value)
        goalDao.deleteById(id.value) > 0
    }

    override suspend fun linkTask(goalId: GoalId, taskId: TaskId): GoalLinkResult = write {
        if (!goalDao.exists(goalId.value)) return@write GoalLinkGoalMissing(goalId)
        setLink(taskId, goalId)
    }

    override suspend fun unlinkTask(taskId: TaskId): GoalLinkResult = write { setLink(taskId, null) }

    /** Sets task [taskId]'s link inside the caller's transaction and reads it back. */
    private suspend fun setLink(taskId: TaskId, goalId: GoalId?): GoalLinkResult {
        if (taskDao.findById(taskId.value) == null) return GoalLinkTaskMissing(taskId)
        val changed = taskDao.updateGoal(taskId.value, goalId?.value, clock.nowForStorage().toStorage())
        val task = checkNotNull(taskDao.findTaskWithEnd(taskId.value))
        return if (changed > 0) GoalLinkChanged(task) else GoalLinkUnchanged(task)
    }

    private suspend fun <R> read(block: suspend () -> R): R =
        database.useReaderConnection { connection -> connection.deferredTransaction { block() } }

    private suspend fun <R> write(block: suspend WriteScope.() -> R): R = writer.write(block = block)
}
