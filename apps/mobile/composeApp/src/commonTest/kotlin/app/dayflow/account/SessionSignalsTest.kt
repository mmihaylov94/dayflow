package app.dayflow.account

import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAuthApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/** An ended session, a deleted account and another account, by whom they are found (AC-AU11, AC-AU14, P-96). */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionSignalsTest {
    private val signals = mapOf(
        AuthProblem.SESSION_REVOKED to AccountStatus.Ended(SAM),
        AuthProblem.ACCOUNT_DELETED to AccountStatus.Deleted(SAM),
    )

    private fun AccountScene.assertEnded(status: AccountStatus, how: String) {
        assertEquals(status, state.status, how)
        assertNull(state.form, how)
        assertEquals(status is AccountStatus.Deleted, assertIs<StoredCredential.Ended>(store.credential, how).deleted, how)
        assertEquals("run MANUAL", sync.calls.last(), how)
        assertNothingRemoved()
        restart()
        assertEquals(status, state.status, "$how, after a restart")
    }

    @Test
    fun synchronizationAndEveryAccountCallLeadToTheSameState() {
        val calls = mapOf<String, AccountScene.(AuthProblem) -> Unit>(
            "the engine" to {
                api.account = refused(it)
                sync.states.value = ready.copy(isSessionRefused = true)
                act { }
            },
            "the card" to {
                api.account = refused(it)
                act { refresh() }
            },
            "the devices" to {
                api.devices = refused(it)
                act { openAccount(AccountPage.DEVICES) }
            },
            "signing out others" to {
                api.devices = AuthResult.Ok(listOf(SignedInDevice("a", true), SignedInDevice("b", false)))
                at(AccountPage.DEVICES)
                api.signOutOthers = refused(it)
                act { signOutOthers() }
            },
            "Google's nonce" to {
                at(AccountPage.ADD_GOOGLE)
                api.nonce = { refused(it) }
                confirmDeletion()
            },
            "adding Google" to {
                at(AccountPage.ADD_GOOGLE)
                api.linkGoogle = refused(it)
                confirmDeletion()
            },
            "a deletion code" to {
                at(AccountPage.DELETE_PROOF)
                api.deletionCode = refused(it)
                act { chooseDeletionWay(DeletionWay.CODE) }
                act { submit() }
            },
            // Nobody on this device has asked for a deletion before, so somebody else did, and nothing is removed.
            "the deletion" to {
                at(AccountPage.DELETE_PROOF)
                api.requestDeletion = refused(it)
                confirmDeletion()
            },
        )
        for ((problem, status) in signals) for ((how, find) in calls) accountTest {
            find(problem)
            assertEnded(status, "$how: $problem")
        }
    }

    /** What the engine finds while another question is on its way is asked again: that answer may be older. */
    @Test
    fun aRefusalDuringARefreshIsNotLost() = accountTest {
        val old = CompletableDeferred<Unit>()
        api.beforeAnswer = { old.await() }
        act { refresh() }
        api.beforeAnswer = { }
        api.account = refused(AuthProblem.SESSION_REVOKED)
        sync.states.value = ready.copy(isSessionRefused = true)
        act { }
        assertEquals(AccountStatus.Ended(SAM), state.status)
        old.complete(Unit)
        act { }
        assertEquals(AccountStatus.Ended(SAM), state.status)
    }

    @Test
    fun aRefusalThatNobodyCanExplainYetIsAskedAboutAgain() = accountTest { test ->
        api.account = AuthResult.Offline
        sync.states.value = ready.copy(isSessionRefused = true)
        act { }
        assertEquals(AccountStatus.SignedIn(SAM, isOffline = true), state.status)
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        test.advanceTimeBy(30_000)
        test.runCurrent()
        assertEquals(AccountStatus.Deleted(SAM), state.status)
        assertNothingRemoved()
    }

    /** The refusal of the session before is still stored, so the one of the new session changes nothing that could be seen. */
    @Test
    fun aRefusalThatLooksLikeTheOneBeforeIsNoticed() = accountTest {
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        sync.states.value = ready.copy(isSessionRefused = true)
        restart()
        api.account = AuthResult.Ok(Account(ACCOUNT_A, SAM))
        sync.onRun = { api.account = refused(AuthProblem.SESSION_REVOKED) }
        signIn()
        assertEquals(AccountStatus.Ended(SAM), state.status)
    }

    @Test
    fun aRefusalDuringAFailedLogOutIsNotLost() = accountTest {
        act { logOut() }
        api.account = refused(AuthProblem.SESSION_REVOKED)
        wipe.beforeMarker = {
            sync.states.value = ready.copy(isSessionRefused = true)
            throw IllegalStateException("disk full")
        }
        act { confirmLogout() }
        assertEquals(AccountStatus.Ended(SAM), state.status)
        assertNothingRemoved()
    }

    // ---- Who may resume ----

    @Test
    fun onlyTheSameAccountResumes() {
        for ((status, deleted) in listOf(AccountStatus.Ended(SAM) to false, AccountStatus.Deleted(SAM) to true)) accountTest {
            store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted)
            sync.waiting = WaitingChanges(pending = 3)
            restart()
            assertEquals(status, state.status)

            api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
            signIn()
            assertEquals(AccountNotice.REFUSED_NEW_ACCOUNT, state.notice)
            assertEquals(status, state.status)
            assertEquals("sign-out token-b", api.calls.last())
            assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(store.credential).accountId)
            assertNothingRemoved()

            act { leave() }
            sync.calls.clear()
            api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_A)))
            signIn()
            assertEquals(AccountStatus.SignedIn(SAM), state.status)
            assertNull(state.notice)
            assertEquals(listOf("settle", "run MANUAL"), sync.calls)
            assertEquals(3, sync.waiting.pending)
        }
    }

    /** Google's answer has no email, so the refused session is asked for it before it is given back. */
    @Test
    fun theReasonForARefusalFollowsTheEmailAlsoWithGoogle() {
        for ((email, notice) in listOf("SAM@example.invalid" to AccountNotice.REFUSED_NEW_ACCOUNT, "kim@example.invalid" to AccountNotice.REFUSED)) {
            accountTest {
                store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
                restart()
                api.google = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
                api.account = AuthResult.Ok(Account(ACCOUNT_B, email))
                act { open() }
                act { continueWithGoogle() }
                assertEquals(notice, state.notice)
                assertEquals(listOf("account token-b", "sign-out token-b"), api.calls.takeLast(2))
            }
        }
    }

    // ---- How this device signed in ----

    @Test
    fun theWayOfTheLastSignInIsRemembered() = accountTest(isBound = false) {
        act { signOut() }
        assertNull(methods.method)
        signIn()
        assertEquals(SignInMethod.PASSWORD, state.signInMethod)
        restart()
        assertEquals(SignInMethod.PASSWORD, state.signInMethod)
        act { signOut() }
        assertNull(state.signInMethod)
        act { open() }
        act { continueWithGoogle() }
        assertNotNull(store.session)
        assertEquals(SignInMethod.GOOGLE, state.signInMethod)
        assertEquals(SignInMethod.GOOGLE, methods.method)
    }
}
