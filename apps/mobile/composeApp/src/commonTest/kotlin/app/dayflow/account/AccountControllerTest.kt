package app.dayflow.account

import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.INSTALLATION
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** The account state machine (V3-14) on fakes and simulated time. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountControllerTest {
    private val api = FakeAuthApi()
    private val store = FakeCredentialStore()
    private val bindings = FakeAccountBindings()
    private val google = FakeGoogle()
    private val clock = TestClock(Instant.parse("2026-12-27T10:00:00Z"))
    private val email = "sam@example.invalid"
    private val password = "twelve letters"

    private fun TestScope.controller() =
        AccountController(api, store, bindings, google, backgroundScope, clock).also { runCurrent() }

    private val AccountController.form get() = assertNotNull(uiState.form)
    private fun active(id: String = ACCOUNT_A) = StoredCredential.Active(StoredSession("stored", id, email))
    private fun ended(id: String? = ACCOUNT_A) = StoredCredential.Ended(id, email, deleted = false)
    private fun problem(problem: AuthProblem, retryAfter: Long? = null, vararg fields: String) =
        AuthResult.Problem(problem, retryAfter, fields.toSet())

    private fun TestScope.at(page: AccountPage, accounts: AccountController = controller()): AccountController {
        accounts.open()
        if (page == AccountPage.WELCOME) return accounts
        val form = when (page) {
            AccountPage.CODE -> AccountPage.REGISTER
            AccountPage.NEW_PASSWORD -> AccountPage.FORGOT
            else -> page
        }
        accounts.goTo(form)
        accounts.setName("Sam Carter")
        accounts.setEmail(email)
        accounts.setPassword(password)
        if (form != page) {
            accounts.submit()
            runCurrent()
        }
        assertEquals(page, accounts.form.page)
        return accounts
    }

    private fun TestScope.atGoogleCode(accounts: AccountController = controller()): AccountController {
        api.google = AuthResult.Ok(SignInOutcome.MailboxChallenge("challenge-1"))
        accounts.open()
        accounts.continueWithGoogle()
        runCurrent()
        assertTrue(accounts.form.isGoogleCode)
        return accounts
    }

    private fun TestScope.submit(accounts: AccountController) {
        accounts.submit()
        runCurrent()
    }

    // ---- Rule 1: only a verified session signs in, after it is stored ----

    @Test
    fun registrationSignsInOnlyWithTheVerifiedCode() = runTest {
        val accounts = at(AccountPage.CODE)
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status, "a requested code is no session")

        accounts.setCode("012345")
        submit(accounts)

        assertEquals("verify-email $email $password 012345 $INSTALLATION", api.formCalls.last())
        assertEquals(AccountStatus.SignedIn(email), accounts.uiState.status)
        assertEquals("token-a", store.session?.token)
        assertNull(accounts.uiState.form)
        assertNull(accounts.uiState.message, "the planner itself says it")
    }

    @Test
    fun theStateChangesOnlyAfterTheTokenIsStored() = runTest {
        val gate = CompletableDeferred<Unit>()
        store.beforeSave = { gate.await() }
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)

        gate.complete(Unit)
        runCurrent()
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
    }

    @Test
    fun deletionRecoveryGrantsNothing() = runTest {
        val purgeAt = Instant.parse("2027-01-18T13:00:00Z")
        api.signIn = AuthResult.Ok(SignInOutcome.DeletionPending(purgeAt))
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)

        assertEquals(AccountPage.DELETION, accounts.form.page)
        assertEquals(purgeAt, accounts.form.purgeAt)
        assertEquals("", accounts.form.password)
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
        assertNull(store.session)
        accounts.back()
        assertNull(accounts.uiState.form)
    }

    @Test
    fun aTokenThatCannotBeStoredIsGivenBack() = runTest {
        store.failsToSave = true
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)

        assertEquals("sign-out token-a", api.calls.last())
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
        assertEquals(AccountNotice.UNSAVED, accounts.uiState.notice)
        assertEquals(AccountPage.SIGN_IN, accounts.form.page)
        assertEquals("", accounts.form.password)
    }

    // ---- Rule 2: Google's nonce, proof and challenges ----

    @Test
    fun eachGoogleRequestHasItsOwnNonceAndProofAndTheChallengeKeepsItsInstallation() = runTest {
        val accounts = atGoogleCode()
        store.installation = "00000000-0000-4000-8000-000000000000"
        api.google = AuthResult.Ok(SignInOutcome.MailboxChallenge("challenge-2"))
        accounts.requestNewCode()
        runCurrent()

        assertEquals(listOf("nonce-1", "nonce-2"), google.nonces)
        assertEquals("google proof-for-nonce-2 nonce-2 ${store.installation}", api.formCalls.last())
        assertEquals(AccountInfo.GOOGLE_CODE_REQUESTED, accounts.form.info)

        accounts.useEarlierCode()
        accounts.setCode("001234")
        submit(accounts)
        assertEquals("verify-google challenge-1 $INSTALLATION 001234", api.formCalls.last(), "the original installation")
    }

    @Test
    fun oneTapTriesOneChallenge() = runTest {
        val accounts = atGoogleCode()
        api.google = AuthResult.Ok(SignInOutcome.MailboxChallenge("challenge-2"))
        accounts.requestNewCode()
        runCurrent()
        api.verifyGoogle = problem(AuthProblem.INVALID_CODE)
        accounts.setCode("001234")
        submit(accounts)

        assertEquals(1, api.calls.count { it.startsWith("verify-google") })
        assertTrue(api.calls.last().startsWith("verify-google challenge-2"), "the newest first")
        assertEquals(AccountFieldError.CODE_WRONG, accounts.form.errors[AccountField.CODE])
        assertTrue(accounts.form.hasEarlierCode)
    }

    @Test
    fun everyUnexpiredEarlierChallengeStaysReachableAndExpiredOnesGo() = runTest {
        val accounts = atGoogleCode()
        for (n in 2..3) {
            clock.advanceBy(4.minutes)
            api.google = AuthResult.Ok(SignInOutcome.MailboxChallenge("challenge-$n"))
            accounts.requestNewCode()
            runCurrent()
        }
        assertEquals(listOf("challenge-3", "challenge-2", "challenge-1"), accounts.form.challenges.map { it.token })
        accounts.useEarlierCode()
        accounts.useEarlierCode()
        assertFalse(accounts.form.hasEarlierCode)
        accounts.useNewestCode()
        assertEquals(0, accounts.form.challengeIndex)

        clock.advanceBy(2.minutes)
        accounts.useEarlierCode()
        assertEquals(listOf("challenge-3", "challenge-2"), accounts.form.challenges.map { it.token })
    }

    @Test
    fun startingGoogleAgainKeepsTheEarlierChallenge() = runTest {
        val accounts = atGoogleCode()
        accounts.back()
        assertEquals(AccountPage.WELCOME, accounts.form.page)
        api.google = AuthResult.Ok(SignInOutcome.MailboxChallenge("challenge-2"))
        accounts.continueWithGoogle()
        runCurrent()
        assertTrue(accounts.form.hasEarlierCode)
    }

    @Test
    fun aCancelledResendKeepsTheCodePageAndItsChallenge() = runTest {
        val accounts = atGoogleCode()
        google.result = { GoogleIdentityResult.Cancelled }
        accounts.requestNewCode()
        runCurrent()
        assertEquals(AccountInfo.GOOGLE_CANCELLED_KEEPS_CODE, accounts.form.info)
        assertEquals(listOf("challenge-1"), accounts.form.challenges.map { it.token })
    }

    @Test
    fun googleOutcomesHaveTheirOwnMessages() = runTest {
        val accounts = at(AccountPage.WELCOME)
        fun run(): AccountForm {
            accounts.continueWithGoogle()
            runCurrent()
            return accounts.form
        }
        google.result = { GoogleIdentityResult.Cancelled }
        assertEquals(AccountInfo.GOOGLE_CANCELLED, run().info)
        google.result = { GoogleIdentityResult.Unavailable }
        assertEquals(AccountAlert.GOOGLE_UNAVAILABLE, run().alert)
        google.result = { GoogleIdentityResult.Failed }
        assertEquals(AccountAlert.GOOGLE_UNCONFIRMED, run().alert)
        google.result = { GoogleIdentityResult.Token("proof") }
        api.google = problem(AuthProblem.INVALID_CREDENTIALS)
        assertEquals(AccountAlert.GOOGLE_UNCONFIRMED, run().alert)
        api.google = problem(AuthProblem.IDENTITY_CONFLICT)
        assertEquals(AccountAlert.IDENTITY_CONFLICT, run().alert)
        api.nonce = { problem(AuthProblem.GOOGLE_UNAVAILABLE) }
        assertEquals(AccountAlert.GOOGLE_UNAVAILABLE, run().alert)

        val sent = api.calls.size
        google.isConfigured = false
        assertEquals(AccountAlert.GOOGLE_NOT_CONFIGURED, run().alert)
        assertEquals(sent, api.calls.size, "a build without a client ID asks for no nonce")
    }

    // ---- Rule 3: the code field ----

    @Test
    fun theCodeKeepsSixDigitsAndIsNeverSentByItselfOrIncomplete() = runTest {
        val accounts = at(AccountPage.CODE)
        val sent = api.calls.size
        accounts.setCode("12a34")
        submit(accounts)
        assertEquals("1234", accounts.form.code)
        assertEquals(AccountFieldError.CODE_INCOMPLETE, accounts.form.errors[AccountField.CODE])

        accounts.setCode("012 345 678")
        runCurrent()
        assertEquals("012345", accounts.form.code)
        accounts.setCode("٠١٢٣٤٥")
        assertEquals("", accounts.form.code)
        assertEquals(sent, api.calls.size)
    }

    /** Every rejected attempt asks for the field again, and the screen knows which field to return to after a rotation (F001-2). */
    @Test
    fun aRejectedCodeAsksForItsFieldEachTime() = runTest {
        val accounts = at(AccountPage.CODE)
        val sent = api.calls.size
        for (code in listOf("", "123", "123")) {
            accounts.setCode(code)
            submit(accounts)
            assertEquals(AccountField.CODE, accounts.form.focus)
            assertEquals(code, accounts.form.code)
            accounts.onFocused(AccountField.CODE)
            accounts.acknowledgeFocus()
            assertEquals(null to AccountField.CODE, accounts.form.focus to accounts.form.focused)
        }
        assertEquals(sent, api.calls.size)

        api.verifyEmail = problem(AuthProblem.INVALID_CODE)
        accounts.setCode("123456")
        accounts.submit()
        assertEquals(null to null, accounts.form.focus to accounts.form.focused, "the field is switched off for the request")
        runCurrent()
        assertEquals(AccountField.CODE to AccountFieldError.CODE_WRONG, accounts.form.focus to accounts.form.errors[AccountField.CODE])
        assertEquals("123456", accounts.form.code)
        assertEquals(sent + 1, api.calls.size)

        // A page that opens later starts at its own first empty field.
        accounts.onFocused(AccountField.CODE)
        accounts.goTo(AccountPage.SIGN_IN)
        assertEquals(AccountField.PASSWORD to null, accounts.form.focus to accounts.form.focused)
    }

    @Test
    fun fieldsAreCheckedBeforeAnythingIsSent() = runTest {
        val accounts = at(AccountPage.REGISTER)
        fun errors(email: String, password: String): Collection<AccountFieldError> {
            accounts.setEmail(email)
            accounts.setPassword(password)
            submit(accounts)
            return accounts.form.errors.values
        }
        assertEquals(listOf(AccountFieldError.EMAIL_MISSING, AccountFieldError.PASSWORD_MISSING), errors(" ", "").toList())
        assertEquals(listOf(AccountFieldError.EMAIL_INVALID, AccountFieldError.PASSWORD_SHORT), errors("sam@", "elevenchars").toList())
        assertEquals(listOf(AccountFieldError.PASSWORD_LONG), errors(email, "x".repeat(129)).toList())
        assertEquals(emptyList(), api.calls)

        assertEquals(emptyList(), errors("  Sam@Example.invalid ", "\uD83C\uDF3F".repeat(12)).toList(), "code points count, not chars")
        assertTrue(api.calls.single().startsWith("register $email "))
        assertTrue(api.calls.single().endsWith(" Sam Carter"))
    }

    // ---- Rule 4: problems ----

    @Test
    fun problemsShowWhereTheyBelong() = runTest {
        val accounts = at(AccountPage.SIGN_IN)
        api.signIn = problem(AuthProblem.INVALID_CREDENTIALS)
        submit(accounts)
        assertEquals(AccountFieldError.CREDENTIALS_WRONG, accounts.form.errors[AccountField.PASSWORD])
        assertEquals("", accounts.form.password)

        for ((answer, alert) in listOf(
            AuthResult.Offline to AccountAlert.OFFLINE,
            AuthResult.Unexpected to AccountAlert.UNEXPECTED,
            problem(AuthProblem.RATE_LIMITED) to AccountAlert.RATE_LIMITED,
            problem(AuthProblem.SYNC_BUSY) to AccountAlert.BUSY,
        )) {
            api.signIn = answer
            accounts.setPassword(password)
            submit(accounts)
            assertEquals(alert, accounts.form.alert)
            assertNull(accounts.form.progress)
        }
        api.signIn = problem(AuthProblem.INVALID, null, "password")
        submit(accounts)
        assertEquals(AccountFieldError.CREDENTIALS_WRONG, accounts.form.errors[AccountField.PASSWORD])

        accounts.goTo(AccountPage.REGISTER)
        accounts.setPassword(password)
        api.register = problem(AuthProblem.REGISTRATION_CLOSED)
        submit(accounts)
        assertEquals(AccountAlert.CLOSED, accounts.form.alert)
        api.register = problem(AuthProblem.INVALID, null, "email")
        submit(accounts)
        assertEquals(AccountFieldError.EMAIL_INVALID, accounts.form.errors[AccountField.EMAIL])
    }

    @Test
    fun aKnownWaitKeepsTheActionOffUntilItIsOver() = runTest {
        val accounts = at(AccountPage.SIGN_IN)
        api.signIn = problem(AuthProblem.RATE_LIMITED, 20)
        submit(accounts)
        val sent = api.calls.size
        advanceTimeBy(19_000)
        runCurrent()
        assertEquals(1, accounts.form.waitSeconds)
        submit(accounts)
        assertEquals(sent, api.calls.size)

        advanceTimeBy(1_000)
        runCurrent()
        assertNull(accounts.form.alert)
        assertTrue(accounts.form.canSend)
    }

    @Test
    fun aResetAsksForItsOwnCodeAndReturnsToSignIn() = runTest {
        val accounts = at(AccountPage.NEW_PASSWORD)
        accounts.requestNewCode()
        runCurrent()
        assertEquals(listOf("reset-request $email", "reset-request $email"), api.calls)
        accounts.setCode("012345")
        accounts.setPassword(password)
        submit(accounts)

        assertEquals("reset-confirm $email 012345 $password", api.calls.last())
        assertEquals(AccountPage.SIGN_IN, accounts.form.page)
        assertEquals(AccountInfo.PASSWORD_CHANGED, accounts.form.info)
        assertEquals("", accounts.form.password)
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
    }

    // ---- Rule 5: cancellation, late answers and quick taps ----

    @Test
    fun twoQuickTapsSendOneRequest() = runTest {
        val accounts = at(AccountPage.SIGN_IN)
        accounts.submit()
        accounts.submit()
        runCurrent()
        assertEquals(1, api.formCalls.size)

        accounts.signOut()
        accounts.signOut()
        runCurrent()
        assertEquals(1, api.calls.count { it.startsWith("sign-out") })
        accounts.open()
        accounts.continueWithGoogle()
        accounts.continueWithGoogle()
        runCurrent()
        assertEquals(1, api.calls.count { it == "nonce" })
    }

    @Test
    fun aLateAnswerChangesNothingOnANewerPage() = runTest {
        val gate = CompletableDeferred<Unit>()
        // The transport ignores the cancellation, so its answer really arrives late.
        api.beforeAnswer = { withContext(NonCancellable) { gate.await() } }
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        accounts.back()
        accounts.goTo(AccountPage.REGISTER)
        val before = accounts.uiState
        gate.complete(Unit)
        runCurrent()

        assertEquals(before, accounts.uiState)
        assertNull(store.session)
    }

    @Test
    fun leavingCancelsTheRequestAndForgetsWhatWasTyped() = runTest {
        var cancelled = false
        api.beforeAnswer = { try { awaitCancellation() } finally { cancelled = true } }
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        assertEquals(AccountProgress.SIGNING_IN, accounts.form.progress)
        accounts.leave()
        runCurrent()
        assertTrue(cancelled)
        assertNull(accounts.uiState.form)
        accounts.open()
        assertEquals("", accounts.form.password)
        assertTrue(accounts.form.canSend)
    }

    @Test
    fun aSessionBeingStoredIsNeverHalfTaken() = runTest {
        val gate = CompletableDeferred<Unit>()
        store.beforeSave = { gate.await() }
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        accounts.back()
        accounts.continueWithGoogle()
        runCurrent()
        assertFalse("nonce" in api.calls, "nothing else is sent while a session is being stored")

        gate.complete(Unit)
        runCurrent()
        assertNotNull(store.session)
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
        assertNull(accounts.uiState.form)
    }

    // ---- The name (D-226) ----

    @Test
    fun aNameIsCleanedCheckedAndSentWithTheRegistration() = runTest {
        val accounts = at(AccountPage.REGISTER)
        fun error(name: String): AccountFieldError? {
            accounts.setName(name)
            submit(accounts)
            return accounts.form.errors[AccountField.NAME]
        }
        assertEquals(AccountFieldError.NAME_MISSING, error(" \u00A0\t "))
        assertEquals(AccountField.NAME, accounts.form.focus, "the first field comes first")
        assertEquals(AccountFieldError.NAME_LONG, error("x".repeat(101)))
        assertEquals(emptyList(), api.calls)
        api.register = problem(AuthProblem.INVALID, null, "displayName")
        assertEquals(AccountFieldError.NAME_LONG, error("  Sam \n  Carter\u0007 "))
        assertEquals("register $email $password Sam Carter", api.calls.single())
        api.register = AuthResult.Ok(Unit)
        assertNull(error("\uD83C\uDF3F".repeat(100)), "code points count, not chars")
        assertEquals(AccountPage.CODE, accounts.form.page)
    }

    /** It is shown without a connection, and asked for again without anybody waiting for it. */
    @Test
    fun theNameIsKeptForOfflineUseAndRefreshed() = runTest {
        store.credential = StoredCredential.Active(StoredSession("stored", ACCOUNT_A, email, "Sam"))
        api.account = AuthResult.Offline
        val accounts = controller()
        assertEquals(AccountStatus.SignedIn(email, name = "Sam"), accounts.uiState.status)
        assertEquals(emptyList(), api.calls, "a start asks nothing")
        accounts.refresh()
        runCurrent()
        assertEquals(AccountStatus.SignedIn(email, isOffline = true, name = "Sam"), accounts.uiState.status)

        api.account = AuthResult.Ok(Account(ACCOUNT_A, email, "Sam Carter"))
        accounts.refresh()
        runCurrent()
        assertEquals(AccountStatus.SignedIn(email, name = "Sam Carter"), accounts.uiState.status)
        assertEquals("Sam Carter", store.session?.name)
        assertEquals(AccountStatus.SignedIn(email, name = "Sam Carter"), controller().uiState.status)
    }

    @Test
    fun theNameCanBeAddedAndChanged() = runTest {
        store.credential = active()
        val accounts = controller()
        accounts.openAccount(AccountPage.NAME)
        assertEquals("" to AccountField.NAME, accounts.form.name to accounts.form.focus)
        submit(accounts)
        assertEquals(AccountFieldError.NAME_MISSING, accounts.form.errors[AccountField.NAME])
        accounts.setName(" Sam  Carter ")
        for ((answer, alert) in listOf(AuthResult.Offline to AccountAlert.OFFLINE, problem(AuthProblem.RATE_LIMITED) to AccountAlert.RATE_LIMITED)) {
            api.updateAccount = answer
            submit(accounts)
            assertEquals(alert, accounts.form.alert)
            assertEquals("Sam Carter", accounts.form.name, "nothing typed is lost")
            assertNull(store.session?.name)
        }
        api.updateAccount = problem(AuthProblem.INVALID, null, "displayName")
        submit(accounts)
        assertEquals(AccountFieldError.NAME_LONG, accounts.form.errors[AccountField.NAME])

        api.updateAccount = null
        submit(accounts)
        assertEquals("update-account stored Sam Carter", api.calls.last())
        assertEquals(AccountPage.ACCOUNT to AccountInfo.NAME_SAVED, accounts.form.page to accounts.form.info)
        assertEquals(AccountStatus.SignedIn(email, name = "Sam Carter"), accounts.uiState.status)
        assertEquals("Sam Carter", store.session?.name)
        accounts.openAccount(AccountPage.NAME)
        assertEquals("Sam Carter", accounts.form.name)
    }

    @Test
    fun aNameThatMeetsAnEndedSessionEndsIt() = runTest {
        store.credential = active()
        val accounts = controller()
        accounts.openAccount(AccountPage.NAME)
        accounts.setName("Sam")
        api.updateAccount = problem(AuthProblem.SESSION_REVOKED)
        submit(accounts)
        assertEquals(AccountStatus.Ended(email), accounts.uiState.status)
        assertNull(accounts.uiState.form)
    }

    /** The name never says who somebody is. */
    @Test
    fun theSameNameIsNotTheSameAccount() = runTest {
        store.credential = ended()
        api.account = AuthResult.Ok(Account(ACCOUNT_B, "kim@example.invalid", "Sam"))
        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        assertIs<AccountStatus.Ended>(accounts.uiState.status)
        assertNotNull(accounts.uiState.notice)
    }

    // ---- Rule 6: one account ----

    @Test
    fun aStoredSessionLetsNobodyElseIn() = runTest {
        store.credential = active()
        val accounts = controller()
        assertEquals(AccountStatus.SignedIn(email), accounts.uiState.status)

        accounts.open()
        accounts.restore(SavedAccountForm(AccountPage.SIGN_IN, email))
        accounts.continueWithGoogle()
        accounts.submit()
        accounts.requestNewCode()
        runCurrent()
        assertNull(accounts.uiState.form)
        assertEquals(emptyList(), api.calls)

        accounts.signOut()
        runCurrent()
        assertEquals(listOf("sign-out stored"), api.calls)
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
        assertIs<StoredCredential.None>(store.credential)
        assertNull(accounts.uiState.message, "the first page follows")
    }

    @Test
    fun anotherAccountIsRefusedByItsIdUntilSignOut() = runTest {
        store.credential = ended()
        val accounts = at(AccountPage.SIGN_IN)
        // The same email on another account is still another account.
        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
        submit(accounts)

        assertEquals("sign-out token-b", api.calls.last())
        assertEquals(AccountStatus.Ended(email), accounts.uiState.status)
        assertEquals(AccountNotice.REFUSED_NEW_ACCOUNT, accounts.uiState.notice)
        assertEquals(AccountPage.SIGN_IN, accounts.form.page)
        assertIs<StoredCredential.Ended>(store.credential, "nothing of the other account is stored")

        accounts.signOut()
        runCurrent()
        at(AccountPage.SIGN_IN, accounts)
        submit(accounts)
        assertEquals("token-b", store.session?.token)
    }

    @Test
    fun theSameAccountResumesEvenWithAnotherEmail() = runTest {
        store.credential = ended()
        api.account = AuthResult.Ok(Account(ACCOUNT_A, "new@example.invalid"))
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        assertEquals(AccountStatus.SignedIn("new@example.invalid"), accounts.uiState.status)
        assertEquals("new@example.invalid", store.session?.email)
    }

    @Test
    fun aBoundDatabaseNamesTheAccountWithoutAnyCredential() = runTest {
        bindings.binding = AccountBinding(BindingState.BOUND, ACCOUNT_A, email, INSTALLATION)
        val accounts = at(AccountPage.WELCOME)
        assertEquals(AccountStatus.Ended(email), accounts.uiState.status)
        api.google = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
        accounts.continueWithGoogle()
        runCurrent()
        assertEquals(AccountNotice.REFUSED, accounts.uiState.notice)
        assertEquals(AccountPage.WELCOME, accounts.form.page)
    }

    /** The page with the password would leave a Google account without a way in. */
    @Test
    fun whatFailsAfterGooglesCodeLeadsBackToGooglesChoice() = runTest {
        store.credential = ended()
        val refused = atGoogleCode()
        api.verifyGoogle = AuthResult.Ok(FakeAuthApi.session(ACCOUNT_B, "token-b"))
        refused.setCode("001234")
        submit(refused)
        assertEquals(AccountNotice.REFUSED, refused.uiState.notice)
        assertEquals(AccountPage.WELCOME, refused.form.page)

        store.failsToSave = true
        val unsaved = atGoogleCode()
        api.verifyGoogle = AuthResult.Ok(FakeAuthApi.session(ACCOUNT_A, "token-a"))
        unsaved.setCode("001234")
        submit(unsaved)
        assertEquals(AccountNotice.UNSAVED, unsaved.uiState.notice)
        assertEquals(AccountPage.WELCOME, unsaved.form.page)
    }

    @Test
    fun anEndedSessionOffersNoRegistration() = runTest {
        store.credential = ended()
        val accounts = at(AccountPage.WELCOME)
        accounts.goTo(AccountPage.REGISTER)
        assertEquals(AccountPage.WELCOME, accounts.form.page)
    }

    // ---- Rules 7 and 9: ended, deleted and offline ----

    @Test
    fun anUnreadableSessionIsAnEndedOne() = runTest {
        store.credential = ended(id = null)
        assertEquals(AccountStatus.Ended(email = null, isAccountReadable = false), controller().uiState.status)
    }

    @Test
    fun anOwnerThatCannotBeReadLetsNobodyInUntilSignOut() = runTest {
        store.credential = ended(id = null)
        val accounts = at(AccountPage.SIGN_IN)
        for (id in listOf(ACCOUNT_A, ACCOUNT_B)) {
            api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(id, "token-$id")))
            accounts.setPassword(password)
            submit(accounts)
            assertEquals("sign-out token-$id", api.calls.last())
            assertEquals(AccountStatus.Ended(null, isAccountReadable = false), accounts.uiState.status)
            assertEquals(AccountNotice.ACCOUNT_UNREADABLE, accounts.uiState.notice)
            assertEquals(AccountPage.SIGN_IN, accounts.form.page)
        }
        assertIs<StoredCredential.Ended>(store.credential)

        accounts.signOut()
        runCurrent()
        assertNull(accounts.uiState.notice)
        at(AccountPage.SIGN_IN, accounts)
        submit(accounts)
        assertEquals(ACCOUNT_B, store.session?.accountId)
    }

    @Test
    fun aFailedSignOutLeavesTheRefusalInPlace() = runTest {
        store.credential = ended(id = null)
        store.failsToClear = true
        val accounts = controller()
        accounts.signOut()
        runCurrent()
        assertEquals(AccountMessage.Kind.SIGN_OUT_FAILED, accounts.uiState.message?.kind)
        assertEquals(AccountStatus.Ended(null, isAccountReadable = false), accounts.uiState.status)

        at(AccountPage.SIGN_IN, accounts)
        submit(accounts)
        assertEquals(AccountNotice.ACCOUNT_UNREADABLE, accounts.uiState.notice)
        assertNull(store.session)
    }

    @Test
    fun aStoreThatFailedAtTheStartIsAskedAgainBeforeASessionIsTaken() = runTest {
        var fails = true
        val failing = object : CredentialStore by store {
            override suspend fun load() = if (fails) throw IllegalStateException("read error") else store.load()
        }
        fun start() = AccountController(api, failing, bindings, google, backgroundScope, clock).also { runCurrent() }
        val accounts = start()
        assertEquals(AccountStatus.Unreadable(null), accounts.uiState.status, "nobody knows whether there is a session")
        accounts.open()
        assertNull(accounts.uiState.form, "so nobody may sign in over it")
        advanceTimeBy(6_000)
        assertEquals(AccountStatus.Unreadable(null), accounts.uiState.status, "still failing")

        // It was a fresh installation after all.
        fails = false
        advanceTimeBy(6_000)
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
        at(AccountPage.SIGN_IN, accounts)
        submit(accounts)
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
    }

    @Test
    fun anAccountFoundToBeDeletedIsStillNotGivenToAnother() = runTest {
        store.credential = ended(id = null)
        val accounts = at(AccountPage.SIGN_IN)
        store.credential = StoredCredential.Ended(ACCOUNT_B, email, deleted = true)
        submit(accounts)
        assertEquals(AccountStatus.Deleted(email), accounts.uiState.status)
        assertEquals(AccountNotice.REFUSED_NEW_ACCOUNT, accounts.uiState.notice)
        assertEquals(AccountPage.SIGN_IN, accounts.uiState.form?.page, "signing in to the deleted account is still a way on")
        assertIs<StoredCredential.Ended>(store.credential)
    }

    @Test
    fun offlineKeepsTheSession() = runTest {
        store.credential = active()
        api.account = AuthResult.Offline
        val accounts = controller()
        accounts.refresh()
        runCurrent()
        assertEquals(AccountStatus.SignedIn(email, isOffline = true), accounts.uiState.status)
        assertNotNull(store.session)

        api.account = AuthResult.Unexpected
        accounts.refresh()
        runCurrent()
        assertEquals(AccountStatus.SignedIn(email), accounts.uiState.status)
        assertNotNull(store.session)
    }

    @Test
    fun aRevokedSessionEndsAndADeletedAccountIsToldApart() = runTest {
        store.credential = active()
        api.account = problem(AuthProblem.SESSION_REVOKED)
        controller().run {
            refresh()
            runCurrent()
            assertEquals(AccountStatus.Ended(email), uiState.status)
        }
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(store.credential).accountId)

        store.credential = active()
        api.account = problem(AuthProblem.ACCOUNT_DELETED)
        controller().run {
            refresh()
            runCurrent()
            assertEquals(AccountStatus.Deleted(email), uiState.status)
            open()
            assertEquals(email, uiState.form?.email, "a sign-in can cancel the deletion")
            goTo(AccountPage.REGISTER)
            assertEquals(AccountPage.WELCOME, uiState.form?.page)
        }
        assertTrue(assertIs<StoredCredential.Ended>(store.credential).deleted)
        assertEquals(AccountStatus.Deleted(email), controller().uiState.status, "also after a restart")
    }

    @Test
    fun signingOutOfflineStillForgetsTheSessionHere() = runTest {
        store.credential = active()
        api.signOut = AuthResult.Offline
        val accounts = controller()
        accounts.signOut()
        assertTrue(accounts.uiState.isSigningOut)
        runCurrent()
        assertIs<StoredCredential.None>(store.credential)
        assertNull(accounts.uiState.message)
    }

    @Test
    fun aFailedSignOutSaysSo() = runTest {
        store.credential = active()
        store.failsToClear = true
        val accounts = controller()
        accounts.signOut()
        runCurrent()
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
        assertEquals(AccountMessage.Kind.SIGN_OUT_FAILED, accounts.uiState.message?.kind)
        assertFalse(accounts.uiState.isSigningOut)
    }

    @Test
    fun signingInRecordsTheInstallationAndBindsNothing() = runTest {
        val accounts = at(AccountPage.SIGN_IN)
        submit(accounts)
        assertEquals(INSTALLATION, bindings.binding.installationId)
        assertEquals(BindingState.NONE, bindings.binding.state)
        assertNull(bindings.binding.accountId)
    }

    // ---- Rule 8: nothing private is printed or saved ----

    @Test
    fun noStatePrintsOrSavesASecret() = runTest {
        val accounts = at(AccountPage.CODE)
        accounts.setCode("012345")
        for (text in listOf(accounts.uiState.toString(), accounts.savedForm().toString())) {
            assertFalse(password in text, text)
            assertFalse("012345" in text, text)
        }
        assertEquals(SavedAccountForm(AccountPage.REGISTER, email), accounts.savedForm())

        val code = atGoogleCode(controller())
        assertFalse("challenge-1" in code.uiState.toString())
        assertEquals(AccountPage.WELCOME, code.savedForm()?.page)
        val secrets = listOf(
            StoredSession("secret", ACCOUNT_A, null), active(), Session("secret", ACCOUNT_A), AuthResult.Ok(Session("secret", ACCOUNT_A)),
            SignInOutcome.Verified(Session("secret", ACCOUNT_A)), SignInOutcome.MailboxChallenge("secret"),
            GoogleIdentityResult.Token("secret"), GoogleChallenge("secret", INSTALLATION, clock.now()),
            SignInDto(email, "secret", INSTALLATION), GoogleSignInDto("secret", "secret", INSTALLATION), SessionDto("secret", ACCOUNT_A),
        )
        secrets.forEach { assertFalse("secret" in it.toString(), it::class.simpleName) }
    }

    @Test
    fun afterProcessDeathOnlyTheEmailReturns() = runTest {
        val accounts = controller()
        accounts.restore(SavedAccountForm(AccountPage.REGISTER, email))
        runCurrent()
        assertEquals(AccountForm(AccountPage.REGISTER, email = email, focus = AccountField.NAME), accounts.form)
    }

    // ---- Rule 12 ----

    @Test
    fun anOperatingSystemRestoreIsABoundDatabaseWithoutItsInstallation() {
        for (state in listOf(BindingState.MIGRATING, BindingState.BOUND)) {
            assertTrue(restoredByOperatingSystem(state, "a", "b"))
            assertTrue(restoredByOperatingSystem(state, "a", null))
            assertTrue(restoredByOperatingSystem(state, null, "a"))
            assertTrue(restoredByOperatingSystem(state, null, null))
            assertFalse(restoredByOperatingSystem(state, "a", "a"))
        }
        assertFalse(restoredByOperatingSystem(BindingState.NONE, "a", "b"))
    }
}
