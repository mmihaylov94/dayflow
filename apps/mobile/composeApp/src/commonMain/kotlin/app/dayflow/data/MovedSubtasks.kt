package app.dayflow.data

import app.dayflow.task.ChecklistItemId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The subtasks that synchronization gave their first ID back (`docs/SYNC_PROTOCOL.md`, "Restored subtasks"), for whoever still
 * holds the ID of the restored one: an open editor, an Undo record, a conversion. Stored drafts get the new ID in the same
 * transaction, so this lives in memory only, for as long as the database is open.
 *
 * An entry counts only while its old ID is gone and the new one is here. So it may be made before the transaction commits, and
 * nothing of one account can be found in the data of another.
 */
internal class MovedSubtasks {
    private val moved = MutableStateFlow(emptyMap<ChecklistItemId, ChecklistItemId>())

    fun move(from: ChecklistItemId, to: ChecklistItemId) = moved.update { known ->
        known.mapValues { (_, id) -> if (id == from) to else id } + (from to to)
    }

    /** The first ID of the subtask that was restored as [id], if it was given that one back. The caller checks what is there. */
    fun find(id: ChecklistItemId): ChecklistItemId? = moved.value[id]

    /** Those of [ids] that are another subtask now, with its ID. Inside the caller's transaction. */
    suspend fun of(ids: Collection<ChecklistItemId>, dao: TaskChecklistDao): Map<ChecklistItemId, ChecklistItemId> {
        val known = moved.value.takeIf { it.isNotEmpty() } ?: return emptyMap()
        return known.filterKeys { it in ids }.filter { (from, to) -> dao.findItem(from.value) == null && dao.findItem(to.value) != null }
    }
}
