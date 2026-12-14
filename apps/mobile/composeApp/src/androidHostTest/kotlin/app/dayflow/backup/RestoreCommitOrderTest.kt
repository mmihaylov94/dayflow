package app.dayflow.backup

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DataSupersededException
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The restore's commit order (rev 002 section 6.2): a write tagged with the pre-restore epoch that waits for the writer
 * while the restore commits is rejected once it gets the writer, and the database equals the backup; after a rollback
 * the same write commits. The epoch advances exactly once per commit and never on a rollback.
 */
@RunWith(RobolectricTestRunner::class)
class RestoreCommitOrderTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun aWriteBlockedWhileTheRestoreCommitsIsRejectedAndTheDatabaseEqualsTheBackup() = runTest(timeout = 30.seconds) {
        realTime {
            val reference = databases.open(databases.newName())
            RoomBackupStore(reference).replaceAll(populatedSnapshot(), 1L)
            val expected = reference.tableDump()

            val database = databases.open(databases.newName())
            val lists = ListRepository(database, clock, epoch = epoch)
            val gate = RestoreGate()
            val restore = async { RoomBackupStore(database, epoch, gate.injector).replaceAll(populatedSnapshot(), 1L) }
            gate.holding.await()
            val tagged = async { withContext(DataEpoch(0)) { lists.createList("Started before the restore", ListKind.LIST) } }
            delay(200.milliseconds)
            assertFalse(tagged.isCompleted, "the write waits for the writer the restore holds")
            assertEquals(0, epoch.value.value, "no advance before the commit")

            gate.release.complete(Unit)

            assertEquals(1, restore.await())
            assertFailsWith<DataSupersededException> { tagged.await() }
            assertEquals(expected, database.tableDump(), "the restored database equals the backup")
            assertEquals(1, epoch.value.value, "advanced once")
        }
    }

    @Test
    fun afterARollbackTheSameWriteCommitsAndTheEpochStays() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val lists = ListRepository(database, clock, epoch = epoch)
            val before = database.tableDump()
            val gate = RestoreGate(rollBack = true)
            val restore = async {
                runCatching { RoomBackupStore(database, epoch, gate.injector).replaceAll(populatedSnapshot(), 1L) }
            }
            gate.holding.await()
            val tagged = async { withContext(DataEpoch(0)) { lists.createList("Kept", ListKind.LIST) } }
            delay(200.milliseconds)
            assertFalse(tagged.isCompleted)

            gate.release.complete(Unit)

            assertTrue(restore.await().isFailure, "the restore rolled back")
            assertEquals("Kept", assertIs<ListCreated>(tagged.await()).list.name)
            assertEquals(0, epoch.value.value, "a rollback never advances the epoch")
            val after = database.tableDump()
            assertEquals(before - "lists", after - "lists", "only the tagged write landed")
            assertEquals(before.getValue("lists").size + 1, after.getValue("lists").size)
        }
    }
}
