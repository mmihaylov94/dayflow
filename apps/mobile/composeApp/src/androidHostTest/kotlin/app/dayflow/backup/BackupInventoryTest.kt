package app.dayflow.backup

import androidx.room.useReaderConnection
import app.dayflow.data.BACKUP_EXCLUDED_TABLES
import app.dayflow.data.BACKUP_ROOM_SCHEMA_VERSION
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The inventory guard (rev 002 section 9): every table in the schema is backed up or explicitly excluded, so a new
 * table fails here until the format covers it; and the format's schema version is the database's.
 */
@RunWith(RobolectricTestRunner::class)
class BackupInventoryTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun everyTableIsBackedUpOrExcluded() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val tables = database.useReaderConnection { connection ->
            connection.usePrepared("SELECT name FROM sqlite_master WHERE type = 'table'") { statement ->
                buildSet { while (statement.step()) add(statement.getText(0)) }
            }
        }

        assertEquals(BACKUP_TABLES.map { it.first }.toSet(), tables - BACKUP_EXCLUDED_TABLES)
    }

    @Test
    fun aPopulatedRestoreWritesEveryBackedUpTable() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        RoomBackupStore(database).replaceAll(populatedSnapshot(), 1L)

        val empty = database.tableDump().filterValues { it.isEmpty() }.keys
        assertTrue(empty.isEmpty(), "tables the populated restore left empty: $empty")
    }

    @Test
    fun theFormatSchemaVersionIsTheDatabaseVersion() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val version = database.useReaderConnection { connection ->
            connection.usePrepared("PRAGMA user_version") { statement -> statement.step(); statement.getLong(0).toInt() }
        }
        assertEquals(version, BACKUP_ROOM_SCHEMA_VERSION)
        assertEquals(BACKUP_ROOM_SCHEMA_VERSION, RoomBackupStore(database).schemaVersion)
    }
}
