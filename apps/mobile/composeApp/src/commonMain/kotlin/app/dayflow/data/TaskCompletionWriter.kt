package app.dayflow.data

import app.dayflow.task.ChecklistItem
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.planCompletion
import app.dayflow.task.planReopen
import kotlin.time.Instant
import kotlinx.serialization.json.put

/**
 * The one writer of task completion, shared by [TaskRepository] (complete, reopen, a checklist tick) and
 * [ListRepository] (checking or unchecking a linked List item). Every call runs inside the caller's write transaction
 * and reads the clock nowhere: the caller passes `now`.
 *
 * It uses the existing `markCompleted` and `markIncomplete` statements, so a request that matches the task's state
 * writes nothing (D-17), a reopen records `reopened_at`, and History, the reminder reconciliation and linked List items
 * follow from the task row as before. The checklist items change only when the task row did:
 * - a completion applies the caller's [OpenSubtaskChoice] (D-91, [planCompletion]): Complete all ticks every outstanding
 *   item and flags it as ticked by the completion (U-1); Keep subtasks open changes no item;
 * - a reopen unticks exactly the flagged items and clears every flag ([planReopen]).
 *
 * A completion or reopen that also changes items is one all-or-nothing group for the server ([GroupKind.COMPLETION]),
 * declared here unless the caller already wrote the items; one that changes the task alone is an ordinary change.
 */
internal class TaskCompletionWriter(database: DayflowDatabase) {
    private val taskDao = database.taskDao()
    private val checklistDao = database.taskChecklistDao()

    /**
     * Completes task [taskId] at [now] with [choice] for its open items; returns the task rows changed (0 when missing or
     * already completed). The choice is required (m2): a caller with no open items, such as the last-tick path, passes
     * [OpenSubtaskChoice.COMPLETE_ALL], which then changes nothing.
     */
    suspend fun complete(scope: WriteScope, taskId: String, now: Long, choice: OpenSubtaskChoice): Int {
        val task = taskDao.findById(taskId) ?: return 0
        if (task.completedAt != null) return 0
        val before = checklistDao.findItems(taskId).toChecklistItems()
        val after = planCompletion(before, Instant.fromEpochMilliseconds(now), choice)
        if (after != before) declareGroup(scope, taskId, completed = true)
        val changed = taskDao.markCompleted(taskId, now)
        if (changed > 0) writeTicks(before, after, now)
        return changed
    }

    /** Reopens task [taskId] at [now]; returns the task rows changed (0 when missing or not completed). */
    suspend fun reopen(scope: WriteScope, taskId: String, now: Long): Int {
        val task = taskDao.findById(taskId) ?: return 0
        if (task.completedAt == null) return 0
        val before = checklistDao.findItems(taskId).toChecklistItems()
        val after = planReopen(before)
        if (after != before) declareGroup(scope, taskId, completed = false)
        val changed = taskDao.markIncomplete(taskId, now)
        if (changed > 0) writeTicks(before, after, now)
        return changed
    }

    /** Makes the transaction the completion (or reopening) of [taskId] with its items. */
    suspend fun declareGroup(scope: WriteScope, taskId: String, completed: Boolean) = scope.group(
        WriteIntent(GroupKind.COMPLETION, if (completed) "complete" else "reopen") { put("taskId", taskId) },
    )

    /** Writes every item of [after] whose tick or flag differs from [before] (same items, same order). */
    suspend fun writeTicks(before: List<ChecklistItem>, after: List<ChecklistItem>, now: Long) {
        before.zip(after).forEach { (old, new) ->
            if (old.checkedAt != new.checkedAt || old.checkedByCompletion != new.checkedByCompletion) {
                checklistDao.updateChecked(
                    id = new.id.value,
                    checkedAt = new.checkedAt?.toStorage(),
                    checkedByCompletion = new.checkedByCompletion,
                    updatedAt = now,
                )
            }
        }
    }
}
