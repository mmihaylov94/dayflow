package app.dayflow.reminder

import android.app.AlarmManager
import android.content.Intent
import app.dayflow.task.ReconcileReason
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Follow-up F001, regression tests for PR 19's owner review.
 *
 * F1-1: a delayed (inexact) alarm still delivers its reminder after an unrelated edit or move made between the reminder
 * time and the alarm's arrival; the cases that must stay suppressed stay suppressed. F1-2: changing a delivered
 * reminder's value takes the old notification down, leaves other tasks' notifications alone and delivers the new value
 * once. These assert behaviour (posts, alarms, showing notifications), not how the reconciler tells the cases apart.
 *
 * The "completed, then reopened after the reminder time with no check in between" suppression case is
 * `ReminderReconcilerTest.reopenedAfterItsTimeAPendingInexactAlarmDoesNotPost`.
 */
@RunWith(RobolectricTestRunner::class)
class ReminderFollowUpF001Test {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    private val at1000 = LocalDateTime.parse("2026-12-07T10:00")

    /** A task with a 10:00 reminder whose inexact alarm is set; the clock is then 10:00:30 and the alarm still pending. */
    private suspend fun pendingAt1000(title: String = "Call the bank"): Pair<Task, Intent> {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val task = h.create(title, reminder = "2026-12-07T10:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        val alarm = assertNotNull(h.alarmFor(task.id))
        h.clock.now = instant("2026-12-07T10:00:30Z")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(h.alarmFor(task.id), "still pending after a check at 10:00:30")
        assertEquals(0, h.posts.get())
        return task to h.intentOf(alarm)
    }

    private fun draft(task: Task, notes: String? = task.notes, reminder: LocalDateTime? = task.reminderAt) =
        TaskDraft(task.title, task.category.id, notes, task.weekStart, task.dueDate, reminderAt = reminder)

    /** Delivers the old alarm's broadcast late, at 10:05, as the platform would. */
    private suspend fun oldAlarmArrives(intent: Intent) {
        h.clock.now = instant("2026-12-07T10:05:00Z")
        handleAlarm(h.reconciler, intent)
    }

    // F1-1 (a) and (b): these deliver, and are expected to fail until F1-1 is fixed

    @Test
    fun anEditOfNotesBeforeTheLateAlarmStillDeliversOnce() = runTest {
        val (task, intent) = pendingAt1000()

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.editTask(task.id, draft(task, notes = "Ask about fees"), today = h.clock.today(h.zone))
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        oldAlarmArrives(intent)

        assertEquals(1, h.posts.get(), "the delayed reminder is delivered after a notes-only edit")
        assertNotNull(h.notificationOf(task.id))
        assertEquals(mapOf(task.id to at1000), h.store.delivered())

        handleAlarm(h.reconciler, intent)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(1, h.posts.get(), "the same alarm again posts nothing")
    }

    @Test
    fun theSameAlarmObjectFiredTwiceAfterANotesEditPostsOnce() = runTest {
        val (task, _) = pendingAt1000()
        val alarm = assertNotNull(h.alarmFor(task.id))

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.editTask(task.id, draft(task, notes = "Ask about fees"), today = h.clock.today(h.zone))
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T10:05:00Z")
        h.fire(alarm)
        h.fire(alarm)

        assertEquals(1, h.posts.get())
    }

    @Test
    fun aMoveToAnotherWeekBeforeTheLateAlarmStillDeliversOnce() = runTest {
        val (task, intent) = pendingAt1000()

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.moveTasks(setOf(task.id), checkNotNull(task.weekStart).next())
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        oldAlarmArrives(intent)

        assertEquals(1, h.posts.get(), "the delayed reminder is delivered after the task moved to another week")
        assertNotNull(h.notificationOf(task.id))
        assertEquals(mapOf(task.id to at1000), h.store.delivered())

        handleAlarm(h.reconciler, intent)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(1, h.posts.get(), "the same alarm again posts nothing")
    }

    // F1-1 (c): suppression that must hold before and after the fix

    @Test
    fun aDeletedTaskPostsNothingWhenTheLateAlarmArrives() = runTest {
        val (task, intent) = pendingAt1000()

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.deleteTask(task.id)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        oldAlarmArrives(intent)

        assertEquals(0, h.posts.get())
        assertNull(h.notificationOf(task.id))
    }

    @Test
    fun aCompletedTaskPostsNothingWhenTheLateAlarmArrives() = runTest {
        val (task, intent) = pendingAt1000()

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.completeTask(task.id)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        oldAlarmArrives(intent)

        assertEquals(0, h.posts.get())
        assertNull(h.notificationOf(task.id))
    }

    @Test
    fun aRemovedReminderPostsNothingWhenTheOldAlarmArrives() = runTest {
        val (task, intent) = pendingAt1000()

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.editTask(task.id, draft(task, reminder = null), today = h.clock.today(h.zone))
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        oldAlarmArrives(intent)

        assertEquals(0, h.posts.get())
        assertNull(h.notificationOf(task.id))
        assertNull(h.alarmFor(task.id))
    }

    @Test
    fun aReminderChangedToTomorrowIgnoresTheOldAlarmAndKeepsTomorrows() = runTest {
        val (task, intent) = pendingAt1000()

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.editTask(task.id, draft(task, reminder = LocalDateTime.parse("2026-12-08T10:00")), today = h.clock.today(h.zone))
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        oldAlarmArrives(intent)

        assertEquals(0, h.posts.get())
        assertNull(h.notificationOf(task.id))
        assertEquals(1, h.reminderAlarms().size)
        assertEquals(instant("2026-12-08T10:00:00Z").toEpochMilliseconds(), h.alarmFor(task.id)?.triggerAtTime)
    }

    // F1-2: changing a delivered reminder takes its old notification down

    @Test
    fun changingADeliveredReminderRemovesOnlyItsOldNotification() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val a = h.create("Task A", reminder = "2026-12-07T10:00")
        val b = h.create("Task B", reminder = "2026-12-07T10:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T10:00:00Z")
        h.fire(assertNotNull(h.alarmFor(a.id)))
        h.fire(assertNotNull(h.alarmFor(b.id)))
        assertNotNull(h.notificationOf(a.id))
        assertNotNull(h.notificationOf(b.id))
        assertEquals(2, h.posts.get())

        h.clock.now = instant("2026-12-07T10:01:00Z")
        h.repository.editTask(a.id, draft(a, reminder = LocalDateTime.parse("2026-12-08T10:00")), today = h.clock.today(h.zone))
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        assertNull(h.notificationOf(a.id), "A's old notification is gone once its reminder changed")
        assertNotNull(h.notificationOf(b.id), "B's notification stays")
        assertEquals(setOf(b.id), h.notifications.showingTaskIds())
        assertEquals(1, h.reminderAlarms().size)
        assertEquals(instant("2026-12-08T10:00:00Z").toEpochMilliseconds(), h.alarmFor(a.id)?.triggerAtTime)

        h.clock.now = instant("2026-12-08T10:00:00Z")
        val tomorrow = assertNotNull(h.alarmFor(a.id))
        h.fire(tomorrow)
        assertEquals(3, h.posts.get(), "A posts once for its new value")
        assertNotNull(h.notificationOf(a.id))
        assertEquals(mapOf(a.id to LocalDateTime.parse("2026-12-08T10:00")), h.store.delivered().filterKeys { it == a.id })

        h.fire(tomorrow)
        assertEquals(3, h.posts.get(), "firing it again posts nothing")
    }

