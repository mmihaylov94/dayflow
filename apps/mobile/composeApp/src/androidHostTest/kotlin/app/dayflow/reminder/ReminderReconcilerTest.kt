package app.dayflow.reminder

import app.dayflow.data.CategoryRepository
import app.dayflow.testing.TestCategories
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.MAX_SCHEDULED_REMINDERS
import app.dayflow.task.ReconcileReason
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import app.dayflow.backup.InMemoryPostRestoreNotice
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.RoomBackupStore
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/**
 * A real file-backed repository with the real reconciler, store, alarms (Robolectric's AlarmManager) and notifications.
 * [clock] and [zone] drive the reconciler; [posts] counts every notification post (each builds one open-task intent).
 */
internal class ReminderHarness(start: Instant, var zone: TimeZone = TimeZone.UTC) {
    val context: Application = ApplicationProvider.getApplicationContext()
    private val databases = TestDatabases()
    val clock = TestClock(start)
    val database = databases.open(databases.newName())
    /** One data epoch for the harness's repositories and backup store, as [app.dayflow.data.createDayflowStorage] wires. */
    val epoch = DataEpochCounter()
    val repository = TaskRepository(database, clock, epoch = epoch)
    val categories = CategoryRepository(database, clock, epoch)
    val backupStore = RoomBackupStore(database, epoch = epoch)
    val journal = InMemoryRestoreJournal()
    val notice = InMemoryPostRestoreNotice()
    val store = ScheduledReminderStore(context)
    val posts = AtomicInteger(0)
    /** Whether reminders show, as the account says. */
    var mode: suspend () -> ReminderMode = { ReminderMode.RUN }
    val notifications = ReminderNotifications(
        context, android.R.drawable.ic_dialog_info, "Reminders", "Reminders",
        openTaskIntent = { id ->
            posts.incrementAndGet()
            Intent(Intent.ACTION_VIEW, Uri.parse(openTaskUri(id)))
        },
        signInTitle = "Sign in to get reminders",
        openAppIntent = { Intent(Intent.ACTION_MAIN) },
    )
    val reconciler = ReminderReconciler(
        repository, { categories.getCategory(it)?.name }, store, ReminderAlarms(context), notifications, clock, { zone },
        pending = backupStore, journal = journal, notice = notice, mode = { mode() },
    )
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private val alarmShadow = shadowOf(alarmManager)
    val notificationManager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    fun close() = databases.closeAndDeleteAll()

    fun reminderAlarms(): List<ShadowAlarmManager.ScheduledAlarm> =
        alarmShadow.scheduledAlarms.filter { intentOf(it).action == ReminderAlarmReceiver.ACTION_REMINDER }

    fun alarmFor(id: TaskId): ShadowAlarmManager.ScheduledAlarm? =
        reminderAlarms().singleOrNull { intentOf(it).data == ReminderAlarms.reminderUri(id) }

    fun dailyAlarm(): ShadowAlarmManager.ScheduledAlarm? =
        alarmShadow.scheduledAlarms.singleOrNull { intentOf(it).action == ReminderAlarmReceiver.ACTION_DAILY_RECONCILE }

    fun intentOf(alarm: ShadowAlarmManager.ScheduledAlarm): Intent = shadowOf(alarm.operation).savedIntent

    /**
     * Delivers [alarm] to the receiver's handler, as the platform would at its trigger time; like the platform, it first
     * drops the one-shot alarm it delivers.
     */
    suspend fun fire(alarm: ShadowAlarmManager.ScheduledAlarm) {
        val intent = intentOf(alarm)
        alarmManager.cancel(checkNotNull(alarm.operation))
        handleAlarm(reconciler, intent)
    }

    /** The showing reminder notification of [id], or null. */
    fun notificationOf(id: TaskId): Notification? = shadowOf(notificationManager).getNotification(id.value, ReminderNotifications.NOTIFICATION_ID)

    suspend fun create(
        title: String,
        reminder: String?,
        due: String? = null,
        repeat: RepeatRule? = null,
        week: WeekStart? = WeekStart.containing(LocalDate.parse(due ?: "2026-12-07")),
        category: Category = TestCategories.WORK_TASKS,
    ): Task = assertIs<TaskCreated>(
        repository.createTask(
            TaskDraft(
                title = title,
                categoryId = category.id,
                notes = null,
                weekStart = week,
                dueDate = due?.let(LocalDate::parse),
                repeat = repeat?.let(::RepeatSchedule),
                reminderAt = reminder?.let(LocalDateTime::parse),
            ),
            clock.today(zone),
            TaskId.random(),
        ),
    ).task
}

