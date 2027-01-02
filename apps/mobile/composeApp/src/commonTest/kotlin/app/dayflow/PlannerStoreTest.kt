package app.dayflow

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModel
import app.dayflow.account.ui.AccountText
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.DraftFlush
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupViewModel
import app.dayflow.backup.ui.FakeBackupActions
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/** The planner's ViewModels go with the gate, and nothing that is under way is cut off. */
class PlannerStoreTest {
    private class Screen : ViewModel() {
        var isCleared = false
        override fun onCleared() {
            isCleared = true
        }
    }

    private val store = PlannerStore()
    private val screen = Screen().also { store.viewModelStore.put("screen", it) }
    private val clock = TestClock(Instant.parse("2027-01-04T09:00:00Z"))
    private val epoch = MutableStateFlow(0L)
    private val restore = RestoreCoordinator(epoch, clock)
    private val snackbar = SnackbarHostState()

    /** Whether the account of this planner has logged out. */
    private var hasLeft by mutableStateOf(false)
    private var settle: (suspend () -> DraftFlush)? = null

    private suspend fun takeDown() = store.takeDown(settle, restore, snackbar) { hasLeft }

    /** As a frame does in the app. */
    private fun TestScope.draw() {
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    @Test
    fun aClosedGateLeavesNoViewModelBehind() = runTest {
        takeDown()
        assertTrue(screen.isCleared)
        assertNull(store.viewModelStore["screen"])
        assertNull(snackbar.currentSnackbarData)
    }

    @Test
    fun aRestoreEndsFirst() = runTest {
        val id = assertNotNull(restore.begin())
        val closing = backgroundScope.launch { takeDown() }
        runCurrent()
        assertFalse(screen.isCleared)
        restore.release(id)
        runCurrent()
        assertTrue(screen.isCleared)
        assertTrue(closing.isCompleted)
    }

    /** What the user has asked for is finished, and its result is said where the user is now. */
    @Test
    fun anExportEndsFirstAndSaysHowItWent() = runTest {
        val actions = FakeBackupActions(restore, epoch).apply { exportGate = CompletableDeferred() }
        val backup = BackupViewModel(actions, clock, { TimeZone.UTC }, restore, coroutineScope = backgroundScope)
        store.backup = backup
        backup.export()
        backup.onFileResult(BackupFileResult.ExportTarget(1, BackupFileHandle("out")))
        runCurrent()
        assertEquals(BackupPhase.Exporting, backup.exportRun.phase)
        backgroundScope.launch { takeDown() }
        draw()
        assertFalse(screen.isCleared)

        actions.exportGate?.complete(Unit)
        draw()
        draw()
        assertTrue(screen.isCleared)
        assertNull(store.backup)
        assertEquals(AccountText.export(BackupPhase.ExportSaved(FakeBackupActions.summary.counts)), snackbar.currentSnackbarData?.visuals?.message)
    }

    /** The gate opens again before the planner could go: the same account finds it as it was. */
    @Test
    fun aGateThatOpensAgainKeepsThePlanner() = runTest {
        restore.begin()
        val closing = backgroundScope.launch { takeDown() }
        runCurrent()
        closing.cancel()
        runCurrent()
        store.opened()
        assertFalse(screen.isCleared)
    }

    /** A changed form of an account whose session ended waits for it, and goes with its log-out. */
    @Test
    fun whatCannotBeStoredStaysUntilTheAccountHasLeft() = runTest {
        settle = { DraftFlush.FAILED }
        val closing = backgroundScope.launch { takeDown() }
        draw()
        assertFalse(screen.isCleared)
        closing.cancel()
        runCurrent()
        assertFalse(store.opened().viewModelStore["screen"] == null, "the same account finds it")

        val again = backgroundScope.launch { takeDown() }
        draw()
        hasLeft = true
        draw()
        assertTrue(screen.isCleared)
        assertTrue(again.isCompleted)
    }

    /** What is stored now would be found by the next account. */
    @Test
    fun nothingIsStoredAnyMoreOnceTheAccountHasLeft() = runTest {
        hasLeft = true
        settle = { error("It was stored") }
        takeDown()
        assertTrue(screen.isCleared)
    }

    @Test
    fun aLogoutDoesNotWaitForWhatIsStillBeingStored() = runTest {
        settle = { awaitCancellation() }
        backgroundScope.launch { takeDown() }
        draw()
        assertFalse(screen.isCleared)
        hasLeft = true
        draw()
        assertTrue(screen.isCleared)
    }

    /** The next account can open its planner before that: then the one before goes all the same. */
    @Test
    fun aRestoreEndsFirstAlsoAfterALogout() {
        for (isOpenedBefore in listOf(false, true)) runTest {
            val store = PlannerStore()
            val screen = Screen().also { store.viewModelStore.put("screen", it) }
            val restore = RestoreCoordinator(epoch, clock)
            val id = assertNotNull(restore.begin())
            val closing = backgroundScope.launch { store.takeDown(settle = null, restore, snackbar) { true } }
            runCurrent()
            assertFalse(screen.isCleared)
            if (isOpenedBefore) {
                closing.cancel()
                store.opened()
            } else {
                restore.release(id)
                runCurrent()
            }
            assertTrue(screen.isCleared)
            assertNull(store.opened().viewModelStore["screen"])
        }
    }
}
