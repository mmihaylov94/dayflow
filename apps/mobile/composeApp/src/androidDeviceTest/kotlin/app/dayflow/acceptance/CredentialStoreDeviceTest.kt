package app.dayflow.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.account.AndroidCredentialStore
import app.dayflow.account.KeystoreTokenCipher
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.DAYFLOW_DATABASE_NAME
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.TaskRepository
import app.dayflow.data.buildDayflowDatabase
import app.dayflow.task.CategoryId
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import java.io.File
import java.security.KeyStore
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The stored session with the device's own Android Keystore (V3-14); the file handling itself is in the host tests. Every
 * test has its own key alias and directory and removes both: it never opens the app's session.
 */
@RunWith(AndroidJUnit4::class)
class CredentialStoreDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "credential-test-${Uuid.random()}"
    private val directory = File(context.noBackupFilesDir, name)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val session = StoredSession("token-that-must-not-show", "cccbf39a-ac3b-4db8-a87e-2bcf80a494f2", "sam@example.invalid")

    private fun store() = AndroidCredentialStore(directory, KeystoreTokenCipher(name))
    private val sessionFile get() = File(directory, "session.bin")

    /** The IV in the file: after the version byte and its own length. */
    private fun iv(blob: ByteArray) = blob.copyOfRange(2, 2 + blob[1]).toList()

    @After
    fun tearDown() {
        keyStore.deleteEntry(name)
        directory.deleteRecursively()
        context.deleteDatabase("$name.db")
    }

    private suspend fun assertEnded() {
        val ended = assertIs<StoredCredential.Ended>(store().load())
        assertEquals(session.accountId, ended.accountId)
        assertFalse(sessionFile.exists(), "a session that cannot be read is removed")
    }

    @Test
    fun aSavedSessionIsReadBackByAnotherProcessAndIsNotReadableInTheFiles() = runBlocking {
        store().save(session)

        val read = assertIs<StoredCredential.Active>(store().load()).session
        assertEquals(listOf(session.token, session.accountId, session.email), listOf(read.token, read.accountId, read.email))
        directory.walk().filter { it.isFile }.forEach { file ->
            assertFalse(session.token in file.readBytes().toString(Charsets.ISO_8859_1), "${file.name} holds the token")
        }
    }

    @Test
    fun theKeyCannotBeExportedAndEveryWriteHasItsOwnIv() = runBlocking {
        val ivs = (1..4).map {
            store().save(session)
            iv(sessionFile.readBytes())
        }

        assertEquals(ivs.size, ivs.toSet().size, "an IV was used twice")
        assertEquals(12, ivs.first().size)
        val key = assertNotNull(keyStore.getKey(name, null) as? SecretKey)
        assertNull(key.encoded, "Keystore handed out the key")
    }

    @Test
    fun aSessionOfAnotherInstallationIsNotReadable() = runBlocking {
        store().save(session)
        File(directory, "installation-id").writeText(Uuid.random().toString())

        assertEnded()
    }

    @Test
    fun changedAndTruncatedFilesEndTheSession() = runBlocking {
        store().save(session)
        val blob = sessionFile.readBytes()
        val damaged = listOf(
            blob.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() },
            blob.copyOf(blob.size - 1),
            ByteArray(0),
        )

        damaged.forEach {
            sessionFile.writeBytes(it)
            assertEnded()
        }
    }

    @Test
    fun aLostKeyEndsTheSessionLeavesThePlannerAloneAndTheNextSignInWorks() = runBlocking {
        assertNotEquals(DAYFLOW_DATABASE_NAME, "$name.db")
        val database = buildDayflowDatabase(context, "$name.db")
        try {
            val tasks = TaskRepository(database, TestClock(Instant.parse("2026-12-07T09:00:00Z")), OccurrenceIds(AndroidSha1Digest))
            val today = LocalDate(2026, 12, 7)
            tasks.createTask(TaskDraft("Tea", CategoryId("events"), null, WeekStart.containing(today), today), today, TaskId("first"))
            store().save(session)
            val installation = store().installationId()
            val planned = tasks.observeWeek(WeekStart.containing(today)).first()

            keyStore.deleteEntry(name)

            assertEnded()
            assertEquals(planned, tasks.observeWeek(WeekStart.containing(today)).first())
            assertEquals(installation, store().installationId())
            store().save(session)
            assertIs<StoredCredential.Active>(store().load())
            Unit
        } finally {
            database.close()
        }
    }
}