internal fun instant(text: String): Instant = Instant.parse(text)

@RunWith(RobolectricTestRunner::class)
class ReminderReconcilerTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    @Test
    fun exactAccessSetsOneExactWakeUpAlarmPerTaskAtTheLocalTime() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val task = h.create("Call the bank", reminder = "2026-12-08T09:30")

        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        val alarm = assertNotNull(h.alarmFor(task.id))
        assertEquals(1, h.reminderAlarms().size, "setting again replaces the task's alarm")
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertTrue(alarm.allowWhileIdle)
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, alarm.windowLengthMs)
        assertEquals(instant("2026-12-08T09:30:00Z").toEpochMilliseconds(), alarm.triggerAtTime)
        assertEquals("2026-12-08T09:30", h.intentOf(alarm).getStringExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT))
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-08T09:30")), h.store.scheduled())
    }

    @Test
    fun withoutExactAccessTheAlarmIsInexactButStillSet() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val task = h.create("Call the bank", reminder = "2026-12-08T09:30")

        h.reconciler.reconcile(ReconcileReason.DataChanged)

        val alarm = assertNotNull(h.alarmFor(task.id))
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
        assertTrue(alarm.allowWhileIdle)
        assertEquals(instant("2026-12-08T09:30:00Z").toEpochMilliseconds(), alarm.triggerAtTime)
    }

    @Test
    fun atMostFiftyAlarmsAreSetEarliestFirst() = runTest {
        val tasks = (0 until MAX_SCHEDULED_REMINDERS + 2).map { i ->
            val minute = i.toString().padStart(2, '0')
            h.create("Task $i", reminder = "2026-12-08T10:$minute")
        }

        h.reconciler.reconcile(ReconcileReason.DataChanged)

        assertEquals(MAX_SCHEDULED_REMINDERS, h.reminderAlarms().size)
        assertNull(h.alarmFor(tasks.last().id))
        assertNotNull(h.alarmFor(tasks.first().id))
        assertEquals(MAX_SCHEDULED_REMINDERS, h.store.scheduled().size)
    }

    @Test
    fun aTimeZoneChangeReschedulesToTheSameWallClockTime() = runTest {
        val task = h.create("Call the bank", reminder = "2026-12-08T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(instant("2026-12-08T09:00:00Z").toEpochMilliseconds(), h.alarmFor(task.id)?.triggerAtTime)

        h.zone = TimeZone.of("America/New_York")
        h.reconciler.reconcile(ReconcileReason.TimeZoneChanged)

        assertEquals(instant("2026-12-08T14:00:00Z").toEpochMilliseconds(), h.alarmFor(task.id)?.triggerAtTime)
        assertEquals(1, h.reminderAlarms().size)
    }

    @Test
    fun completingCancelsTheAlarmAndTheRecordAndAReopenedPassedReminderNeverFires() = runTest {
        val task = h.create("Call the bank", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(h.alarmFor(task.id))

        h.repository.completeTask(task.id)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNull(h.alarmFor(task.id))
        assertEquals(emptyMap(), h.store.scheduled())

        h.clock.now = instant("2026-12-07T09:30:00Z")
        h.repository.reopenTask(task.id)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertNull(h.alarmFor(task.id))
        assertEquals(0, h.posts.get())
    }

    @Test
    fun reopenedAfterItsTimeAPendingInexactAlarmDoesNotPost() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val task = h.create("Call the bank", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        val alarm = assertNotNull(h.alarmFor(task.id))

        // 09:10: the inexact alarm has not fired yet; a data-change check leaves it pending and keeps the record.
        h.clock.now = instant("2026-12-07T09:10:00Z")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(h.alarmFor(task.id))
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.scheduled())

        // Complete and reopen with no check in between, then the late alarm arrives.
        h.clock.now = instant("2026-12-07T09:20:00Z")
        h.repository.completeTask(task.id)
        h.repository.reopenTask(task.id)
        h.clock.now = instant("2026-12-07T09:40:00Z")
        h.fire(alarm)
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(0, h.posts.get())
        assertEquals(emptyMap(), h.store.scheduled())
    }

    @Test
    fun aLateInexactAlarmOfAnUntouchedTaskStillPosts() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val task = h.create("Call the bank", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        val alarm = assertNotNull(h.alarmFor(task.id))

        h.clock.now = instant("2026-12-07T09:10:00Z")
        h.reconciler.reconcile(ReconcileReason.Resume)
        h.clock.now = instant("2026-12-07T09:40:00Z")
        h.fire(alarm)

        assertEquals(1, h.posts.get())
        assertNotNull(h.notificationOf(task.id))
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.delivered())
    }

    @Test
    fun showingNotificationsOfFinishedOrDeletedTasksAreCancelled() = runTest {
        val done = h.create("Done later", reminder = "2026-12-07T09:00")
        val deleted = h.create("Deleted later", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")
        h.fire(assertNotNull(h.alarmFor(done.id)))
        h.fire(assertNotNull(h.alarmFor(deleted.id)))
        assertNotNull(h.notificationOf(done.id))
        assertNotNull(h.notificationOf(deleted.id))

        h.repository.completeTask(done.id)
        h.repository.deleteTask(deleted.id)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        assertNull(h.notificationOf(done.id))
        assertNull(h.notificationOf(deleted.id))
        assertEquals(emptyMap(), h.store.delivered())
    }

    @Test
    fun theDailyWakeExistsOnlyWhileASeriesWithAReminderTemplateIsActive() = runTest {
        h.create("One-off", reminder = "2026-12-08T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNull(h.dailyAlarm(), "a one-off reminder needs no daily wake")

        val weekly = h.create("Water plants", reminder = "2026-12-09T09:00", due = "2026-12-10", repeat = RepeatRule.WEEKLY)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        val daily = assertNotNull(h.dailyAlarm())
        assertEquals(instant("2026-12-08T00:05:00Z").toEpochMilliseconds(), daily.triggerAtTime)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, daily.windowLengthMs)

        h.repository.deleteTask(weekly.id, ChangeScope.THIS_AND_FOLLOWING)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNull(h.dailyAlarm())
    }

    @Test
    fun weeklyMinusOneDayOffsetDeliversForTenDaysWithoutTheApp() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // Due Thursdays, reminder Wednesdays 09:00. Only the alarms run: the daily wake and the reminder alarms.
        h.create("Water plants", reminder = "2026-12-09T09:00", due = "2026-12-10", repeat = RepeatRule.WEEKLY)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        val end = instant("2026-12-07T08:00:00Z") + 10.days
        while (true) {
            val next = (h.reminderAlarms() + listOfNotNull(h.dailyAlarm())).minByOrNull { it.triggerAtTime } ?: break
            val at = Instant.fromEpochMilliseconds(next.triggerAtTime)
            if (at > end) break
            h.clock.now = at
            h.fire(next)
        }

        val expected = listOf("2026-12-09T09:00", "2026-12-16T09:00").map(LocalDateTime::parse)
        assertEquals(expected, h.store.delivered().values.sorted())
        assertEquals(expected.size, h.posts.get())
        assertNotNull(h.dailyAlarm(), "the series is still active")
        val pending = h.reminderAlarms().map { h.intentOf(it).getStringExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT) }
        assertTrue("2026-12-23T09:00" in pending, "next week's reminder already exists and is set: $pending")
    }

    @Test
    fun dailyMinusOneOffsetDeliversEveryDayForTenDaysAcrossReboot() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // Due every day, reminder the day before at 09:00 (offset -1). Only alarms run; the device reboots once. Created on
        // Mon 7 Dec, the series starts that day (plan revision 003 section A), so 8 Dec's reminder (7 Dec 09:00) is the first.
        h.create("Take vitamins", reminder = "2026-12-08T09:00", due = "2026-12-09", repeat = RepeatRule.DAILY)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        val end = instant("2026-12-07T08:00:00Z") + 10.days
        val rebootAt = instant("2026-12-11T12:00:00Z")
        var rebooted = false
        while (true) {
            val next = (h.reminderAlarms() + listOfNotNull(h.dailyAlarm())).minByOrNull { it.triggerAtTime } ?: break
            val at = Instant.fromEpochMilliseconds(next.triggerAtTime)
            if (!rebooted && at > rebootAt) {
                h.clock.now = rebootAt
                h.reconciler.reconcile(ReconcileReason.Boot)
                rebooted = true
                continue
            }
            if (at > end) break
            h.clock.now = at
            h.fire(next)
        }

        val expected = (7..16).map { LocalDateTime.parse("2026-12-${it.toString().padStart(2, '0')}T09:00") }
        assertTrue(rebooted)
        assertEquals(expected, h.store.delivered().values.sorted(), "one delivery per day, none twice, none missed")
        assertEquals(expected.size, h.posts.get())
        assertNotNull(h.dailyAlarm())
    }

    @Test
    fun bootAfterTenDaysOffDeliversOnlyTheLastDayAndSchedulesTheNext() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        h.create("Water plants", reminder = "2026-12-09T09:00", due = "2026-12-10", repeat = RepeatRule.WEEKLY)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        // The device is off, or the app never runs, for nine days; no check happens in between.
        h.clock.now = instant("2026-12-16T20:00:00Z")
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(listOf(LocalDateTime.parse("2026-12-16T09:00")), h.store.delivered().values.toList(), "9 Dec was over a day late")
        assertEquals(1, h.posts.get())
        val pending = h.reminderAlarms().map { h.intentOf(it).getStringExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT) }
        assertTrue("2026-12-23T09:00" in pending, "the next reminder is set: $pending")
        assertTrue("2026-12-09T09:00" !in pending && "2026-12-16T09:00" !in pending)
    }

    @Test
    fun backgroundChecksGenerateOnlySeriesWithAReminderTemplate() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // R1-1: a daily series without a reminder keeps D-36 (generated only when browsed); the weekly one with a
        // template keeps delivering. Ten days of alarms only: the daily wake and the reminder alarms.
        h.create("Stretch", reminder = null, due = "2026-12-07", repeat = RepeatRule.DAILY)
        h.create("Water plants", reminder = "2026-12-09T09:00", due = "2026-12-10", repeat = RepeatRule.WEEKLY)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        val end = instant("2026-12-07T08:00:00Z") + 10.days
        while (true) {
            val next = (h.reminderAlarms() + listOfNotNull(h.dailyAlarm())).minByOrNull { it.triggerAtTime } ?: break
            val at = Instant.fromEpochMilliseconds(next.triggerAtTime)
            if (at > end) break
            h.clock.now = at
            h.fire(next)
        }

        val rows = awaitMatching(h.repository.observeUnfinishedDueThrough(LocalDate.parse("2027-12-31"))) { true }
        // Only the first week, which the create itself generates (plan revision 003 section A): no background check adds more.
        assertEquals(
            (7..13).map { LocalDate.parse("2026-12-${it.toString().padStart(2, '0')}") },
            rows.filter { it.title == "Stretch" }.map { it.dueDate },
        )
        assertTrue(rows.count { it.title == "Water plants" } >= 4, "the template series is generated ahead: $rows")
        assertEquals(listOf("2026-12-09T09:00", "2026-12-16T09:00").map(LocalDateTime::parse), h.store.delivered().values.sorted())
    }

    @Test
    fun theChecksSurviveAStorageErrorAndRunTheStartUpCheckOnce() = runTest {
        var subscriptions = 0
        val candidates = flow {
            subscriptions++
            when (subscriptions) {
                1 -> throw IllegalStateException("disk I/O error before the first emission")
                2 -> {
                    emit(emptyList<Task>())
                    delay(1_000)
                    throw IllegalStateException("disk I/O error after a change")
                }
                else -> {
                    emit(emptyList())
                    awaitCancellation()
                }
            }
        }
        val reasons = mutableListOf<ReconcileReason>()

        backgroundScope.launch { runReminderChecks(candidates, { reasons += it }, debounceMillis = 300, retryDelayMillis = 5_000) }
        advanceTimeBy(20_000)
        runCurrent()

        assertEquals(listOf(ReconcileReason.AppStart, ReconcileReason.DataChanged), reasons)
        assertEquals(3, subscriptions, "each error is followed by one new observation")
    }

    @Test
    fun theNextDailyWakeIsTheNextLocalFiveMinutesPastMidnight() {
        val london = TimeZone.of("Europe/London")
        assertEquals(instant("2026-12-08T00:05:00Z"), nextDailyWake(instant("2026-12-07T08:00:00Z"), london))
        assertEquals(instant("2026-12-07T00:05:00Z"), nextDailyWake(instant("2026-12-07T00:02:00Z"), london))
        assertEquals(instant("2027-06-01T23:05:00Z"), nextDailyWake(instant("2027-06-01T12:00:00Z"), london))
        assertEquals(instant("2026-12-08T00:05:00Z"), nextDailyWake(instant("2026-12-07T00:05:00Z") + 1.minutes, london))
    }
}
