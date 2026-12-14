package app.dayflow.reminder

import app.dayflow.backup.PendingRestoreMarker
import app.dayflow.backup.PostRestoreNotice
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreFaultInjector
import app.dayflow.backup.RestorePhase
import app.dayflow.backup.populatedSnapshot
import app.dayflow.backup.task
import androidx.room.useWriterConnection
import app.dayflow.data.RoomBackupStore
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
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

    /**
     * AC-BR18 (review M-3): a post-commit check that fails keeps the marker and the journal; every later check first
     * retries the recovery and skips its own work while it still fails ([RecoveryPendingException]); once the data reads
     * again, the next check recovers, clears the marker and the journal, and raises no notice (the restore screen of
     * this live restore reports it). The journaled mark equals t2's reminder, so t2 is delivered and neither planned
     * nor posted again; t5, a restored future reminder without a mark, is planned.
     */
    @Test
    fun aFailedPostCommitCheckIsRetriedByTheNextCheck() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val unreadable = restored.copy(
                tasks = restored.tasks.map { if (it.id == "t2") it.copy(reminderAt = "2026-12-08T25:99") else it } +
                    task("t5", reminderAt = "2026-12-09T10:00"),
            )
            val t5 = TaskId("t5")

            val sync = h.reconciler.replaceData(6L, mapOf(t2 to t2Reminder)) { h.backupStore.replaceAll(unreadable, 6L) }

            assertEquals(ReminderSync.Pending, sync)
            assertEquals(6L, h.backupStore.pendingRestoreId(), "the marker stays")
            assertNotNull(h.journal.read(6L), "the journal stays")
            assertEquals(6L, assertFailsWith<RecoveryPendingException> { h.reconciler.reconcile(ReconcileReason.DataChanged) }.restoreId)
            assertNull(h.alarmFor(t2), "the check skipped its work")
            assertNull(h.alarmFor(t5))
            assertEquals(6L, h.backupStore.pendingRestoreId())

            h.database.useWriterConnection { connection ->
                connection.usePrepared("UPDATE tasks SET reminder_at = '2026-12-08T09:30' WHERE id = 't2'") { it.step() }
            }
            h.reconciler.reconcile(ReconcileReason.DataChanged)

            assertNull(h.backupStore.pendingRestoreId(), "the next check recovered")
            assertNull(h.journal.read(6L))
            assertFalse(h.notice.pending.value, "a live restore raises no notice")
            assertEquals(t2Reminder, h.store.delivered()[t2], "the journaled mark is merged")
            assertNull(h.alarmFor(t2), "the delivered reminder is not planned again")
            assertNull(h.store.scheduled()[t2])
            assertEquals(0, h.posts.get(), "nothing is posted twice")
            assertNotNull(h.alarmFor(t5), "the restored future reminder is planned")
            assertEquals(LocalDateTime.parse("2026-12-09T10:00"), h.store.scheduled()[t5])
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

    // F001-2: a pending-marker read that fails (a transient storage fault) while restore 77's journal is present.

    private var markerFails = true
    private var journalFails = false
    private val raises = AtomicInteger(0)

    /** The harness's marker, whose read throws while [markerFails]. */
    private val flakyMarker = object : PendingRestoreMarker by h.backupStore {
        override suspend fun pendingRestoreId(): Long? =
            if (markerFails) throw IOException("Transient read failure") else h.backupStore.pendingRestoreId()
    }

    /** The harness's journal, whose reads throw while [journalFails]. */
    private val flakyJournal = object : RestoreJournal by h.journal {
        override fun read(restoreId: Long): Map<TaskId, LocalDateTime>? =
            if (journalFails) throw IOException("Unreadable journal") else h.journal.read(restoreId)

        override fun allMarks(): List<Map<TaskId, LocalDateTime>> =
            if (journalFails) throw IOException("Unreadable journal") else h.journal.allMarks()
    }

    /** The harness's notice, counting every raise. */
    private val countingNotice = object : PostRestoreNotice by h.notice {
        override fun raise() {
            raises.incrementAndGet()
            h.notice.raise()
        }
    }

    /** A reconciler of a new process (no live restore) over the faulty marker and journal. */
    private val flaky = ReminderReconciler(
        h.repository, { null }, h.store, ReminderAlarms(h.context), h.notifications, h.clock, { h.zone },
        flakyMarker, flakyJournal, countingNotice,
    )

    /** Owner case (PR #35): a later restore that rolls back keeps the earlier pending restore's marker and journal. */
    @Test
    fun secondRollbackPreservesFirstPendingJournal() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val marks = mapOf(t2 to t2Reminder)
            h.journal.write(77L, marks)
            h.backupStore.replaceAll(populatedSnapshot(), 77L)
            val badStore = RoomBackupStore(h.database, h.epoch, RestoreFaultInjector { phase, _ ->
                if (phase == RestorePhase.DELETED) error("simulated rollback")
            })

            runCatching { flaky.replaceData(78L, emptyMap()) { badStore.replaceAll(populatedSnapshot(), 78L) } }

            assertEquals(77L, h.backupStore.pendingRestoreId(), "prior marker")
            assertEquals(marks, h.journal.read(77L), "Previous restore recovery lost its delivery marks")
            // The marker could not be read, so whether 78 committed is unknown and its entry is kept (finding 5); the
            // next recovery of 77 discards it (aKeptEarlierJournalIsMergedWhenTheFaultClears).
            assertEquals(emptyMap(), h.journal.read(78L))
        }
    }

    /** With a readable marker, a rollback clears only the rolled-back restore's own entry; 77's stays. */
    @Test
    fun aRollbackClearsOnlyItsOwnEntry() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.journal.write(77L, mapOf(t2 to t2Reminder))
            h.backupStore.replaceAll(restored, 77L)
            markerFails = false
            journalFails = true // recovery of 77 fails (its journal read throws), so 77 stays pending
            val badStore = RoomBackupStore(h.database, h.epoch, RestoreFaultInjector { phase, _ ->
                if (phase == RestorePhase.DELETED) error("simulated rollback")
            })

            val rolledBack = runCatching { flaky.replaceData(78L, emptyMap()) { badStore.replaceAll(restored, 78L) } }

            journalFails = false
            assertTrue(rolledBack.isFailure)
            assertEquals(77L, h.backupStore.pendingRestoreId())
            assertNull(h.journal.read(78L), "the rolled-back restore's entry is cleared")
            assertEquals(mapOf(t2 to t2Reminder), h.journal.read(77L))
        }
    }

    /**
     * Finding 5: a commit that throws after its transaction committed (here a cancellation arriving after the store
     * call) keeps the restore's journal and its live status, so the next check merges its marks and raises no notice.
     */
    @Test
    fun aCommitThatThrowsAfterCommittingKeepsItsJournal() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val thrown = runCatching {
                h.reconciler.replaceData(12L, mapOf(t2 to t2Reminder)) {
                    h.backupStore.replaceAll(restored, 12L)
                    throw CancellationException("cancelled after the commit")
                }
            }

            assertTrue(thrown.exceptionOrNull() is CancellationException, "the exception is rethrown")
            assertEquals(12L, h.backupStore.pendingRestoreId(), "the restore committed")
            assertEquals(mapOf(t2 to t2Reminder), h.journal.read(12L), "its journal is kept")

            h.reconciler.reconcile(ReconcileReason.DataChanged)

            assertNull(h.backupStore.pendingRestoreId())
            assertNull(h.journal.read(12L))
            assertEquals(t2Reminder, h.store.delivered()[t2], "the journaled mark is merged")
            assertNull(h.alarmFor(t2), "the delivered reminder is not planned again")
            assertFalse(h.notice.pending.value, "a live restore raises no notice")
        }
    }

    /**
     * Finding 2: restore A's entry, left beside the pending restore B's, does not count while B's recovery fails. A
     * value delivered according to A only, due and undelivered for B, is posted once.
     */
    @Test
    fun anOlderRestoresEntryDoesNotSuppressADueReminder() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.clock.now = kotlin.time.Instant.parse("2026-12-08T09:30:01Z")
            h.store.replaceScheduled(mapOf(t2 to t2Reminder))
            h.journal.write(76L, mapOf(t2 to t2Reminder)) // restore A, left behind
            h.journal.write(77L, emptyMap()) // restore B, the pending one
            h.backupStore.replaceAll(restored, 77L)
            markerFails = false
            // B's recovery fails: its check reads B's entry through read(), which throws once, then reads fine.
            var failures = 1
            val failingOnce = object : RestoreJournal by h.journal {
                override fun read(restoreId: Long): Map<TaskId, LocalDateTime>? =
                    if (failures-- > 0) throw IOException("Unreadable journal") else h.journal.read(restoreId)
            }
            val reconciler = ReminderReconciler(
                h.repository, { null }, h.store, ReminderAlarms(h.context), h.notifications, h.clock, { h.zone },
                flakyMarker, failingOnce, countingNotice,
            )

            reconciler.deliverFromAlarm(t2, t2Reminder)

            assertEquals(77L, h.backupStore.pendingRestoreId(), "B's recovery is still pending")
            assertEquals(1, h.posts.get(), "posted: only B's entry counts")
            assertEquals(t2Reminder, h.store.delivered()[t2])

            reconciler.reconcile(ReconcileReason.Boot)

            assertNull(h.backupStore.pendingRestoreId())
            assertEquals(emptyList(), h.journal.allMarks(), "A's stale entry is discarded too")
            assertEquals(1, h.posts.get(), "never posted twice")
        }
    }

    /** The prior marker and journal kept by a rollback are recovered by the next check: the merge uses them. */
    @Test
    fun aKeptEarlierJournalIsMergedWhenTheFaultClears() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.journal.write(77L, mapOf(t2 to t2Reminder))
            h.backupStore.replaceAll(restored, 77L)
            val badStore = RoomBackupStore(h.database, h.epoch, RestoreFaultInjector { phase, _ ->
                if (phase == RestorePhase.DELETED) error("simulated rollback")
            })
            val rolledBack = runCatching { flaky.replaceData(78L, emptyMap()) { badStore.replaceAll(restored, 78L) } }
            assertTrue(rolledBack.isFailure, "restore 78 rolled back")
            assertEquals(77L, h.backupStore.pendingRestoreId())

            markerFails = false
            flaky.reconcile(ReconcileReason.DataChanged)

            assertNull(h.backupStore.pendingRestoreId())
            assertEquals(emptyList(), h.journal.allMarks(), "every entry is cleared")
            assertEquals(t2Reminder, h.store.delivered()[t2], "restore 77's mark is merged")
            assertNull(h.alarmFor(t2), "the delivered reminder is not planned again")
            assertEquals(1, raises.get(), "restore 77 was committed by an earlier process")
        }
    }

    /** A later committed restore supersedes an earlier pending one: its recovery clears both entries. */
    @Test
    fun aLaterCommittedRestoreSupersedesTheEarlierJournal() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.journal.write(77L, mapOf(t2 to t2Reminder))
            h.backupStore.replaceAll(restored, 77L)

            val sync = flaky.replaceData(78L, emptyMap()) { h.backupStore.replaceAll(restored, 78L) }

            assertEquals(ReminderSync.Done, sync)
            markerFails = false
            assertNull(h.backupStore.pendingRestoreId())
            assertNull(h.journal.read(77L), "the superseded entry is cleared")
            assertNull(h.journal.read(78L))
        }
    }

    /** Owner case (PR #35): while the recovery fails, an alarm for a value the journal records as delivered posts nothing. */
    @Test
    fun noDuplicateOnAlarmDuringRecoveryFailure() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.clock.now = kotlin.time.Instant.parse("2026-12-08T09:30:01Z")
            val marks = mapOf(t2 to t2Reminder)
            h.store.replaceScheduled(marks)
            h.journal.write(77L, marks)
            h.backupStore.replaceAll(populatedSnapshot(), 77L)

            flaky.deliverFromAlarm(t2, t2Reminder)

            assertEquals(0, h.posts.get(), "Already delivered according to restored marks")
            assertEquals(77L, h.backupStore.pendingRestoreId(), "the recovery is still pending")
        }
    }

    /**
     * After the fault clears, the next check finishes the recovery: marks merged, marker and journal cleared, the
     * notice raised exactly once (an earlier process committed restore 77), and the journaled reminder never posted.
     */
    @Test
    fun theRecoveryFinishesOnceTheFaultClears() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.clock.now = kotlin.time.Instant.parse("2026-12-08T09:30:01Z")
            h.store.replaceScheduled(mapOf(t2 to t2Reminder))
            h.journal.write(77L, mapOf(t2 to t2Reminder))
            h.backupStore.replaceAll(restored, 77L)
            flaky.deliverFromAlarm(t2, t2Reminder)
            assertFailsWith<IOException> { flaky.reconcile(ReconcileReason.DataChanged) }
            assertEquals(0, raises.get())

            markerFails = false
            flaky.reconcile(ReconcileReason.DataChanged)
            flaky.reconcile(ReconcileReason.Boot)

            assertNull(h.backupStore.pendingRestoreId(), "the marker is cleared")
            assertNull(h.journal.read(77L), "the journal is cleared")
            assertEquals(t2Reminder, h.store.delivered()[t2], "the journaled mark is merged")
            assertEquals(1, raises.get(), "the notice is raised exactly once")
            assertTrue(h.notice.pending.value)
            assertEquals(0, h.posts.get(), "the journaled reminder is never posted, not even as missed on Boot")
        }
    }

    /**
     * A due reminder the journal does not record, while the journal is readable: posted at once by the alarm, and not
     * again when the recovery later merges the marks (the device's own mark matches the task).
     */
    @Test
    fun anUnjournaledDueReminderIsPostedOnceDuringTheFault() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.clock.now = kotlin.time.Instant.parse("2026-12-08T09:30:01Z")
            h.store.replaceScheduled(mapOf(t2 to t2Reminder))
            h.journal.write(77L, emptyMap())
            h.backupStore.replaceAll(restored, 77L)

            flaky.deliverFromAlarm(t2, t2Reminder)
            assertEquals(1, h.posts.get(), "posted by the alarm")
            assertNull(h.store.scheduled()[t2])

            markerFails = false
            flaky.reconcile(ReconcileReason.DataChanged)
            flaky.reconcile(ReconcileReason.Boot)

            assertNull(h.backupStore.pendingRestoreId())
            assertEquals(t2Reminder, h.store.delivered()[t2])
            assertEquals(1, h.posts.get(), "never posted twice")
        }
    }

    /**
     * A due reminder while neither the marker nor the journal can be read: held (not posted, its scheduled entry
     * kept), then posted exactly once by the check that finishes the recovery after the fault clears.
     */
    @Test
    fun aHeldDueReminderIsPostedOnceAfterTheFaultClears() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            h.clock.now = kotlin.time.Instant.parse("2026-12-08T09:30:01Z")
            h.store.replaceScheduled(mapOf(t2 to t2Reminder))
            h.journal.write(77L, emptyMap())
            h.backupStore.replaceAll(restored, 77L)
            journalFails = true

            flaky.deliverFromAlarm(t2, t2Reminder)
            assertEquals(0, h.posts.get(), "held while the journal is unreadable")
            assertEquals(t2Reminder, h.store.scheduled()[t2], "the scheduled entry is kept for a Boot check")
            assertFailsWith<IOException> { flaky.reconcile(ReconcileReason.DataChanged) }
            assertEquals(0, h.posts.get())

            markerFails = false
            journalFails = false
            flaky.reconcile(ReconcileReason.DataChanged)

            assertEquals(1, h.posts.get(), "posted by the check that finished the recovery")
            assertNotNull(h.notificationOf(t2))
            assertEquals(t2Reminder, h.store.delivered()[t2])
            assertNull(h.store.scheduled()[t2])
            assertNull(h.backupStore.pendingRestoreId())

            flaky.reconcile(ReconcileReason.Boot)
            assertEquals(1, h.posts.get(), "never posted twice")
            assertEquals(1, raises.get())
        }
    }
}
