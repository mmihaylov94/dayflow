package app.dayflow.account

import app.dayflow.mayOpenLater
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.firstSyncStep
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAccountSync
import app.dayflow.testing.FakeAccountWipe
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** What the app shows in place of the planner, by what the account and synchronization say: one test for each row of the table. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlannerGateTest {
    private val api = FakeAuthApi()
    private val store = FakeCredentialStore()
    private val sync = FakeAccountSync()
    private val bindings = FakeAccountBindings()
    private val wipe = FakeAccountWipe(store, bindings, sync)
    private val closed = AccountSyncState(ACCOUNT_A, PlannerAccess.DOWNLOADING, isBound = false)
    private val open = AccountSyncState(ACCOUNT_A, PlannerAccess.READY, isBound = true)

    private fun TestScope.controller(sync: AccountSync? = this@PlannerGateTest.sync, wipe: AccountWipe? = null) =
        AccountController(api, store, bindings, FakeGoogle(), backgroundScope, sync = sync, wipe = wipe).also { runCurrent() }

    private fun signedIn(id: String = ACCOUNT_A) {
        store.credential = StoredCredential.Active(StoredSession("stored", id, SAM))
    }

    private fun TestScope.show(state: AccountSyncState) {
        sync.states.value = state
        runCurrent()
    }

    private fun TestScope.signIn(accounts: AccountController) {
        accounts.goTo(AccountPage.SIGN_IN)
        accounts.setEmail(SAM)
        accounts.setPassword(PASSWORD)
        accounts.submit()
        runCurrent()
    }

    /** Everyday: no account host, so nothing is ever shown in place of the planner. */
    @Test
    fun withoutAccountsOrSynchronizationThePlannerIsOpen() = runTest {
        assertEquals(PlannerGate.OPEN, plannerGateOf(null))
        assertEquals(PlannerGate.OPEN, plannerGateOf(controller(sync = null)))
    }

    @Test
    fun row1AnUnfinishedRemovalShowsNothingUntilItIsOver() = runTest {
        signedIn()
        sync.states.value = open
        wipe.isMarked = true
        wipe.hasBegun = true
        wipe.afterMarker = { awaitCancellation() }
        assertEquals(PlannerGate.LOADING, controller(wipe = wipe).gate)
        wipe.afterMarker = { throw IllegalStateException("disk full") }
        val accounts = controller(wipe = wipe)
        assertEquals(PlannerGate.LOADING to LogoutStep.FAILED, accounts.gate to accounts.uiState.logout?.step)
        wipe.afterMarker = { }
        accounts.confirmLogout()
        runCurrent()
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)
    }

    @Test
    fun row2WhileTheSessionIsReadOnlyTheNeutralPageShows() = runTest {
        signedIn()
        sync.states.value = open
        val mayRead = CompletableDeferred<Unit>()
        store.beforeLoad = { mayRead.await() }
        val accounts = controller()
        assertEquals(PlannerGate.LOADING, accounts.gate)
        mayRead.complete(Unit)
        runCurrent()
        assertEquals(PlannerGate.OPEN, accounts.gate)
    }

    /** What was computed for another session, or for none, never opens the planner, and neither does nothing at all. */
    @Test
    fun row2WhatIsNotKnownForThisSessionIsNotShown() = runTest {
        signedIn()
        val accounts = controller()
        assertEquals(PlannerGate.LOADING, accounts.gate)
        for (other in listOf(null, ACCOUNT_B)) for (access in PlannerAccess.entries) {
            show(AccountSyncState(other, access, isBound = false))
            assertNotEquals(PlannerGate.OPEN, accounts.gate, "$other $access")
            if (access != PlannerAccess.UNKNOWN) assertEquals(PlannerGate.LOADING, accounts.gate, "$other $access")
        }
        show(open)
        assertEquals(PlannerGate.OPEN, accounts.gate)
    }

    /** AC12: no page, no question, no request and no end of the session. */
    @Test
    fun row3AFailedReadLeavesAnOpenPlannerOpenAndIsRepeated() = runTest {
        signedIn()
        store.unreadable = StoredCredential.Unreadable(ACCOUNT_A, SAM)
        var reads = 0
        store.beforeLoad = { reads++ }
        sync.states.value = open.copy(accountId = null, dataOwner = ACCOUNT_A)
        val accounts = controller()
        assertEquals(PlannerGate.OPEN to AccountStatus.Unreadable(SAM), accounts.gate to accounts.uiState.status)
        for (seconds in listOf(5, 5, 10, 20, 40, 80, 160, 300, 300)) {
            val before = reads
            advanceTimeBy(seconds * 1_000L)
            assertEquals(before, reads, "after $seconds s")
            runCurrent()
            assertEquals(before + 1, reads, "after $seconds s")
            assertEquals(PlannerGate.OPEN, accounts.gate)
        }
        assertEquals(emptyList(), api.calls)
        assertNull(accounts.uiState.logout)

        store.unreadable = null
        accounts.retryReading()
        runCurrent()
        assertEquals(PlannerGate.OPEN to AccountStatus.SignedIn(SAM), accounts.gate to accounts.uiState.status, "the session's own state is still computed")
        show(open)
        assertEquals(PlannerGate.OPEN to AccountStatus.SignedIn(SAM), accounts.gate to accounts.uiState.status)
        assertEquals(emptyList(), api.calls)
    }

    /** The data is the account's that the sign-in names, and has not reached it yet, for example without a connection. */
    @Test
    fun row3AFailedReadLeavesThePlannerOfAWaitingOwnerOpenToo() = runTest {
        val waiting = AccountSyncState(null, PlannerAccess.FOREIGN, isBound = false, dataOwner = ACCOUNT_A, opensForOwner = true)
        for ((named, state, gate) in listOf(
            Triple(ACCOUNT_A, waiting, PlannerGate.OPEN),
            Triple(ACCOUNT_A, waiting.copy(opensForOwner = false), PlannerGate.LOADING),
            Triple(ACCOUNT_B, waiting, PlannerGate.LOADING),
            Triple(null, waiting, PlannerGate.LOADING),
        )) {
            store.unreadable = StoredCredential.Unreadable(named, SAM)
            sync.states.value = state
            val accounts = controller()
            assertEquals(gate, accounts.gate, "$named $state")
            advanceTimeBy(10_001)
            assertEquals(gate, accounts.gate, "$named $state")
            assertEquals(ACCOUNT_A, accounts.plannerAccount)
        }
        assertEquals(emptyList(), api.calls)
    }

    /** Until the state of the session that could be read again is computed, the planner stays open for the data's owner and nobody else. */
    @Test
    fun row3ASuccessfulReadLeavesThePlannerOpenForItsOwnerOnly() = runTest {
        val waiting = AccountSyncState(null, PlannerAccess.FOREIGN, isBound = false, dataOwner = ACCOUNT_A, opensForOwner = true)
        val bound = open.copy(accountId = null, dataOwner = ACCOUNT_A)
        for (known in listOf(waiting, bound)) for ((session, gate) in listOf(ACCOUNT_A to PlannerGate.OPEN, ACCOUNT_B to PlannerGate.LOADING)) {
            store.unreadable = StoredCredential.Unreadable(ACCOUNT_A, SAM)
            sync.states.value = known
            val accounts = controller()
            assertEquals(PlannerGate.OPEN, accounts.gate)
            signedIn(session)
            store.unreadable = null
            accounts.retryReading()
            runCurrent()
            assertEquals(AccountStatus.SignedIn(SAM), accounts.uiState.status)
            assertEquals(gate, accounts.gate, "$session $known")
        }
        signedIn()
        for (other in listOf(waiting.copy(opensForOwner = false), waiting.copy(dataOwner = null), bound.copy(dataOwner = ACCOUNT_B))) {
            sync.states.value = other
            assertEquals(PlannerGate.LOADING, controller().gate, "$other")
        }
    }

    @Test
    fun row4AFailedReadWithoutAnOpenPlannerSaysSoAfterTenSeconds() = runTest {
        store.unreadable = StoredCredential.Unreadable(null, null)
        for (access in PlannerAccess.entries - PlannerAccess.READY) {
            sync.states.value = AccountSyncState(accountId = null, access, isBound = false)
            val accounts = controller()
            assertEquals(PlannerGate.LOADING to false, accounts.gate to accounts.hasReadingFailed, "$access")
            advanceTimeBy(10_001)
            assertEquals(PlannerGate.LOADING to true, accounts.gate to accounts.hasReadingFailed, "$access")
            accounts.retryReading()
            assertFalse(accounts.hasReadingFailed, "it is tried at once")
            accounts.open()
            accounts.continueWithGoogle()
            runCurrent()
            assertNull(accounts.uiState.form)
        }
        assertEquals(emptyList(), api.calls)
    }

    @Test
    fun rows5And6AnEndedOrDeletedSessionAsksToSignInAgain() = runTest {
        for (deleted in listOf(false, true)) for (state in listOf(open, open.copy(accountId = null))) {
            store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted)
            sync.states.value = state
            val accounts = controller()
            assertEquals(PlannerGate.SIGN_IN, accounts.gate)
            assertEquals(if (deleted) AccountStatus.Deleted(SAM) else AccountStatus.Ended(SAM), accounts.uiState.status)
            assertTrue(accounts.holdsData)
            assertFalse(accounts.joinsDeviceData)
            assertTrue(mayOpenLater(accounts, accounts.gate), "the tapped reminder is this account's")
            assertEquals(ACCOUNT_A, accounts.accountId)
        }
    }

    /** The credentials of a bound device are gone: its account is still the only one that may sign in. */
    @Test
    fun row5ABoundDeviceWithoutCredentialsAsksForItsAccount() = runTest {
        bindings.binding = AccountBinding(BindingState.BOUND, ACCOUNT_A, SAM, "installation")
        sync.states.value = open.copy(accountId = null, dataOwner = ACCOUNT_A)
        val accounts = controller()
        assertEquals(PlannerGate.SIGN_IN to AccountStatus.Ended(SAM), accounts.gate to accounts.uiState.status)
    }

    /** X was signed in at row 10 when its session ended: what is here is still somebody else's (AC13). */
    @Test
    fun row5AnEndedSessionOverForeignTasksPromisesNothingAboutThem() = runTest {
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        sync.states.value = AccountSyncState(null, PlannerAccess.FOREIGN, isBound = false, dataOwner = ACCOUNT_B)
        val accounts = controller()
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)
        assertFalse(accounts.holdsData)
        assertFalse(mayOpenLater(accounts, accounts.gate))
    }

    @Test
    fun row7UnclaimedTasksJoinWhoeverSignsInAfterReadingSo() = runTest {
        sync.states.value = AccountSyncState(null, PlannerAccess.QUESTION, isBound = false, hasUnclaimedData = true)
        val accounts = controller()
        assertEquals(PlannerGate.SIGN_IN to AccountStatus.NotSignedIn, accounts.gate to accounts.uiState.status)
        assertTrue(accounts.joinsDeviceData)
        assertTrue(mayOpenLater(accounts, accounts.gate))
        signIn(accounts)
        assertEquals(ACCOUNT_A, sync.agreedAccount)
    }

    @Test
    fun rows8And9WithoutTheLineNobodyHasAgreedToAnything() = runTest {
        for (state in listOf(
            AccountSyncState(null, PlannerAccess.FOREIGN, isBound = false, dataOwner = ACCOUNT_A), AccountSyncState(null, PlannerAccess.UNKNOWN, isBound = false),
        )) {
            store.credential = StoredCredential.None
            sync.states.value = state
            val accounts = controller()
            assertEquals(PlannerGate.SIGN_IN to AccountStatus.NotSignedIn, accounts.gate to accounts.uiState.status)
            assertFalse(accounts.joinsDeviceData)
            assertFalse(mayOpenLater(accounts, accounts.gate), "the next one may be somebody else")
            signIn(accounts)
            assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
            assertNull(sync.agreedAccount)
        }
    }

    @Test
    fun row10AnotherAccountsTasksStayClosedAndOnlyTheyAreRemoved() = runTest {
        signedIn()
        sync.states.value = AccountSyncState(ACCOUNT_A, PlannerAccess.FOREIGN, isBound = false, dataOwner = ACCOUNT_B)
        val accounts = controller(wipe = wipe)
        assertEquals(PlannerGate.FOREIGN, accounts.gate)
        assertFalse(accounts.holdsData, "nothing is said about them")
        assertFalse(mayOpenLater(accounts, accounts.gate))

        wipe.beforeData = { throw IllegalStateException("disk full") }
        accounts.removeForeignData()
        runCurrent()
        assertEquals(PlannerGate.FOREIGN to ForeignRemoval.FAILED, accounts.gate to accounts.uiState.foreignRemoval)
        assertFalse(accounts.uiState.isSigningOut)

        val mayRemove = CompletableDeferred<Unit>()
        wipe.beforeData = { mayRemove.await() }
        accounts.removeForeignData()
        accounts.removeForeignData()
        accounts.signOut()
        runCurrent()
        assertEquals(PlannerGate.FOREIGN to ForeignRemoval.RUNNING, accounts.gate to accounts.uiState.foreignRemoval)
        mayRemove.complete(Unit)
        runCurrent()
        assertEquals(1 to 0, wipe.foreignClears to wipe.wipes)
        assertEquals("stored", store.session?.token, "the session stays")
        assertEquals(PlannerGate.PREPARING, accounts.gate, "its own planner comes next")
        assertNull(accounts.uiState.foreignRemoval)
        assertEquals("run MANUAL", sync.calls.last())
        assertFalse(api.calls.any { it.startsWith("sign-out") })
    }

    /** Also where the record of an earlier set-up says that it waits for the choice. */
    @Test
    fun rows11And12TheQuestionIsInFrontOfThePlanner() = runTest {
        signedIn()
        for (unclaimed in listOf(true, false)) {
            show(AccountSyncState(ACCOUNT_A, PlannerAccess.QUESTION, isBound = false, hasUnclaimedData = unclaimed))
            val accounts = controller()
            assertEquals(PlannerGate.QUESTION, accounts.gate)
            assertTrue(mayOpenLater(accounts, accounts.gate))
        }
    }

    @Test
    fun rows13And14TheFirstDownloadIsWaitedFor() = runTest {
        signedIn()
        sync.states.value = closed
        val accounts = controller()
        assertEquals(PlannerGate.PREPARING, accounts.gate)
        assertFalse(accounts.holdsData)
        show(open)
        assertEquals(PlannerGate.OPEN, accounts.gate)
    }

    /** Row 15 is a device whose own data is on its way. A failed set-up is the card's business. */
    @Test
    fun rows15And16TheOwnersPlannerIsOpenWithoutAnyRequest() = runTest {
        signedIn()
        for (state in listOf(open, open.copy(isBound = false), open.copy(isBound = false, setupFailure = SetupFailure.STORAGE))) {
            sync.states.value = state
            val accounts = controller()
            assertEquals(PlannerGate.OPEN, accounts.gate)
            assertNull(accounts.uiState.logout)
            assertNull(accounts.uiState.form)
        }
        assertEquals(emptyList(), api.calls)
    }

    /** No frame of the planner shows between a sign-in and the decision about the data. */
    @Test
    fun aSignInShowsNothingOfThePlannerBeforeItIsDecided() = runTest {
        for (decided in listOf(PlannerAccess.FOREIGN, PlannerAccess.QUESTION)) {
            store.credential = StoredCredential.None
            sync.states.value = AccountSyncState(null, PlannerAccess.FOREIGN, isBound = false, dataOwner = ACCOUNT_B)
            val accounts = controller()
            val seen = mutableListOf<PlannerGate>()
            api.beforeAnswer = { seen += accounts.gate }
            store.beforeSave = { seen += accounts.gate }
            sync.onRun = {
                seen += accounts.gate
                sync.states.value = AccountSyncState(ACCOUNT_A, decided, isBound = false)
            }
            signIn(accounts)
            seen += accounts.gate
            assertFalse(PlannerGate.OPEN in seen, "$seen")
            assertTrue(PlannerGate.LOADING in seen)
            assertEquals(PlannerGate.valueOf(decided.name), accounts.gate)
            sync.onRun = { }
        }
    }

    /** The screenless worker asks only about a refused session, and only for a short time. */
    @Test
    fun aWorkerLearnsWhatBecameOfARefusedSession() = runTest {
        signedIn()
        sync.states.value = open
        val accounts = controller()
        accounts.confirmSession()
        assertEquals(emptyList(), api.calls, "nothing was refused")

        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        store.beforeLoad = { }
        show(open.copy(isSessionRefused = true))
        accounts.confirmSession()
        assertIs<AccountStatus.Ended>(accounts.uiState.status)
        assertIs<StoredCredential.Ended>(store.credential)

        signedIn()
        api.beforeAnswer = { awaitCancellation() }
        val silent = controller()
        silent.confirmSession()
        assertIs<AccountStatus.SignedIn>(silent.uiState.status, "no answer ends nothing")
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
        accounts.setEmail(SAM)
        accounts.setPassword(PASSWORD)
        accounts.submit()
        runCurrent()
        assertEquals(listOf("settle", "settle", "run MANUAL"), sync.calls)

        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        accounts.refresh()
        runCurrent()
        assertIs<AccountStatus.Ended>(accounts.uiState.status)
        assertEquals("run MANUAL", sync.calls.last())
        assertEquals(4, sync.calls.size)

        accounts.signOut()
        runCurrent()
        assertEquals(listOf("leave", "run MANUAL"), sync.calls.drop(4))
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
}
