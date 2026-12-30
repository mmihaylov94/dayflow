package app.dayflow.sync.conflict

import app.dayflow.task.ChangeScope
import app.dayflow.task.ConversionSource
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskDraft
import kotlinx.coroutines.flow.Flow

enum class ConflictAction {
    KEEP_MINE,
    KEEP_OTHER,
    RESTORE,
    RESTORE_ONE_OFF,
    DISCARD,
    APPLY_AGAIN,
    DELETE_COPY,
    KEEP_COPY,
    KEEP_ONE_OFF,
    DISMISS,
    DELETE_AGAIN,
    RECREATE,
    DELETE_DUPLICATE,
    COMPLETE_AGAIN,
    REOPEN,
}

/** Only [Done] closes the entry. Every other outcome wrote nothing to the planner and leaves the entry open. */
sealed interface ResolveOutcome {
    data object Done : ResolveOutcome

    /**
     * The choice needs an edit first: open the editor with [draft], for a new task when [taskId] is null, and save it
     * through [ConflictResolver.closeWith]. [scope] is what the change applied to; [source] is the subtask a new task is
     * converted from; [rule] is the rule the change broke, if one did.
     */
    data class OpenEditor(
        val conflictId: String,
        val taskId: String?,
        val draft: TaskDraft,
        val scope: ChangeScope? = null,
        val source: ConversionSource? = null,
        val rule: String? = null,
    ) : ResolveOutcome {
        /** Never the values. */
        override fun toString() = "OpenEditor(conflictId=$conflictId, taskId=$taskId, scope=$scope, rule=$rule)"
    }

    /** The entry was already closed. */
    data object Gone : ResolveOutcome

    /** The row changed since the user saw the entry, which now shows the newest values. The user chooses again. */
    data object ChangedMeanwhile : ResolveOutcome

    /** The row the choice is about does not exist any more. Discard closes the entry. */
    data object RowMissing : ResolveOutcome

    /** [open] of [total] subtasks are open: ask what to do with them and resolve again with the answer. */
    data class NeedsSubtaskChoice(val open: Int, val total: Int) : ResolveOutcome

    /** The change does not fit the current data, and no editor can mend it. [rule] is the broken rule, if it has a name. */
    data class Refused(val rule: String?) : ResolveOutcome

    /** What would be discarded is being sent right now. It can be tried again after the next synchronization. */
    data object Busy : ResolveOutcome
}

/** Carries out the user's choice as an ordinary change and closes the entry in the same transaction. */
interface ConflictResolver {
    /** Every open entry with what its page shows, oldest first; again whenever an entry or a row changes. */
    fun observe(): Flow<List<ConflictDetails>>

    /**
     * [seen] is the [ConflictDetails.version] on the page: a choice made for older values changes nothing. [choice] answers
     * [ResolveOutcome.NeedsSubtaskChoice]. A failure throws, and nothing of the choice is stored.
     */
    suspend fun resolve(id: String, action: ConflictAction, seen: Int? = null, choice: OpenSubtaskChoice? = null): ResolveOutcome

    /** How many rows with later changes, besides what the entry shows, [ConflictAction.DISCARD] would also take back. */
    suspend fun alsoDiscarded(id: String): Int

    /**
     * Runs the [save] of the editor that [ResolveOutcome.OpenEditor] opened and, if its result [isSaved], closes the entry in
     * the same transaction. [save] calls the repository directly and must not start a coroutine elsewhere. An entry that is
     * closed already does not stop the save.
     */
    suspend fun <R> closeWith(id: String, isSaved: (R) -> Boolean, save: suspend () -> R): R
}