    // CF-1: one delivering check posts a missed reminder and cancels another task's stale notification

    /**
     * A's reminder (09:00) was missed with its alarm gone but its record entry kept; B's reminder (also 09:00) was
     * delivered and its notification shows, then B's reminder moved to tomorrow without a check since. One check for
     * [reason] at 09:30 must post A, leave A showing, and take B's stale notification down.
     */
    private suspend fun missedAndStale(reason: ReconcileReason) {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val a = h.create("Task A", reminder = "2026-12-07T09:00")
        val b = h.create("Task B", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.context.getSystemService(AlarmManager::class.java).cancel(checkNotNull(assertNotNull(h.alarmFor(a.id)).operation))
        h.clock.now = instant("2026-12-07T09:00:00Z")
        h.fire(assertNotNull(h.alarmFor(b.id)))
        assertNotNull(h.notificationOf(b.id))
        assertNull(h.notificationOf(a.id))
        assertEquals(1, h.posts.get())

        h.clock.now = instant("2026-12-07T09:30:00Z")
        h.repository.editTask(b.id, draft(b, reminder = LocalDateTime.parse("2026-12-08T09:00")), today = h.clock.today(h.zone))
        h.reconciler.reconcile(reason)

        assertEquals(2, h.posts.get(), "A's missed reminder is posted by the $reason check")
        assertNotNull(h.notificationOf(a.id), "A's notification is showing")
        assertEquals(mapOf(a.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.delivered().filterKeys { it == a.id })
        assertNull(h.notificationOf(b.id), "B's stale notification is cancelled by the same check")
        assertEquals(setOf(a.id), h.notifications.showingTaskIds())
        assertEquals(instant("2026-12-08T09:00:00Z").toEpochMilliseconds(), h.alarmFor(b.id)?.triggerAtTime)
    }

    @Test
    fun aTimeChangeCheckPostsAMissedReminderAndCancelsAStaleOne() = runTest { missedAndStale(ReconcileReason.TimeChanged) }

    @Test
    fun aBootCheckPostsAMissedReminderAndCancelsAStaleOne() = runTest { missedAndStale(ReconcileReason.Boot) }
}
