package app.dayflow.account

import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAccountSync
import app.dayflow.testing.FakeAccountWipe
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.FakeSignInMethods
import app.dayflow.testing.INSTALLATION
import app.dayflow.testing.TestClock
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

internal const val SAM = "sam@example.invalid"
internal const val PASSWORD = "twelve letters"

/** One installation signed in as Sam. What it stores outlives [restart], which is a process death. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class AccountScene(private val test: TestScope, isBound: Boolean) {
    val api = FakeAuthApi()
    val store = FakeCredentialStore(StoredCredential.Active(StoredSession("stored", ACCOUNT_A, SAM)))
    val bindings = FakeAccountBindings()
    val sync = FakeAccountSync()
    val wipe = FakeAccountWipe(store, bindings, sync)
    val methods = FakeSignInMethods(SignInMethod.PASSWORD)
    val google = FakeGoogle()
    val clock = TestClock(Instant.parse("2026-12-28T10:00:00Z"))
    val ready = AccountSyncState(ACCOUNT_A, PlannerAccess.READY, isBound)
    /** What was said about each stored or ended session. */
    val sessions = mutableListOf<Boolean>()
    private var process: CoroutineScope? = null
    lateinit var accounts: AccountController
        private set

    val state get() = accounts.uiState
    val form get() = assertNotNull(state.form)

    init {
        if (isBound) bindings.binding = AccountBinding(BindingState.BOUND, ACCOUNT_A, SAM, INSTALLATION)
        sync.states.value = ready
        restart()
    }

    fun restart(canWipe: Boolean = true) {
        process?.cancel()
        val scope = CoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]))
        process = scope
        accounts = AccountController(api, store, bindings, google, scope, clock, sync, wipe.takeIf { canWipe }, methods, sessions::add)
        test.runCurrent()
    }

    /** Does something on the pages and lets everything run that needs no time. */
    fun act(action: AccountController.() -> Unit) {
        accounts.action()
        test.runCurrent()
    }

    fun at(page: AccountPage) {
        act { openAccount(if (page == AccountPage.DELETE_PROOF) AccountPage.DELETE else page) }
        if (page == AccountPage.DELETE_PROOF) act { goTo(page) }
        assertEquals(page, form.page)
    }

    fun signIn() {
        act { open() }
        act { goTo(AccountPage.SIGN_IN) }
        act {
            setEmail(SAM)
            setPassword(PASSWORD)
            submit()
        }
    }

    /** Confirms the deletion with the password. */
    fun confirmDeletion() = act {
        setPassword(PASSWORD)
        submit()
    }

    fun assertNothingRemoved() {
        assertEquals(0, wipe.wipes)
        assertEquals(false, wipe.isMarked)
        assertEquals(ACCOUNT_A, bindings.binding.accountId)
    }

    fun assertRemoved() {
        assertEquals(1, wipe.wipes)
        assertEquals(AccountStatus.NotSignedIn, state.status)
        assertIs<StoredCredential.None>(store.credential)
        assertEquals(null, methods.method)
        assertEquals(1, google.forgets, "the system forgets which account was chosen")
        assertEquals(false, state.isSigningOut)
        assertEquals(null, state.logout)
    }
}

internal fun accountTest(isBound: Boolean = true, block: suspend AccountScene.(TestScope) -> Unit) = runTest {
    AccountScene(this, isBound).block(this)
}

internal fun refused(problem: AuthProblem, retryAfter: Long? = null, vararg fields: String) =
    AuthResult.Problem(problem, retryAfter, fields.toSet())
