package app.dayflow.reminder

import android.util.Log
import app.dayflow.backup.InMemoryPostRestoreNotice
import app.dayflow.backup.PendingRestoreMarker
import app.dayflow.backup.PostRestoreNotice
import app.dayflow.backup.ReminderSync
import app.dayflow.data.TaskRepository
import app.dayflow.task.CategoryId
import app.dayflow.task.MAX_HORIZON_DAYS
import app.dayflow.task.MISSED_REMINDER_WINDOW
import app.dayflow.task.ReconcileReason
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.planReminders
import app.dayflow.task.resolveReminderInstant
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** Reminder generation reaches this many days past today, so a −6-day offset is generated before it is due (C-1). */
internal const val REMINDER_GENERATION_DAYS = 14

/** The daily wake alarm's local time. */
internal val DAILY_WAKE_TIME = LocalTime(0, 5)

/**
 * Whether reminders show now. [PAUSED]: the tasks here are not those of whoever uses the app. [PAUSED_SIGN_IN]: they are, but
 * the session has ended, which one notification says.
 */
enum class ReminderMode { RUN, PAUSED, PAUSED_SIGN_IN }

/**
 * Keeps the platform alarms and notifications in line with the stored reminders. Every entry point runs under one
 * mutex, so a check and an alarm delivery never interleave (C-4). Call it off the main thread; it throws storage
 * failures to the caller.
 *
 * Passed reminders (C-5 and the 24-hour window): a reminder whose time has passed is posted, from its alarm or as a
 * missed reminder, only when all of these hold: the task exists and is unfinished, its reminder still equals the value
 * the alarm carried, that value is not recorded as delivered, it is at most [MISSED_REMINDER_WINDOW] late, and the task
 * was not reopened after the reminder time ([Task.reopenedAt] null or at or before it). The last rule keeps a task that
 * was completed and then reopened after its reminder time from firing, even when no check saw it completed and an
 * inexact alarm is still pending. Edits, moves and other changes after the reminder time do not suppress a late
 * delivery (F1-1).
 *
 * An undated reminder's text is its category's current name, looked up through [categoryName] when it is posted
 * (AC-CS51), so a rename shows on the next notification; null (the category is not in the catalog) posts the title only.
 *
 * Post-restore recovery (v2 section 5, D-148): a restore writes [journal] (the backup's delivered marks) before its
 * transaction and the pending-restore marker ([pending]) inside it. Every entry point first finishes a committed
 * restore whose reminder work did not run ([recoverPendingRestoreLocked]): it merges the journal's marks, runs a
 * data-change check, clears the marker and the journal, and raises [notice] when the restore was committed by an
 * earlier process. So a Boot, time-change or AppStart check after process death merges the marks before it plans
 * missed reminders.
 *
 * While [isPaused], the data is about to be removed from this device (a confirmed logout, P-71): checks and alarms do
 * nothing and a restore is refused. Only [clearAll] works. It is asked under the mutex.
 *
 * While [mode] is not [ReminderMode.RUN], nothing about the tasks shows either (D-225): checks and alarms remove what is
 * showing and leave the records and the alarms as they are, so the check after the sign-in ([ReconcileReason.SignedIn])
 * delivers what was missed. The first one in a [ReminderMode.PAUSED_SIGN_IN] posts one notification, if the tasks want any
 * reminder; the next [ReminderMode.RUN] or [ReminderMode.PAUSED] removes it.
 */
