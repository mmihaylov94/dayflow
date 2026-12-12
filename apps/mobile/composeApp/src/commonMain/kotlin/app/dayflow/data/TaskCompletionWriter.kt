package app.dayflow.data

import app.dayflow.task.ChecklistItem
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.planCompletion
import app.dayflow.task.planReopen
import kotlin.time.Instant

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
 */
internal class TaskCompletionWriter(database: DayflowDatabase) {
    private val taskDao = database.taskDao()
    private val checklistDao = database.taskChecklistDao()

    /**
     * Completes task [taskId] at [now] with [choice] for its open items; returns the task rows changed (0 when missing or
     * already completed). The choice is required (m2): a caller with no open items, such as the last-tick path, passes
     * [OpenSubtaskChoice.COMPLETE_ALL], which then changes nothing.
     */
    suspend fun complete(taskId: String, now: Long, choice: OpenSubtaskChoice): Int {
        val changed = taskDao.markCompleted(taskId, now)
        if (changed > 0) updateItems(taskId, now) { planCompletion(it, Instant.fromEpochMilliseconds(now), choice) }
        return changed
    }

    /** Reopens task [taskId] at [now]; returns the task rows changed (0 when missing or not completed). */
    suspend fun reopen(taskId: String, now: Long): Int {
        val changed = taskDao.markIncomplete(taskId, now)
        if (changed > 0) updateItems(taskId, now, ::planReopen)
        return changed
    }

    /** Applies [plan] to the task's items, writing only the items whose tick or flag it changes. */
    private suspend fun updateItems(taskId: String, now: Long, plan: (List<ChecklistItem>) -> List<ChecklistItem>) {
        val before = checklistDao.findItems(taskId).map { it.toChecklistItem() }
        writeTicks(before, plan(before), now)
    }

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
