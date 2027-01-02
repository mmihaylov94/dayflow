package app.dayflow.account

import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.INSTALLATION
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

private const val NEW = "another long phrase"

/** The signed-in account's pages: devices, adding Google, deleting the account and cancelling that (AC-AU14). */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountPagesTest {
    private fun others(count: Int) =
        AuthResult.Ok(listOf(SignedInDevice(INSTALLATION, isCurrent = true)) + List(count) { SignedInDevice("other-$it", isCurrent = false) })

    /** What an answer that says nothing about the account shows on every page. */
    private val troubles = listOf(
        AuthResult.Offline to AccountAlert.OFFLINE,
        AuthResult.Unexpected to AccountAlert.UNEXPECTED,
        refused(AuthProblem.RATE_LIMITED) to AccountAlert.RATE_LIMITED,
        refused(AuthProblem.SYNC_BUSY) to AccountAlert.BUSY,
    )

    // ---- Devices ----

    @Test
    fun theOtherDevicesAreCountedAndSignedOut() = accountTest {
        api.devices = others(2)
        at(AccountPage.DEVICES)
        assertEquals(2, form.otherDevices)
        act {
            signOutOthers()
            signOutOthers()
        }
        assertEquals(listOf("devices stored", "others-sign-out stored"), api.calls)
        assertEquals(0, form.otherDevices)
        assertEquals(AccountInfo.OTHERS_SIGNED_OUT, form.info)
        act { signOutOthers() }
        assertEquals(2, api.calls.size, "there is nobody left to sign out")
        act { back() }
        assertEquals(AccountPage.ACCOUNT, form.page)
        act { back() }
        assertNull(state.form)
    }

    @Test
    fun devicesThatCannotBeCountedAreNotCalledNone() = accountTest {
        for ((answer, alert) in troubles) {
            api.devices = answer
            at(AccountPage.DEVICES)
            assertNull(form.otherDevices)
            assertEquals(alert, form.alert)
        }
        api.devices = others(1)
        act { checkDevices() }
        assertEquals(1, form.otherDevices)
        for ((answer, alert) in troubles) {
            api.signOutOthers = answer
            act { checkDevices() }
            act { signOutOthers() }
            assertEquals(alert, form.alert)
            assertEquals(1.takeIf { answer is AuthResult.Problem }, form.otherDevices, "without an answer nobody knows")
        }
        assertIs<AccountStatus.SignedIn>(state.status)
    }

    // ---- Adding Google ----

    @Test
    fun googleIsAddedWithThePasswordAndAProofOfItsOwn() = accountTest {
        at(AccountPage.ADD_GOOGLE)
        act { submit() }
        assertEquals(AccountFieldError.PASSWORD_MISSING, form.errors[AccountField.PASSWORD])
        act { setPassword(PASSWORD) }
        act {
            submit()
            submit()
        }
        assertEquals(listOf("nonce link stored", "link-google stored proof-for-nonce-1 nonce-1 $PASSWORD"), api.calls)
        assertEquals(AccountPage.METHODS to AccountInfo.GOOGLE_ADDED, form.page to form.info)
        assertEquals("", form.password)
        assertEquals(SignInMethod.PASSWORD, state.signInMethod)
    }

    @Test
    fun aRefusedGoogleKeepsTheSessionAndTakesANewProof() = accountTest {
        at(AccountPage.ADD_GOOGLE)
        api.linkGoogle = refused(AuthProblem.INVALID_CREDENTIALS)
        confirmDeletion()
        assertEquals(AccountFieldError.LINK_PASSWORD_WRONG, form.errors[AccountField.PASSWORD])
        assertEquals("", form.password)
        for ((answer, alert) in troubles + (refused(AuthProblem.IDENTITY_CONFLICT) to AccountAlert.GOOGLE_NOT_LINKABLE) +
            (refused(AuthProblem.GOOGLE_UNAVAILABLE) to AccountAlert.GOOGLE_UNAVAILABLE)) {
            api.linkGoogle = answer
            confirmDeletion()
            assertEquals(alert, form.alert)
        }
        assertEquals(google.nonces.size, google.nonces.toSet().size)
        for ((answer, alert) in listOf(GoogleIdentityResult.Unavailable to AccountAlert.GOOGLE_UNAVAILABLE, GoogleIdentityResult.Failed to AccountAlert.GOOGLE_UNCONFIRMED)) {
            google.result = { answer }
            confirmDeletion()
            assertEquals(alert, form.alert)
        }
        google.result = { GoogleIdentityResult.Cancelled }
        confirmDeletion()
        assertEquals(AccountInfo.GOOGLE_CANCELLED, form.info)
        google.isConfigured = false
        confirmDeletion()
        assertEquals(AccountAlert.GOOGLE_NOT_CONFIGURED, form.alert)
        assertEquals("stored", store.session?.token)
    }

    @Test
    fun aGoogleSignInIsNotOfferedToAddGoogle() = accountTest {
        methods.method = SignInMethod.GOOGLE
        restart()
        act { openAccount(AccountPage.ADD_GOOGLE) }
        assertNull(state.form)
    }

    // ---- Changing the password ----

    private fun AccountScene.changePassword(current: String = PASSWORD, new: String = NEW) = act {
        setPassword(current)
        setNewPassword(new)
        submit()
        submit()
    }

    @Test
    fun aChangedPasswordKeepsThisSession() = accountTest {
        at(AccountPage.CHANGE_PASSWORD)
        changePassword()
        assertEquals(listOf("change-password stored $PASSWORD $NEW"), api.calls)
        assertEquals(AccountPage.METHODS to AccountInfo.OWN_PASSWORD_CHANGED, form.page to form.info)
        assertEquals("" to "", form.password to form.newPassword)
        assertEquals("stored", store.session?.token)
        assertEquals(AccountStatus.SignedIn(SAM), state.status)
        assertNothingRemoved()
    }

    /** Only the new one has to follow the rules; an old one is whatever it is. */
    @Test
    fun bothPasswordsAreCheckedBeforeAnythingIsSent() = accountTest {
        at(AccountPage.CHANGE_PASSWORD)
        act { submit() }
        assertEquals(
            mapOf(AccountField.PASSWORD to AccountFieldError.PASSWORD_MISSING, AccountField.NEW_PASSWORD to AccountFieldError.PASSWORD_MISSING), form.errors,
        )
        assertEquals(AccountField.PASSWORD, form.focus)
        changePassword(current = "old", new = "short")
        assertEquals(mapOf(AccountField.NEW_PASSWORD to AccountFieldError.PASSWORD_SHORT), form.errors)
        assertEquals(AccountField.NEW_PASSWORD, form.focus)
        changePassword(new = "x".repeat(129))
        assertEquals(mapOf(AccountField.NEW_PASSWORD to AccountFieldError.PASSWORD_LONG), form.errors)
        assertEquals(emptyList(), api.calls)
        changePassword(current = "old")
        assertEquals(listOf("change-password stored old $NEW"), api.calls)
    }

    @Test
    fun aWrongCurrentPasswordIsNoEndedSession() = accountTest {
        at(AccountPage.CHANGE_PASSWORD)
        for (answer in listOf(refused(AuthProblem.INVALID_CREDENTIALS), refused(AuthProblem.INVALID, null, "currentPassword"))) {
            api.changePassword = answer
            changePassword(current = "wrong one here")
            assertEquals(mapOf(AccountField.PASSWORD to AccountFieldError.CURRENT_PASSWORD_WRONG), form.errors)
            assertEquals(AccountField.PASSWORD, form.focus)
            assertEquals("" to NEW, form.password to form.newPassword, "only the wrong one has to be typed again")
            assertEquals(AccountStatus.SignedIn(SAM), state.status)
            assertEquals("stored", store.session?.token)
        }
        api.changePassword = AuthResult.Ok(Unit)
        changePassword()
        assertEquals(AccountInfo.OWN_PASSWORD_CHANGED, form.info)
    }

    /** Whether it was changed is not known without an answer, and the page says so. */
    @Test
    fun everyOtherAnswerKeepsThePageAndWhatWasTyped() = accountTest { test ->
        at(AccountPage.CHANGE_PASSWORD)
        val answers = listOf(
            AuthResult.Offline to AccountAlert.PASSWORD_UNCLEAR,
            AuthResult.Unexpected to AccountAlert.PASSWORD_UNCLEAR,
            refused(AuthProblem.RATE_LIMITED) to AccountAlert.RATE_LIMITED,
            refused(AuthProblem.SYNC_BUSY) to AccountAlert.BUSY,
            refused(AuthProblem.INVALID, null, "newPassword") to AccountAlert.UNEXPECTED,
            refused(AuthProblem.INVALID) to AccountAlert.UNEXPECTED,
        )
        for ((answer, alert) in answers) {
            api.changePassword = answer
            changePassword()
            assertEquals(AccountPage.CHANGE_PASSWORD to alert, form.page to form.alert)
            assertEquals(PASSWORD to NEW, form.password to form.newPassword)
            assertNull(form.progress)
            assertEquals(AccountStatus.SignedIn(SAM), state.status)
        }
        api.changePassword = refused(AuthProblem.RATE_LIMITED, 30)
        changePassword()
        assertEquals(30, form.waitSeconds)
        val calls = api.calls.size
        act { submit() }
        assertEquals(calls, api.calls.size, "not before the wait is over")
        test.advanceTimeBy(30_001)
        test.runCurrent()
        api.changePassword = AuthResult.Ok(Unit)
        act { submit() }
        assertEquals(AccountInfo.OWN_PASSWORD_CHANGED, form.info)
    }

    /** It never answers: the page can be left, and the answer changes nothing any more. */
    @Test
    fun aChangeWithoutAnAnswerCanBeLeft() = accountTest {
        val answer = CompletableDeferred<Unit>()
        api.beforeAnswer = { answer.await() }
        at(AccountPage.CHANGE_PASSWORD)
        changePassword()
        assertEquals(AccountProgress.CHANGING_PASSWORD, form.progress)
        act { back() }
        assertEquals(AccountForm(AccountPage.METHODS, email = SAM), form)
        answer.complete(Unit)
        act { }
        assertEquals(AccountForm(AccountPage.METHODS, email = SAM), form)
    }

    @Test
    fun anEndedSessionEndsHereToo() {
        for ((problem, status) in listOf(AuthProblem.SESSION_REVOKED to AccountStatus.Ended(SAM), AuthProblem.ACCOUNT_DELETED to AccountStatus.Deleted(SAM))) {
            accountTest {
                at(AccountPage.CHANGE_PASSWORD)
                api.changePassword = refused(problem)
                changePassword()
                assertEquals(status, state.status)
                assertNothingRemoved()
            }
        }
    }

    /** The server does not say whether there is a password. */
    @Test
    fun onlyAPasswordSignInCanChangeIt() {
        for (method in listOf(SignInMethod.GOOGLE, null)) accountTest {
            methods.method = method
            restart()
            assertFalse(accounts.canChangePassword)
            act { openAccount(AccountPage.CHANGE_PASSWORD) }
            assertNull(state.form)
        }
    }

    // ---- Deleting the account ----

    @Test
    fun nothingIsRequestedBeforeWhatWaitsWasShown() = accountTest {
        sync.waiting = WaitingChanges(pending = 3, conflicts = 1)
        act { openAccount(AccountPage.DELETE_PROOF) }
        assertNull(state.form, "the proof is not reached directly")
        at(AccountPage.DELETE)
        assertEquals(WaitingChanges(3, 1), form.waiting, "what could not be saved")
        assertTrue(form.removesData)

        sync.calls.clear()
        sync.onRun = { sync.waiting = WaitingChanges(conflicts = 1) }
        at(AccountPage.DELETE)
        assertEquals(WaitingChanges(0, 1), form.waiting, "it was saved by itself")
        assertEquals(listOf("run MANUAL"), sync.calls)
        // Nothing of this could be saved, and a restore takes what waits with it.
        for (waiting in listOf(WaitingChanges(conflicts = 1), WaitingChanges(pending = 1, restoreId = "one"))) {
            sync.waiting = waiting
            at(AccountPage.DELETE)
            assertEquals(waiting, form.waiting)
        }
        assertEquals(1, sync.calls.size)
        assertEquals(emptyList(), api.calls)
    }

    @Test
    fun savingTheLastChangesBeforeADeletionEndsAfterTenSeconds() = accountTest { test ->
        sync.waiting = WaitingChanges(pending = 1)
        sync.onRun = { awaitCancellation() }
        at(AccountPage.DELETE)
        act { goTo(AccountPage.DELETE_PROOF) }
        assertEquals(AccountPage.DELETE to AccountProgress.SAVING_CHANGES, form.page to form.progress)
        assertNull(form.waiting, "until it is counted again, nothing may be agreed to")
        test.advanceTimeBy(10_001)
        test.runCurrent()
        assertNull(form.progress)
        assertEquals(WaitingChanges(pending = 1), form.waiting)
    }

    @Test
    fun aConfirmedDeletionRemovesTheData() = accountTest {
        sync.waiting = WaitingChanges(pending = 2)
        at(AccountPage.DELETE_PROOF)
        assertEquals(DeletionWay.PASSWORD, form.way)
        act {
            setPassword(PASSWORD)
            submit()
            submit()
            back()
            leave()
            logOut()
            signOut()
        }
        assertEquals(listOf("deletion stored password $PASSWORD"), api.calls, "one request, and no sign-out: every session is over")
        assertRemoved()
        assertEquals(AccountPage.DELETED, form.page)
        assertTrue(form.removesData)
        assertEquals(clock.now() + 30.days, form.purgeAt)
        assertNull(state.message)
        act { back() }
        assertNull(state.form)
    }

    @Test
    fun aDeletionStartsWithTheWayOfTheSignInAndCanTakeAnother() = accountTest {
        for ((method, way) in listOf(null to DeletionWay.CODE, SignInMethod.GOOGLE to DeletionWay.GOOGLE)) {
            methods.method = method
            restart()
            at(AccountPage.DELETE_PROOF)
            assertEquals(way, form.way)
        }
        act { chooseDeletionWay(DeletionWay.CODE) }
        act { submit() }
        assertEquals("deletion-code stored", api.calls.last())
        assertEquals(true to AccountField.CODE, form.isCodeSent to form.focus)
        act { submit() }
        assertEquals(AccountFieldError.CODE_INCOMPLETE, form.errors[AccountField.CODE])
        act { requestNewCode() }
        assertEquals(AccountInfo.CODE_REQUESTED, form.info)
        api.requestDeletion = refused(AuthProblem.INVALID_CODE)
        act {
            setCode("012345")
            submit()
        }
        assertEquals(AccountFieldError.CODE_WRONG, form.errors[AccountField.CODE])
        assertEquals("deletion stored code 012345", api.calls.last())

        act { onFocused(AccountField.CODE) }
        assertEquals(AccountField.CODE, form.focused)
        act { chooseDeletionWay(DeletionWay.GOOGLE) }
        assertNull(form.focused, "the other way has no such field")
        api.requestDeletion = refused(AuthProblem.INVALID_CREDENTIALS)
        act { submit() }
        assertEquals(AccountAlert.GOOGLE_NOT_YOURS, form.alert)
        api.requestDeletion = AuthResult.Ok(Unit)
        act { submit() }
        assertEquals("deletion stored google proof-for-nonce-2 nonce-2", api.calls.last())
        assertRemoved()
    }

    @Test
    fun aRefusedDeletionChangesNothing() = accountTest { test ->
        at(AccountPage.DELETE_PROOF)
        api.requestDeletion = refused(AuthProblem.INVALID_CREDENTIALS)
        confirmDeletion()
        assertEquals(AccountFieldError.PROOF_PASSWORD_WRONG, form.errors[AccountField.PASSWORD])
        for ((answer, alert) in troubles) {
            api.requestDeletion = answer
            confirmDeletion()
            assertEquals(alert, form.alert)
        }
        api.requestDeletion = refused(AuthProblem.SYNC_BUSY, retryAfter = 5)
        confirmDeletion()
        assertEquals(AccountAlert.BUSY to 5L, form.alert to form.waitSeconds)
        val sent = api.calls.size
        confirmDeletion()
        act { chooseDeletionWay(DeletionWay.CODE) }
        act { submit() }
        assertEquals(sent, api.calls.size, "the wait is for the account, not for one way")
        test.advanceTimeBy(5_000)
        test.runCurrent()
        assertNull(form.alert)
        assertTrue(form.canSend)
        assertEquals(AccountStatus.SignedIn(SAM), state.status)
        assertNothingRemoved()
    }

    /** The user agreed to lose what was shown, and nothing more. */
    @Test
    fun moreThatWaitsIsShownBeforeTheRequest() = accountTest {
        at(AccountPage.DELETE_PROOF)
        sync.waiting = WaitingChanges(conflicts = 1)
        confirmDeletion()
        assertEquals(emptyList(), api.calls)
        assertEquals(AccountPage.DELETE to AccountAlert.MORE_WAITING, form.page to form.alert)
        assertEquals(WaitingChanges(conflicts = 1), form.waiting)
        act { goTo(AccountPage.DELETE_PROOF) }
        confirmDeletion()
        assertRemoved()
    }

    /** It is too late to ask, so the data stays and the account is known to be deleted. */
    @Test
    fun moreThatWaitsAfterTheRequestIsKept() = accountTest {
        at(AccountPage.DELETE_PROOF)
        api.beforeAnswer = { sync.waiting = WaitingChanges(pending = 1) }
        confirmDeletion()
        assertEquals(AccountStatus.Deleted(SAM), state.status)
        assertNull(state.form)
        assertNothingRemoved()
        act { logOut() }
        assertEquals(LogoutState(LogoutStep.ASKING, waiting = WaitingChanges(pending = 1)), state.logout)
    }

    // ---- A request without an answer ----

    @Test
    fun aDeletionWithoutAnAnswerIsCheckedAtOnce() {
        for (lost in listOf(AuthResult.Offline, AuthResult.Unexpected)) accountTest {
            at(AccountPage.DELETE_PROOF)
            val askedAt = clock.now()
            api.beforeAnswer = { clock.advanceBy(1.minutes) }
            api.requestDeletion = lost
            api.account = refused(AuthProblem.ACCOUNT_DELETED)
            confirmDeletion()
            assertRemoved()
            assertEquals(askedAt + 30.days, form.purgeAt)
        }
    }

    @Test
    fun aDeletionThatStaysUnclearIsSettledByTheNextTry() = accountTest {
        at(AccountPage.DELETE_PROOF)
        val askedAt = clock.now()
        api.requestDeletion = AuthResult.Offline
        api.account = AuthResult.Offline
        confirmDeletion()
        assertEquals(AccountAlert.DELETION_UNCLEAR, form.alert)
        assertNothingRemoved()

        clock.advanceBy(1.minutes)
        api.requestDeletion = refused(AuthProblem.ACCOUNT_DELETED)
        confirmDeletion()
        assertRemoved()
        assertEquals(askedAt + 30.days, form.purgeAt)
    }

    @Test
    fun anUnclearDeletionIsSettledByWhatTheEngineFinds() = accountTest {
        at(AccountPage.DELETE_PROOF)
        api.requestDeletion = AuthResult.Offline
        api.account = AuthResult.Offline
        confirmDeletion()
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        sync.states.value = ready.copy(isSessionRefused = true)
        act { }
        assertRemoved()
        assertEquals(AccountPage.DELETED, form.page)
    }

    /** Away from the page nobody waits for the data to go, so the signal is like any other. */
    @Test
    fun anUnclearDeletionThatWasLeftRemovesNothingByItself() = accountTest {
        at(AccountPage.DELETE_PROOF)
        api.requestDeletion = AuthResult.Offline
        api.account = AuthResult.Offline
        confirmDeletion()
        act { leave() }
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        act { refresh() }
        assertEquals(AccountStatus.Deleted(SAM), state.status)
        assertNothingRemoved()
    }

    /** Sends the deletion and leaves Profile, as a tap on a reminder does, before [answer] ends it. */
    private fun AccountScene.leaveWhileDeleting(answer: AccountScene.() -> Unit) {
        val mayAnswer = CompletableDeferred<Unit>()
        api.beforeAnswer = { mayAnswer.await() }
        confirmDeletion()
        act { leave() }
        assertEquals(AccountProgress.DELETING, form.progress, "what was sent cannot be stopped")
        assertNull(accounts.savedForm(), "but the app does not open there again")
        api.beforeAnswer = { }
        answer()
        act { mayAnswer.complete(Unit) }
    }

    private fun AccountScene.findDeleted() {
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        sync.states.value = ready.copy(isSessionRefused = true)
        act { }
    }

    private fun AccountScene.nobodyAnswers() {
        api.requestDeletion = AuthResult.Offline
        api.account = AuthResult.Offline
    }

    /** The user plans on Weekly when the connection returns, perhaps with the editor open. */
    @Test
    fun aDeletionThatWasLeftWhileItRanRemovesNothingLater() = accountTest {
        at(AccountPage.DELETE_PROOF)
        leaveWhileDeleting { nobodyAnswers() }
        assertNull(state.form, "the page is really left, and its password with it")
        findDeleted()
        assertEquals(AccountStatus.Deleted(SAM), state.status)
        assertNothingRemoved()
        act { onProfileOpened() }
        assertNull(state.form, "the card says it")
    }

    @Test
    fun theResultOfALeftDeletionShowsOnProfile() {
        val wrong = refused(AuthProblem.INVALID_CREDENTIALS)
        val results = listOf<Pair<AccountScene.() -> Unit, Pair<AccountAlert?, AccountFieldError?>>>(
            { s: AccountScene -> s.nobodyAnswers() } to (AccountAlert.DELETION_UNCLEAR to null),
            { s: AccountScene -> s.api.requestDeletion = AuthResult.Offline } to (AccountAlert.OFFLINE to null),
            { s: AccountScene -> s.api.requestDeletion = refused(AuthProblem.SYNC_BUSY, 5) } to (AccountAlert.BUSY to null),
            { s: AccountScene -> s.api.requestDeletion = wrong } to (null to AccountFieldError.PROOF_PASSWORD_WRONG),
        )
        for ((answer, shown) in results) accountTest {
            at(AccountPage.DELETE_PROOF)
            leaveWhileDeleting(answer)
            assertNull(state.form)
            act { onProfileOpened() }
            assertEquals(AccountPage.DELETE_PROOF, form.page)
            assertEquals(shown, form.alert to form.errors[AccountField.PASSWORD])
            assertEquals("" to "", form.password to form.code)
            assertTrue(form.canSend)
            // Reading the result is no new confirmation.
            findDeleted()
            assertNull(state.form)
            assertEquals(AccountStatus.Deleted(SAM), state.status)
            assertNothingRemoved()
        }
    }

    @Test
    fun whoComesBackBeforeTheAnswerIsStillOnThePage() = accountTest {
        at(AccountPage.DELETE_PROOF)
        leaveWhileDeleting {
            act { onProfileOpened() }
            nobodyAnswers()
        }
        assertEquals(AccountAlert.DELETION_UNCLEAR, form.alert)
        findDeleted()
        assertRemoved()
    }

    /** The answer to what the user confirmed counts wherever the user is. */
    @Test
    fun aLeftDeletionThatTheServerTakesIsFinished() = accountTest {
        at(AccountPage.DELETE_PROOF)
        leaveWhileDeleting { }
        assertRemoved()
        assertEquals(AccountPage.DELETED, form.page)
    }

    /** What is typed now would go with the rest, and nobody agreed to that. */
    @Test
    fun thePlannerIsClosedWhileALeftDeletionRemovesTheData() = accountTest {
        val mayWipe = CompletableDeferred<Unit>()
        wipe.afterMarker = { mayWipe.await() }
        at(AccountPage.DELETE_PROOF)
        leaveWhileDeleting { assertEquals(PlannerGate.OPEN, accounts.gate, "nothing is being removed yet") }
        assertEquals(PlannerGate.LOADING, accounts.gate)
        act { mayWipe.complete(Unit) }
        assertRemoved()
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)
    }

    @Test
    fun leavingDuringTheRemovalClosesThePlanner() = accountTest {
        val mayWipe = CompletableDeferred<Unit>()
        wipe.afterMarker = { mayWipe.await() }
        at(AccountPage.DELETE_PROOF)
        confirmDeletion()
        assertEquals(AccountProgress.REMOVING_DATA to PlannerGate.OPEN, form.progress to accounts.gate, "the page is in front of it")
        act { leave() }
        assertEquals(PlannerGate.LOADING, accounts.gate)
        act { mayWipe.complete(Unit) }
        assertRemoved()
    }

    @Test
    fun aRemovalThatFailsShowsThePageOfTheDeletedAccount() {
        val failures = listOf<AccountScene.() -> Unit>(
            { sync.failsToLeave = true },
            { wipe.beforeMarker = { sync.waiting = WaitingChanges(pending = 1, newestChange = 9) } },
        )
        for (fail in failures) accountTest {
            val mayCancel = CompletableDeferred<Unit>()
            wipe.beforeCancel = { mayCancel.await() }
            at(AccountPage.DELETE_PROOF)
            leaveWhileDeleting { fail() }
            assertEquals(PlannerGate.LOADING, accounts.gate, "the mark is still there")
            act { mayCancel.complete(Unit) }
            assertEquals(PlannerGate.SIGN_IN, accounts.gate, "the page of the deleted account")
            assertEquals(AccountStatus.Deleted(SAM), state.status)
            assertNull(state.form)
            assertNothingRemoved()
        }
    }

    /** The mark could be taken back only at the second try, and then nothing is being removed any more (F001-A2). */
    @Test
    fun aRemovalThatIsTakenBackAtTheSecondTryLeavesNoMessage() {
        val failures = listOf<AccountScene.() -> Unit>(
            { sync.failsToLeave = true },
            { wipe.beforeMarker = { sync.waiting = WaitingChanges(pending = 1, newestChange = 9) } },
        )
        for (fail in failures) for (isLeft in listOf(false, true)) accountTest {
            var refusals = 1
            wipe.beforeCancel = { if (refusals-- > 0) throw IllegalStateException("disk full") }
            at(AccountPage.DELETE_PROOF)
            if (isLeft) {
                leaveWhileDeleting { fail() }
            } else {
                fail()
                confirmDeletion()
            }
            assertEquals(LogoutStep.FAILED, state.logout?.step, "the mark is still there")
            act { confirmLogout() }
            assertNull(state.logout)
            assertEquals(PlannerGate.SIGN_IN, accounts.gate, "the page of the deleted account")
            assertEquals(AccountStatus.Deleted(SAM), state.status)
            assertNull(state.form)
            assertNothingRemoved()
        }
    }

    /** The account was as usual after that request, so a later deletion is another one. */
    @Test
    fun anUnclearDeletionIsForgottenOnceTheServerKnowsTheAccount() {
        val answers = listOf<AccountScene.() -> Unit>(
            {
                api.requestDeletion = AuthResult.Offline
                confirmDeletion()
            },
            {
                nobodyAnswers()
                confirmDeletion()
                api.account = AuthResult.Ok(Account(ACCOUNT_A, SAM))
                act { refresh() }
            },
        )
        for (answer in answers) accountTest {
            at(AccountPage.DELETE_PROOF)
            answer()
            assertEquals(AccountPage.DELETE_PROOF, form.page)
            findDeleted()
            assertEquals(AccountStatus.Deleted(SAM), state.status)
            assertNothingRemoved()
        }
    }

    /** Three changes were agreed to and have synced; the two that wait now are new. */
    @Test
    fun aDeletionNoticesChangesThatReplacedOthers() = accountTest {
        sync.waiting = WaitingChanges(pending = 3, newestChange = 3)
        at(AccountPage.DELETE_PROOF)
        api.beforeAnswer = { sync.waiting = WaitingChanges(pending = 2, newestChange = 5) }
        confirmDeletion()
        assertEquals(AccountStatus.Deleted(SAM), state.status)
        assertNothingRemoved()
    }

    @Test
    fun anUnclearDeletionAndAnOrdinaryEndIsNoDeletion() = accountTest {
        at(AccountPage.DELETE_PROOF)
        api.requestDeletion = AuthResult.Offline
        api.account = refused(AuthProblem.SESSION_REVOKED)
        confirmDeletion()
        assertEquals(AccountStatus.Ended(SAM), state.status)
        assertNothingRemoved()
    }

    // ---- What stays ----

    @Test
    fun tasksThatNeverJoinedTheAccountStay() = accountTest(isBound = false) {
        at(AccountPage.DELETE)
        assertEquals(false to WaitingChanges(), form.removesData to form.waiting)
        act { goTo(AccountPage.DELETE_PROOF) }
        confirmDeletion()
        assertEquals(0, wipe.wipes)
        assertTrue("leave" in sync.calls && "stop" !in sync.calls)
        assertEquals(AccountStatus.NotSignedIn, state.status)
        assertIs<StoredCredential.None>(store.credential)
        assertEquals(AccountPage.DELETED, form.page)
        assertFalse(form.removesData)
    }

    /** Without a wipe nothing may look as if it had been removed. */
    @Test
    fun withoutAWipeADeletionKeepsTheDataAndSaysSo() = accountTest {
        restart(canWipe = false)
        at(AccountPage.DELETE)
        assertFalse(form.removesData)
        act { goTo(AccountPage.DELETE_PROOF) }
        confirmDeletion()
        assertEquals(AccountStatus.Deleted(SAM), state.status)
        assertNull(state.form)
        assertNothingRemoved()
    }

    // ---- Process death ----

    @Test
    fun aProcessThatDiesDuringADeletionRemovesNothingItCannotFinish() = accountTest {
        // While the request is on its way: the server has it.
        at(AccountPage.DELETE_PROOF)
        api.beforeAnswer = { awaitCancellation() }
        confirmDeletion()
        assertEquals(AccountProgress.DELETING, form.progress)
        api.beforeAnswer = { }
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        restart()
        assertNothingRemoved()
        act { refresh() }
        assertEquals(AccountStatus.Deleted(SAM), state.status)
    }

    @Test
    fun aProcessThatDiesBeforeTheMarkerKeepsTheDataAndAfterItFinishes() = accountTest {
        at(AccountPage.DELETE_PROOF)
        wipe.beforeMarker = { awaitCancellation() }
        confirmDeletion()
        assertEquals(AccountProgress.REMOVING_DATA, form.progress)
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        restart()
        assertNothingRemoved()
        assertIs<AccountStatus.SignedIn>(state.status)

        wipe.beforeMarker = { }
        wipe.afterMarker = { awaitCancellation() }
        act { refresh() }
        act { logOut() }
        act { confirmLogout() }
        assertTrue(wipe.isMarked)
        wipe.afterMarker = { }
        restart()
        assertRemoved()
    }

    // ---- Cancelling a deletion ----

    private val purgeAt = Instant.parse("2027-01-18T13:00:00Z")

    private fun AccountScene.atCancellation(cancellation: DeletionCancellation? = DeletionCancellation("cancel-token", purgeAt)) {
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = true)
        restart()
        api.signIn = AuthResult.Ok(SignInOutcome.DeletionPending(purgeAt, cancellation))
        signIn()
        assertEquals(AccountPage.DELETION to purgeAt, form.page to form.purgeAt)
    }

    @Test
    fun aCancelledDeletionAsksToSignInAgainAndResumes() = accountTest {
        sync.waiting = WaitingChanges(pending = 3)
        atCancellation()
        act {
            cancelDeletion()
            cancelDeletion()
        }
        assertEquals(1, api.calls.count { it == "cancel-deletion cancel-token" })
        assertEquals(AccountPage.SIGN_IN to AccountInfo.DELETION_CANCELLED, form.page to form.info)
        assertEquals(SAM, form.email)
        assertEquals(AccountStatus.Ended(SAM), state.status, "it is not being deleted any more, and nobody is signed in")
        assertFalse(assertIs<StoredCredential.Ended>(store.credential).deleted)

        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_A)))
        act {
            setPassword(PASSWORD)
            submit()
        }
        assertEquals(AccountStatus.SignedIn(SAM), state.status)
        assertEquals(3, sync.waiting.pending)
        assertNothingRemoved()
    }

    @Test
    fun anExpiredCancellationNeedsAnotherSignIn() = accountTest {
        for (refusal in listOf(AuthProblem.INVALID_CREDENTIALS, AuthProblem.SESSION_REVOKED)) {
            atCancellation()
            // The device's clock says nothing about it, in either direction.
            clock.advanceBy(60.days)
            api.cancelDeletion = refused(refusal)
            act { cancelDeletion() }
            assertEquals(AccountPage.SIGN_IN to AccountAlert.CANCELLATION_EXPIRED, form.page to form.alert)
            assertNull(form.cancellation)
            assertEquals(AccountStatus.Deleted(SAM), state.status)
        }
        atCancellation(cancellation = null)
        val sent = api.calls.size
        act { cancelDeletion() }
        assertEquals(AccountAlert.CANCELLATION_EXPIRED, form.alert)
        assertEquals(sent, api.calls.size)
    }

    @Test
    fun aCancellationThatFailsCanBeTriedAgain() = accountTest {
        atCancellation()
        for ((answer, alert) in troubles) {
            api.cancelDeletion = answer
            act { cancelDeletion() }
            assertEquals(AccountPage.DELETION to alert, form.page to form.alert)
        }
        api.cancelDeletion = AuthResult.Ok(Unit)
        act { cancelDeletion() }
        assertEquals(AccountInfo.DELETION_CANCELLED, form.info)
    }

    @Test
    fun afterAGoogleSignInTheFirstPageAsksForGoogleAgain() = accountTest(isBound = false) {
        act { signOut() }
        api.google = AuthResult.Ok(SignInOutcome.DeletionPending(purgeAt, DeletionCancellation("cancel-token", purgeAt)))
        act { open() }
        act { continueWithGoogle() }
        act { cancelDeletion() }
        assertEquals(AccountPage.WELCOME to AccountInfo.DELETION_CANCELLED, form.page to form.info)
    }

    // ---- Busy, late and secret ----

    @Test
    fun leavingAPageCancelsItsRequestAndALateAnswerChangesNothing() = accountTest {
        val answer = CompletableDeferred<Unit>()
        api.beforeAnswer = { answer.await() }
        act { openAccount(AccountPage.DEVICES) }
        assertEquals(AccountProgress.CHECKING_DEVICES, form.progress)
        act { back() }
        answer.complete(Unit)
        act { }
        assertEquals(AccountForm(AccountPage.ACCOUNT, email = SAM), form)
    }

    @Test
    fun noPageSavesOrPrintsASecret() = accountTest {
        at(AccountPage.ADD_GOOGLE)
        act { setPassword(PASSWORD) }
        assertEquals(SavedAccountForm(AccountPage.METHODS, ""), accounts.savedForm())
        assertFalse(PASSWORD in state.toString())
        at(AccountPage.CHANGE_PASSWORD)
        act {
            setPassword(PASSWORD)
            setNewPassword(NEW)
        }
        assertEquals(SavedAccountForm(AccountPage.METHODS, ""), accounts.savedForm())
        assertFalse(PASSWORD in state.toString() || NEW in state.toString())
        at(AccountPage.DELETE_PROOF)
        act { chooseDeletionWay(DeletionWay.CODE) }
        act { submit() }
        act { setCode("012345") }
        assertEquals(SavedAccountForm(AccountPage.DELETE, ""), accounts.savedForm())
        assertFalse("012345" in state.toString())
        act { chooseDeletionWay(DeletionWay.PASSWORD) }
        assertEquals("", form.code)

        atCancellation()
        assertNull(accounts.savedForm(), "the right to cancel is not saved, so its page is not either")
        assertFalse("cancel-token" in state.toString())
        act { leave() }
        act { open() }
        assertNull(form.cancellation)
    }

    @Test
    fun aRestoredPageCountsAgain() = accountTest {
        sync.waiting = WaitingChanges(pending = 1)
        act { restore(SavedAccountForm(AccountPage.DELETE, "")) }
        assertEquals(AccountPage.DELETE to WaitingChanges(pending = 1), form.page to form.waiting)
        restart()
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        restart()
        act { restore(SavedAccountForm(AccountPage.DEVICES, "")) }
        assertNull(state.form, "the session is over")
    }
}
