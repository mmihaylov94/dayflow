package app.dayflow.account

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * [CredentialStore] in [directory], which must be outside every backup (`noBackupFilesDir`). Three files, each replaced
 * atomically:
 *
 * - `installation-id`: the random UUID of this installation. Nothing here deletes it.
 * - `session.bin`: the token, account ID and email, encrypted by [cipher] with the installation ID as associated data,
 *   so a file copied from another installation cannot be read.
 * - `account.json`: the account ID and email in plain text, neither of them a credential. It outlives the session, so a
 *   device whose key was lost still knows which account it belongs to.
 *
 * `account.json` without a readable `session.bin` means that the session ended. The planner's data is never touched.
 */
class AndroidCredentialStore(
    private val directory: File,
    private val cipher: TokenCipher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : CredentialStore {
    private val mutex = Mutex()
    private val installationFile = File(directory, "installation-id")
    private val sessionFile = File(directory, "session.bin")
    private val accountFile = File(directory, "account.json")

    override suspend fun installationId(): String = locked { readOrCreateInstallationId() }

    override suspend fun load(): StoredCredential = locked {
        try {
            if (sessionFile.exists()) {
                readSession()?.let { return@locked StoredCredential.Active(it) }
                // Unreadable for good: remember that there was a session before its file goes.
                write(accountFile, encode(readAccount() ?: AccountFile()))
                delete(sessionFile)
            }
            if (!accountFile.exists()) return@locked StoredCredential.None
        } catch (_: Exception) {
            // Keystore or the disk failed, which may pass: the session's file stays for a later start. Nothing here
            // suspends, so this is no cancellation.
        }
        val account = knownAccount()
        StoredCredential.Ended(account.accountId, account.email, account.deleted)
    }

    override suspend fun save(session: StoredSession) = locked {
        // The caller may not know the account, if reading it failed at the start. Only [clear] gives the device to another.
        val known = readAccount()?.accountId
        check(known == null || known == session.accountId) { "This device belongs to another account" }
        val replaces = sessionFile.exists()
        val plain = Json.encodeToString(SessionFile(session.token, session.accountId, session.email)).encodeToByteArray()
        write(sessionFile, cipher.encrypt(plain, readOrCreateInstallationId().encodeToByteArray()))
        try {
            write(accountFile, encode(AccountFile(session.accountId, session.email)))
        } catch (e: Exception) {
            if (!replaces) sessionFile.delete()
            throw e
        }
    }

    override suspend fun end(deleted: Boolean) = locked {
        val session = try {
            readSession()
        } catch (_: Exception) {
            null
        }
        val known = if (session != null) AccountFile(session.accountId, session.email) else knownAccount()
        write(accountFile, encode(known.copy(deleted = deleted)))
        delete(sessionFile)
    }

    override suspend fun clear() = locked {
        // The token goes first: whatever happens next, it is gone.
        delete(sessionFile)
        delete(accountFile)
    }

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(io) { block() } }

    /** Null when the session is unreadable for good; throws when reading it failed and may work later. */
    private fun readSession(): StoredSession? {
        val blob = readBytes(sessionFile) ?: return null
        // Without its installation ID the file belongs to no installation; do not create one just to read it.
        val aad = readInstallationId()?.encodeToByteArray() ?: return null
        val plain = cipher.decrypt(blob, aad) ?: return null
        return decode<SessionFile>(plain)?.let { StoredSession(it.token, it.accountId, it.email) }
    }

    private fun readAccount(): AccountFile? = readBytes(accountFile)?.let { decode<AccountFile>(it) }

    /** What can be read of the account now, without failing. */
    private fun knownAccount(): AccountFile {
        val account = try {
            readAccount()
        } catch (_: IOException) {
            null
        }
        return account ?: AccountFile()
    }

    private fun encode(account: AccountFile): ByteArray = Json.encodeToString(account).encodeToByteArray()

    private inline fun <reified T> decode(bytes: ByteArray): T? = try {
        Json.decodeFromString<T>(bytes.decodeToString())
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun readInstallationId(): String? =
        readBytes(installationFile)?.decodeToString()?.let(Uuid::parseHexDashOrNull)?.toString()

    private fun readOrCreateInstallationId(): String =
        readInstallationId() ?: Uuid.random().toString().also { write(installationFile, it.encodeToByteArray()) }

    /** Null only when there is no [file]; a failed read throws. */
    private fun readBytes(file: File): ByteArray? = if (file.exists()) file.readBytes() else null

    /** Replaces [file] completely or throws and leaves it as it was. */
    private fun write(file: File, bytes: ByteArray) {
        Files.createDirectories(directory.toPath())
        val partial = File(directory, "${file.name}.tmp")
        try {
            FileOutputStream(partial).use {
                it.write(bytes)
                it.fd.sync()
            }
            Files.move(partial.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            partial.delete()
        }
    }

    private fun delete(file: File) {
        Files.deleteIfExists(file.toPath())
    }

    /** Not a data class, so nothing prints the token. */
    @Serializable
    private class SessionFile(val token: String, val accountId: String, val email: String?)

    @Serializable
    private data class AccountFile(val accountId: String? = null, val email: String? = null, val deleted: Boolean = false)

    companion object {
        /** The app's store: `noBackupFilesDir/account` and one key of its own in Android Keystore. */
        fun create(context: Context): AndroidCredentialStore =
            AndroidCredentialStore(File(context.noBackupFilesDir, DIRECTORY), KeystoreTokenCipher(KEY_ALIAS))

        const val DIRECTORY = "account"
        const val KEY_ALIAS = "app.dayflow.account.session"
    }
}
