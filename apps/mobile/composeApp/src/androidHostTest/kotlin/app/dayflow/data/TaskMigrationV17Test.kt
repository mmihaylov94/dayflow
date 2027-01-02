package app.dayflow.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalSaved
import app.dayflow.goals.GoalStatus
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.push.BatchLimits
import app.dayflow.sync.push.FreezeOutcome
import app.dayflow.sync.push.RoomBatchBuilder
import app.dayflow.testing.TestClock
import java.io.File
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v17 (3.1.0 outcome goals): five columns on `goals` and the six goal triggers made again. No row, queued
 * change or row image changes. What 3.0.0 queued, also in a frozen batch, is sent with the very bytes 3.0.0 would have sent:
 * `capture/goals-3.0.0.sql` and `capture/goals-3.0.0-requests.txt` were written by that version. Method names stay short:
 * Robolectric's temporary database paths hit the Windows path limit.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV17Test {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2027-01-04T08:15:00.123Z"))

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

    private fun columns(version: Int, table: String): List<String> =
        entities(version).getValue(table).getJSONArray("fields").objects().map { it.getString("columnName") }

    private fun <T> withFile(name: String, block: (SQLiteConnection) -> T): T {
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        return AndroidSQLiteDriver().open(path).use(block)
    }

    /** Creates a file as version [version] of the app left it, its triggers included, with [rows]. */
    private fun createDatabase(version: Int, rows: List<String> = emptyList()): String = databases.newName().also { name ->
        databases.track(name)
        withFile(name) { connection ->
            entities(version).forEach { (table, entity) ->
                val statements = listOf(entity.getString("createSql")) +
                    entity.optJSONArray("indices")?.objects().orEmpty().map { it.getString("createSql") }
                statements.forEach { connection.execSQL(it.replace("\${TABLE_NAME}", table)) }
            }
            val setup = schema(version).getJSONArray("setupQueries")
            for (i in 0 until setup.length()) connection.execSQL(setup.getString(i))
            if (version == 16) SyncSchema.install(connection, SyncSchema16.tables)
            rows.forEach(connection::execSQL)
            connection.execSQL("PRAGMA user_version = $version")
        }
    }

    /** Two rows in every table of [version] but `sync_state`: every column set, and every nullable column NULL. */
    private fun rowsOf(version: Int): List<String> = (entities(version) - "sync_state").flatMap { (table, entity) ->
        val fields = entity.getJSONArray("fields").objects()
        val key = entity.getJSONObject("primaryKey").getJSONArray("columnNames").let { names -> (0 until names.length()).map(names::getString) }
        (1..2).map { variant ->
            "INSERT INTO $table (${fields.joinToString { "`${it.getString("columnName")}`" }}) VALUES (" + fields.joinToString { field ->
                val column = field.getString("columnName")
                when {
                    variant == 2 && !field.optBoolean("notNull") && column !in key -> "NULL"
                    field.getString("affinity") == "INTEGER" -> "$variant"
                    column == "repeat_rule" -> "'daily'"
                    column.endsWith("_date") || column in setOf("week_start", "generated_through") -> "'2026-12-0$variant'"
                    else -> "'$column $variant'"
                }
            } + ")"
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

    private fun triggersOf(name: String): Map<String, String> = withFile(name) { connection ->
        connection.rows("SELECT name, sql FROM sqlite_master WHERE type = 'trigger' AND name NOT LIKE 'room_%'").associate { (key, sql) -> key!! to sql!! }
    }

    private suspend fun opened(name: String): String = name.also { databases.open(it).also { file -> file.count("tasks") }.let(databases::close) }

    /** Every row of every table of [version], by the columns it had. */
    private fun contentOf(name: String, version: Int): Map<String, List<List<String?>>> = withFile(name) { file ->
        entities(version).keys.associateWith { table ->
            file.rows("SELECT rowid, ${columns(version, table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid")
        }
    }

    @Test
    fun v16RowsKept() = runTest {
        val name = createDatabase(16, rowsOf(16))
        val before = contentOf(name, 16)
        opened(name)

        assertEquals(before, contentOf(name, 16))
        assertTrue((before - "sync_state").values.all { it.size == 2 }, "every table is populated")
        assertEquals(List(2) { listOf("active", null, null, null, null) }, withFile(name) { it.rows("SELECT ${ADDED.joinToString()} FROM goals") })
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        assertEquals("ok", withFile(name) { it.rows("PRAGMA integrity_check").single().single() })
    }

    /** The 15 to 16 step must never follow a later definition: the columns it would name do not exist yet. */
    @Test
    fun v16TriggersFrozen() {
        val triggers = SyncSchema.triggerSql(SyncSchema16.tables)
        assertEquals(48, triggers.size)
        val hash = MessageDigest.getInstance("SHA-256").digest(triggers.entries.joinToString("\n\n") { it.value }.encodeToByteArray())
        assertEquals(V16_TRIGGERS_SHA256, hash.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun sameTriggers() = runTest {
        val before = createDatabase(16, rowsOf(16))
        assertEquals(SyncSchema.triggerSql(SyncSchema16.tables), triggersOf(before))

        listOf(before, createDatabase(15, rowsOf(15)), databases.newName()).forEach { assertEquals(SyncSchema.triggerSql(), triggersOf(opened(it))) }
        val changed = SyncSchema.triggerSql().filter { (trigger, sql) -> SyncSchema.triggerSql(SyncSchema16.tables)[trigger] != sql }.keys
        assertEquals(setOf("sync_goals_insert", "sync_goals_update", "sync_goals_delete"), changed)
    }

    @Test
    fun v15RowsKept() = runTest {
        val name = createDatabase(15, rowsOf(15))
        val before = contentOf(name, 15)
        opened(name)
        assertEquals(before, contentOf(name, 15))
        assertEquals(List(2) { listOf("active", null, null, null, null) }, withFile(name) { it.rows("SELECT ${ADDED.joinToString()} FROM goals") })
    }

    @Test
    fun newColumnsCaptured() = runTest {
        val database = databases.open(createDatabase(16))
        database.enableCapture()
        val goals = GoalRepository(database, clock)
        val id = GoalId("10000000-0000-4000-8000-000000000001")
        val draft = GoalDraft("Find a job", GoalKind.OUTCOME, description = "Line 1\nLine 2", startDate = LocalDate(2027, 1, 4))
        assertIs<GoalSaved>(goals.createGoal(draft, id))
        val create = database.outbox().single()
        assertEquals(
            mapOf(
                "kind" to "outcome", "target_hundredths" to "0", "unit" to null, "current_hundredths" to "0", "name" to "Find a job", "status" to "active",
                "description" to "Line 1\nLine 2", "plan" to null, "start_date" to "2027-01-04", "target_date" to null,
                "created_at" to clock.now().toEpochMilliseconds().toString(),
            ),
            database.image(create.seq),
        )

        goals.setGoalStatus(id, GoalStatus.PAUSED)
        goals.editGoal(id, draft.copy(status = GoalStatus.PAUSED, targetDate = LocalDate(2027, 3, 1)))
        assertEquals(
            listOf("status: active to paused", "start_date: 2027-01-04 to 2027-01-04", "target_date: null to 2027-03-01"),
            database.outbox(create.seq).map { "${it.column}: ${it.from} to ${it.to}" },
            "the two dates are one value",
        )
        val before = database.liveRows()
        assertTrue(before.getValue("goal").getValue(id.value).keys.containsAll(ADDED))
    }

    /** What 3.0.0 captured and froze on schema 16 stays as stored and is rebuilt byte for byte. */
    @Test
    fun golden() = runTest {
        val name = createDatabase(16, resource("goals-3.0.0.sql") + BOUND)
        val before = contentOf(name, 16)
        val database = databases.open(name)
        val (frozen, next) = resource("goals-3.0.0-requests.txt")
        val builder = builder(database)

        assertEquals(frozen, assertNotNull(builder.frozen()).request.body)
        assertEquals(frozen, assertIs<FreezeOutcome.Frozen>(builder.freezeNext(BatchLimits())).batch.request.body)
        databases.close(database)
        // Asking for a batch is a write transaction, and `sync_state` numbers those.
        assertEquals(before - "sync_state", contentOf(name, 16) - "sync_state", "nothing was rewritten")

        // The first batch was answered; the rest is frozen by this version for the first time.
        val later = databases.open(name)
        later.exec("DELETE FROM sync_row_images WHERE seq <= 10")
        later.exec("DELETE FROM sync_outbox WHERE seq <= 10")
        assertEquals(next, assertIs<FreezeOutcome.Frozen>(builder(later).freezeNext(BatchLimits())).batch.request.body)
        assertEquals(next, assertNotNull(builder(later).frozen()).request.body)
    }

    private fun builder(database: DayflowDatabase) =
        RoomBatchBuilder(database, PlannerWriter(database, DataEpochCounter()), RoomConflictStore(database), clock) { "40000000-0000-4000-8000-000000000002" }

    private fun resource(name: String): List<String> =
        assertNotNull(javaClass.classLoader?.getResource("capture/$name"), "$name is committed").readText().replace("\r\n", "\n").lines().filter { it.isNotEmpty() }

    /** A goal created by 3.0.0 and edited after the upgrade is one create that carries just what is known of the new columns. */
    @Test
    fun editAfterUpgrade() = runTest {
        val database = databases.open(createDatabase(16, resource("goals-3.0.0.sql") + BOUND + "DELETE FROM sync_row_images WHERE seq <= 10" + "DELETE FROM sync_outbox WHERE seq <= 10"))
        val goals = GoalRepository(database, clock)
        val created = database.rawRows("SELECT entity_id FROM sync_outbox WHERE kind = 'create'").single().single()!!
        assertIs<GoalSaved>(goals.editGoal(GoalId(created), GoalDraft("Renamed", GoalKind.LINKED_TASKS, "7")))
        val body = assertIs<FreezeOutcome.Frozen>(builder(database).freezeNext(BatchLimits())).batch.request.body
        val create = JSONObject(body).getJSONArray("changes").objects().single { it.optString("id") == created }
        assertEquals("Renamed", create.getJSONObject("values").getString("name"))
        assertTrue(ADDED.none(create.getJSONObject("values")::has), "$create")
        assertEquals(GoalStatus.ACTIVE, goals.observeGoals().first().first { it.goal.id.value == created }.goal.status)
    }

    @Test
    fun failureKeepsV16() = runTest {
        val name = createDatabase(16, rowsOf(16) + "ALTER TABLE goals ADD COLUMN target_date TEXT")
        val failing = databases.open(name)
        assertFails { failing.count("tasks") }
        databases.close(failing)

        assertEquals(16L, userVersion(name))
        assertEquals(columns(16, "goals") + "target_date", withFile(name) { file -> file.rows("PRAGMA table_info(goals)").map { it[1] } })
        assertEquals(SyncSchema.triggerSql(SyncSchema16.tables), triggersOf(name))
    }

    @Test
    fun schemaFiles() {
        assertTrue("\"identityHash\": \"$V16_IDENTITY_HASH\"" in schemaFile(16).readText(), "16.json never changes")
        assertEquals(entities(16).keys, entities(17).keys)
        (entities(16) - "goals").forEach { (table, entity) -> assertEquals(entity.toString(), entities(17).getValue(table).toString(), "$table is unchanged") }
        assertEquals(columns(16, "goals") + ADDED, columns(17, "goals"))
    }

    private companion object {
        val ADDED = listOf("status", "description", "plan", "start_date", "target_date")

        /** `16.json`'s identity hash as shipped with 3.0.0. */
        const val V16_IDENTITY_HASH = "75030cbe22559d46f0ef47bd631a0cc0"

        /** The 48 triggers of 3.0.0, hashed before version 17 existed. */
        const val V16_TRIGGERS_SHA256 = "7c1266a4223e724245472c84589d6c9765012383573581d671e9ddeeb163f9ee"

        /** The device as it was when 3.0.0 wrote the golden rows. */
        const val BOUND = "UPDATE sync_state SET binding_state = 'bound', account_id = '20000000-0000-4000-8000-000000000001', cursor = 7, " +
            "data_generation = 1, installation_id = '30000000-0000-4000-8000-000000000001', capture_enabled = 1, last_tx_seq = 9 WHERE id = 1"
    }
}
