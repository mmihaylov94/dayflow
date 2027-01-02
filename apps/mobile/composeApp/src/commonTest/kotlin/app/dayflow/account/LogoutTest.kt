package app.dayflow.account

import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAuthApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext

/** Log out: sync, question, removal, and what happens when any of it stops (AC-AU12, P-71). */
@OptIn(ExperimentalCoroutinesApi::class)
class LogoutTest {
    private fun TestScope.passSeconds(seconds: Long) {
        advanceTimeBy(seconds * 1_000 + 1)
        runCurrent()
    }

    private fun asking(pending: Int = 0, conflicts: Int = 0, problem: LogoutProblem? = null) =
        LogoutState(LogoutStep.ASKING, removesData = true, WaitingChanges(pending, conflicts), problem)

    @Test
    fun itSyncsAsksAndThenRemoves() = accountTest {
        sync.waiting = WaitingChanges(pending = 3)
        sync.onRun = { sync.waiting = WaitingChanges() }
        val order = mutableListOf<String>()
        api.beforeAnswer = { order += "$it, stopped=${sync.isStopped}" }
        wipe.beforeMarker = { order += "marker, stopped=${sync.isStopped}" }
        wipe.beforeData = { order += "data, stopped=${sync.isStopped}" }
        wipe.afterMarker = { order += "wipe, stopped=${sync.isStopped}" }
        act { logOut() }
        assertEquals(asking(), state.logout)
        assertEquals(emptyList(), order)
        assertNothingRemoved()

        act {
            confirmLogout()
            confirmLogout()
            cancelLogout()
            logOut()
            open()
        }
        assertEquals(
            listOf("marker, stopped=false", "data, stopped=true", "sign-out stored, stopped=true", "wipe, stopped=true"), order,
            "no change can come between the last look at the data and its removal, whatever the network does",
        )
        assertRemoved()
        assertEquals(AccountPage.WELCOME to AccountInfo.LOGGED_OUT, form.page to form.info)
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)
        assertEquals("run MANUAL", sync.calls.last(), "the engine learns that nobody is signed in")

        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
        signIn()
        assertEquals(ACCOUNT_B, store.session?.accountId, "any account may sign in now")
    }

    @Test
    fun theQuestionCountsWhatCouldNotBeSentAndCanSyncAgain() = accountTest {
        sync.waiting = WaitingChanges(pending = 3, conflicts = 2)
        act { signOut() }
        assertEquals(asking(3, 2), state.logout, "the button of old asks too, because the data is here")
        sync.onRun = { sync.waiting = WaitingChanges(conflicts = 2) }
        act { logOut() }
        assertEquals(asking(0, 2), state.logout)
        act { cancelLogout() }
        assertNull(state.logout)
        assertEquals(AccountStatus.SignedIn(SAM), state.status)
        assertEquals(emptyList(), api.calls)
        assertNothingRemoved()
    }

    // ---- A server that never answers ----

    @Test
    fun theLastSyncIsWaitedForTenSecondsAtMost() = accountTest { test ->
        sync.onRun = { awaitCancellation() }
        act { logOut() }
        assertEquals(LogoutStep.SYNCING, state.logout?.step)
        test.advanceTimeBy(9_999)
        test.runCurrent()
        assertEquals(LogoutStep.SYNCING, state.logout?.step)
        test.passSeconds(0)
        assertEquals(asking(), state.logout)
        act { logOut() }
        act { skipLogoutSync() }
        assertEquals(asking(), state.logout, "skipped")
        act { logOut() }
        act { cancelLogout() }
        test.passSeconds(20)
        assertNull(state.logout)
        assertNothingRemoved()
    }

    @Test
    fun theRevocationIsWaitedForFiveSecondsAtMost() = accountTest { test ->
        act { logOut() }
        // The transport does not even notice that it is cancelled.
        api.beforeAnswer = { withContext(NonCancellable) { awaitCancellation() } }
        act { confirmLogout() }
        test.advanceTimeBy(4_999)
        test.runCurrent()
        assertEquals(LogoutStep.REMOVING, state.logout?.step)
        assertEquals(1 to 0, wipe.clears to wipe.wipes, "the data is gone, and the rest waits")
        test.passSeconds(0)
        assertRemoved()
    }

    @Test
    fun anyAnswerToTheRevocationIsGoodEnough() {
        for (answer in listOf(AuthResult.Offline, AuthResult.Unexpected, refused(AuthProblem.RATE_LIMITED, 60), refused(AuthProblem.SESSION_REVOKED))) {
            accountTest {
                api.signOut = answer
                act { logOut() }
                act { confirmLogout() }
                assertRemoved()
            }
        }
    }

    // ---- Without a session ----

    @Test
    fun anEndedSessionNeedsNoNetwork() {
        for (deleted in listOf(false, true)) accountTest {
            store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted)
            sync.waiting = WaitingChanges(pending = 1)
            restart()
            sync.calls.clear()
            act { logOut() }
            assertEquals(asking(1), state.logout)
            act { confirmLogout() }
            assertRemoved()
            assertEquals(emptyList(), api.calls)
            assertEquals(listOf("stop", "run MANUAL"), sync.calls)
        }
    }

    /** "Sign in again" in the question. */
    @Test
    fun signingInTakesThePlaceOfTheQuestion() = accountTest {
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        restart()
        act { logOut() }
        act { open() }
        assertNull(state.logout)
        assertEquals(AccountPage.WELCOME, form.page)
    }

    // ---- What stays ----

    @Test
    fun anInstallationThatNeverJoinedOnlyEndsItsSession() = accountTest(isBound = false) {
        sync.calls.clear()
        act { logOut() }
        assertEquals(LogoutState(LogoutStep.ASKING, removesData = false), state.logout)
        assertEquals(emptyList(), sync.calls, "there is nothing to sync")
        act { confirmLogout() }
        assertEquals(0, wipe.wipes)
        assertEquals(listOf("sign-out stored"), api.calls)
        assertEquals(AccountStatus.NotSignedIn, state.status)
        assertEquals(PlannerGate.SIGN_IN, accounts.gate, "the tasks stay, and nobody may open them")
        assertEquals(AccountPage.WELCOME to AccountInfo.LOGGED_OUT, form.page to form.info)
        assertNull(state.message)
        assertNull(state.logout)
    }

    /** Whatever arrived in the account, the tasks stay here and their owner's, so there is nothing to decide. */
    @Test
    fun aSetupEndsWithTheLogoutAndAsksNothingMore() {
        for (exit in SetupExit.entries) accountTest(isBound = false) {
            sync.work = UnfinishedWork.SETUP
            var ends = 0
            sync.onEndSetup = { exit.also { ends++ } }
            act { logOut() }
            assertEquals(LogoutState(LogoutStep.ASKING, removesData = false), state.logout)
            assertEquals(0, ends, "nothing ends before the answer")
            act { confirmLogout() }
            assertEquals(1, ends)
            assertEquals(AccountStatus.NotSignedIn, state.status)
            assertEquals(1, api.calls.count { it.startsWith("sign-out") })
            assertEquals(0, wipe.wipes)
            assertNull(state.logout)
        }
    }

    /** "Use a different account" in front of a closed planner removes nothing, so it asks nothing. */
    @Test
    fun anotherAccountIsAQuestionOnlyWhereDataWouldGo() {
        accountTest(isBound = false) { test ->
            sync.states.value = ready.copy(access = PlannerAccess.QUESTION)
            test.runCurrent()
            act { signOut() }
            assertNull(state.logout)
            assertEquals(AccountStatus.NotSignedIn, state.status)
            assertNull(state.form, "the first page says nothing about a logout")
            assertEquals(1, google.forgets)
            assertEquals(listOf(false), sessions)
        }
        accountTest {
            act { signOut() }
            assertEquals(asking(), state.logout)
            assertIs<StoredCredential.Active>(store.credential)
        }
        // The device is bound to somebody else, whose changes are neither counted nor removed.
        accountTest { test ->
            sync.states.value = ready.copy(access = PlannerAccess.FOREIGN, dataOwner = ACCOUNT_B)
            test.runCurrent()
            act { signOut() }
            assertNull(state.logout)
            assertEquals(0, wipe.wipes)
            assertIs<StoredCredential.None>(store.credential)
        }
    }

    @Test
    fun withoutAWipeLoggingOutKeepsTheDataAndItsAccount() = accountTest {
        restart(canWipe = false)
        act { signOut() }
        assertEquals(AccountStatus.Ended(SAM), state.status)
        assertNull(state.message)
        assertNothingRemoved()
    }

    /** A run that was still going on found something new, for example a conflict. */
    @Test
    fun moreThatWaitsThanWasShownIsAskedAboutAgain() = accountTest {
        act { logOut() }
        wipe.beforeMarker = { sync.waiting = WaitingChanges(conflicts = 1) }
        var isMarkTakenBack = false
        wipe.beforeCancel = { isMarkTakenBack = wipe.isMarked }
        sync.calls.clear()
        act { confirmLogout() }
        assertEquals(asking(conflicts = 1, problem = LogoutProblem.MORE_WAITING), state.logout)
        assertFalse(state.isSigningOut)
        assertEquals(emptyList(), api.calls, "nothing was ended either")
        assertTrue(isMarkTakenBack)
        assertEquals(listOf("stop", "run MANUAL"), sync.calls, "the removal had stopped the active run")
        assertNothingRemoved()
        restart()
        assertNothingRemoved()
        act { logOut() }
        assertEquals(asking(conflicts = 1), state.logout)
        act { confirmLogout() }
        assertRemoved()
    }

    /** A change that was on its way when the user confirmed, or a draft that was saved a moment later. */
    @Test
    fun whatIsStoredAtTheLastMomentIsAskedAboutBeforeAnythingEnds() {
        for (late in listOf(WaitingChanges(pending = 1), WaitingChanges(draft = 7))) accountTest {
            act { logOut() }
            wipe.beforeData = { sync.waiting = late }
            sync.calls.clear()
            act { confirmLogout() }
            assertEquals(LogoutState(LogoutStep.ASKING, removesData = true, late, LogoutProblem.MORE_WAITING), state.logout)
            assertEquals(emptyList(), api.calls, "the session goes on")
            assertEquals(listOf("stop", "run MANUAL"), sync.calls)
            assertEquals(0, wipe.clears)
            assertNothingRemoved()
            restart()
            assertEquals(AccountStatus.SignedIn(SAM), state.status)
            wipe.beforeData = { }
            act { logOut() }
            act { confirmLogout() }
            assertRemoved()
        }
    }

    @Test
    fun dataThatCannotBeRemovedKeepsTheSession() = accountTest {
        act { logOut() }
        wipe.beforeData = { throw IllegalStateException("disk full") }
        act { confirmLogout() }
        assertEquals(asking(problem = LogoutProblem.FAILED), state.logout)
        assertEquals(emptyList(), api.calls)
        assertNothingRemoved()
    }

    /** It is written again a moment after every letter, so its time tells one text from another. */
    @Test
    fun aDraftIsLostOnlyAsItWasShown() {
        val shown = WaitingChanges(draft = 7)
        for ((now, isAsked) in listOf(shown to false, WaitingChanges() to false, WaitingChanges(draft = 8) to true)) accountTest {
            sync.waiting = shown
            act { logOut() }
            assertEquals(shown, state.logout?.waiting)
            sync.waiting = now
            act { confirmLogout() }
            if (isAsked) assertEquals(LogoutProblem.MORE_WAITING, state.logout?.problem) else assertRemoved()
        }
    }

    @Test
    fun whatChangedBeforeTheMarkIsNoticedWithoutOne() = accountTest {
        act { logOut() }
        sync.waiting = WaitingChanges(pending = 1)
        wipe.beforeMarker = { error("The mark was written") }
        act { confirmLogout() }
        assertEquals(asking(1, problem = LogoutProblem.MORE_WAITING), state.logout)
        act { logOut() }
        assertEquals(asking(1), state.logout, "after another sync it is an ordinary question")
        assertNothingRemoved()
    }

    /** What was agreed to has synced, and as much has changed since. */
    @Test
    fun otherChangesWithTheSameCountsAreAskedAboutToo() {
        val agreed = WaitingChanges(pending = 1, conflicts = 1, newestChange = 7, conflictIds = setOf("a"))
        val others = listOf(agreed.copy(newestChange = 8), agreed.copy(conflictIds = setOf("b")), agreed.copy(pending = 0, newestChange = 8), agreed.copy(draft = 7))
        for (now in others) accountTest {
            sync.waiting = agreed
            act { logOut() }
            sync.waiting = now
            act { confirmLogout() }
            assertEquals(LogoutProblem.MORE_WAITING, state.logout?.problem)
            assertNothingRemoved()
        }
        for (now in listOf(agreed, agreed.copy(pending = 0, newestChange = 0), agreed.copy(conflicts = 0, conflictIds = emptySet()))) accountTest {
            sync.waiting = agreed
            act { logOut() }
            sync.waiting = now
            act { confirmLogout() }
            assertRemoved()
        }
    }

    // ---- Failures ----

    @Test
    fun aRemovalThatCannotBeginLeavesTheQuestion() = accountTest {
        act { logOut() }
        wipe.beforeMarker = { throw IllegalStateException("disk full") }
        act { confirmLogout() }
        assertEquals(asking(problem = LogoutProblem.FAILED), state.logout)
        assertFalse(state.isSigningOut)
        assertNull(state.message, "the question says it, and would cover a snackbar")
        assertEquals("run MANUAL", sync.calls.last())
        assertEquals(PlannerGate.OPEN, accounts.gate)
        assertNothingRemoved()
        wipe.beforeMarker = { }
        act { confirmLogout() }
        assertRemoved()
    }

    @Test
    fun aRemovalThatStopsCanOnlyGoOnAndNothingSyncsMeanwhile() = accountTest {
        act { logOut() }
        wipe.afterMarker = { throw IllegalStateException("disk full") }
        act { confirmLogout() }
        assertEquals(LogoutStep.FAILED, state.logout?.step)
        assertTrue(sync.isStopped)
        act {
            cancelLogout()
            logOut()
            signOut()
            open()
            refresh()
        }
        assertEquals(LogoutStep.FAILED, state.logout?.step)
        assertEquals(listOf("sign-out stored"), api.calls)
        assertNull(state.form)

        act { confirmLogout() }
        assertEquals(LogoutStep.FAILED, state.logout?.step, "it failed once more")
        wipe.afterMarker = { }
        act {
            confirmLogout()
            confirmLogout()
        }
        assertRemoved()
        assertEquals(1, api.calls.size)
    }

    /** Nothing has been removed yet, so the next start must not do it either. */
    @Test
    fun aRemovalThatCannotStopSynchronizationIsTakenBack() = accountTest {
        act { logOut() }
        sync.failsToLeave = true
        act { confirmLogout() }
        assertEquals(asking(problem = LogoutProblem.FAILED), state.logout)
        assertEquals(emptyList(), api.calls)
        assertNothingRemoved()
        sync.failsToLeave = false
        restart()
        assertNothingRemoved()
        assertEquals(AccountStatus.SignedIn(SAM), state.status)
    }

    /** A new question while the next start would still remove everything would be a lie. */
    @Test
    fun theQuestionReturnsOnlyOnceTheMarkIsGone() = accountTest {
        act { logOut() }
        wipe.beforeMarker = { sync.waiting = WaitingChanges(pending = 1) }
        wipe.beforeCancel = { throw IllegalStateException("read-only") }
        act { confirmLogout() }
        assertEquals(LogoutStep.FAILED, state.logout?.step)
        wipe.beforeCancel = { }
        act { confirmLogout() }
        assertEquals(asking(1, problem = LogoutProblem.MORE_WAITING), state.logout)
        assertNothingRemoved()
    }

    // ---- Process death ----

    @Test
    fun aProcessThatDiesBeforeTheRemovalBeginsRemovesNothing() {
        val steps = mapOf<String, AccountScene.() -> Unit>(
            "syncing" to {
                sync.onRun = { awaitCancellation() }
                act { logOut() }
            },
            "asking" to { act { logOut() } },
            "before the marker" to {
                wipe.beforeMarker = { awaitCancellation() }
                act { logOut() }
                act { confirmLogout() }
            },
        )
        for ((step, reach) in steps) accountTest {
            sync.waiting = WaitingChanges(pending = 2)
            reach()
            sync.onRun = { }
            wipe.beforeMarker = { }
            restart()
            assertNothingRemoved()
            assertEquals(AccountStatus.SignedIn(SAM), state.status, step)
            assertNull(state.logout, step)
            assertEquals(PlannerGate.OPEN, accounts.gate, step)
            act { logOut() }
            assertEquals(asking(2), state.logout, step)
        }
    }

    /** The user has confirmed it, and what waits was in the question (C9). */
    @Test
    fun aConfirmedLogoutIsFinishedAlsoWhenTheProcessDiesBeforeTheServerAnswers() = accountTest {
        sync.waiting = WaitingChanges(pending = 2)
        api.beforeAnswer = { awaitCancellation() }
        act { logOut() }
        act { confirmLogout() }
        assertEquals(1 to 0, wipe.clears to wipe.wipes)
        assertTrue(wipe.isMarked)
        restart()
        assertRemoved()
        assertEquals(listOf("sign-out stored"), api.calls, "the next start needs no network")
        assertEquals(AccountInfo.LOGGED_OUT, form.info)
    }

    /** The process died between the mark and the last look at what waits. */
    private fun AccountScene.confirmedFor(agreed: WaitingChanges?) {
        wipe.isMarked = true
        wipe.agreed = agreed
        sync.calls.clear()
        restart()
    }

    @Test
    fun theNextStartAsksAgainWhenSomethingElseWaits() {
        val now = WaitingChanges(pending = 2, conflicts = 1, newestChange = 9, conflictIds = setOf("a"))
        for (agreed in listOf(now.copy(pending = 1), now.copy(conflicts = 0, conflictIds = emptySet()), now.copy(newestChange = 8), null)) accountTest {
            sync.waiting = now
            confirmedFor(agreed)
            assertNothingRemoved()
            assertEquals(LogoutState(LogoutStep.ASKING, removesData = true, now, LogoutProblem.UNFINISHED), state.logout)
            assertEquals(AccountStatus.SignedIn(SAM), state.status)
            assertFalse(state.isSigningOut)
            assertEquals(PlannerGate.OPEN, accounts.gate, "nothing is missing, so the planner is as before")
            assertEquals("run START", sync.calls.last(), "the first run saw no session")

            act { leaveLogout() }
            assertEquals(LogoutStep.ASKING, state.logout?.step, "it opened outside Profile and stays until it is answered")
            restart()
            assertNull(state.logout, "it is an ordinary signed-in start")
            assertNothingRemoved()
            act { logOut() }
            act { confirmLogout() }
            assertRemoved()
        }
    }

    @Test
    fun theQuestionOfTheNextStartCanBeAnsweredEitherWay() {
        for (confirms in listOf(true, false)) accountTest {
            sync.waiting = WaitingChanges(pending = 1)
            confirmedFor(WaitingChanges())
            act { if (confirms) confirmLogout() else cancelLogout() }
            assertNull(state.logout)
            if (confirms) assertRemoved() else assertNothingRemoved()
        }
    }

    @Test
    fun theNextStartFinishesWhatWasAgreedTo() {
        val agreed = WaitingChanges(pending = 2, conflicts = 1, newestChange = 9, conflictIds = setOf("a"))
        for (now in listOf(agreed, agreed.copy(pending = 1), WaitingChanges())) accountTest {
            sync.waiting = now
            confirmedFor(agreed)
            assertRemoved()
            assertEquals(AccountInfo.LOGGED_OUT, form.info)
        }
    }

    /** Whether synchronization can be stopped says nothing about what the user wants, and nothing is gone yet. */
    @Test
    fun aConfirmedRemovalThatCannotBeginAtTheStartIsAskedAboutAgain() = accountTest {
        sync.failsToLeave = true
        confirmedFor(WaitingChanges())
        assertEquals(asking(problem = LogoutProblem.UNFINISHED), state.logout)
        assertNothingRemoved()
        sync.failsToLeave = false
        act { confirmLogout() }
        assertRemoved()
    }

    @Test
    fun aRemovalThatHasBegunIsFinishedWhateverWaits() = accountTest {
        sync.waiting = WaitingChanges(pending = 5, newestChange = 20)
        wipe.hasBegun = true
        confirmedFor(agreed = null)
        assertRemoved()
    }

    /** At the start there is no question to go back to: the mark stays until everything is gone. */
    @Test
    fun aRemovalThatCannotGoOnAtTheStartKeepsItsMark() = accountTest {
        wipe.isMarked = true
        wipe.hasBegun = true
        sync.failsToLeave = true
        restart()
        assertEquals(LogoutStep.FAILED, state.logout?.step)
        assertEquals(PlannerGate.LOADING, accounts.gate)
        assertTrue(wipe.isMarked)
        sync.failsToLeave = false
        act { confirmLogout() }
        assertRemoved()
    }

    @Test
    fun aProcessThatDiesDuringTheRemovalFinishesItFirst() = accountTest {
        act { logOut() }
        wipe.afterMarker = { awaitCancellation() }
        act { confirmLogout() }
        sync.calls.clear()
        restart()
        assertEquals(PlannerGate.LOADING, accounts.gate, "nothing of the account shows")
        assertEquals(AccountStatus.Loading, state.status)
        assertEquals(listOf("stop"), sync.calls, "not even the binding is looked at before")

        wipe.afterMarker = { throw IllegalStateException("disk full") }
        restart()
        assertEquals(LogoutStep.FAILED, state.logout?.step)
        assertEquals(PlannerGate.LOADING, accounts.gate)
        wipe.afterMarker = { }
        act { confirmLogout() }
        assertRemoved()
        assertEquals(AccountInfo.LOGGED_OUT, form.info)
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)

        restart()
        assertNull(state.form, "said once")
        assertIs<AccountStatus.NotSignedIn>(state.status)
    }
}
