package app.dayflow.planner

import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode

/**
 * The new-task editor values of a clone of [task] (AC-TA8 to AC-TA10, D-93), whose stored checklist is [checklist]:
 *
 * - copied: title, category, notes (empty for a checklist task), content mode, week (null: the Backlog), planned day and
 *   its time, priority, and the subtask titles in position order;
 * - reset: every subtask gets a new id from [newItemId] and no template source, and is unchecked (a draft item holds no
 *   tick); repeat None with no weekdays and the end Never; no reminder. Identity, completion, series membership and List
 *   links belong to the stored task, not to these values, so a clone has none of them; nor a goal link (V2 sections 2
 *   and 4: [EditorFields.goalId] stays null).
 *
 * Pure: it reads nothing else and writes nothing. The editor opens with these values as its initial ones, so Cancel with
 * no edits closes without asking (AC-TA12).
 */
fun cloneFields(
    task: Task,
    checklist: List<ChecklistItem>,
    newItemId: () -> ChecklistItemId = ChecklistItemId::random,
): EditorFields {
    val isChecklist = task.contentMode == TaskContentMode.CHECKLIST
    val subtasks = if (isChecklist) {
        checklist.sortedBy { it.position }.map { ChecklistDraftItem(newItemId(), it.title) }
    } else {
        emptyList()
    }
    return EditorFields(
        title = task.title,
        category = task.categoryId,
        notes = task.notes.orEmpty(),
        week = task.weekStart,
        dueDate = task.dueDate,
        repeat = null,
        reminderAt = null,
        contentMode = task.contentMode,
        subtasks = subtasks,
        weekdays = emptySet(),
        priority = task.priority,
        plannedTime = task.plannedTime.takeIf { task.dueDate != null },
        repeatEndKind = RepeatEndKind.NEVER,
        repeatUntil = null,
        repeatCountText = "",
    )
}
