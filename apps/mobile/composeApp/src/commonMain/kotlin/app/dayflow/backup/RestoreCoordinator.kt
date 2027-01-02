package app.dayflow.backup

import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/** Whether the reminders caught up with a committed restore. */
enum class ReminderSync {
    /** The delivered marks were merged and a reminder check ran after the commit. */
    Done,

    /**
     * The data is restored but the reminder work failed; the marker stays and the next reminder check (at the latest the
     * next time Dayflow opens) finishes it. Distinct from [RestoreOutcome.Failed], where nothing was imported.
     */
    Pending,
}

/** The result of [BackupActions.restore]. */
sealed interface RestoreOutcome {
    /**
     * Every table was replaced. [notificationsUnavailable] and [exactTimingUnavailable] are read from the live access
     * after the commit and are set only when the restored data expects reminders (an unfinished task with a future
     * reminder or an active series reminder template). [reminderSync] says whether reminders caught up. None of them is
     * a failure.
     */
    data class Restored(
        val summary: BackupSummary,
        val notificationsUnavailable: Boolean,
        val exactTimingUnavailable: Boolean = false,
        val reminderSync: ReminderSync = ReminderSync.Done,
    ) : RestoreOutcome

    /**
     * The account's data and the data on this device were replaced by a restore while signed in. [summary] is null when the
     * private copy of the backup could no longer be read, so the device has the account's part of it only. The rest is as in
     * [Restored].
     */
    data class AccountRestored(
        val summary: BackupSummary?,
        val notificationsUnavailable: Boolean = false,
        val exactTimingUnavailable: Boolean = false,
        val reminderSync: ReminderSync = ReminderSync.Done,
    ) : RestoreOutcome

    /** The replacement failed and was rolled back: the data on this device is unchanged. */
    data object Failed : RestoreOutcome
}

/** Where a restore is (D-147). It governs only the UI and navigation; writes are checked by the data epoch. */
sealed interface RestoreState {
    data object Idle : RestoreState

    /** Restore [id] is running: the Backup screen stays in front and navigation and reminder taps wait. */
    data class Restoring(val id: Long) : RestoreState

    /** Committed or rolled back; the Backup result screen stays in front until acknowledged. Writes are open. */
    data class Finished(val id: Long, val outcome: RestoreOutcome) : RestoreState
}

/**
 * The process-wide restore state (v2 section 5, D-147), so a recreated screen or planner sees a restore that is
 * running or whose result has not been acknowledged. [dataEpoch] is the storage's data epoch, which advances when a
 * restore commits; the planner and the other ViewModels adopt a restore when it grows.
 *
 * The state is in memory only: process death in [RestoreState.Finished] loses the outcome, while the restored data and
 * draft are in the database and the reminder recovery runs from the pending-restore marker.
 */
class RestoreCoordinator(val dataEpoch: StateFlow<Long>, private val clock: Clock = Clock.System) {
    private val current = MutableStateFlow<RestoreState>(RestoreState.Idle)
    private val lastId = MutableStateFlow(0L)
    private val editors = MutableStateFlow(emptyList<OpenEditor>())

    val state: StateFlow<RestoreState> = current.asStateFlow()

    /**
     * Idle -> [RestoreState.Restoring] with a new id, returned; null when not Idle (another restore runs or its result
     * is still shown). Ids grow: `max(last + 1, now in ms)`, so they also differ across process restarts.
     */
    fun begin(): Long? {
        if (current.value != RestoreState.Idle) return null
        val id = lastId.updateAndGet { maxOf(it + 1, clock.now().toEpochMilliseconds()) }
        return if (current.compareAndSet(RestoreState.Idle, RestoreState.Restoring(id))) id else null
    }

    /**
     * As [begin], with the [storedId] of a restore that an earlier try or process has started, so that what it left behind is
     * recognized. Later ids are greater than it. False when not Idle.
     */
    fun begin(storedId: Long): Boolean {
        if (!current.compareAndSet(RestoreState.Idle, RestoreState.Restoring(storedId))) return false
        lastId.update { maxOf(it, storedId) }
        return true
    }

    /** Restoring [id] -> Idle without a result: nothing was replaced, and it is tried again later. Ignored for another id. */
    fun release(id: Long) {
        current.compareAndSet(RestoreState.Restoring(id), RestoreState.Idle)
    }

    /** A planner with an [editor] of its own is there. A second one can come before the first is gone, and either can stay. */
    fun addEditor(editor: OpenEditor) = editors.update { it + editor }

    /** The planner of [editor] is gone. */
    fun removeEditor(editor: OpenEditor) = editors.update { it - editor }

    /** Has every open editor store its draft, and says what came of it: of several, the answer that needs the most care. */
    suspend fun flushDraft(): DraftFlush = editors.value.maxOfOrNull { it.store() } ?: DraftFlush.NOTHING

    /** As [flushDraft], for a planner that is taken down ([OpenEditor.keep]). */
    internal suspend fun keepDrafts(): DraftFlush = editors.value.maxOfOrNull { it.keep() } ?: DraftFlush.NOTHING

    /** Whether an editor holds something that is only on the screen. For any thread; it waits for nothing. */
    val hasUnstoredText: Boolean get() = editors.value.any { it.hasUnstoredText }

    /** Restoring [id] -> Finished with [outcome]; ignored for another id. */
    fun finish(id: Long, outcome: RestoreOutcome) {
        current.compareAndSet(RestoreState.Restoring(id), RestoreState.Finished(id, outcome))
    }

    /**
     * Done, Back on the result, Cancel or Try again on a failure: Finished [id] -> Idle. Returns true exactly once, and
     * only when the data was replaced ([RestoreOutcome.Restored] or [RestoreOutcome.AccountRestored]): the caller then reopens
     * the stored draft.
     */
    fun acknowledge(id: Long): Boolean {
        val finished = current.value as? RestoreState.Finished ?: return false
        if (finished.id != id || !current.compareAndSet(finished, RestoreState.Idle)) return false
        return finished.outcome != RestoreOutcome.Failed
    }

    /** Finished -> Idle without a reload: the data that the result is about leaves this device with its account. */
    fun forgetResult() {
        val finished = current.value as? RestoreState.Finished ?: return
        current.compareAndSet(finished, RestoreState.Idle)
    }

    /** Suspends while a restore is [RestoreState.Restoring]; returns the state after it (Idle or Finished). */
    suspend fun awaitNotRestoring(): RestoreState = current.first { it !is RestoreState.Restoring }
}

/**
 * The one-time "Backup restored" notice (owner answer Q3): raised by the reminder recovery when it finishes a restore
 * that committed in an earlier process, shown once by the planner, then consumed. Device-local, never exported.
 * Android: `SharedPreferencesPostRestoreNotice`.
 */
interface PostRestoreNotice {
    val pending: StateFlow<Boolean>

    fun raise()

    /** Called by the planner after it showed the message once. */
    fun consume()
}

/** A [PostRestoreNotice] kept in memory (tests and hosts without persistent storage). */
class InMemoryPostRestoreNotice(initial: Boolean = false) : PostRestoreNotice {
    private val state = MutableStateFlow(initial)

    override val pending: StateFlow<Boolean> = state.asStateFlow()

    override fun raise() {
        state.value = true
    }

    override fun consume() {
        state.value = false
    }
}
