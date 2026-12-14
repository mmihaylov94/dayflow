package app.dayflow.backup.ui

import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.reminder.NotificationAccess
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The backup screen reads Restoring and the result from the process-wide coordinator (D-147, plan revision 002 section
 * 6.5), so a recreated screen (rotation, "Don't keep activities") shows the running restore or its unacknowledged
 * result again, and Back on a result is Done. Only the checked file for "Try again" is lost with the old screen.
 */
class BackupViewModelCoordinatorTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val epoch = MutableStateFlow(0L)
    private val coordinator = RestoreCoordinator(epoch, clock)
    private val actions = FakeBackupActions(coordinator, epoch)
    private val acknowledged = mutableListOf<Long>()

    private fun TestScope.vm(job: Job? = null) = BackupViewModel(
        actions, clock, { TimeZone.UTC }, coordinator,
        acknowledgeRestore = { id ->
            acknowledged += id
            coordinator.acknowledge(id)
        },
        coroutineScope = if (job == null) backgroundScope else backgroundScope + job,
    ).also { runCurrent() }

    @Test
    fun aRecreatedScreenShowsTheRunningRestoreAndBackDoesNothing() = runTest {
        coordinator.begin()
        val vm = vm()
        assertEquals(BackupPhase.Restoring, vm.uiState.phase)
        assertFalse(vm.uiState.isBackEnabled)
        assertFalse(vm.back())
        vm.export()
        vm.chooseBackupFile()
        assertNull(vm.uiState.pickerRequest, "nothing starts while restoring")
        vm.reset()
        assertEquals(BackupPhase.Restoring, vm.uiState.phase, "leaving cannot reset a running restore")
    }

    @Test
    fun aRestoreOutlivesItsScreenAndTheNextScreenShowsTheResult() = runTest {
        val gate = CompletableDeferred<Unit>()
        actions.restoreGate = gate
        val first = Job(backgroundScope.coroutineContext[Job])
        val old = vm(first)
        old.chooseBackupFile()
        old.onFileResult(BackupFileResult.ImportSource(1, BackupFileHandle("content://backup")))
        runCurrent()
        old.requestReplace()
        old.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        first.cancel()
        runCurrent()

        val recreated = vm()
        assertEquals(BackupPhase.Restoring, recreated.uiState.phase)
        gate.complete(Unit)
        runCurrent()

        val restored = assertIs<BackupPhase.Restored>(recreated.uiState.phase)
        assertEquals(FakeBackupActions.summary, restored.summary)
        assertEquals(1L, epoch.value)
    }

    @Test
    fun aRecreatedResultKeepsItsReminderLinesAndBackIsDone() = runTest {
        val id = coordinator.begin()!!
        epoch.value = 1
        coordinator.finish(
            id,
            RestoreOutcome.Restored(
                FakeBackupActions.summary, notificationsUnavailable = true, exactTimingUnavailable = true,
                reminderSync = ReminderSync.Pending,
            ),
        )
        val vm = vm()
        assertEquals(
            BackupPhase.Restored(
                FakeBackupActions.summary, notificationsUnavailable = true, exactTimingUnavailable = true,
                reminderSync = ReminderSync.Pending, restoreId = id,
            ),
            vm.uiState.phase,
        )
        assertTrue(vm.uiState.isBackEnabled)

        assertFalse(vm.back(), "Back on the result is Done; the planner navigates")
        runCurrent()
        assertEquals(listOf(id), acknowledged)
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
    }

    @Test
    fun aRecreatedFailureHasNoTryAgainAndCancelAcknowledgesIt() = runTest {
        val id = coordinator.begin()!!
        coordinator.finish(id, RestoreOutcome.Failed)
        val vm = vm()
        assertEquals(BackupPhase.RestoreFailed(loaded = null, restoreId = id), vm.uiState.phase)

        vm.retryRestore({ NotificationAccess.Allowed })
        runCurrent()
        assertFalse("restore" in actions.calls, "the checked file was lost with the old screen")
        assertIs<RestoreState.Finished>(coordinator.state.value)

        vm.cancel()
        runCurrent()
        assertEquals(listOf(id), acknowledged)
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
    }

    @Test
    fun tryAgainAcknowledgesTheFailureAndRestoresTheSameFile() = runTest {
        actions.restoreOutcomes += RestoreOutcome.Failed
        val vm = vm()
        vm.chooseBackupFile()
        vm.onFileResult(BackupFileResult.ImportSource(1, BackupFileHandle("content://backup")))
        runCurrent()
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        val failed = assertIs<BackupPhase.RestoreFailed>(vm.uiState.phase)
        assertEquals(FakeBackupActions.loaded, failed.loaded)

        val gate = CompletableDeferred<Unit>()
        actions.restoreGate = gate
        vm.retryRestore({ NotificationAccess.Allowed })
        // N-1: acknowledged through the same path as Done and Cancel, so the planner releases or re-defers its draft
        // load; the next restore has begun before Try again returns, so the planner never sees an Idle gap.
        assertEquals(listOf(failed.restoreId), acknowledged)
        assertIs<RestoreState.Restoring>(coordinator.state.value)
        gate.complete(Unit)
        runCurrent()
        val restored = assertIs<BackupPhase.Restored>(vm.uiState.phase)
        assertTrue(restored.restoreId > failed.restoreId, "a new restore")
    }

    @Test
    fun onShownReflectsTheCoordinator() = runTest {
        val vm = vm()
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
        val id = coordinator.begin()!!
        vm.onShown()
        assertEquals(BackupPhase.Restoring, vm.uiState.phase)
        coordinator.finish(id, RestoreOutcome.Restored(FakeBackupActions.summary, false))
        vm.onShown()
        assertEquals(id, assertIs<BackupPhase.Restored>(vm.uiState.phase).restoreId)
    }
}
