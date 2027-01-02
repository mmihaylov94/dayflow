package app.dayflow.account

import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import java.io.File
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking

/** AES-GCM as [KeystoreTokenCipher] uses it, with a key in memory: the host has no Android Keystore. */
internal class MemoryCipher(var key: SecretKey = newKey()) : TokenCipher {
    var fails = false

    /** The next [decrypt] fails as a Keystore that does not answer. */
    var failsToDecryptOnce = false

    override fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        if (fails) throw GeneralSecurityException("no key")
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        return TokenBlob.join(iv, cipher(Cipher.ENCRYPT_MODE, iv, aad).doFinal(plain))
    }

    override fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray? {
        if (failsToDecryptOnce) {
            failsToDecryptOnce = false
            throw ProviderException("Keystore does not answer")
        }
        val (iv, encrypted) = TokenBlob.split(blob) ?: return null
        return try {
            cipher(Cipher.DECRYPT_MODE, iv, aad).doFinal(encrypted)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, iv: ByteArray, aad: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, iv))
        updateAAD(aad)
    }

    companion object {
        fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}

/** [AndroidCredentialStore]'s files and failure cases. The Keystore key itself is in `CredentialStoreDeviceTest`. */
class AndroidCredentialStoreTest {
    private val root = Files.createTempDirectory("credentials").toFile()
    private val directory = File(root, "account")
    private val sessionFile = File(directory, "session.bin")
    private val cipher = MemoryCipher()
    private val session = StoredSession("T".repeat(43), ACCOUNT_A, "sam@example.invalid")

    private val other = StoredSession("U".repeat(43), ACCOUNT_B, "alex@example.invalid")

    private fun store() = AndroidCredentialStore(directory, cipher)

    private fun load() = runBlocking { store().load() }

    private fun saved() = runBlocking { store().save(session) }

    private fun files() = directory.listFiles().orEmpty().associate { it.name to it.readBytes().toList() }

    private fun assertEnded() {
        val ended = assertIs<StoredCredential.Ended>(load())
        assertEquals(ACCOUNT_A, ended.accountId)
        assertFalse(ended.deleted)
        assertFalse(sessionFile.exists())
        assertIs<StoredCredential.Ended>(load(), "also after the next start")
    }

    /** The session cannot be read now, which says nothing about it; its file and the account stay. */
    private fun assertUnreadableForNow() {
        val unreadable = assertIs<StoredCredential.Unreadable>(load())
        assertEquals(listOf(session.accountId, session.email), listOf(unreadable.accountId, unreadable.email))
        assertTrue(sessionFile.exists())
    }

    /** The device belongs to an account that cannot be read: nobody is let in, and no file changes. */
    private suspend fun assertUnreadableOwner(what: String) {
        val before = files()
        val ended = assertIs<StoredCredential.Ended>(store().load(), what)
        assertNull(ended.accountId, what)
        listOf(session, other).forEach { assertFails(what) { store().save(it) } }
        assertFails(what) { store().save(other, ownerId = ACCOUNT_A) }
        assertEquals(before, files(), what)
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun aSavedSessionReturnsAfterARestartAndIsNotReadableOnDisk() {
        assertIs<StoredCredential.None>(load())
        saved()
        val loaded = assertIs<StoredCredential.Active>(load()).session
        assertEquals(listOf(session.token, session.accountId, session.email), listOf(loaded.token, loaded.accountId, loaded.email))
        directory.listFiles().orEmpty().forEach { assertFalse(session.token in it.readText(Charsets.ISO_8859_1), it.name) }
        assertEquals(setOf("installation-id", "session.bin", "account.json"), directory.list().orEmpty().toSet(), "no partial file stays")
    }

    /** What version 3.0.0 wrote, byte for byte apart from the encryption. It is read as it is, and reading changes no file. */
    @Test
    fun theFilesOfVersion300AreReadAsTheyAre() = runBlocking<Unit> {
        val installationId = "31cdcd83-af57-4029-b4ac-1dad0982bbda"
        val token = "T".repeat(43)
        assertTrue(directory.mkdirs())
        File(directory, "installation-id").writeText(installationId)
        sessionFile.writeBytes(
            cipher.encrypt(
                """{"token":"$token","accountId":"cccbf39a-ac3b-4db8-a87e-2bcf80a494f2","email":"sam@example.invalid"}""".encodeToByteArray(),
                installationId.encodeToByteArray(),
            ),
        )
        File(directory, "account.json").writeText("""{"accountId":"cccbf39a-ac3b-4db8-a87e-2bcf80a494f2","email":"sam@example.invalid"}""")
        val before = files()
        val loaded = assertIs<StoredCredential.Active>(load()).session
        assertEquals(
            listOf(token, "cccbf39a-ac3b-4db8-a87e-2bcf80a494f2", "sam@example.invalid", null),
            listOf(loaded.token, loaded.accountId, loaded.email, loaded.name),
        )
        assertEquals(before, files())

        // The name that the server tells later is kept beside it.
        store().save(StoredSession(loaded.token, loaded.accountId, loaded.email, "Sam Example"))
        assertEquals("Sam Example", assertIs<StoredCredential.Active>(load()).session.name)
        directory.listFiles().orEmpty().forEach { assertFalse("Sam Example" in it.readText(Charsets.ISO_8859_1), it.name) }

        // A session that had ended before the update has still ended.
        store().clear()
        File(directory, "account.json").writeText("""{"accountId":"cccbf39a-ac3b-4db8-a87e-2bcf80a494f2","email":"sam@example.invalid","deleted":true}""")
        assertEquals(true, assertIs<StoredCredential.Ended>(load()).deleted)
    }

    @Test
    fun theInstallationIdIsRandomAndSurvivesSignOut() = runBlocking<Unit> {
        val id = store().installationId()
        assertEquals(id, Uuid.parse(id).toString())
        saved()
        store().clear()
        assertIs<StoredCredential.None>(load())
        assertEquals(id, store().installationId())
        assertNotEquals(id, AndroidCredentialStore(File(root, "other"), cipher).installationId())
    }

    @Test
    fun aLostKeyEndsTheSessionAndKeepsTheAccount() {
        saved()
        cipher.key = MemoryCipher.newKey()
        assertEnded()
    }

    @Test
    fun aChangedOrTruncatedFileEndsTheSession() {
        saved()
        val bytes = sessionFile.readBytes()
        for (length in listOf(0, 1, 2, 13, 14, 20, bytes.size - 1)) {
            sessionFile.writeBytes(bytes.copyOf(length))
            assertEnded()
        }
        for (index in listOf(0, 1, 5, bytes.size / 2, bytes.lastIndex)) {
            sessionFile.writeBytes(bytes.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() })
            assertEnded()
        }
    }

