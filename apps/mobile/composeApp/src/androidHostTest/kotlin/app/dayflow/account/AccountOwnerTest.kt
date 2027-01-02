package app.dayflow.account

import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.INSTALLATION
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val EMAIL = "sam@example.invalid"
private val UNREADABLE = AccountStatus.Unreadable(email = null)
private val LOST = AccountStatus.Ended(email = null, isAccountReadable = false)

/** Who may sign in on a device that had an account (AC-AU13): [AccountController] over [AndroidCredentialStore]'s files. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountOwnerTest {
    private val directory = File(Files.createTempDirectory("account-owner").toFile(), "account")
    private val accountFile = File(directory, "account.json")
    private val cipher = MemoryCipher()
    private val bindings = FakeAccountBindings()
    private val api = FakeAuthApi()

    @AfterTest
    fun tearDown() {
        directory.parentFile?.deleteRecursively()
    }

    private fun TestScope.store() = AndroidCredentialStore(directory, cipher, StandardTestDispatcher(testScheduler))

    private fun TestScope.restart() = AccountController(api, store(), bindings, FakeGoogle(), backgroundScope).also { runCurrent() }

    /** Account A signed in on this device and its session ended. */
    private suspend fun TestScope.endedA() {
        store().save(StoredSession("token-a", ACCOUNT_A, EMAIL))
        store().end(deleted = false)
    }

    /** The next of the tries to read what is stored. */
    private fun TestScope.readAgain() {
        advanceTimeBy(10_001)
        runCurrent()
    }

    private fun TestScope.signIn(accounts: AccountController, id: String) {
        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(id, "token-of-$id")))
        api.account = AuthResult.Ok(Account(id, EMAIL))
        if (accounts.uiState.form == null) accounts.open()
        accounts.goTo(AccountPage.SIGN_IN)
        accounts.setEmail(EMAIL)
        accounts.setPassword("twelve letters")
        accounts.submit()
        runCurrent()
    }

    private fun assertRefused(accounts: AccountController, id: String, notice: AccountNotice, status: AccountStatus) {
        assertEquals("sign-out token-of-$id", api.calls.last(), "the refused session is given back")
        assertEquals(notice, accounts.uiState.notice)
        assertEquals(status, accounts.uiState.status)
    }

    private suspend fun TestScope.assertStored(id: String) =
        assertEquals(id, assertIs<StoredCredential.Active>(store().load()).session.accountId)

    /** Runs [block] while the account file cannot be read; the block may call its parameter to end that. */
    private suspend fun whileUnreadable(block: suspend (passes: () -> Unit) -> Unit) {
        // A directory in its place exists but cannot be read.
        val bytes = accountFile.readBytes()
        assertTrue(accountFile.delete() && accountFile.mkdir())
        block {
            assertTrue(accountFile.delete())
            accountFile.writeBytes(bytes)
        }
    }

    @Test
    fun aReadErrorThatPassesLetsTheSameAccountReturn() = runTest {
        endedA()
        whileUnreadable { passes ->
            val accounts = restart()
            assertEquals(UNREADABLE, accounts.uiState.status)
            passes()
            readAgain()
            assertEquals(AccountStatus.Ended(EMAIL), accounts.uiState.status)
            signIn(accounts, ACCOUNT_A)
            assertEquals(AccountStatus.SignedIn(EMAIL), accounts.uiState.status)
        }
        assertStored(ACCOUNT_A)
    }

    @Test
    fun aReadErrorThatPassesStillRefusesAnotherAccount() = runTest {
        endedA()
        whileUnreadable { passes ->
            val accounts = restart()
            passes()
            readAgain()
            val before = accountFile.readText()
            signIn(accounts, ACCOUNT_B)
            assertRefused(accounts, ACCOUNT_B, AccountNotice.REFUSED_NEW_ACCOUNT, AccountStatus.Ended(EMAIL))
            assertEquals(before, accountFile.readText())
        }
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(store().load()).accountId)
    }

    @Test
    fun aReadErrorThatStaysLetsNobodyInAndReplacesNothing() = runTest {
        endedA()
        whileUnreadable { passes ->
            val accounts = restart()
            for (id in listOf(ACCOUNT_A, ACCOUNT_B)) {
                signIn(accounts, id)
                readAgain()
                assertEquals(UNREADABLE, accounts.uiState.status)
                assertNull(accounts.uiState.form, "no page to sign in on, because nobody knows that the session is over")
            }
            assertEquals(emptyList(), api.calls)
            assertEquals(setOf("installation-id", "account.json"), directory.list().orEmpty().toSet())
            passes()
        }
        assertEquals(AccountStatus.Ended(EMAIL), restart().uiState.status, "the account is known again")
    }

    /** What is damaged stays damaged, so there only Log out helps. */
    @Test
    fun aDamagedFileLetsNobodyInAndIsNotReplaced() = runTest {
        endedA()
        accountFile.writeText("{")
        val accounts = restart()
        for (id in listOf(ACCOUNT_A, ACCOUNT_B)) {
            signIn(accounts, id)
            assertRefused(accounts, id, AccountNotice.ACCOUNT_UNREADABLE, LOST)
        }
        assertEquals("{", accountFile.readText())
    }

    @Test
    fun aSessionThatFailedToReadAtTheStartIsBackWithoutASignIn() = runTest {
        store().save(StoredSession("token-a", ACCOUNT_A, EMAIL))
        assertTrue(accountFile.delete())
        cipher.failsToDecryptOnce = true
        val accounts = restart()
        assertEquals(UNREADABLE, accounts.uiState.status)
        readAgain()
        assertEquals(AccountStatus.SignedIn(EMAIL), accounts.uiState.status)
        signIn(accounts, ACCOUNT_B)
        assertEquals(emptyList(), api.calls, "nobody else can sign in, and the start asked the server nothing")
        assertStored(ACCOUNT_A)
    }

    @Test
    fun aSignedInDeviceKeepsWorkingOverADamagedAccountFile() = runTest {
        store().save(StoredSession("token-a", ACCOUNT_A, EMAIL))
        accountFile.writeText("{")
        val accounts = restart()
        api.account = AuthResult.Ok(Account(ACCOUNT_A, "new@example.invalid"))
        accounts.refresh()
        runCurrent()
        assertEquals("new@example.invalid", assertIs<StoredCredential.Active>(store().load()).session.email)

        accountFile.writeText("{")
        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        accounts.refresh()
        runCurrent()
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(store().load()).accountId, "ending names the account again")
    }

    @Test
    fun aSessionThatEndsInThisProcessLeavesItsAccountInMemory() = runTest {
        store().save(StoredSession("token-a", ACCOUNT_A, EMAIL))
        val accounts = restart()
        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        accounts.refresh()
        runCurrent()
        assertEquals(AccountStatus.Ended(EMAIL), accounts.uiState.status)
        // Now only the controller knows the account.
        accountFile.writeText("{")

        signIn(accounts, ACCOUNT_B)
        assertRefused(accounts, ACCOUNT_B, AccountNotice.REFUSED_NEW_ACCOUNT, AccountStatus.Ended(EMAIL))
        assertEquals("{", accountFile.readText())

        signIn(accounts, ACCOUNT_A)
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
        assertStored(ACCOUNT_A)
    }

    @Test
    fun theBindingNamesTheAccountOverADamagedFile() = runTest {
        endedA()
        accountFile.writeText("{")
        bindings.binding = AccountBinding(BindingState.BOUND, ACCOUNT_A, EMAIL, INSTALLATION)
        val accounts = restart()
        assertEquals(AccountStatus.Ended(EMAIL), accounts.uiState.status)
        signIn(accounts, ACCOUNT_B)
        assertRefused(accounts, ACCOUNT_B, AccountNotice.REFUSED_NEW_ACCOUNT, AccountStatus.Ended(EMAIL))
        assertEquals("{", accountFile.readText())

        signIn(accounts, ACCOUNT_A)
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
        assertStored(ACCOUNT_A)
    }

    @Test
    fun aNewInstallationAndASignedOutOneTakeAnyAccount() = runTest {
        val accounts = restart()
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
        signIn(accounts, ACCOUNT_A)
        assertStored(ACCOUNT_A)

        accounts.signOut()
        runCurrent()
        signIn(accounts, ACCOUNT_B)
        assertNull(accounts.uiState.notice)
        assertStored(ACCOUNT_B)
    }

    @Test
    fun aFailedSignOutLeavesTheRefusalInPlace() = runTest {
        endedA()
        // A directory with content can neither be read nor deleted as a file.
        assertTrue(accountFile.delete() && File(accountFile, "blocker").mkdirs())
        val accounts = restart()
        accounts.signOut()
        runCurrent()
        assertEquals(AccountMessage.Kind.SIGN_OUT_FAILED, accounts.uiState.message?.kind)
        signIn(accounts, ACCOUNT_B)
        assertEquals(UNREADABLE, accounts.uiState.status)
        assertEquals(emptyList(), api.calls)

        assertTrue(accountFile.deleteRecursively())
        accounts.signOut()
        runCurrent()
        signIn(accounts, ACCOUNT_B)
        assertStored(ACCOUNT_B)
    }
}
