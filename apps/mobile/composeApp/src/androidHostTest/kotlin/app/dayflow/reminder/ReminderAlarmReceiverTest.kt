package app.dayflow.reminder

import app.dayflow.testing.TestCategories
import android.app.Application
import android.app.Notification
import android.content.Intent
import android.os.Looper
import app.dayflow.task.Category
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskDraft
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The test process's Application: a [ReminderHost] whose reconciler each test supplies. */
class TestReminderHostApplication : Application(), ReminderHost {
    override lateinit var reminderReconciler: ReminderReconciler
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestReminderHostApplication::class)
class ReminderAlarmReceiverTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    private fun alarmIntent(taskId: String, reminderAt: String?): Intent =
        Intent(h.context, ReminderAlarmReceiver::class.java)
            .setAction(ReminderAlarmReceiver.ACTION_REMINDER)
            .setData(ReminderAlarms.reminderUri(app.dayflow.task.TaskId(taskId)))
            .apply { if (reminderAt != null) putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT, reminderAt) }

    @Test
    @Config(qualifiers = "en-rGB")
    fun anAlarmPostsOnceWithTheTaskIdTagTitleDueLabelAndOpenTaskIntent() = runTest {
        val task = h.create("Water plants", reminder = "2026-12-07T09:00", due = "2026-12-11")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")

        h.fire(assertNotNull(h.alarmFor(task.id)))
        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        assertEquals(1, h.posts.get(), "one value is delivered once")
        val notification = assertNotNull(h.notificationOf(task.id))
        assertEquals("Water plants", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Planned Fri 11 Dec", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(ReminderNotifications.CHANNEL_ID, notification.channelId)
        val content = shadowOf(notification.contentIntent).savedIntent
        assertEquals("dayflow://task/${task.id.value}", content.dataString)
        assertEquals(setOf(task.id), h.notifications.showingTaskIds())
        assertEquals(emptyMap(), h.store.scheduled())
    }

    /** F001 FU3: the notification's due date follows the configuration's locale; the app's own words stay English. */
    @Test
    @Config(qualifiers = "bg-rBG")
    fun theDueLabelUsesTheConfigurationLocale() = runTest {
        val task = h.create("Water plants", reminder = "2026-12-07T09:00", due = "2026-12-11")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")

        h.fire(assertNotNull(h.alarmFor(task.id)))
        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        val notification = assertNotNull(h.notificationOf(task.id))
        assertEquals("Planned пт, 11.12", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun withoutADueDateTheTextIsTheCategoryName() = runTest {
        val task = h.create("Stretch", reminder = "2026-12-07T09:00", category = TestCategories.FITNESS)
        h.clock.now = instant("2026-12-07T09:00:00Z")

        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        val notification = assertNotNull(h.notificationOf(task.id))
        assertEquals(TestCategories.FITNESS.name, notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun staleAlarmsPostNothing() = runTest {
        val deleted = h.create("Deleted", reminder = "2026-12-07T09:00")
        val completed = h.create("Completed", reminder = "2026-12-07T09:00")
        val changed = h.create("Changed", reminder = "2026-12-07T09:00")
        val delivered = h.create("Delivered", reminder = "2026-12-07T09:00")
        h.repository.deleteTask(deleted.id)
        h.repository.completeTask(completed.id)
        h.repository.editTask(
            changed.id,
            TaskDraft("Changed", TestCategories.WORK_TASKS.id, null, changed.weekStart, reminderAt = LocalDateTime.parse("2026-12-07T10:00")),
            today = h.clock.today(h.zone),
        )
        h.store.markDelivered(delivered.id, LocalDateTime.parse("2026-12-07T09:00"))
        h.clock.now = instant("2026-12-07T09:00:00Z")

        listOf(deleted, completed, changed, delivered).forEach { task ->
            handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))
        }

        assertEquals(0, h.posts.get())
        assertNotNull(h.alarmFor(changed.id), "the changed reminder is scheduled at its new time")
    }

    @Test
    fun anAlarmMoreThanADayLateIsRefusedAndOneWithinADayPosts() = runTest {
        val tooLate = h.create("Too late", reminder = "2026-12-07T09:00")
        val inTime = h.create("In time", reminder = "2026-12-07T09:30")
        h.clock.now = instant("2026-12-08T09:15:00Z")

        handleAlarm(h.reconciler, alarmIntent(tooLate.id.value, "2026-12-07T09:00"))
        handleAlarm(h.reconciler, alarmIntent(inTime.id.value, "2026-12-07T09:30"))

        assertNull(h.notificationOf(tooLate.id))
        assertNotNull(h.notificationOf(inTime.id))
        assertEquals(1, h.posts.get())
    }

    @Test
    fun anEarlyAlarmInTheCurrentZonePostsNothingAndIsRescheduled() = runTest {
        val task = h.create("Call", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.zone = kotlinx.datetime.TimeZone.of("America/New_York") // 09:00 there is 14:00Z
        h.clock.now = instant("2026-12-07T09:00:00Z")

        h.fire(assertNotNull(h.alarmFor(task.id)))

        assertEquals(0, h.posts.get())
        assertEquals(instant("2026-12-07T14:00:00Z").toEpochMilliseconds(), h.alarmFor(task.id)?.triggerAtTime)
    }

    @Test
    fun anAlarmDuringATimeChangeCheckIsDeliveredExactlyOnce() = runTest {
        val tasks = (0 until 20).map { h.create("Task $it", reminder = "2026-12-07T09:00") }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:30:00Z")

        withContext(Dispatchers.Default) {
            coroutineScope {
                tasks.forEach { task ->
                    launch { handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00")) }
                    launch { h.reconciler.reconcile(ReconcileReason.TimeChanged) }
                }
            }
        }

        assertEquals(tasks.size, h.posts.get())
        assertEquals(tasks.map { it.id }.toSet(), h.store.delivered().keys)
    }

    @Test
    fun oneValueRacingAlarmsAndEveryKindOfCheckPostsExactlyOnce() = runTest {
        val task = h.create("Call", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")

        withContext(Dispatchers.Default) {
            coroutineScope {
                repeat(10) {
                    launch { handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00")) }
                    launch { h.reconciler.reconcile(ReconcileReason.Boot) }
                    launch { h.reconciler.reconcile(ReconcileReason.TimeChanged) }
                    launch { h.reconciler.reconcile(ReconcileReason.TimeZoneChanged) }
                }
            }
        }

        assertEquals(1, h.posts.get())
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.delivered())
        assertEquals(emptyMap(), h.store.scheduled())
    }

    @Test
    fun aChangedReminderValueDeliversAgainButAnOldAlarmDoesNot() = runTest {
        val task = h.create("Call", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")
        h.fire(assertNotNull(h.alarmFor(task.id)))
        assertEquals(1, h.posts.get())

        h.repository.editTask(
            task.id,
            TaskDraft("Call", TestCategories.WORK_TASKS.id, null, task.weekStart, reminderAt = LocalDateTime.parse("2026-12-07T10:00")),
            today = h.clock.today(h.zone),
        )
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        val second = assertNotNull(h.alarmFor(task.id))
        assertEquals(instant("2026-12-07T10:00:00Z").toEpochMilliseconds(), second.triggerAtTime)
        h.clock.now = instant("2026-12-07T10:00:00Z")
        h.fire(second)
        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00")) // the first value's alarm, again
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(2, h.posts.get(), "once for each value")
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T10:00")), h.store.delivered())
    }

    @Test
    fun withNotificationsOffNothingCrashesAndTheValueIsNotRetried() = runTest {
        shadowOf(h.notificationManager).setNotificationsEnabled(false)
        val task = h.create("Quiet", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")

        h.fire(assertNotNull(h.alarmFor(task.id)))
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(1, h.posts.get())
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.delivered())
        assertNull(h.alarmFor(task.id))
    }

    @Test
    fun anUnreadableReminderAlarmOnlyRunsACheck() = runTest {
        val task = h.create("Call", reminder = "2026-12-07T09:00")
        h.clock.now = instant("2026-12-07T09:00:00Z")

        handleAlarm(h.reconciler, alarmIntent(task.id.value, reminderAt = null))
        handleAlarm(h.reconciler, alarmIntent(task.id.value, "not a time"))

        assertEquals(0, h.posts.get())
    }

    @Test
    fun theDailyActionRunsACheckThatSetsTheNextDailyWake() = runTest {
        h.create("Weekly", reminder = "2026-12-09T09:00", due = "2026-12-10", repeat = app.dayflow.task.RepeatRule.WEEKLY)
        h.clock.now = instant("2026-12-08T00:05:00Z")

        handleAlarm(h.reconciler, Intent(ReminderAlarmReceiver.ACTION_DAILY_RECONCILE))

        assertEquals(instant("2026-12-09T00:05:00Z").toEpochMilliseconds(), h.dailyAlarm()?.triggerAtTime)
        assertTrue(h.repository.reminderCandidates().any { it.dueDate == LocalDate.parse("2026-12-17") })
    }

    @Test
    fun theRegisteredReceiverHandsTheBroadcastToTheHostReconciler() = runTest {
        (h.context as TestReminderHostApplication).reminderReconciler = h.reconciler
        val task = h.create("Broadcast", reminder = "2026-12-07T09:00")
        h.clock.now = instant("2026-12-07T09:00:00Z")

        ReminderAlarmReceiver().onReceive(h.context, alarmIntent(task.id.value, "2026-12-07T09:00"))
        shadowOf(Looper.getMainLooper()).idle()

        withContext(Dispatchers.Default) {
            withTimeout(5.seconds) { while (h.notificationOf(task.id) == null) delay(20) }
        }
        assertEquals(1, h.posts.get())
    }
}
