package app.dayflow.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.TaskId
import app.dayflow.task.paint
import app.dayflow.task.searchKey
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v14 (post-v2 smoke fixes, AC3.5): `categories.color` TEXT NOT NULL DEFAULT 'plum'. Room's generated
 * 13 to 14 auto-migration (no spec) adds the column with `ALTER TABLE ... ADD COLUMN`, so every version 13 column of
 * every row stays (icon keys included, an unknown one too) and every category reads as Plum. A populated version 13 file
 * is built from the committed `13.json` (identity hash [V13_IDENTITY_HASH], published on main) and Room validates the
 * upgraded file against `14.json` on open. The 11 and fresh-install paths seed Plum. Method names stay short:
 * Robolectric's temporary database paths hit the Windows path limit.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV14Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-15T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private fun schemaFile(version: Int): File {
        val relative = "schemas/app.dayflow.data.DayflowDatabase/$version.json"
        return assertNotNull(
            generateSequence(File("").absoluteFile) { it.parentFile }
                .flatMap { dir -> sequenceOf(File(dir, relative), File(dir, "composeApp/$relative")) }
                .firstOrNull { it.isFile },
            "$relative must be committed",
        )
    }

    private fun schema(version: Int): JSONObject = JSONObject(schemaFile(version).readText()).getJSONObject("database")

    /** Creates a file as Room created it from `[version].json`, runs [rows] and sets user_version to [version]. */
    private fun createDatabase(name: String, version: Int, rows: List<String>) {
        val database = schema(version)
        assertEquals(version, database.getInt("version"))
        databases.track(name)
        withFile(name) { connection ->
            val entities = database.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                connection.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    connection.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = database.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) connection.execSQL(setup.getString(i))
            rows.forEach(connection::execSQL)
            connection.execSQL("PRAGMA user_version = $version")
        }
    }

    private fun <T> withFile(name: String, block: (SQLiteConnection) -> T): T {
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        return AndroidSQLiteDriver().open(path).use(block)
    }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }

    private fun userVersion(name: String): Long = withFile(name) { it.rows("PRAGMA user_version").single().single()!!.toLong() }

    /** Each version 13 table's columns as `13.json` declares them. */
    private val v13Columns: Map<String, List<String>> by lazy {
        val entities = schema(13).getJSONArray("entities")
        (0 until entities.length()).associate { i ->
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            entity.getString("tableName") to (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
        }
    }

    private fun v13Select(table: String) =
        "SELECT ${v13Columns.getValue(table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid"

    private val created = 1796000000000L
    private val garden = "77777777-0000-4000-8000-000000000001"

    private fun q(value: String?) = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

    private fun category(id: String, name: String, icon: String, position: Int) =
        "INSERT INTO categories (id, name, name_key, icon, position, created_at, updated_at) VALUES (${q(id)}, ${q(name)}, " +
            "${q(searchKey(name))}, ${q(icon)}, $position, $created, ${created + position})"

    private val v13Rows: List<String> = buildList {
        // A catalog as a user left it: a renamed default, a custom Cyrillic category and an unknown icon key.
        add(category("random", "Random", "auto_awesome", 0))
        add(category("work_tasks", "Работа", "work", 1))
        add(category(garden, "Градина ПРОЛЕТ", "label", 2))
        add(category("fitness", "Fitness", "sparkles", 3))
        add("INSERT INTO collapsed_categories (category_id) VALUES ('fitness')")
        add("INSERT INTO app_preferences (`key`, value) VALUES ('show_completed', 'false')")
        add("INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at) VALUES ('goal-1', 'Бягане', 'numeric', 1000, 450, 'km', $created, $created)")
        add(
            "INSERT INTO tasks (id, title, title_key, category_id, notes, notes_key, week_start, created_at, updated_at, " +
                "completed_at, due_date, series_id, occurrence_date, reminder_at, reopened_at, content_mode, priority, " +
                "planned_time, goal_id) VALUES ('${id(1)}', 'Засади ДОМАТИ', ${q(searchKey("Засади ДОМАТИ"))}, '$garden', NULL, " +
                "NULL, '2026-12-14', $created, $created, NULL, '2026-12-16', NULL, NULL, '2026-12-16T09:00', NULL, 'notes', " +
                "'high', '08:30', 'goal-1')",
        )
    }

    private suspend fun upgraded(): Triple<String, Map<String, List<List<String?>>>, DayflowDatabase> {
        val name = databases.newName()
        createDatabase(name, version = 13, rows = v13Rows)
        val before = withFile(name) { connection -> v13Columns.keys.associateWith { connection.rows(v13Select(it)) } }
        return Triple(name, before, databases.open(name))
    }

    @Test
    fun v13RowsKept() = runTest {
        val (name, before, database) = upgraded()

        v13Columns.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(v13Select(table).withVisiblePosition(table)), "every version 13 column of $table")
        }
        assertEquals(4, before.getValue("categories").size, "the fixture is populated")
        assertEquals(1, before.getValue("tasks").size)
        assertEquals(1, before.getValue("goals").size)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun legacyCategoriesArePlum() = runTest {
        val (_, _, database) = upgraded()

        assertEquals(List(4) { listOf<String?>("plum") }, database.rawRows("SELECT color FROM categories"))
        assertEquals(
            listOf(listOf<String?>("TEXT", "1", "'plum'")),
            database.rawRows("SELECT type, \"notnull\", dflt_value FROM pragma_table_info('categories') WHERE name = 'color'"),
        )
        val catalog = CategoryRepository(database, clock).observeCategories().first()
        assertEquals(listOf("random", "work_tasks", garden, "fitness"), catalog.map { it.id.value }, "not reseeded, order kept")
        assertTrue(catalog.all { it.paint == CategoryColor.PLUM.paint && it.colorKey == "plum" })
        assertEquals(CategoryIcon.DEFAULT, catalog.single { it.id.value == "fitness" }.icon, "an unknown icon key still reads as Label")
        assertEquals(
            listOf(listOf<String?>("sparkles")),
            database.rawRows("SELECT icon FROM categories WHERE id = 'fitness'"),
            "and is kept as stored",
        )
        assertEquals(setOf(CategoryId("fitness")), RoomPlannerPreferences(database).observeCollapsedCategories().first())
        assertEquals(CategoryId(garden), assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1)))).categoryId)
    }

    @Test
    fun editAfterUpgrade() = runTest {
        val (name, _, first) = upgraded()
        val saved = CategoryRepository(first, clock).updateCategory(CategoryId(garden), "Градина", CategoryIcon.ECO, CategoryColor.GREEN.paint)
        assertIs<app.dayflow.task.CategoryWriteResult.Saved>(saved)
        databases.close(first)

        val reopened = databases.open(name)
        val garden = assertNotNull(CategoryRepository(reopened, clock).getCategory(CategoryId(garden)))
        assertEquals(Triple("Градина", CategoryIcon.ECO, CategoryColor.GREEN.paint), Triple(garden.name, garden.icon, garden.paint))
        assertEquals(2, garden.position)
    }

    @Test
    fun v11SeedsPlum() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 11, rows = emptyList())

        val database = databases.open(name)

        assertEquals(
            List(6) { listOf<String?>("plum") },
            database.rawRows("SELECT color FROM categories ORDER BY sort_key"),
            "the 11 to 12 step seeds without the column; the 13 to 14 default gives Plum",
        )
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun freshV14SeedsPlum() = runTest {
        val name = databases.newName()
        val database = databases.open(name)

        val catalog = CategoryRepository(database, clock).observeCategories().first()
        assertEquals(6, catalog.size)
        assertTrue(catalog.all { it.colorKey == "plum" })
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun schemaFiles() {
        val v14 = schemaFile(14).readText()
        assertTrue("\"version\": 14" in v14)
        assertTrue("`color` TEXT NOT NULL DEFAULT 'plum'" in v14, "the column and its default")
        assertTrue("\"defaultValue\": \"'plum'\"" in v14)

        val v13 = schemaFile(13).readText()
        assertTrue("\"identityHash\": \"$V13_IDENTITY_HASH\"" in v13, "13.json is the schema published on main")
        assertFalse("`color`" in v13)
    }

    private companion object {
        /** `13.json`'s identity hash as published on main (5ccafca, V2 section 4). */
        const val V13_IDENTITY_HASH = "f2646a5c9272da8e0189e5a36b96ebcc"
    }
}
