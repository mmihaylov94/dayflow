package app.dayflow.sync

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.GroupKind
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncChainPieceRow
import app.dayflow.data.SyncSchema
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The shared types and the per-area DAOs that the parts of the sync engine build on. */
@RunWith(RobolectricTestRunner::class)
class SyncFoundationTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** The order is the server's (`openapi.yaml`, the snapshot's paging). */
    @Test
    fun theEntitiesAreTheCapturedTablesInTheServersOrder() {
        assertEquals(SyncSchema.tables.associate { it.entity to it.table }, SyncEntity.entries.associate { it.wire to it.table })
        assertEquals(
            listOf("category", "goal", "list", "task_series", "series_checklist_item", "task", "task_checklist_item", "list_item"),
            SyncEntity.entries.map { it.wire },
        )
    }

    @Test
    fun aSessionNeverPrintsItsToken() {
        assertFalse("synthetic-token" in SyncSession("synthetic-token", "account", "installation").toString())
    }

    /** A stored value from before a field existed, or with one this version does not know, still reads. */
    @Test
    fun theRuntimeValueRoundTripsAndFillsMissingFields() {
        val json = Json { ignoreUnknownKeys = true }
        val value = SyncRuntime(blocked = "upgrade", attempt = 2, resync = true)
        assertEquals(value, json.decodeFromString<SyncRuntime>(json.encodeToString(value)))
        assertEquals(SyncRuntime(attempt = 3), json.decodeFromString<SyncRuntime>("""{"v":1,"attempt":3,"later":true}"""))
    }

    @Test
    fun anIntentIsStoredWithThePiecesOfItsChain() {
        val intent = WriteIntent(GroupKind.SERIES, "series_split", chainOf = "b") { put("scope", "s") }
        assertEquals("""{"kind":"series","type":"series_split","scope":"s"}""", intent.toJson())
        assertEquals(
            """{"kind":"series","type":"series_split","scope":"s","chain":{"id":"c","pieces":{"a":1200,"b":null}}}""",
            intent.toJson(listOf(SyncChainPieceRow("c", "a", 1200), SyncChainPieceRow("c", "b", null))),
        )
    }

    @Test
    fun anUndoRecordRestoresTheItemsOwnIdByDefault() {
        val item = ChecklistItem(ChecklistItemId("item"), "Milk", 0, checkedAt = null, checkedByCompletion = false, sourceListId = null, sourceItemId = null)
        val deleted = DeletedSubtask(TaskId("task"), item, parentCompletedAt = null)
        assertEquals(item.id, deleted.restoredId)
        assertEquals(ChecklistItemId("new"), deleted.copy(restoredId = ChecklistItemId("new")).restoredId)
    }

    @Test
    fun aNewDatabaseHasNoSyncState() = runTest {
        val database = databases.open(databases.newName())
        val position = checkNotNull(database.syncStateDao().findPosition())
        assertEquals(listOf<Long?>(null, null, null), listOf(position.cursor, position.dataGeneration, position.lastSyncedAt))
        assertEquals(emptyList(), database.outboxDao().findFrozenEntries())
        assertNull(database.serverRowDao().findKnownRevision("task", "a"))
        assertEquals(emptyList(), database.conflictDao().observeEntries().first())
        assertNull(database.stageDao().findStageMeta())
        assertFalse(database.bindingDao().hasRowsBesidesCategories(), "the default categories are not user data")
    }

    @Test
    fun theReadStatementsFindTheirRows() = runTest {
        val database = databases.open(databases.newName())
        listOf(
            "UPDATE sync_state SET cursor = 5, data_generation = 2, last_synced_at = 9",
            "INSERT INTO sync_row_state (entity, id, known_revision) VALUES ('task', 'a', 7), ('goal', 'a', 8)",
            "INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at) VALUES ('new', 'field', 'task', 'a', 2), ('old', 'notice', 'task', 'a', 1)",
            "INSERT INTO sync_stage_meta (id, kind, next_cursor) VALUES (1, 'pull', 6)",
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin, batch_id) VALUES (1, 'task', 'a', 'create', 'user', 'batch'), (2, 'task', 'b', 'create', 'user', NULL)",
        ).forEach { database.exec(it) }

        val position = checkNotNull(database.syncStateDao().findPosition())
        assertEquals(listOf<Long?>(5, 2, 9), listOf(position.cursor, position.dataGeneration, position.lastSyncedAt))
        assertEquals(7, database.serverRowDao().findKnownRevision("task", "a"))
        assertEquals(listOf("old", "new"), database.conflictDao().observeEntries().first().map { it.id })
        assertEquals(6, database.stageDao().findStageMeta()?.nextCursor)
        assertEquals(listOf("a"), database.outboxDao().findFrozenEntries().map { it.entityId })
    }

    /** One row in any synchronized table but `categories` is user data, also an orphaned child. */
    @Test
    fun everySynchronizedTableCountsAsUserData() = runTest {
        for (table in SyncSchema.tables.map { it.table } - "categories") {
            val database = databases.open(databases.newName())
            val columns = database.rawRows("PRAGMA table_info($table)")
            database.exec(
                "INSERT INTO $table (${columns.joinToString { it[1]!! }}) VALUES (${columns.joinToString { if (it[2] == "INTEGER") "1" else "'x'" }})",
            )
            assertTrue(database.bindingDao().hasRowsBesidesCategories(), table)
            databases.close(database)
        }
    }

    @Test
    fun theWriteStatementsChangeOnlyTheirRows() = runTest {
        val database = databases.open(databases.newName())
        val writer = PlannerWriter(database, DataEpochCounter())
        listOf(
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin, base_revision, batch_id) VALUES " +
                "(1, 'task', 'a', 'delete', 'user', NULL, NULL), (2, 'task', 'b', 'delete', 'user', 3, NULL), " +
                "(3, 'goal', 'a', 'delete', 'user', 3, NULL), (4, 'task', 'a', 'update', 'user', NULL, NULL), (5, 'task', 'a', 'delete', 'user', 3, 'batch')",
            "INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at) VALUES ('one', 'field', 'task', 'a', 1)",
        ).forEach { database.exec(it) }

        assertEquals(1, writer.write { database.pushResultDao().advanceDeleteBase("task", "a", 501) })
        assertEquals(listOf("501", "3", "3", null, "3"), database.rawRows("SELECT base_revision FROM sync_outbox ORDER BY seq").map { it.single() })

        assertEquals(0, writer.write { database.bootstrapDao().markBound() }, "nothing is being bound")
        database.exec("UPDATE sync_state SET binding_state = 'migrating'")
        assertEquals(1, writer.write { database.bootstrapDao().markBound() })
        assertEquals(listOf(listOf<String?>("bound", "0")), database.rawRows("SELECT binding_state, capture_enabled FROM sync_state"))

        assertEquals(1, writer.write { database.wipeDao().deleteAllConflicts() })
        assertEquals(emptyList(), database.rawRows("SELECT id FROM sync_conflicts"))
    }
}
