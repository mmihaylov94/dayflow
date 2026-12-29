package app.dayflow.account

import app.dayflow.account.ui.FirstSyncText
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.firstSyncStep
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAccountSync
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** What the app shows in place of the planner, by what the account and synchronization say. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlannerGateTest {
    private val api = FakeAuthApi()
    private val store = FakeCredentialStore()
    private val sync = FakeAccountSync()
    private val closed = AccountSyncState(isPlannerReady = false, isBound = false)
    private val open = AccountSyncState(isPlannerReady = true, isBound = true)

    private fun TestScope.controller(sync: AccountSync? = this@PlannerGateTest.sync) =
        AccountController(api, store, FakeAccountBindings(), FakeGoogle(), backgroundScope, sync = sync).also { runCurrent() }

    private fun signedIn() {
        store.credential = StoredCredential.Active(StoredSession("stored", ACCOUNT_A, "sam@example.invalid"))
    }

    private fun TestScope.show(state: AccountSyncState) {
        sync.states.value = state
        runCurrent()
    }

    /** Everyday: no account host, so nothing is ever shown in place of the planner. */
    @Test
    fun withoutAccountsOrSynchronizationThePlannerIsOpen() = runTest {
        assertEquals(PlannerGate.OPEN, plannerGateOf(null))
        assertEquals(PlannerGate.OPEN, plannerGateOf(controller(sync = null)))
    }

    @Test
    fun theGateFollowsTheDataAndTheSession() = runTest {
        val accounts = controller()
        assertEquals(PlannerGate.LOADING, plannerGateOf(accounts))
        show(closed)
        assertEquals(PlannerGate.SIGN_IN, plannerGateOf(accounts))
        show(open)
        assertEquals(PlannerGate.OPEN, plannerGateOf(accounts))
        assertFalse(accounts.hasJustOpened, "nobody signed in")

        signedIn()
        val again = controller()
        assertEquals(PlannerGate.OPEN, again.gate)
        show(closed)
        assertEquals(PlannerGate.PREPARING, again.gate)
        show(open)
        assertEquals(true, again.hasJustOpened)
    }

    @Test
    fun aBindingIsSettledBeforeTheAccountIsReadAndFetchedAtOnce() = runTest {
        signedIn()
        sync.needsData = true
        controller()
        assertEquals(listOf("settle", "run START"), sync.calls)
        sync.calls.clear()
        sync.needsData = false
        controller()
        assertEquals(listOf("settle"), sync.calls)
    }

    @Test
    fun everyChangeOfTheSessionReachesTheEngine() = runTest {
        sync.states.value = open
        val accounts = controller()
        accounts.open()
        accounts.goTo(AccountPage.SIGN_IN)
        accounts.setEmail("sam@example.invalid")
        accounts.setPassword("twelve letters")
        accounts.submit()
        runCurrent()
        assertEquals(listOf("settle", "run MANUAL"), sync.calls)

        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        accounts.refresh()
        runCurrent()
        assertIs<AccountStatus.Ended>(accounts.uiState.status)
        assertEquals("run MANUAL", sync.calls.last())
        assertEquals(3, sync.calls.size)

        accounts.signOut()
        runCurrent()
        assertEquals(listOf("leave", "run MANUAL"), sync.calls.drop(3))
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
    }

    @Test
    fun aSignOutThatSynchronizationCannotFinishChangesNothing() = runTest {
        signedIn()
        sync.failsToLeave = true
        sync.states.value = closed
        val accounts = controller()
        accounts.signOut()
        runCurrent()
        assertEquals(AccountMessage.Kind.SIGN_OUT_FAILED, accounts.uiState.message?.kind)
        assertEquals(PlannerGate.PREPARING, accounts.gate)
        assertIs<StoredCredential.Active>(store.credential)
    }

    /** The refusal that is still stored from the session before must not end the new one, or be asked about for ever. */
    @Test
    fun aRefusedSessionIsCheckedByTheServersAnswerAndTriedOnceMore() = runTest {
        signedIn()
        val accounts = controller()
        show(open.copy(isSessionRefused = true))
        assertEquals(listOf("account stored", "account stored"), api.calls)
        assertEquals(1, sync.calls.count { it == "run MANUAL" }, "the server took it, so synchronization may try again")
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
        show(open.copy(isSessionRefused = true, items = 1))
        assertEquals(2, api.calls.size)
        api.account = AuthResult.Problem(AuthProblem.ACCOUNT_DELETED)
        show(open)
        show(open.copy(isSessionRefused = true))
        assertIs<AccountStatus.Deleted>(accounts.uiState.status)
    }

    @Test
    fun tryingAgainHidesTheFailureWhileItRuns() = runTest {
        signedIn()
        sync.states.value = closed.copy(firstSync = FirstSyncStep.OFFLINE)
        val accounts = controller()
        assertEquals(FirstSyncStep.OFFLINE, accounts.firstSync)
        val mayRun = CompletableDeferred<Unit>()
        sync.onRun = { mayRun.await() }
        accounts.retryFirstSync()
        accounts.retryFirstSync()
        runCurrent()
        assertEquals(FirstSyncStep.WORKING, accounts.firstSync)
        assertEquals(1, sync.calls.count { it == "run MANUAL" })
        mayRun.complete(Unit)
        runCurrent()
        assertEquals(FirstSyncStep.OFFLINE, accounts.firstSync)
    }

    /** Reading the session or starting the binding failed, so nothing is stored that could say why. */
    @Test
    fun aRunThatEndsWithNothingToSayOffersToTryAgain() = runTest {
        signedIn()
        sync.failsToSettle = true
        sync.hasResult = false
        sync.states.value = closed
        val accounts = controller()
        assertEquals(listOf("settle", "run START"), sync.calls)
        assertEquals(PlannerGate.PREPARING to FirstSyncStep.FAILED, accounts.gate to accounts.firstSync)

        // Another run, for example in the background, is at work.
        for (status in listOf(SyncStatus.Syncing, SyncStatus.ResetRequired(isRunning = true))) {
            show(closed.copy(overview = SyncOverview(status, null, 0, 0)))
            assertEquals(FirstSyncStep.WORKING, accounts.firstSync)
        }
        show(closed.copy(firstSync = FirstSyncStep.OFFLINE))
        assertEquals(FirstSyncStep.OFFLINE, accounts.firstSync, "a stored reason says more")

        show(closed)
        sync.hasResult = true
        accounts.retryFirstSync()
        runCurrent()
        assertEquals(FirstSyncStep.WORKING, accounts.firstSync)
        sync.hasResult = false
        accounts.retryFirstSync()
        runCurrent()
        assertEquals(FirstSyncStep.FAILED, accounts.firstSync)
        accounts.signOut()
        runCurrent()
        assertEquals(AccountStatus.NotSignedIn to PlannerGate.SIGN_IN, accounts.uiState.status to accounts.gate)
    }

    @Test
    fun theStepNamesTheReason() {
        val offline = SyncStatus.Offline(0)
        assertEquals(FirstSyncStep.WORKING, firstSyncStep(SyncStatus.NotSignedIn, null, SyncRuntime()))
        assertEquals(FirstSyncStep.WORKING, firstSyncStep(SyncStatus.Syncing, SyncBlock.INVALID, SyncRuntime(attempt = 2)))
        assertEquals(FirstSyncStep.OFFLINE, firstSyncStep(offline, null, SyncRuntime(attempt = 1)))
        for (answered in listOf(SyncRuntime(attempt = 1, serverErrors = 1), SyncRuntime(attempt = 1, retryAfter = 5))) {
            assertEquals(FirstSyncStep.FAILED, firstSyncStep(offline, null, answered))
        }
        assertEquals(FirstSyncStep.UPGRADE, firstSyncStep(SyncStatus.UpgradeRequired(isNewer = false), SyncBlock.UPGRADE, SyncRuntime()))
        assertEquals(FirstSyncStep.NEWER, firstSyncStep(SyncStatus.UpgradeRequired(isNewer = true), SyncBlock.UPGRADE, SyncRuntime(newer = true)))
        assertEquals(FirstSyncStep.FAILED, firstSyncStep(SyncStatus.Error, SyncBlock.INVALID, SyncRuntime()))
        val failed = SyncRuntime(attempt = 1, reset = true)
        assertEquals(FirstSyncStep.WORKING, firstSyncStep(SyncStatus.ResetRequired(isRunning = true), null, failed))
        assertEquals(FirstSyncStep.OFFLINE, firstSyncStep(SyncStatus.ResetRequired(isRunning = false), null, failed))
    }

    @Test
    fun theWordsFitTheCountAndTheEmail() {
        assertEquals(listOf("Starting…", "1 item so far", "240 items so far"), listOf(0, 1, 240).map(FirstSyncText::progress))
        assertEquals("You're still signed in as a@example.invalid, and nothing in your account has changed.", FirstSyncText.stillSignedIn("a@example.invalid"))
        assertEquals("You're still signed in, and nothing in your account has changed.", FirstSyncText.stillSignedIn(null))
    }
}
