package app.dayflow.backup

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.data.count
import app.dayflow.data.enableCapture
import app.dayflow.data.rawRows
import app.dayflow.lists.ListKind
import app.dayflow.reminder.NotificationAccess
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A local restore never replaces data that belongs to an account: while change capture is on it is refused with every table
 * and the data epoch unchanged, and export still works. With capture off, as in the everyday app, both work as before.
 */
@RunWith(RobolectricTestRunner::class)
class AccountRestoreGuardTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()
    private val io = InMemoryBackupFileIo()
    private val file = BackupFileHandle("content://test/backup.json")
    private val coordinator = RestoreCoordinator(epoch.value, clock)
    private val platform = Platform()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private class Platform : BackupPlatform {
        val logs = mutableListOf<String>()
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks(): List<DeliveredMark> = emptyList()
        override suspend fun replaceData(
            restoreId: Long,
            restoredDelivered: List<DeliveredMark>,
            commit: suspend () -> Unit,
        ): ReminderSync {
            commit()
            return ReminderSync.Done
        }
        override suspend fun remindersExpected(): Boolean = false
        override fun log(message: String, error: Throwable?) {
            logs += message
        }
    }

    private fun controller(database: DayflowDatabase) =
        BackupController(RoomBackupStore(database, epoch), io, Sha256BackupDigest, platform, coordinator, clock, Dispatchers.Default)

    /** A used planner; [bind] then turns capture on and leaves one change waiting in the outbox. */
    private suspend fun populated(): DayflowDatabase = databases.open(databases.newName()).also { seedPopulated(it, clock) }

    private suspend fun DayflowDatabase.bind() {
        enableCapture()
        ListRepository(this, clock).createList("Not sent yet", ListKind.LIST)
        assertEquals(1, count("sync_outbox"))
    }

    /** Every row of every table in the file, the sync tables and preferences included. */
    private suspend fun DayflowDatabase.everything(): Map<String, List<List<String?>>> =
        rawRows("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").map { it.single()!! }
            .associateWith { rawRows("SELECT * FROM `$it` ORDER BY rowid") }

    @Test
    fun aRestoreIsRefusedWhileCaptureIsOnAndChangesNothing() = runBlocking<Unit> {
        val database = populated()
        database.bind()
        val before = database.everything()
        assertTrue(listOf("tasks", "sync_outbox", "sync_row_images", "sync_state", "app_preferences").all { before.getValue(it).isNotEmpty() })

        val reached = mutableListOf<RestorePhase>()
        val store = RoomBackupStore(database, epoch) { phase, _ -> reached += phase }
        assertFailsWith<RestoreIntoAccountException> { store.replaceAll(populatedSnapshot(), 1L) }

        assertEquals(before, database.everything())
        assertEquals(emptyList(), reached)
        assertEquals(0, epoch.value.value)
        assertEquals(null, store.pendingRestoreId())
    }

    @Test
    fun exportWorksAndRestoreIsExplainedWhileCaptureIsOn() = runBlocking<Unit> {
        val database = populated()
        database.bind()
        val controller = controller(database)
        val before = database.everything()

        assertIs<ExportOutcome.Exported>(controller.export(file))
        assertEquals(LoadOutcome.Invalid(RestoreIntoAccount), controller.load(file))
        assertEquals(before, database.everything())

        // The same file restores where no account is bound.
        val other = databases.open(databases.newName())
        val loaded = assertIs<LoadOutcome.Loaded>(controller(other).load(file))
        assertIs<RestoreOutcome.Restored>(controller(other).restore(loaded, { NotificationAccess.Allowed }))
        assertEquals(database.tableDump(), other.tableDump())
        assertEquals(1, epoch.value.value)
        assertEquals(0, other.count("sync_outbox"))
        assertEquals(emptyList(), platform.logs)
    }

    /** The account was bound between the preview and the confirmation. */
    @Test
    fun aConfirmedRestoreIsStillRefused() = runBlocking<Unit> {
        val database = populated()
        val controller = controller(database)
        assertIs<ExportOutcome.Exported>(controller.export(file))
        val loaded = assertIs<LoadOutcome.Loaded>(controller.load(file))
        database.bind()
        val before = database.everything()

        assertEquals(RestoreOutcome.Failed, controller.restore(loaded, { NotificationAccess.Allowed }))

        assertEquals(before, database.everything())
        assertEquals(0, epoch.value.value)
        assertEquals(listOf("Backup restore refused: the data belongs to an account"), platform.logs)
    }
}
