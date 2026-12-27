package app.dayflow.account

import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeGoogle
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** AES-GCM with a key in memory, in place of Android Keystore. */
private class ReproCipher : TokenCipher {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun cipher(mode: Int, iv: ByteArray, aad: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, iv))
        updateAAD(aad)
    }

    override fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        return TokenBlob.join(iv, cipher(Cipher.ENCRYPT_MODE, iv, aad).doFinal(plain))
    }

    override fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray? {
        val (iv, encrypted) = TokenBlob.split(blob) ?: return null
        return try {
            cipher(Cipher.DECRYPT_MODE, iv, aad).doFinal(encrypted)
        } catch (_: GeneralSecurityException) {
            null
        }
    }
}

/**
 * F001-2 (AC-AU13, P-70): the session of account A ended, so only `account.json` names it, and that one file is damaged.
 * The device still belongs to somebody, so account B is refused until Sign out. Real store and controller, no fix-only API.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EndedOwnerReproTest {
    private val directory = File(Files.createTempDirectory("ended-owner").toFile(), "account")
    private val accountFile = File(directory, "account.json")
    private val cipher = ReproCipher()
    private val api = FakeAuthApi().apply {
        signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B, "token-b")))
        account = AuthResult.Ok(Account(ACCOUNT_B, "alex@example.invalid"))
    }

    @AfterTest
    fun tearDown() {
        directory.parentFile?.deleteRecursively()
    }

    private fun TestScope.store() = AndroidCredentialStore(directory, cipher, StandardTestDispatcher(testScheduler))

    /** A controller as a new process makes it. */
    private fun TestScope.restart() =
        AccountController(api, store(), FakeAccountBindings(), FakeGoogle(), backgroundScope).also { runCurrent() }

    private fun TestScope.signInAsB(accounts: AccountController) {
        accounts.open()
        accounts.goTo(AccountPage.SIGN_IN)
        accounts.setEmail("alex@example.invalid")
        accounts.setPassword("twelve letters")
        accounts.submit()
        runCurrent()
    }

    private fun files() = directory.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

    private fun bIsRefusedUntilSignOut(damage: (String) -> String) = runTest {
        store().save(StoredSession("token-a", ACCOUNT_A, "sam@example.invalid"))
        store().end(deleted = false)
        accountFile.writeText(damage(accountFile.readText()))
        val before = files()
        assertEquals(setOf("installation-id", "account.json"), before.keys)

        val accounts = restart()
        signInAsB(accounts)
        assertTrue(accounts.uiState.status !is AccountStatus.SignedIn, "account B was accepted without Sign out")
        assertNotNull(accounts.uiState.notice)
        assertEquals("sign-out token-b", api.calls.last(), "B's session is given back")
        assertEquals(before, files())

        accounts.signOut()
        runCurrent()
        assertEquals(AccountStatus.NotSignedIn, accounts.uiState.status)
        signInAsB(accounts)
        assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
        assertEquals(ACCOUNT_B, assertIs<StoredCredential.Active>(store().load()).session.accountId)
    }

    @Test
    fun aMalformedAccountFileStillRefusesAnotherAccount() = bIsRefusedUntilSignOut { "{" }

    @Test
    fun aTruncatedAccountFileStillRefusesAnotherAccount() = bIsRefusedUntilSignOut { it.take(it.length / 2) }
}
