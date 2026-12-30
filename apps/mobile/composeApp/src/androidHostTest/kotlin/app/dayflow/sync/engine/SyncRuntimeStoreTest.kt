package app.dayflow.sync.engine

import app.dayflow.backup.BackupSnapshot
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.disableCapture
import app.dayflow.data.enableCapture
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RoomSyncRuntimeStore
import app.dayflow.sync.SyncRuntime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The runtime value commits with the transaction it is written in, and stays on this device. */
@RunWith(RobolectricTestRunner::class)
class SyncRuntimeStoreTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun anUpdateBelongsToTheOpenTransaction() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val epoch = DataEpochCounter()
        val store = RoomSyncRuntimeStore(database, epoch)
        val writer = PlannerWriter(database, epoch)
        for (isCapturing in listOf(false, true)) {
            if (isCapturing) database.enableCapture() else database.disableCapture()
            store.update { SyncRuntime(attempt = 1) }
            assertFailsWith<IllegalStateException> {
                writer.write(WriteOrigin.REMOTE) {
                    store.update { it.copy(resync = true) }
                    assertEquals(SyncRuntime(attempt = 1, resync = true), store.read(), "the transaction sees it")
                    error("rolled back")
                }
            }
            assertEquals(SyncRuntime(attempt = 1), store.read())
            writer.write(WriteOrigin.REMOTE) { store.update { it.copy(resync = true) } }
            assertEquals(SyncRuntime(attempt = 1, resync = true), store.read())
            writer.replace { store.update { it.copy(attempt = 2) } }
            assertEquals(2, store.read().attempt)
        }
        assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_outbox"))
    }

    @Test
    fun anUnreadableValueReadsAsTheDefaults() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val store = RoomSyncRuntimeStore(database, DataEpochCounter())
        assertEquals(SyncRuntime(), store.read())
        listOf("", "no json", "[]", """{"attempt":"many"}""").forEach {
            database.exec("INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES ('sync_runtime', '$it')")
            assertEquals(SyncRuntime(), store.read(), it)
        }
        store.update { it.copy(attempt = 1) }
        assertEquals(1, store.read().attempt)
    }

    @Test
    fun aBackupDoesNotHoldIt() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val before: BackupSnapshot = RoomBackupStore(database).readSnapshot()
        RoomSyncRuntimeStore(database, DataEpochCounter()).update { it.copy(blocked = "upgrade") }
        assertEquals(1, database.rawRows("SELECT value FROM app_preferences WHERE `key` = 'sync_runtime'").size)
        val after = RoomBackupStore(database).readSnapshot()
        assertEquals(before, after)
        assertFalse("sync_runtime" in after.toString())
    }
}
