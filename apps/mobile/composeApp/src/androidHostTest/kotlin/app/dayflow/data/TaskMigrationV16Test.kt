package app.dayflow.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.testing.TestClock
import app.dayflow.task.TaskId
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v16 (P-75, AC-SY24): eleven new device-local tables, one `sync_state` row with capture off and the
 * capture triggers; no existing row changes. The app opens such a file on the latest schema, so what a later version adds is
 * left out of the comparisons here ([TaskMigrationV17Test] covers it). A version 15 file is built from the committed `15.json` with rows in every
 * table. Method names stay short: Robolectric's temporary database paths hit the Windows path limit.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV16Test {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun schemaFile(version: Int): File {
        val relative = "schemas/app.dayflow.data.DayflowDatabase/$version.json"
        return assertNotNull(
            generateSequence(File("").absoluteFile) { it.parentFile }
                .flatMap { dir -> sequenceOf(File(dir, relative), File(dir, "composeApp/$relative")) }
                .firstOrNull { it.isFile },
            "$relative must be committed",
        )
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)

    private fun schema(version: Int): JSONObject = JSONObject(schemaFile(version).readText()).getJSONObject("database")

    private fun entities(version: Int): Map<String, JSONObject> =
        schema(version).getJSONArray("entities").objects().associateBy { it.getString("tableName") }

    private fun <T> withFile(name: String, block: (SQLiteConnection) -> T): T {
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        return AndroidSQLiteDriver().open(path).use(block)
    }

    /** Creates a file as Room created it from `[version].json`, with [rows]. */
    private fun createDatabase(version: Int, rows: List<String>): String = databases.newName().also { name ->
        databases.track(name)
        withFile(name) { connection ->
            entities(version).forEach { (table, entity) ->
                val statements = listOf(entity.getString("createSql")) +
                    entity.optJSONArray("indices")?.objects().orEmpty().map { it.getString("createSql") }
                statements.forEach { connection.execSQL(it.replace("\${TABLE_NAME}", table)) }
            }
            val setup = schema(version).getJSONArray("setupQueries")
            for (i in 0 until setup.length()) connection.execSQL(setup.getString(i))
            rows.forEach(connection::execSQL)
            connection.execSQL("PRAGMA user_version = $version")
        }
    }

    /** Two rows in every version 15 table: every column set, and every nullable column NULL. */
    private val v15Rows: List<String> by lazy {
        entities(15).flatMap { (table, entity) ->
            val fields = entity.getJSONArray("fields").objects()
            val key = entity.getJSONObject("primaryKey").getJSONArray("columnNames").getString(0)
            (1..2).map { variant ->
                "INSERT INTO $table (${fields.joinToString { "`${it.getString("columnName")}`" }}) VALUES (" + fields.joinToString { field ->
                    val column = field.getString("columnName")
                    when {
                        variant == 2 && !field.optBoolean("notNull") && column != key -> "NULL"
                        field.getString("affinity") == "INTEGER" -> "$variant"
                        column == "repeat_rule" -> "'daily'"
                        column.endsWith("_date") || column in setOf("week_start", "generated_through") -> "'2026-12-0$variant'"
                        else -> "'$column $variant'"
                    }
                } + ")"
            }
        }
    }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }

    private fun userVersion(name: String): Long = withFile(name) { it.rows("PRAGMA user_version").single().single()!!.toLong() }

    /** `sqlite_master`; a table rename (14 to 15) changes the quoting. */
    private fun masterOf(name: String): Map<String, String?> = withFile(name) { connection ->
        connection.rows("SELECT type || ' ' || name, sql FROM sqlite_master WHERE name NOT LIKE 'room_%' AND name NOT LIKE 'android_%'")
            .associate { (key, sql) -> key!! to sql?.replace('"', '`') }
    }

    private fun triggersOf(name: String): Map<String, String> =
        masterOf(name).filterKeys { it.startsWith("trigger ") }.entries.associate { it.key.removePrefix("trigger ") to it.value!! }

    private suspend fun opened(name: String): String = name.also { databases.open(it).also { file -> file.count("tasks") }.let(databases::close) }

    @Test
    fun v15RowsKept() = runTest {
        val name = createDatabase(15, v15Rows)
        fun columns(entity: JSONObject) = entity.getJSONArray("fields").objects().joinToString { "`${it.getString("columnName")}`" }
        val selects = entities(15).mapValues { (table, entity) -> "SELECT rowid, ${columns(entity)} FROM `$table` ORDER BY rowid" }
        val before = withFile(name) { file -> selects.mapValues { file.rows(it.value) } }
        opened(name)

        assertEquals(before, withFile(name) { file -> selects.mapValues { file.rows(it.value) } })
        assertTrue(before.values.all { it.size == 2 }, "every table is populated")
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        assertEquals("ok", withFile(name) { it.rows("PRAGMA integrity_check").single().single() })
    }

    @Test
    fun captureIsOff() = runTest {
        listOf(createDatabase(15, v15Rows), databases.newName()).forEach { name ->
            val database = databases.open(name)
            assertEquals(
                listOf(listOf<String?>("1", "none", null, null, "0", null, null, null, "0", null, null, null)),
                database.rawRows("SELECT * FROM sync_state"),
            )
            (NEW_TABLES.keys - "sync_state").forEach { assertEquals(0, database.count(it), it) }
        }
    }

    /** The one definition list is what every file gets, whatever way it came to the latest version. */
    @Test
    fun sameTriggers() = runTest {
        val old = "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at) " +
            "VALUES ('t', 'First', 'work_tasks', 'Kept', '2026-12-07', 1, 1, NULL)"
        val fresh = opened(databases.newName())
        val fromV15 = opened(createDatabase(15, v15Rows))
        val fromV1 = opened(createDatabase(1, listOf(old)))

        assertEquals(48, SyncSchema.triggerSql().size)
        listOf(fresh, fromV15, fromV1).forEach { assertEquals(SyncSchema.triggerSql(), triggersOf(it)) }
        // The text of `goals` differs: version 17 added its columns to the existing table.
        assertEquals(masterOf(fresh) - "table goals", masterOf(fromV15) - "table goals")
        assertEquals(masterOf(fresh).keys, masterOf(fromV1).keys)
        val upgraded = databases.open(fromV1)
        assertEquals("Kept", TaskRepository(upgraded, TestClock(Instant.fromEpochMilliseconds(9))).getTask(TaskId("t"))?.notes)
        assertEquals(1, upgraded.count("sync_state"))
    }

    /** A migrated file captures and fails closed like a new one. */
    @Test
    fun migratedFileCaptures() = runTest {
        val database = databases.open(createDatabase(15, v15Rows))
        val before = database.liveRows()
        database.enableCapture()
        assertTrue("sync context missing" in assertFails { database.exec("DELETE FROM tasks") }.message.orEmpty())
        CATALOG_TABLES.forEach { table ->
            database.writeAs(WriteOrigin.USER, database.insertSql(table.name, "new", 3), "UPDATE ${table.name} SET ${table.captured.last()} = 5", "DELETE FROM ${table.name}")
        }
        assertEquals(mapOf("create" to 8, "delete" to 24), database.outbox().filter { it.kind != "update" }.groupingBy { it.kind }.eachCount())
        assertEquals(database.liveRows(), database.replayOutbox(before))
    }

    @Test
    fun failureKeepsV15() = runTest {
        val name = createDatabase(15, v15Rows)
        withFile(name) { it.execSQL("CREATE TRIGGER sync_goals_delete AFTER DELETE ON goals BEGIN SELECT 1; END") }
        val before = masterOf(name)
        val failing = databases.open(name)
        assertFails { failing.count("tasks") }
        databases.close(failing)

        assertEquals(15L, userVersion(name))
        assertEquals(before, masterOf(name))
        withFile(name) { it.execSQL("DROP TRIGGER sync_goals_delete") }
        assertEquals(2, databases.open(name).count("goals"))
    }

    @Test
    fun newerFileRefused() = runTest {
        val name = opened(createDatabase(15, v15Rows))
        withFile(name) { it.execSQL("PRAGMA user_version = ${LATEST_SCHEMA_VERSION + 1}") }
        val before = withFile(name) { file -> entities(LATEST_SCHEMA_VERSION.toInt()).keys.associateWith { file.rows("SELECT * FROM `$it`") } }

        val newer = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> { newer.count("tasks") }
        databases.close(newer)

        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(reasons.any { "from ${LATEST_SCHEMA_VERSION + 1} to $LATEST_SCHEMA_VERSION" in it && it.contains("migration", ignoreCase = true) }, "$reasons")
        assertEquals(LATEST_SCHEMA_VERSION + 1, userVersion(name), "the stamp is untouched")
        assertEquals(before, withFile(name) { file -> entities(LATEST_SCHEMA_VERSION.toInt()).keys.associateWith { file.rows("SELECT * FROM `$it`") } })
        assertEquals(SyncSchema.triggerSql(), triggersOf(name))
    }

    @Test
    fun schemaFiles() {
        assertTrue("\"identityHash\": \"$V15_IDENTITY_HASH\"" in schemaFile(15).readText(), "15.json never changes")
        val v16 = entities(16)
        assertEquals(entities(15).keys + NEW_TABLES.keys, v16.keys)
        entities(15).forEach { (table, entity) -> assertEquals(entity.toString(), v16.getValue(table).toString(), "$table is unchanged") }
        NEW_TABLES.forEach { (table, columns) ->
            val actual = v16.getValue(table).getJSONArray("fields").objects().map { field ->
                field.getString("columnName") + " " + field.getString("affinity") +
                    (if (field.optBoolean("notNull")) "" else " NULL") +
                    (field.optString("defaultValue").takeIf { it.isNotEmpty() }?.let { " =$it" }.orEmpty())
            }
            assertEquals(columns.split(", "), actual, table)
        }
        assertEquals(NEW_TABLES.keys, BACKUP_EXCLUDED_TABLES - setOf("room_master_table", "sqlite_sequence", "android_metadata"))
    }

    private companion object {
        /** `15.json`'s identity hash as committed with V3-11. */
        const val V15_IDENTITY_HASH = "dc9108d8cb93a128e68bfe8f3a16762e"

        /** The columns `docs/DATA_MODEL.md` gives the eleven tables; NULL marks a nullable one. */
        val NEW_TABLES = mapOf(
            "sync_state" to "id INTEGER, binding_state TEXT ='none', account_id TEXT NULL, email TEXT NULL, capture_enabled INTEGER =0, " +
                "installation_id TEXT NULL, cursor INTEGER NULL, data_generation INTEGER NULL, last_tx_seq INTEGER =0, upload_id TEXT NULL, " +
                "upload_mode TEXT NULL, last_synced_at INTEGER NULL",
            "sync_row_state" to "entity TEXT, id TEXT, known_revision INTEGER NULL, generated_untouched INTEGER =0",
            "sync_outbox" to "seq INTEGER, tx_seq INTEGER, entity TEXT, entity_id TEXT, kind TEXT, origin TEXT, column_name TEXT NULL, " +
                "from_value TEXT NULL, to_value TEXT NULL, base_revision INTEGER NULL, group_id TEXT NULL, intent TEXT NULL, op_id TEXT NULL, " +
                "batch_id TEXT NULL",
            "sync_row_images" to "seq INTEGER, column_name TEXT, value TEXT NULL",
            "sync_tx_context" to "id INTEGER, origin TEXT, group_id TEXT NULL, intent TEXT NULL, tx_seq INTEGER",
            "sync_tombstones" to "entity TEXT, id TEXT, revision INTEGER, reason TEXT, replaced_by TEXT NULL, stored_at INTEGER",
            "sync_conflicts" to "id TEXT, kind TEXT, code TEXT NULL, entity TEXT, entity_id TEXT, column_name TEXT NULL, local_value TEXT NULL, " +
                "server_value TEXT NULL, snapshot TEXT NULL, group_id TEXT NULL, intent TEXT NULL, created_at INTEGER",
            "sync_stage_rows" to "entity TEXT, id TEXT, revision INTEGER, deleted INTEGER, reason TEXT NULL, replaced_by TEXT NULL, row_values TEXT NULL",
            "sync_stage_meta" to "id INTEGER, kind TEXT, data_generation INTEGER NULL, start_revision INTEGER NULL, up_to INTEGER NULL, " +
                "next_cursor INTEGER NULL, next_key TEXT NULL",
            "sync_replace_journal" to "restore_id TEXT, phase TEXT, cutoff_tx_seq INTEGER, payload_sha256 TEXT, payload_size INTEGER, " +
                "upload_sha256 TEXT, upload_size INTEGER, upload_id TEXT NULL, local_restore_id INTEGER NULL, draft_fingerprint TEXT, " +
                "collapsed_fingerprint TEXT, preferences_fingerprint TEXT, cancel_requested INTEGER =0, created_at INTEGER",
            "editor_draft_baseline" to "id INTEGER, target_task_id TEXT, field_values TEXT, items TEXT",
        )
    }
}