    @Test
    fun theInstallationIdIsAuthenticated() {
        saved()
        File(directory, "installation-id").writeText(Uuid.random().toString())
        assertEnded()
    }

    @Test
    fun aKeystoreFailureKeepsTheSessionForALaterStart() {
        saved()
        cipher.failsToDecryptOnce = true
        assertUnreadableForNow()
        assertEquals(session.token, assertIs<StoredCredential.Active>(load()).session.token)
    }

    @Test
    fun aFailedReadKeepsTheSessionForALaterStart() {
        saved()
        for (name in listOf("session.bin", "installation-id")) {
            // A directory in its place exists but cannot be read.
            val file = File(directory, name)
            val bytes = file.readBytes()
            assertTrue(file.delete() && file.mkdir())
            assertUnreadableForNow()
            assertTrue(file.delete())
            file.writeBytes(bytes)
            assertEquals(session.token, assertIs<StoredCredential.Active>(load(), name).session.token)
        }
    }

    @Test
    fun endingASessionThatCannotBeDecryptedForgetsTheTokenAndKeepsTheAccount() = runBlocking<Unit> {
        saved()
        cipher.failsToDecryptOnce = true
        store().end(deleted = true)
        assertFalse(sessionFile.exists())
        val ended = assertIs<StoredCredential.Ended>(load())
        assertEquals(listOf(session.accountId, session.email, true), listOf(ended.accountId, ended.email, ended.deleted))
    }

    @Test
    fun nothingReadableLeftIsStillAnEndedSession() = runBlocking<Unit> {
        saved()
        File(directory, "account.json").writeText("{")
        sessionFile.writeBytes(ByteArray(0))
        assertUnreadableOwner("both damaged")
        // The lost session alone still shows that the device belongs to somebody.
        assertTrue(File(directory, "account.json").delete())
        assertUnreadableOwner("only a damaged session")

        store().clear()
        assertIs<StoredCredential.None>(load())
        store().save(other)
        assertEquals(ACCOUNT_B, assertIs<StoredCredential.Active>(load()).session.accountId)
    }

    @Test
    fun anAccountFileWithoutAValidAccountLetsNobodyInUntilClear() = runBlocking<Unit> {
        saved()
        store().end(deleted = false)
        val accountFile = File(directory, "account.json")
        val whole = accountFile.readText()
        val damaged = listOf(
            "", "{", whole.dropLast(1), whole.take(whole.length / 2), "{}", "[]", """{"accountId":null,"email":null}""",
            """{"accountId":"","email":"sam@example.invalid"}""", whole.replace(ACCOUNT_A, ACCOUNT_A.dropLast(1)),
        )
        damaged.forEach {
            accountFile.writeText(it)
            assertUnreadableOwner(it)
        }

        store().clear()
        store().save(other)
        assertEquals(ACCOUNT_B, assertIs<StoredCredential.Active>(load()).session.accountId)
    }

