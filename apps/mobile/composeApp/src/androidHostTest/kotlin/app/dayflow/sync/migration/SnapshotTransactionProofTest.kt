package app.dayflow.sync.migration

import app.dayflow.backup.AndroidPrivateDirectory
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.rawRows
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the migration's snapshot stands on: between two statements of one Room write transaction, a file can be written and
 * forced to the disk on another dispatcher. The coroutine keeps the transaction's connection, so the statements after it see
 * the ones before, no other write comes in between, and a failure takes all of them back.
 */
@RunWith(RobolectricTestRunner::class)
class SnapshotTransactionProofTest {
    private val databases = TestDatabases()
    private val database by lazy { databases.open(databases.newName()) }
    private val root by lazy { File(databases.context.cacheDir, "proof-${databases.newName()}") }
    private val files by lazy { AndroidPrivateDirectory(databases.context, root) }
    private val writer by lazy { PlannerWriter(database, DataEpochCounter()) }

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
        root.deleteRecursively()
    }

    private suspend fun value(key: String) = database.rawRows("SELECT value FROM app_preferences WHERE `key` = '$key'").singleOrNull()?.single()

    @Test
    fun aFileIsWrittenBetweenTwoStatementsOfOneTransaction() = runBlocking {
        val bytes = ByteArray(300_000) { it.toByte() }
        val isWritten = CompletableDeferred<Unit>()
        val mayGoOn = CompletableDeferred<Unit>()
        val snapshot = async(Dispatchers.Default) {
            writer.write(WriteOrigin.REMOTE) {
                database.preferencesDao().putValue("first", "1")
                files.write("copy.tmp/file", bytes)
                files.publish("copy.tmp", "copy")
                isWritten.complete(Unit)
                withContext(Dispatchers.IO) { mayGoOn.await() }
                // The same transaction still: it reads what it has not committed yet, and nothing of anyone else.
                assertEquals("1", database.preferencesDao().findValue("first"))
                assertEquals(null, database.preferencesDao().findValue("other"))
                database.preferencesDao().putValue("second", "2")
            }
        }
        isWritten.await()
        val other = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { writer.write { database.preferencesDao().putValue("other", "3") } }
        assertEquals(null, value("first"), "nothing is committed while the file is written")
        assertTrue(other.isActive, "another write waits for the whole transaction")
        mayGoOn.complete(Unit)
        withTimeout(20_000) {
            snapshot.await()
            other.await()
        }
        assertEquals(listOf<String?>("1", "2", "3"), listOf(value("first"), value("second"), value("other")))
        assertContentEquals(bytes, files.read("copy/file", 1_000_000))
    }

    @Test
    fun aFailureAfterTheFileTakesEveryStatementBack() = runBlocking {
        assertFailsWith<IllegalStateException> {
            writer.write(WriteOrigin.REMOTE) {
                database.preferencesDao().putValue("first", "1")
                files.write("copy/file", ByteArray(10))
                database.preferencesDao().putValue("second", "2")
                error("The last step fails")
            }
        }
        assertEquals(listOf(null, null), listOf(value("first"), value("second")))
        assertEquals(listOf("copy"), files.list(), "the file stays, and only the sweep can know that nothing names it")
        // The connection is usable again.
        writer.write { database.preferencesDao().putValue("third", "3") }
        assertEquals("3", value("third"))
    }
}
