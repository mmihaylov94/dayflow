package app.dayflow.data

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalLinkResult
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.goals.GoalWriteResult
import app.dayflow.task.EditContext
import app.dayflow.task.TaskId
import kotlinx.coroutines.flow.Flow

/**
 * The goal operations the Goals screen uses (V2 section 4). [GoalRepository] is the production implementation; screens
 * never touch tables.
 *
 * Contract, honoured by test fakes too:
 * - Every `observe` call emits on collection and after every committed change that alters its value (goal edits,
 *   links, and task completion, reopen, edit or delete that change a count), and delivers storage errors through the
 *   Flow. Storage failures of writes are thrown, never returned.
 * - Progress follows the goal's kind: a numeric goal's manual value, which a task completion never changes, or the
 *   number of distinct completed tasks linked to a linked-tasks goal or, out of all its linked tasks, to an outcome.
 *   Each stored occurrence of a repeat is a separate task, linked individually.
 * - A task links to at most one goal. Linking a task already linked elsewhere moves it. Only that task changes; its
 *   series and other occurrences never do.
 * - [deleteGoal] removes the goal and clears its links in one transaction; the tasks and their history stay.
 *
 * Choosing tasks to link is V2 section 3's search ([TaskSearchOperations] through a second
 * [app.dayflow.planner.TaskSearchViewModel]); only the link itself goes through here (D-113).
 */
interface GoalOperations {
    /** Every goal with its counts, oldest first. */
    fun observeGoals(): Flow<List<GoalSummary>>

    /** The goal with its counts and linked tasks (unfinished first), or null once it no longer exists. */
    fun observeGoal(id: GoalId): Flow<GoalDetail?>

    /**
     * Validates [draft] and stores it as goal [id] (generated once by the caller, so a retry reuses it). Invalid input is
     * [app.dayflow.goals.GoalRejected] with nothing written. An [id] that already exists returns that goal as
     * [app.dayflow.goals.GoalSaved] and writes nothing (a retried create that had landed). The [links] are stored with it, in
     * the same transaction; a task that is gone is passed over.
     */
    suspend fun createGoal(draft: GoalDraft, id: GoalId, links: GoalLinkChanges = GoalLinkChanges.NONE): GoalWriteResult

    /**
     * Validates [draft] and updates goal [id]: [app.dayflow.goals.GoalSaved], [app.dayflow.goals.GoalUnchanged] when
     * nothing differs, [app.dayflow.goals.GoalRejected] or [app.dayflow.goals.GoalNotFound]. A linked-tasks draft keeps
     * the stored manual value and unit, unused, so switching back to numeric restores them. An outcome stays one and no
     * other goal becomes one: such a draft is rejected with [app.dayflow.goals.GoalInputError.KindFixed].
     *
     * With [edit], the goal the form opened with, only the units the user changed are saved
     * ([app.dayflow.goals.mergeGoalEdit]); one changed on both sides returns [app.dayflow.goals.GoalEditConflicts]. The
     * [links] are stored as in [createGoal], only when the edit is not refused; they don't count as a change of the goal.
     */
    suspend fun editGoal(
        id: GoalId,
        draft: GoalDraft,
        edit: EditContext<Goal>? = null,
        links: GoalLinkChanges = GoalLinkChanges.NONE,
    ): GoalWriteResult

    /**
     * Sets the status of outcome [id] and nothing else: [app.dayflow.goals.GoalSaved], [app.dayflow.goals.GoalUnchanged]
     * when it has that status, or [app.dayflow.goals.GoalNotFound]. Any other kind is rejected with
     * [app.dayflow.goals.GoalInputError.NotAnOutcome].
     */
    suspend fun setGoalStatus(id: GoalId, status: GoalStatus): GoalWriteResult

    /** Deletes goal [id] and clears its links; false when it did not exist. Tasks are never deleted or edited. */
    suspend fun deleteGoal(id: GoalId): Boolean

    /** Links task [taskId] to goal [goalId] (moving it from another goal). */
    suspend fun linkTask(goalId: GoalId, taskId: TaskId): GoalLinkResult

    /** Removes task [taskId]'s goal link; the task is otherwise unchanged. */
    suspend fun unlinkTask(taskId: TaskId): GoalLinkResult
}