class ReminderReconciler(
    private val repository: TaskRepository,
    private val categoryName: suspend (CategoryId) -> String?,
    private val store: ScheduledReminderStore,
    private val alarms: ReminderAlarms,
    private val notifications: ReminderNotifications,
    private val clock: Clock = Clock.System,
    private val timeZone: () -> TimeZone = TimeZone::currentSystemDefault,
    private val pending: PendingRestoreMarker = PendingRestoreMarker.None,
    private val journal: RestoreJournal = InMemoryRestoreJournal(),
    private val notice: PostRestoreNotice = InMemoryPostRestoreNotice(),
    private val isPaused: () -> Boolean = { false },
    private val mode: suspend () -> ReminderMode = { ReminderMode.RUN },
) {
    private val mutex = Mutex()

    /** Restores committed by this process ([replaceData]); their recovery never raises the relaunch notice. */
    private val liveRestoreIds = mutableSetOf<Long>()

    /**
     * Alarm values that were due while the recovery was unfinished and the journal could not be read (F001-2a), posted
     * by [deliverHeldLocked] once a recovery finishes. In memory only: after process death only a following Boot or
     * time-change check (a [ReconcileReason.deliversMissed] reason) delivers the value, as missed, from the scheduled
     * record it was kept in; an AppStart check does not, and the value is pruned once it is more than 24 hours late.
     */
    private val held = mutableMapOf<TaskId, LocalDateTime>()

    /**
     * One full check for [reason]:
     * 1. generates occurrences of the series with a reminder template through today + [REMINDER_GENERATION_DAYS]
     *    ([TaskRepository.prepareReminderOccurrences]); series without one are generated only when browsed (D-36, R1-1);
     * 2. plans the alarms ([planReminders]);
     * 3. cancels and sets alarms and replaces the scheduled record (passed values that may still fire stay in it until
     *    they are delivered, cancelled or more than 24 hours late);
     * 4. posts missed reminders, for [ReconcileReason.deliversMissed] reasons only;
     * 5. cancels showing notifications of tasks that are finished, deleted or no longer have a reminder, and of tasks
     *    whose current reminder is not the value recorded as delivered (the reminder changed after it was shown, F1-2);
     * 6. sets the daily wake alarm while a series with a reminder template is active, and cancels it otherwise.
     */
    suspend fun reconcile(reason: ReconcileReason) = mutex.withLock {
        if (isPaused() || !mayShowLocked()) return@withLock
        recoverPendingRestoreLocked()
        reconcileLocked(reason)
    }

    /** Brings the pause of [mode] about, or its end, and returns whether reminders may show. */
    private suspend fun mayShowLocked(): Boolean {
        val mode = mode()
        if (mode != ReminderMode.RUN) notifications.showingTaskIds().forEach(notifications::cancel)
        if (mode != ReminderMode.PAUSED_SIGN_IN) {
            notifications.cancelSignIn()
            if (store.isSignInPosted) store.isSignInPosted = false
        } else if (!store.isSignInPosted && expectsReminders() && notifications.postSignIn()) {
            store.isSignInPosted = true
        }
        return mode == ReminderMode.RUN
    }

    /**
     * Handles [taskId]'s alarm carrying [reminderAt]: posts it when the rules above hold, records it as delivered,
     * removes it from the scheduled record and then runs a full check ([ReconcileReason.AlarmFired]), all under the
     * mutex.
     */
    suspend fun deliverFromAlarm(taskId: TaskId, reminderAt: LocalDateTime) = mutex.withLock {
        if (isPaused() || !mayShowLocked()) return@withLock
        // A failed recovery is logged. While it is unfinished, a value recorded as delivered in the pending restore's
        // journal entry (the restored backup's marks, not merged yet) counts as delivered too (F001-2a); only when the
        // marker itself cannot be read does every entry count. When the journal cannot be read, the value is held and
        // posted after the recovery finishes ([deliverHeldLocked]).
        val journaled = journaledValues(recoverLogged(), taskId)
        val now = clock.now()
        val zone = timeZone()
        val task = repository.getTask(taskId)
        val at = reminderAt.resolveReminderInstant(zone)
        val due = at <= now + EARLY_TOLERANCE
        if (task != null && task.reminderAt == reminderAt && store.delivered()[taskId] != reminderAt && due &&
            isDeliverable(task, at, now)
        ) {
            when {
                journaled == null -> held[taskId] = reminderAt
                reminderAt !in journaled -> post(task, at, now, zone)
            }
        }
        // A held value keeps its scheduled entry, so after process death a following Boot or time-change check still
        // delivers it as missed (an AppStart check does not).
        if (due && store.scheduled()[taskId] == reminderAt && held[taskId] != reminderAt) store.removeScheduled(taskId)
        reconcileLocked(ReconcileReason.AlarmFired)
    }

    /** This device's delivered marks, read under the mutex (a backup export includes them). */
    suspend fun deliveredSnapshot(): Map<TaskId, LocalDateTime> = mutex.withLock { store.delivered() }

    /**
     * Replaces all data through [commit] (backup restore [restoreId], v2 section 5), all under the mutex, so no alarm
     * delivery or check interleaves with the swap (D-148):
     * 1. finishes an earlier pending restore, if any (a failure is logged: this restore supersedes it);
     * 2. records [restoredDelivered] (the backup's marks) in the journal, before the transaction;
     * 3. runs [commit], which writes the pending-restore marker inside its transaction and advances the data epoch after
     *    the commit. When it throws, the exception is rethrown; if it rolled back (the marker does not name
     *    [restoreId]), this restore's journal entry is cleared first, having touched nothing else, so the old alarms
     *    and records still match the old data; if it committed or the marker cannot be read, the entry is kept for the
     *    next check's recovery;
     * 4. after the commit, non-cancellably: merges the marks into the delivered record ([mergeDeliveredMarks]), runs a
     *    full check with [ReconcileReason.DataChanged] semantics (no missed reminder is delivered; this device's alarms
     *    for gone or changed tasks are cancelled, restored future reminders are scheduled once, notifications of
     *    vanished tasks are cancelled) and clears the marker and the journal.
     *
     * Returns [ReminderSync.Done], or [ReminderSync.Pending] when step 4 failed: the data is committed and the marker
     * stays, so the next check retries. Its writes carry no data epoch and are never superseded.
     */
    suspend fun replaceData(
        restoreId: Long,
        restoredDelivered: Map<TaskId, LocalDateTime>,
        commit: suspend () -> Unit,
    ): ReminderSync = mutex.withLock {
        check(!isPaused()) { "The data is being removed from this device" }
        recoverLogged()
        journal.write(restoreId, restoredDelivered)
        liveRestoreIds += restoreId
        try {
            commit()
        } catch (e: Throwable) {
            // [commit] may throw after its transaction committed (for example a cancellation delivered when Room's
            // connection block returns, or an error in the caller's code after the store call): the journal then belongs
            // to a committed restore and stays for the next check's recovery (F001 finding 5). It is cleared only when
            // the marker shows this restore did not commit; an unreadable marker keeps it (a stale entry is discarded by
            // the next recovery or the next check without a marker).
            if (!markerNamesLocked(restoreId)) {
                journal.clear(restoreId)
                liveRestoreIds -= restoreId
            }
            throw e
        }
        withContext(NonCancellable) { applyRecoveryLocked(restoreId, notify = false) }
    }

    /**
     * Removes the planner's data through [clear] and then everything reminders left on this device: alarms, showing
     * notifications, both records, the restore journal and the notice of a restore. All under the mutex: a check or a local
     * restore that is running ends first, and none comes in between. When [clear] returns false it removed nothing, and
     * everything here stays, too; so does this answer it. Safe to repeat. An alarm that no record names finds no task and
     * shows nothing.
     */
    suspend fun clearAll(clear: suspend () -> Boolean): Boolean = mutex.withLock {
        if (!clear()) return@withLock false
        // The alarms go before the record that names them.
        store.scheduled().keys.forEach(alarms::cancel)
        alarms.cancelDailyWake()
        notifications.cancelAll()
        store.clear()
        journal.clearIfPresent()
        notice.consume()
        held.clear()
        liveRestoreIds.clear()
        true
    }

    /**
     * Whether the current data wants notifications: an unfinished task with a reminder after now, or a series with a
     * reminder template that is still active today (the daily wake's rule). A backup restore reports "notifications
     * unavailable" from it (minor 5).
     */
    suspend fun expectsReminders(): Boolean {
        val now = clock.now()
        val zone = timeZone()
        if (repository.hasActiveReminderTemplate(now.toLocalDateTime(zone).date)) return true
        return repository.reminderCandidates().any { task ->
            task.reminderAt?.let { it.resolveReminderInstant(zone) > now } == true
        }
    }

    /**
     * Whether the committed pending-restore marker names [restoreId]; true when it cannot be read (unknown counts as
     * committed, so its journal is kept). Read non-cancellably: it runs while a cancellation may be propagating.
     */
    private suspend fun markerNamesLocked(restoreId: Long): Boolean = withContext(NonCancellable) {
        try {
            pending.pendingRestoreId() == restoreId
        } catch (e: Exception) {
            Log.w(REMINDER_LOG_TAG, "The pending-restore marker could not be read after restore $restoreId failed", e)
            true
        }
    }

    /** How [recoverLogged] ended. */
    private sealed interface Recovery {
        /** Nothing is pending: no marker, or its recovery finished. */
        data object Finished : Recovery

        /** The marker names restore [id], whose recovery failed. */
        data class Unfinished(val id: Long) : Recovery

        /** The marker could not be read, so which restore is pending is unknown. */
        data object MarkerUnreadable : Recovery
    }

    /** [recoverPendingRestoreLocked], logging a failure instead of throwing it. */
    private suspend fun recoverLogged(): Recovery {
        val id = try {
            pending.pendingRestoreId()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(REMINDER_LOG_TAG, "The pending-restore marker could not be read; the next check retries", e)
            return Recovery.MarkerUnreadable
        }
        return try {
            recoverLocked(id)
            Recovery.Finished
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(REMINDER_LOG_TAG, "Post-restore reminder recovery failed; the next check retries", e)
            // Without a marker the journal's entries are stale: nothing is pending.
            if (id == null) Recovery.Finished else Recovery.Unfinished(id)
        }
    }

    /**
     * The values recorded as delivered for [taskId] while [recovery] is unfinished: none when it finished; the pending
     * restore's own entry when the marker names it (an older entry left by a rolled-back restore is ignored, F001
     * finding 2); every entry only when the marker cannot be read. Null when the journal cannot be read.
     */
    private fun journaledValues(recovery: Recovery, taskId: TaskId): Set<LocalDateTime>? = try {
        when (recovery) {
            Recovery.Finished -> emptySet()
            is Recovery.Unfinished -> setOfNotNull(journal.read(recovery.id)?.get(taskId))
            Recovery.MarkerUnreadable -> journal.allMarks().mapNotNullTo(HashSet()) { it[taskId] }
        }
    } catch (e: Exception) {
        Log.w(REMINDER_LOG_TAG, "The restore journal could not be read; the reminder of $taskId is held", e)
        null
    }

    /**
     * Posts the alarm values held while the recovery was unfinished and the journal unreadable, once the recovery has
     * finished (the marks are merged): each only while it is still its task's reminder, not recorded as delivered and
     * deliverable now; then removes it from the scheduled record. Every held value is dropped either way.
     */
    private suspend fun deliverHeldLocked() {
        if (held.isEmpty()) return
        val values = held.toMap()
        held.clear()
        val now = clock.now()
        val zone = timeZone()
        val delivered = store.delivered()
        values.forEach { (taskId, reminderAt) ->
            val task = repository.getTask(taskId)
            val at = reminderAt.resolveReminderInstant(zone)
            if (task != null && task.reminderAt == reminderAt && delivered[taskId] != reminderAt &&
                isDeliverable(task, at, now)
            ) {
                post(task, at, now, zone)
            }
            if (store.scheduled()[taskId] == reminderAt) store.removeScheduled(taskId)
        }
    }

    /**
     * Under the mutex: finishes a committed restore whose reminder work has not run. Cheap when there is no marker; a
     * journal without a marker belongs to a restore that never committed and is discarded. Throws
     * [RecoveryPendingException] when the work failed, leaving the marker for the next call.
     */
    private suspend fun recoverPendingRestoreLocked() = recoverLocked(pending.pendingRestoreId())

    /** [recoverPendingRestoreLocked] for the marker value [id] already read (null: no marker). */
    private suspend fun recoverLocked(id: Long?) {
        if (id == null) {
            journal.clearIfPresent()
        } else if (applyRecoveryLocked(id, notify = id !in liveRestoreIds) == ReminderSync.Pending) {
            throw RecoveryPendingException(id)
        }
        deliverHeldLocked()
    }

    /**
     * Merges restore [id]'s journaled marks (a missing journal skips the merge), runs an untagged data-change check,
     * clears the marker and the journal, and raises the notice when [notify]. A failure is logged and reported as
     * [ReminderSync.Pending], with the marker kept.
     */
    private suspend fun applyRecoveryLocked(id: Long, notify: Boolean): ReminderSync = try {
        val marks = journal.read(id) ?: run {
            Log.w(REMINDER_LOG_TAG, "No reminder journal for restore $id; delivered marks are not merged")
            emptyMap()
        }
        val restored = repository.reminderCandidates().associate { it.id to it.reminderAt }
        store.replaceDelivered(mergeDeliveredMarks(store.delivered(), marks, restored))
        reconcileLocked(ReconcileReason.DataChanged)
        pending.clearPendingRestore(id)
        // Every entry goes: this one is merged, and an earlier restore's entry (kept when a later one rolled back,
        // F001-2b) is superseded by this committed restore.
        journal.clearIfPresent()
        liveRestoreIds -= id
        if (notify) notice.raise()
        ReminderSync.Done
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(REMINDER_LOG_TAG, "Reminder work after restore $id failed; the next check retries", e)
        ReminderSync.Pending
    }

    private suspend fun reconcileLocked(reason: ReconcileReason) {
        val now = clock.now()
        val zone = timeZone()
        val today = now.toLocalDateTime(zone).date
        repository.prepareReminderOccurrences(
            today,
            today.plus(minOf(REMINDER_GENERATION_DAYS, MAX_HORIZON_DAYS), DateTimeUnit.DAY),
        )

        val candidates = repository.reminderCandidates()
        val delivered = store.delivered()
        val plan = planReminders(candidates, now, zone, store.scheduled(), delivered, reason)

        plan.cancel.forEach(alarms::cancel)
        plan.schedule.forEach(alarms::set)
        val byId = candidates.associateBy { it.id }
        store.replaceScheduled(
            plan.schedule.associate { it.taskId to it.reminderAt } +
                plan.pending.associateWith { checkNotNull(byId.getValue(it).reminderAt) },
        )

        plan.deliverNow.forEach { task ->
            val reminder = checkNotNull(task.reminderAt)
            val at = reminder.resolveReminderInstant(zone)
            if (isDeliverable(task, at, now)) post(task, at, now, zone)
        }

        val showing = notifications.showingTaskIds()
        showing.filterNot { it in byId }.forEach(notifications::cancel)
        // A showing notification is current only while its task's reminder equals the delivered mark. The mark is read
        // again here, after this check's own missed deliveries were posted, so those stay (CF-1); a missing mark counts
        // as stale.
        val current = store.delivered()
        showing.filter { id -> id in byId && byId.getValue(id).reminderAt != current[id] }.forEach(notifications::cancel)
        // A delivered mark is only needed while the task keeps that reminder value and stays unfinished.
        val kept = current.filter { (id, value) -> byId[id]?.reminderAt == value }
        if (kept.size != current.size) store.replaceDelivered(kept)

        if (repository.hasActiveReminderTemplate(today)) {
            alarms.setDailyWake(nextDailyWake(now, zone))
        } else {
            alarms.cancelDailyWake()
        }
    }

    /** At most 24 hours late, and the task was not reopened after its reminder time (see the class rules). */
    private fun isDeliverable(task: Task, at: Instant, now: Instant): Boolean =
        !task.isCompleted && now - at <= MISSED_REMINDER_WINDOW && task.reopenedAt.let { it == null || it <= at }

    private suspend fun post(task: Task, at: Instant, now: Instant, zone: TimeZone) {
        // Only an undated reminder shows its category; a dated one shows its planned label and needs no lookup.
        val name = if (task.dueDate == null) categoryName(task.categoryId) else null
        notifications.post(task, name, now.toLocalDateTime(zone).date, shownAt = at)
        store.markDelivered(task.id, checkNotNull(task.reminderAt))
    }

    private companion object {
        /** An alarm up to this early still delivers; the next check reschedules it otherwise (and the mark stops a repeat). */
        val EARLY_TOLERANCE = 1.minutes
    }
}

