package app.dayflow.backup

import app.dayflow.account.LogoutState
import app.dayflow.account.LogoutStep
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.mayOpenReminder
import app.dayflow.mustShowRestore
import app.dayflow.sync.restore.PrepareOutcome
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/** The process-wide restore state machine (rev 002 section 6): Idle -> Restoring -> Finished -> Idle. */
class RestoreCoordinatorTest {
    private val clock = TestClock(Instant.parse("2026-12-14T09:00:00Z"))
    private val coordinator = RestoreCoordinator(MutableStateFlow(0L), clock)
    private val restored = RestoreOutcome.Restored(BackupSummary(testMetadata, emptySnapshot.counts()), false)

    @Test
    fun aRestoreBeginsOnlyFromIdle() = runTest(timeout = 30.seconds) {
        val id = assertNotNull(coordinator.begin())
        assertEquals(RestoreState.Restoring(id), coordinator.state.value)
        assertNull(coordinator.begin(), "a second restore cannot begin while one runs")

        coordinator.finish(id, restored)
        assertNull(coordinator.begin(), "nor before the result is acknowledged")
    }

    @Test
    fun finishIgnoresAnotherIdAndAcknowledgeReturnsToIdleOnce() = runTest(timeout = 30.seconds) {
        val id = assertNotNull(coordinator.begin())
        coordinator.finish(id + 1, RestoreOutcome.Failed)
        assertEquals(RestoreState.Restoring(id), coordinator.state.value)

        coordinator.finish(id, restored)
        assertEquals(RestoreState.Finished(id, restored), coordinator.state.value)
        assertFalse(coordinator.acknowledge(id + 1))
        assertTrue(coordinator.acknowledge(id), "a restored outcome asks the caller to reopen the draft")
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertFalse(coordinator.acknowledge(id), "only once")
    }

    @Test
    fun acknowledgingAFailureReturnsFalseButStillGoesIdle() = runTest(timeout = 30.seconds) {
        val id = assertNotNull(coordinator.begin())
        coordinator.finish(id, RestoreOutcome.Failed)
        assertFalse(coordinator.acknowledge(id))
        assertEquals(RestoreState.Idle, coordinator.state.value)
    }

    /** M1 of the plan's review: a restore into the account reopens the draft like any other. */
    @Test
    fun aRestoreIntoTheAccountAsksForTheDraftToo() = runTest(timeout = 30.seconds) {
        val id = assertNotNull(coordinator.begin())
        coordinator.finish(id, RestoreOutcome.AccountRestored(summary = null))
        assertTrue(coordinator.acknowledge(id))
        assertFalse(coordinator.acknowledge(id))
    }

    /** The data that the result is about leaves the device. */
    @Test
    fun aForgottenResultIsOver() = runTest(timeout = 30.seconds) {
        val id = assertNotNull(coordinator.begin())
        coordinator.forgetResult()
        assertEquals(RestoreState.Restoring(id), coordinator.state.value, "a restore that runs has no result yet")
        coordinator.finish(id, restored)
        coordinator.forgetResult()
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertFalse(coordinator.acknowledge(id))
    }

    /** A logout that the user has begun stays in front; the result is shown when it is cancelled. */
    @Test
    fun aRestoreComesInFrontOnlyWithoutALogout() {
        val logout = LogoutState(LogoutStep.ASKING, removesData = true)
        val states = listOf(RestoreState.Restoring(1), RestoreState.Finished(1, restored))
        states.forEach {
            assertTrue(mustShowRestore(it, logout = null))
            assertFalse(mustShowRestore(it, logout))
        }
        assertFalse(mustShowRestore(RestoreState.Idle, logout = null))
    }

    /** As with an open task, nothing is replaced while a form has changes, so the user keeps it. */
    @Test
    fun aFormWithChangesStaysInFront() {
        assertFalse(mustShowRestore(RestoreState.Restoring(1), logout = null, hasChangedForm = true))
        assertTrue(mustShowRestore(RestoreState.Restoring(1), logout = null, hasChangedForm = false))
    }

    /** What is changed between the confirmation and the start of the restore would be given up with it. */
    @Test
    fun aReminderOpensNoTaskFromTheConfirmationOn() {
        val metadata = BackupMetadata(2, false, clock.now(), BackupAppVersion("0.1.0", 1), 13)
        val confirming = BackupPhase.AccountPreview(
            PrepareOutcome.Ready("one", BackupSummary(metadata, populatedSnapshot().counts()), pending = 0, "synthetic@example.com"), isConfirming = true,
        )
        assertTrue(mayOpenReminder(RestoreState.Idle, null))
        assertTrue(mayOpenReminder(RestoreState.Idle, confirming))
        assertFalse(mayOpenReminder(RestoreState.Idle, confirming.copy(isStarting = true)))
        assertFalse(mayOpenReminder(RestoreState.Restoring(1), null))
        assertFalse(mayOpenReminder(RestoreState.Finished(1, restored), null))
    }

    @Test
    fun aStoredIdBeginsAgainAndLaterOnesAreGreater() = runTest(timeout = 30.seconds) {
        val stored = clock.now().toEpochMilliseconds() + 5_000
        assertTrue(coordinator.begin(stored))
        assertEquals(RestoreState.Restoring(stored), coordinator.state.value)
        assertFalse(coordinator.begin(stored), "one restore at a time")
        coordinator.release(stored + 1)
        assertEquals(RestoreState.Restoring(stored), coordinator.state.value, "another id releases nothing")
        coordinator.release(stored)
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertTrue(assertNotNull(coordinator.begin()) > stored)
    }

    @Test
    fun theOpenEditorIsAskedToSaveItsDraft() = runTest(timeout = 30.seconds) {
        coordinator.flushDraft()
        var saved = 0
        val editor = object : OpenEditor {
            override val hasUnstoredText = false
            override suspend fun store() = DraftFlush.STORED.also { saved++ }
        }
        coordinator.addEditor(editor)
        coordinator.flushDraft()
        coordinator.removeEditor(editor)
        coordinator.flushDraft()
        assertEquals(1, saved)
    }

    @Test
    fun idsIncreaseEvenWhenTheClockDoesNot() = runTest(timeout = 30.seconds) {
        val first = assertNotNull(coordinator.begin())
        coordinator.finish(first, RestoreOutcome.Failed)
        coordinator.acknowledge(first)
        val second = assertNotNull(coordinator.begin())
        assertTrue(second > first)
        assertEquals(clock.now.toEpochMilliseconds(), first)
    }

    @Test
    fun awaitNotRestoringSuspendsUntilTheRestoreFinishes() = runTest(timeout = 30.seconds) {
        val id = assertNotNull(coordinator.begin())
        val waiting = async { coordinator.awaitNotRestoring() }
        yield()
        assertFalse(waiting.isCompleted)

        coordinator.finish(id, restored)
        assertIs<RestoreState.Finished>(waiting.await())
    }

    @Test
    fun theInMemoryNoticeIsRaisedAndConsumedOnce() {
        val notice = InMemoryPostRestoreNotice()
        assertFalse(notice.pending.value)
        notice.raise()
        assertTrue(notice.pending.value)
        notice.consume()
        assertFalse(notice.pending.value)
    }
}
