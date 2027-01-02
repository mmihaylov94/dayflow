package app.dayflow.goals.ui

import app.dayflow.backup.DraftFlush
import app.dayflow.data.GoalFormDraft
import app.dayflow.data.GoalFormDraftStore
import app.dayflow.data.repeatingOnReset
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.task.Task
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** As long as a pause between two words, like the task editor's draft. */
private val WRITE_DELAY = 500.milliseconds

/**
 * Keeps the open goal form in [store], so that it outlives the process and a closed planner (OG11). Only what differs from the
 * values the form opened with is kept, and only for the account that [account] names; without one nothing is.
 *
 * One write runs at a time: a newer one, and the removal, first end the one before. [launch] starts a write of the screen's
 * data epoch and [form] is the form as it is now.
 */
internal class GoalFormKeeper(
    private val store: GoalFormDraftStore?,
    private val account: suspend () -> String?,
    private val epochs: StateFlow<Long>?,
    private val launch: (suspend CoroutineScope.() -> Unit) -> Job,
    private val form: () -> GoalFormState?,
) {
    private var writing: Job? = null
    private var removal: Job? = null

    /** What was stored last; null while nothing is known to be. */
    private var stored: GoalFormDraft? = null

    /** The account the open form belongs to, asked for once. */
    private var owner: String? = null

    /** Something in the form changed: it is written a moment after the last change. */
    fun onChanged() {
        if (store == null) return
        writing?.cancel()
        writing = launch {
            delay(WRITE_DELAY)
            write()
        }
    }

    /** Writes the form now, for an app that goes to the background. */
    fun flush() {
        if (store == null || form() == null) return
        val before = writing
        writing = launch {
            before?.cancelAndJoin()
            write()
        }
    }

    /** Writes the form now and says what became of it, for a planner that closes. */
    suspend fun keep(): DraftFlush {
        val open = form() ?: return DraftFlush.NOTHING
        if (store == null) return if (open.isChanged) DraftFlush.FAILED else DraftFlush.NOTHING
        val before = writing
        var flush: DraftFlush? = null
        val write = launch {
            before?.cancelAndJoin()
            flush = write()
        }
        writing = write
        write.join()
        return flush ?: if (writing !== write) DraftFlush.SUPERSEDED else DraftFlush.CANCELLED
    }

    /** The form was saved, discarded or given up with its goal: nothing of it comes back. */
    fun remove() {
        val before = writing
        forget()
        if (store == null) return
        removal = launch {
            before?.cancelAndJoin()
            clear(store)
        }
    }

    /** The form went with the data it belonged to, and so did what was stored. */
    fun forget() {
        writing?.cancel()
        writing = null
        stored = null
        owner = null
    }

    /** The form that was read from the store opens as it was kept. */
    fun adopt(draft: GoalFormDraft) {
        stored = draft
        owner = draft.accountId
    }

    private suspend fun write(): DraftFlush {
        val store = store ?: return DraftFlush.FAILED
        removal?.join()
        val form = form() ?: return DraftFlush.NOTHING
        if (!form.isChanged) {
            if (stored != null) clear(store)
            stored = null
            return DraftFlush.NOTHING
        }
        return try {
            val account = owner ?: account()?.also { owner = it } ?: return DraftFlush.FAILED
            val draft = form.toStoredDraft(account)
            if (draft == stored) return DraftFlush.UNCHANGED
            epochs.repeatingOnReset { store.save(draft) }
            stored = draft
            DraftFlush.STORED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DraftFlush.FAILED // The next change, or the next stop, writes again.
        }
    }

    private suspend fun clear(store: GoalFormDraftStore) {
        try {
            epochs.repeatingOnReset { store.clear() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Opening it again drops a form whose goal has all of it.
        }
    }
}

private fun GoalFormState.toStoredDraft(accountId: String) =
    GoalFormDraft(accountId, goalId, newGoalId, toDraft(), initial, baseline, links)

/** The kept form as it was, with the tasks [linked] in it. */
internal fun GoalFormDraft.toForm(linked: List<Task>): GoalFormState = values.toForm(goalId, newGoalId).copy(
    initial = initial,
    baseline = baseline,
    linked = linked,
    unlinked = links.unlinked,
)

/** The form of a goal that is gone: a new goal, under another ID, with the same text and the tasks [linked] in it. */
internal fun GoalDraft.toFormOfNewGoal(linked: List<Task>): GoalFormState = toForm(goalId = null, GoalId.random()).copy(
    initial = GoalDraft(name = "", kind = GoalKind.NUMERIC),
    linked = linked,
    isFromDeletedGoal = true,
    focus = GoalFormFocus.NAME,
)

/** A form that shows these values and opened with them. */
internal fun GoalDraft.toForm(goalId: GoalId?, newGoalId: GoalId) = GoalFormState(
    goalId = goalId,
    newGoalId = newGoalId,
    name = name,
    kind = kind,
    targetText = targetText,
    unit = unit,
    currentText = currentText,
    description = description,
    plan = plan,
    startDate = startDate,
    targetDate = targetDate,
    status = status,
    initial = this,
)