/**
 * The delivered record after a restore (minor 4): for every task with a mark on this [device] or in the [backup], keep
 * the value equal to the restored task's current reminder ([restoredReminders], unfinished tasks only), otherwise the
 * device's value, otherwise the backup's. The next check then prunes every mark that does not match its task.
 */
internal fun mergeDeliveredMarks(
    device: Map<TaskId, LocalDateTime>,
    backup: Map<TaskId, LocalDateTime>,
    restoredReminders: Map<TaskId, LocalDateTime?>,
): Map<TaskId, LocalDateTime> = (device.keys + backup.keys).associateWith { id ->
    val current = restoredReminders[id]
    val onDevice = device[id]
    val inBackup = backup[id]
    when {
        onDevice != null && onDevice == current -> onDevice
        inBackup != null && inBackup == current -> inBackup
        else -> onDevice ?: checkNotNull(inBackup)
    }
}

/** The next local [DAILY_WAKE_TIME] strictly after [now] in [zone]. */
internal fun nextDailyWake(now: Instant, zone: TimeZone): Instant {
    val today = now.toLocalDateTime(zone).date
    val todayWake = LocalDateTime(today, DAILY_WAKE_TIME).resolveReminderInstant(zone)
    return if (todayWake > now) todayWake else LocalDateTime(today.plus(1, DateTimeUnit.DAY), DAILY_WAKE_TIME)
        .resolveReminderInstant(zone)
}

/** A committed restore's reminder work failed again; the check that found it is skipped and the next one retries. */
class RecoveryPendingException(val restoreId: Long) :
    IllegalStateException("Reminder work after restore $restoreId is still pending")
