package app.dayflow.reminder

import app.dayflow.backup.ReminderSync
import app.dayflow.backup.emptySnapshot
import app.dayflow.backup.realTime
import app.dayflow.backup.series
import app.dayflow.backup.task
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [ReminderReconciler.replaceData] with the real [app.dayflow.data.TaskRepository] and a restored series with a
 * reminder template (rev 002 section 6.4): the post-commit check generates the series' occurrences (untagged writes
 * that are never superseded), schedules each future reminder once, posts nothing past and cancels the notification of
 * a task the backup does not have, all within the timeout.
 */
@RunWith(RobolectricTestRunner::class)
class ReplaceDataReminderTest {
    private val h = ReminderHarness(Instant.parse("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    @Test
    fun theCheckAfterTheCommitGeneratesSchedulesOnceAndPostsNothingPast() = runTest(timeout = 30.seconds) {
        realTime {
            val device = h.create("Device task", reminder = "2026-12-07T08:30")
            h.reconciler.reconcile(ReconcileReason.DataChanged)
            h.clock.advanceBy(31.minutes)
            h.fire(assertNotNull(h.alarmFor(device.id)))
            assertNotNull(h.notificationOf(device.id), "this device posted a reminder")
            val posts = h.posts.get()

            val snapshot = emptySnapshot.copy(
                taskSeries = listOf(
                    series("rs", repeatRule = "daily").copy(
                        categoryId = "work_tasks", generatedThrough = "2026-12-06", reminderOffsetDays = 0,
                        reminderTime = "09:00", endCount = null, untilDate = null,
                    ),
                ),
                tasks = listOf(task("past", reminderAt = "2026-12-07T08:00")),
            )

            val sync = h.reconciler.replaceData(1L, emptyMap()) { h.backupStore.replaceAll(snapshot, 1L) }

            assertEquals(ReminderSync.Done, sync)
            val occurrences = h.database.backupDao().tasks().filter { it.seriesId == "rs" }
            assertTrue(occurrences.isNotEmpty(), "the check generated the restored series' occurrences")
            assertEquals(posts, h.posts.get(), "nothing past is posted")
            assertNull(h.notificationOf(device.id), "the vanished task's notification is cancelled")
            assertNull(h.notificationOf(TaskId("past")))
            assertNull(h.backupStore.pendingRestoreId())

            val now = h.clock.now()
            val future = occurrences
                .filter { LocalDateTime.parse(checkNotNull(it.reminderAt)).toInstant(TimeZone.UTC) > now }
                .map { TaskId(it.id) }
                .toSet()
            assertTrue(TaskId(occurrences.single { it.occurrenceDate == "2026-12-07" }.id) in future)
            assertEquals(future, h.store.scheduled().keys, "every future restored reminder is planned")
            val alarms = h.reminderAlarms().map { h.intentOf(it).data }
            assertEquals(alarms.size, alarms.toSet().size, "each alarm is set once")
            assertNotNull(h.alarmFor(TaskId(occurrences.single { it.occurrenceDate == "2026-12-07" }.id)))

            h.reconciler.reconcile(ReconcileReason.DataChanged)
            assertEquals(alarms.toSet(), h.reminderAlarms().map { h.intentOf(it).data }.toSet(), "a later check keeps them")
            assertEquals(posts, h.posts.get())
        }
    }
}
