package app.dayflow.backup

import androidx.room.useReaderConnection
import app.dayflow.data.BACKUP_EXCLUDED_TABLES
import app.dayflow.data.BACKUP_ROOM_SCHEMA_VERSION
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.data.enableCapture
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    /** Schema 16's tables hold device state: a backup reads none of them, and a restore clears only the draft baseline. */
    @Test
    fun aBackupIgnoresTheSyncTablesAndARestoreClearsTheDraftBaseline() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val store = RoomBackupStore(database)
        store.replaceAll(populatedSnapshot(), 1L)
        val before = store.readSnapshot()
        val fill = listOf(
            "UPDATE sync_state SET email = 'sentinel', account_id = 'sentinel', installation_id = 'sentinel', cursor = 5, last_tx_seq = 7",
            "INSERT INTO sync_row_state (entity, id, known_revision) VALUES ('task', 'sentinel', 1)",
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin) VALUES (7, 'task', 'sentinel', 'create', 'user')",
            "INSERT INTO sync_row_images (seq, column_name, value) VALUES (1, 'title', 'sentinel')",
            "INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task', 'sentinel', 1, 'deleted', 1)",
            "INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at) VALUES ('sentinel', 'field', 'task', 'sentinel', 1)",
            "INSERT INTO sync_stage_rows (entity, id, revision, deleted) VALUES ('task', 'sentinel', 1, 0)",
            "INSERT INTO sync_stage_meta (id, kind) VALUES (1, 'pull')",
            "INSERT INTO sync_replace_journal (restore_id, phase, cutoff_tx_seq, payload_sha256, payload_size, upload_sha256, upload_size, " +
                "draft_fingerprint, collapsed_fingerprint, preferences_fingerprint, created_at) VALUES ('sentinel', 'uploading', 1, '', 0, '', 0, '', '', '', 1)",
            "INSERT INTO editor_draft_baseline (id, target_task_id, field_values, items) VALUES (1, 'sentinel', '{}', '[]')",
        )
        fill.forEach { database.exec(it) }
        val local = BACKUP_EXCLUDED_TABLES.filter { it.startsWith("sync_") && it != "sync_tx_context" }
        suspend fun localRows() = local.associateWith { database.rawRows("SELECT * FROM $it") }
        val stored = localRows()
        assertTrue(stored.values.all { it.isNotEmpty() })

        assertEquals(before, store.readSnapshot())
        assertTrue("sentinel" !in before.toString())
        store.replaceAll(before, 2L)
        assertEquals(emptyList(), database.rawRows("SELECT * FROM editor_draft_baseline"), "the baseline goes with the draft it belonged to")
        assertEquals(stored, localRows(), "a signed-out restore leaves the other device state alone")
    }

    /**
     * A restore, committed or rolled back, leaves nothing in the outbox, and its marker can still be cleared after an account
     * was bound. With capture on the restore itself is refused ([AccountRestoreGuardTest]).
     */
    @Test
    fun aRestoreLeavesNoEntryAndItsMarkerClearsWhileCapturing() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val store = RoomBackupStore(database)
        store.replaceAll(populatedSnapshot(), 1L)
        store.replaceAll(populatedSnapshot(), 2L)
        val failing = RoomBackupStore(database, faultInjector = { phase, _ -> if (phase == RestorePhase.VERIFIED) error("fault") })
        val dump = database.tableDump()
        assertFailsWith<IllegalStateException> { failing.replaceAll(store.readSnapshot(), 3L) }
        assertEquals(dump, database.tableDump())
        assertEquals(2L, store.pendingRestoreId())

        database.enableCapture()
        store.clearPendingRestore(2L)
        assertEquals(null, store.pendingRestoreId())
        assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_outbox"))
        assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_tx_context"))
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