    @Test
    fun aKnownOwnerMayReturnOverADamagedFile() = runBlocking<Unit> {
        saved()
        store().end(deleted = false)
        File(directory, "account.json").writeText("{")
        store().save(session, ownerId = ACCOUNT_A)
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Active>(load()).session.accountId)
        store().end(deleted = false)
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(load()).accountId, "the damaged file was replaced")
    }

    @Test
    fun aReadableSessionNamesTheOwnerOverADamagedAccountFile() = runBlocking<Unit> {
        saved()
        File(directory, "account.json").writeText("{")
        assertEquals(session.token, assertIs<StoredCredential.Active>(load()).session.token)
        val before = files()
        assertFails { store().save(other) }
        assertFails { store().save(other, ownerId = ACCOUNT_B) }
        assertEquals(before, files())

        store().save(StoredSession(session.token, ACCOUNT_A, "new@example.invalid"))
        assertEquals("new@example.invalid", assertIs<StoredCredential.Active>(load()).session.email)
        store().end(deleted = false)
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(load()).accountId)
    }

    @Test
    fun endingDuringAReadErrorKeepsTheAccount() = runBlocking<Unit> {
        // The caller does not name the account: the file that could not be read is left alone.
        saved()
        val accountFile = File(directory, "account.json")
        val bytes = accountFile.readBytes()
        assertTrue(accountFile.delete() && accountFile.mkdir())
        cipher.failsToDecryptOnce = true
        store().end(deleted = false)
        assertFalse(sessionFile.exists())
        assertTrue(accountFile.isDirectory && accountFile.delete())
        accountFile.writeBytes(bytes)
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Ended>(load()).accountId)

        // The caller names it, so it does not matter that nothing can be read.
        saved()
        accountFile.writeText("{")
        cipher.failsToDecryptOnce = true
        store().end(session, deleted = true)
        assertFalse(sessionFile.exists())
        val ended = assertIs<StoredCredential.Ended>(load())
        assertEquals(listOf(ACCOUNT_A, session.email, true), listOf(ended.accountId, ended.email, ended.deleted))
    }

    @Test
    fun endingALostSessionWithoutAnAccountFileStillShowsAnOwner() = runBlocking<Unit> {
        store().end(deleted = false)
        assertIs<StoredCredential.None>(load(), "nobody was there")

        saved()
        assertTrue(File(directory, "account.json").delete())
        cipher.key = MemoryCipher.newKey()
        store().end(deleted = false)
        assertFalse(sessionFile.exists())
        assertUnreadableOwner("ended")
    }

    @Test
    fun aFailedSaveLeavesNoPart() {
        cipher.fails = true
        assertFails { saved() }
        assertIs<StoredCredential.None>(load())

        cipher.fails = false
        // A directory in the way of the partial file makes the second file's write fail after the first succeeded.
        assertTrue(File(directory, "account.json.tmp/blocker").mkdirs())
        assertFails { saved() }
        assertEquals(setOf("installation-id", "account.json.tmp"), directory.list().orEmpty().toSet())
    }

    @Test
    fun anotherAccountIsSavedOnlyAfterClear() = runBlocking<Unit> {
        suspend fun assertRefused() {
            val before = files()
            val message = assertFails { store().save(other) }.message.orEmpty()
            assertEquals(before, files())
            listOf(ACCOUNT_A, ACCOUNT_B, "example.invalid").forEach { assertFalse(it in message) }
        }
        saved()
        assertRefused()
        store().end(deleted = false)
        assertRefused()

        saved()
        assertEquals(ACCOUNT_A, assertIs<StoredCredential.Active>(load()).session.accountId, "the same account signs in again")

        store().clear()
        store().save(other)
        assertEquals(ACCOUNT_B, assertIs<StoredCredential.Active>(load()).session.accountId)
    }

    @Test
    fun anAccountThatCannotBeReadBlocksSavingUntilClear() = runBlocking<Unit> {
        // A directory in its place exists but cannot be read.
        assertTrue(File(directory, "account.json").mkdirs())
        assertFails { saved() }
        assertEquals(setOf("account.json"), directory.list().orEmpty().toSet(), "nothing was written")

        store().clear()
        saved()
        assertIs<StoredCredential.Active>(load())
    }

    @Test
    fun anEndedSessionForgetsTheTokenAndRemembersWhy() = runBlocking<Unit> {
        saved()
        store().end(deleted = true)
        assertFalse(sessionFile.exists())
        val ended = assertIs<StoredCredential.Ended>(load())
        assertTrue(ended.deleted)
        assertEquals(session.email, ended.email)
        saved()
        assertIs<StoredCredential.Active>(load())
    }

    @Test
    fun aBlobIsSplitOnlyWhenComplete() {
        assertNull(TokenBlob.split(byteArrayOf(1, 12)))
        assertNull(TokenBlob.split(byteArrayOf(2, 1, 0, 0)))
        assertNull(TokenBlob.split(byteArrayOf(1, -1, 0, 0)))
        val (iv, text) = checkNotNull(TokenBlob.split(TokenBlob.join(byteArrayOf(3, 4), byteArrayOf(5))))
        assertEquals(listOf<Byte>(3, 4) to listOf<Byte>(5), iv.toList() to text.toList())
    }
}
