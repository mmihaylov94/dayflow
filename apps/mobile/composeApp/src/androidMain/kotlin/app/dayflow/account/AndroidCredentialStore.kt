package app.dayflow.account

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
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
 * - `session.bin`: the token and the account's ID, email and name, encrypted by [cipher] with the installation ID as associated data,
 *   so a file copied from another installation cannot be read.
 * - `account.json`: the account ID and email in plain text, neither of them a credential. It outlives the session, so a
 *   device whose key was lost still knows which account it belongs to.
 *
 * `account.json` without `session.bin`, or with one that is damaged for good, means that the session ended. A read that
 * failed only now says nothing ([StoredCredential.Unreadable]). The device belongs to nobody only while neither file exists:
 * one that exists and cannot be read stands for an unknown account and stays until [clear]. The planner's data is never
 * touched.
 *
 * While [isRemoving], the user has confirmed that the account leaves this device and it has not left completely, so there is
 * no account any more for whoever asks: nothing can synchronize with a session that is about to go.
 */
class AndroidCredentialStore(
    private val directory: File,
    private val cipher: TokenCipher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val isRemoving: () -> Boolean = { false },
) : CredentialStore {
    private val mutex = Mutex()
    private val installationFile = File(directory, "installation-id")
    private val sessionFile = File(directory, "session.bin")
    private val accountFile = File(directory, "account.json")

    override suspend fun installationId(): String = locked { readOrCreateInstallationId() }

    override suspend fun load(): StoredCredential = locked {
        if (isRemoving()) return@locked StoredCredential.None
        val stored = readSession()
        stored.value?.let { return@locked StoredCredential.Active(it) }
        val account = readAccount()
        if (stored == Reading.Absent && account == Reading.Absent) return@locked StoredCredential.None
        val known = account.value
        if (stored.mayPass || account.mayPass) return@locked StoredCredential.Unreadable(known?.accountId, known?.email)
        // Without a known account, even a session that is lost for good shows that the device belongs to somebody.
        if (known != null && stored is Reading.Unreadable) {
            try {
                delete(sessionFile)
            } catch (_: IOException) {
                // The next start tries again.
            }
        }
        StoredCredential.Ended(known?.accountId, known?.email, known?.deleted ?: false)
    }

    override suspend fun save(session: StoredSession) {
        save(session, ownerId = null)
    }

    override suspend fun save(session: StoredSession, ownerId: String?) = locked {
        val stored = readSession()
        val account = readAccount()
        val owners = listOfNotNull(ownerId, stored.value?.accountId, account.value?.accountId)
        val isFree = stored == Reading.Absent && account == Reading.Absent
        check(owners.all { it == session.accountId }) { "This device belongs to another account" }
        check(isFree || owners.isNotEmpty()) { "This device belongs to an account that cannot be read" }
        val plain = Json.encodeToString(SessionFile(session.token, session.accountId, session.email, session.name)).encodeToByteArray()
        write(sessionFile, cipher.encrypt(plain, readOrCreateInstallationId().encodeToByteArray()))
        try {
            write(accountFile, encode(AccountFile(session.accountId, session.email)))
        } catch (e: Exception) {
            if (stored == Reading.Absent) sessionFile.delete()
            throw e
        }
    }

    override suspend fun end(deleted: Boolean) = locked {
        val stored = readSession()
        val account = readAccount()
        val known = stored.value?.let { AccountFile(it.accountId, it.email) } ?: account.value
        when {
            known != null -> write(accountFile, encode(known.copy(deleted = deleted)))
            // The lost session was all that showed that the device belongs to somebody.
            stored != Reading.Absent && account == Reading.Absent -> write(accountFile, encode(AccountFile()))
        }
        delete(sessionFile)
    }

    override suspend fun end(session: StoredSession, deleted: Boolean) = locked {
        write(accountFile, encode(AccountFile(session.accountId, session.email, deleted)))
        delete(sessionFile)
    }

    override suspend fun clear() = locked {
        // The token goes first: whatever happens next, it is gone.
        delete(sessionFile)
        delete(accountFile)
    }

    /** [clear], and whatever else is in [directory] too, except the installation ID: this installation stays the same one. */
    internal suspend fun wipe() = locked {
        delete(sessionFile)
        directory.listFiles().orEmpty().filter { it != installationFile }.forEach(::delete)
    }

    private suspend fun <T> locked(block: () -> T): T = mutex.withLock { withContext(io) { block() } }

    /** What a file holds. */
    private sealed interface Reading<out T : Any> {
        val value: T? get() = null

        /** The next look may find what is there. */
        val mayPass: Boolean get() = this is Unreadable && !isFinal

        data object Absent : Reading<Nothing>
        class Found<out T : Any>(override val value: T) : Reading<T>

        /** There is something, but not readable: damaged for good if [isFinal], otherwise a failure that may pass. */
        class Unreadable(val isFinal: Boolean) : Reading<Nothing>
    }

    /** Reads [file]; [parse] returns null for content that is damaged for good. */
    private inline fun <T : Any> read(file: File, parse: (ByteArray) -> T?): Reading<T> = try {
        val bytes = readBytes(file)
        val value = bytes?.let(parse)
        if (bytes == null) Reading.Absent else if (value == null) Reading.Unreadable(isFinal = true) else Reading.Found(value)
    } catch (_: Exception) {
        // Keystore or the disk failed. Nothing here suspends, so this is no cancellation.
        Reading.Unreadable(isFinal = false)
    }

    private fun readSession(): Reading<StoredSession> = read(sessionFile) { blob ->
        // Without its installation ID the file belongs to no installation; do not create one just to read it.
        val plain = readInstallationId()?.let { cipher.decrypt(blob, it.encodeToByteArray()) }
        plain?.let { decode<SessionFile>(it) }?.let { StoredSession(it.token, it.accountId, it.email, it.name) }
    }

    private fun readAccount(): Reading<AccountFile> = read(accountFile) { bytes ->
        decode<AccountFile>(bytes)?.takeIf { it.accountId?.let(Uuid::parseHexDashOrNull) != null }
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

    /** Null only when there is no [file]; a failed read throws. `File.exists()` would also be false for some failures. */
    private fun readBytes(file: File): ByteArray? = try {
        Files.readAllBytes(file.toPath())
    } catch (_: NoSuchFileException) {
        null
    }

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

    /** Not a data class, so nothing prints the token. Version 3.0.0 wrote no [name], so neither is one that is not known. */
    @Serializable
    private class SessionFile(val token: String, val accountId: String, val email: String?, val name: String? = null)

    @Serializable
    private data class AccountFile(val accountId: String? = null, val email: String? = null, val deleted: Boolean = false)

    companion object {
        /** The app's store: `noBackupFilesDir/account` and one key of its own in Android Keystore. */
        fun create(context: Context): AndroidCredentialStore =
            LogoutMarker(context).let { marker ->
                AndroidCredentialStore(File(context.noBackupFilesDir, DIRECTORY), KeystoreTokenCipher(KEY_ALIAS), isRemoving = { marker.isSet })
            }

        const val DIRECTORY = "account"
        const val KEY_ALIAS = "app.dayflow.account.session"
    }
}
