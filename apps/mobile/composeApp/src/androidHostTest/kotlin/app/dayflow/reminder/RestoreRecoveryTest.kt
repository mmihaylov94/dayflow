package app.dayflow.reminder

import app.dayflow.backup.ReminderSync
import app.dayflow.backup.populatedSnapshot
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Post-restore recovery (rev 002 section 6.5, owner answer Q3): a restore that committed but whose reminder work did
 * not run (the process died) is finished by the next reconciler entry point, which merges the journaled delivered
 * marks, reschedules, clears the marker and the journal and raises the one-time notice.
 */
@RunWith(RobolectricTestRunner::class)
class RestoreRecoveryTest {
    private val h = ReminderHarness(kotlin.time.Instant.parse("2026-12-07T08:00:00Z"))
    private val restored = populatedSnapshot().copy(reminderDelivery = emptyList())
    private val t2 = TaskId("t2")
    private val t2Reminder = LocalDateTime.parse("2026-12-08T09:30")

    @AfterTest
    fun tearDown() = h.close()

    /** The commit happened in an earlier process: journal written, data and marker committed, nothing after. */
    private suspend fun commitWithoutReminderWork(id: Long, marks: Map<TaskId, LocalDateTime> = emptyMap()) {
        h.journal.write(id, marks)
        h.backupStore.replaceAll(restored, id)
        assertEquals(id, h.backupStore.pendingRestoreId())
    }

    @Test
    fun theFirstCheckAfterBootFinishesTheRestore() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val deviceTask = h.create("Device task", reminder = "2026-12-08T10:00")
            h.reconciler.reconcile(ReconcileReason.DataChanged)
            assertNotNull(h.alarmFor(deviceTask.id))
            commitWithoutReminderWork(7L, mapOf(t2 to t2Reminder))

            h.reconciler.reconcile(ReconcileReason.Boot)

            assertNull(h.backupStore.pendingRestoreId(), "the marker is cleared")
            assertNull(h.journal.read(7L), "the journal is cleared")
            assertTrue(h.notice.pending.value, "the one-time notice is raised")
            assertNull(h.alarmFor(deviceTask.id), "the old device's alarm is cancelled")
            assertEquals(t2Reminder, h.store.delivered()[t2], "the journaled mark is merged")
            assertEquals(0, h.posts.get(), "no missed reminder is delivered")
        }
    }

    @Test
    fun anAlarmDeliveryRecoversBeforeItDelivers() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val deviceTask = h.create("Device task", reminder = "2026-12-07T08:30")
            h.reconciler.reconcile(ReconcileReason.DataChanged)
            commitWithoutReminderWork(8L)

            h.reconciler.deliverFromAlarm(deviceTask.id, LocalDateTime.parse("2026-12-07T08:30"))

            assertNull(h.backupStore.pendingRestoreId())
            assertTrue(h.notice.pending.value)
            assertEquals(0, h.posts.get(), "the task is gone from the restored data")
            assertNotNull(h.alarmFor(t2), "the restored future reminder is scheduled")
        }
    }

    @Test
    fun aJournalWithoutAMarkerBelongsToARestoreThatNeverCommitted() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.journal.write(9L, mapOf(t2 to t2Reminder))

            h.reconciler.reconcile(ReconcileReason.DataChanged)

            assertNull(h.journal.read(9L))
            assertFalse(h.notice.pending.value)
            assertEquals(emptyMap(), h.store.delivered())
        }
    }

    @Test
    fun aLiveRestoreFinishesItsOwnReminderWorkWithoutTheNotice() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val sync = h.reconciler.replaceData(3L, mapOf(t2 to t2Reminder)) { h.backupStore.replaceAll(restored, 3L) }

            assertEquals(ReminderSync.Done, sync)
            assertNull(h.backupStore.pendingRestoreId())
            assertNull(h.journal.read(3L))
            assertFalse(h.notice.pending.value, "the restore screen reports a live restore itself")
            assertEquals(t2Reminder, h.store.delivered()[t2])
        }
    }

    @Test
    fun aLiveRestoreFinishesAnEarlierPendingOneFirst() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            commitWithoutReminderWork(4L)

            h.reconciler.replaceData(5L, emptyMap()) { h.backupStore.replaceAll(restored, 5L) }

            assertNull(h.backupStore.pendingRestoreId())
            assertNull(h.journal.read(4L))
            assertNull(h.journal.read(5L))
            assertTrue(h.notice.pending.value, "the earlier, unreported restore raises the notice")
        }
    }
}
