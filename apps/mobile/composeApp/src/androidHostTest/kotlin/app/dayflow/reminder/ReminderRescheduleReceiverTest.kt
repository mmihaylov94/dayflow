package app.dayflow.reminder

import android.app.AlarmManager
import android.content.Intent
import android.os.Looper
import app.dayflow.task.ReconcileReason
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestReminderHostApplication::class)
class ReminderRescheduleReceiverTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    @Test
    fun eachSystemBroadcastMapsToItsCheckAndOthersAreIgnored() {
        assertEquals(ReconcileReason.Boot, reconcileReasonFor(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(ReconcileReason.PackageReplaced, reconcileReasonFor(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(ReconcileReason.TimeZoneChanged, reconcileReasonFor(Intent.ACTION_TIMEZONE_CHANGED))
        assertEquals(ReconcileReason.TimeChanged, reconcileReasonFor("android.intent.action.TIME_SET"))
        assertEquals(
            ReconcileReason.ExactPermissionChanged,
            reconcileReasonFor(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
        )
        assertNull(reconcileReasonFor(Intent.ACTION_DATE_CHANGED))
        assertNull(reconcileReasonFor(null))
    }

    /** A reminder at 09:00 whose alarm was set, then missed (device off): its record entry survives, the alarm does not. */
    private suspend fun missedReminder(title: String = "Call the bank"): app.dayflow.task.Task {
        val task = h.create(title, reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.context.getSystemService(AlarmManager::class.java).cancel(checkNotNull(assertNotNull(h.alarmFor(task.id)).operation))
        return task
    }

    @Test
    fun bootDeliversAMissedReminderUpToADayLateExactlyOnce() = runTest {
        val task = missedReminder()
        h.clock.now = instant("2026-12-08T08:30:00Z")

        h.reconciler.reconcile(ReconcileReason.AppStart) // a start-up check never delivers late, and keeps the entry
        assertEquals(0, h.posts.get())
        h.reconciler.reconcile(ReconcileReason.Boot)
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(1, h.posts.get())
        assertNotNull(h.notificationOf(task.id))
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.delivered())
        assertEquals(emptyMap(), h.store.scheduled())
    }

    @Test
    fun aMissedReminderMoreThanADayLateIsDroppedOnBoot() = runTest {
        val task = missedReminder()
        h.clock.now = instant("2026-12-08T09:01:00Z")

        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(0, h.posts.get())
        assertNull(h.notificationOf(task.id))
        assertEquals(emptyMap(), h.store.scheduled())
        assertNull(h.alarmFor(task.id))
    }

    @Test
    fun timeAndZoneChangesDeliverMissedRemindersButOtherChecksDoNot() = runTest {
        val byTime = missedReminder("By time change")
        val byZone = missedReminder("By zone change")
        h.clock.now = instant("2026-12-07T12:00:00Z")

        listOf(
            ReconcileReason.DataChanged, ReconcileReason.Resume, ReconcileReason.PackageReplaced,
            ReconcileReason.ExactPermissionChanged, ReconcileReason.DailyWake,
        ).forEach { h.reconciler.reconcile(it) }
        assertEquals(0, h.posts.get())

        h.reconciler.reconcile(ReconcileReason.TimeChanged)
        assertNotNull(h.notificationOf(byTime.id))
        assertNotNull(h.notificationOf(byZone.id))
        h.reconciler.reconcile(ReconcileReason.TimeZoneChanged)
        assertEquals(2, h.posts.get())
    }

    @Test
    fun aReminderNeverScheduledIsNeverDeliveredLate() = runTest {
        val task = h.create("Created after its time", reminder = "2026-12-07T07:00")

        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(0, h.posts.get())
        assertNull(h.alarmFor(task.id))
    }

    @Test
    fun aWestwardZoneChangeAfterDeliveryDoesNotFireAgain() = runTest {
        val task = h.create("Call", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T09:00:00Z")
        h.fire(assertNotNull(h.alarmFor(task.id)))
        assertEquals(1, h.posts.get())

        h.zone = kotlinx.datetime.TimeZone.of("America/New_York") // 09:00 local is now five hours ahead
        h.reconciler.reconcile(ReconcileReason.TimeZoneChanged)

        assertNull(h.alarmFor(task.id))
        h.clock.now = instant("2026-12-07T14:00:00Z")
        h.reconciler.reconcile(ReconcileReason.TimeChanged)
        assertEquals(1, h.posts.get())
    }

    @Test
    fun aMissedReminderExactlyADayLateIsStillDelivered() = runTest {
        val task = missedReminder()
        h.clock.now = instant("2026-12-08T09:00:00Z")

        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(1, h.posts.get())
        assertNotNull(h.notificationOf(task.id))
    }

    @Test
    fun anEditOrMoveAfterItsTimeStillDeliversLateOnce() = runTest {
        val edited = missedReminder("Edited after")
        val moved = missedReminder("Moved after")
        h.clock.now = instant("2026-12-07T09:30:00Z")
        h.repository.editTask(
            edited.id,
            app.dayflow.task.TaskDraft(
                "Edited after, renamed",
                edited.category.id,
                null,
                edited.weekStart,
                reminderAt = LocalDateTime.parse("2026-12-07T09:00"),
            ),
            today = h.clock.today(h.zone),
        )
        h.repository.moveTasks(setOf(moved.id), checkNotNull(moved.weekStart).next())
        h.clock.now = instant("2026-12-07T10:00:00Z")

        h.reconciler.reconcile(ReconcileReason.Boot)
        assertEquals(2, h.posts.get())
        h.reconciler.reconcile(ReconcileReason.TimeChanged)

        assertEquals(2, h.posts.get(), "one post per task, none repeated")
        assertNotNull(h.notificationOf(edited.id))
        assertNotNull(h.notificationOf(moved.id))
        val value = LocalDateTime.parse("2026-12-07T09:00")
        assertEquals(mapOf(edited.id to value, moved.id to value), h.store.delivered())
    }

    @Test
    fun aReopenAfterItsTimeSuppressesTheBootDelivery() = runTest {
        val task = missedReminder()
        h.clock.now = instant("2026-12-07T09:30:00Z")
        h.repository.completeTask(task.id)
        h.clock.now = instant("2026-12-07T09:40:00Z")
        h.repository.reopenTask(task.id)
        h.clock.now = instant("2026-12-07T10:00:00Z")

        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(0, h.posts.get())
        assertNull(h.notificationOf(task.id))
        assertEquals(emptyMap(), h.store.delivered())
    }

    @Test
    fun movingEastAfterTheReminderTimeInTheNewZoneDeliversOnceAndNeverAgain() = runTest {
        h.clock.now = instant("2026-12-06T12:00:00Z")
        val task = h.create("Call", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(instant("2026-12-07T09:00:00Z").toEpochMilliseconds(), h.alarmFor(task.id)?.triggerAtTime)

        // 08:00Z; in Sofia (UTC+2) the reminder's 09:00 was 07:00Z, an hour ago.
        h.clock.now = instant("2026-12-07T08:00:00Z")
        h.zone = kotlinx.datetime.TimeZone.of("Europe/Sofia")
        h.reconciler.reconcile(ReconcileReason.TimeZoneChanged)
        h.reconciler.reconcile(ReconcileReason.TimeZoneChanged)
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertEquals(1, h.posts.get())
        assertNotNull(h.notificationOf(task.id))
        assertNull(h.alarmFor(task.id))
        assertEquals(mapOf(task.id to LocalDateTime.parse("2026-12-07T09:00")), h.store.delivered())
    }

    @Test
    fun theRegisteredReceiverRunsTheBootCheckThroughTheHost() = runTest {
        (h.context as TestReminderHostApplication).reminderReconciler = h.reconciler
        val task = h.create("After boot", reminder = "2026-12-08T09:00")

        ReminderRescheduleReceiver().onReceive(h.context, Intent(Intent.ACTION_BOOT_COMPLETED))
        ReminderRescheduleReceiver().onReceive(h.context, Intent("app.dayflow.UNRELATED"))
        shadowOf(Looper.getMainLooper()).idle()

        withContext(Dispatchers.Default) {
            withTimeout(5.seconds) { while (h.alarmFor(task.id) == null) delay(20) }
        }
    }
}
