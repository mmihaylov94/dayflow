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
) {
    private val mutex = Mutex()

    /** Restores committed by this process ([replaceData]); their recovery never raises the relaunch notice. */
    private val liveRestoreIds = mutableSetOf<Long>()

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
        recoverPendingRestoreLocked()
        reconcileLocked(reason)
    }

    /**
     * Handles [taskId]'s alarm carrying [reminderAt]: posts it when the rules above hold, records it as delivered,
     * removes it from the scheduled record and then runs a full check ([ReconcileReason.AlarmFired]), all under the
     * mutex.
     */
    suspend fun deliverFromAlarm(taskId: TaskId, reminderAt: LocalDateTime) = mutex.withLock {
        // A failed recovery is logged; the delivery still checks the delivered record.
        recoverLogged()
        val now = clock.now()
        val zone = timeZone()
        val task = repository.getTask(taskId)
        val at = reminderAt.resolveReminderInstant(zone)
        val due = at <= now + EARLY_TOLERANCE
        if (task != null && task.reminderAt == reminderAt && store.delivered()[taskId] != reminderAt && due &&
            isDeliverable(task, at, now)
        ) {
            post(task, at, now, zone)
        }
        if (due && store.scheduled()[taskId] == reminderAt) store.removeScheduled(taskId)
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
     *    the commit. When it throws (rolled back), the journal is cleared and the exception rethrown, having touched
     *    nothing else, so the old alarms and records still match the old data;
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
        recoverLogged()
        journal.write(restoreId, restoredDelivered)
        liveRestoreIds += restoreId
        try {
            commit()
        } catch (e: Throwable) {
            journal.clear(restoreId)
            liveRestoreIds -= restoreId
            throw e
        }
        withContext(NonCancellable) { applyRecoveryLocked(restoreId, notify = false) }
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

    /** [recoverPendingRestoreLocked], logging a failure instead of throwing it. */
    private suspend fun recoverLogged() {
        try {
            recoverPendingRestoreLocked()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(REMINDER_LOG_TAG, "Post-restore reminder recovery failed; the next check retries", e)
        }
    }

    /**
     * Under the mutex: finishes a committed restore whose reminder work has not run. Cheap when there is no marker; a
     * journal without a marker belongs to a restore that never committed and is discarded. Throws
     * [RecoveryPendingException] when the work failed, leaving the marker for the next call.
     */
    private suspend fun recoverPendingRestoreLocked() {
        val id = pending.pendingRestoreId() ?: run {
            journal.clearIfPresent()
            return
        }
        if (applyRecoveryLocked(id, notify = id !in liveRestoreIds) == ReminderSync.Pending) {
            throw RecoveryPendingException(id)
        }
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
        journal.clear(id)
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
