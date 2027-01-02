package app.dayflow.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.lists.ListId
import app.dayflow.task.CategoryId
import app.dayflow.task.SortKeys
import app.dayflow.task.TaskId
import app.dayflow.task.searchKey
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v15 (P-78, AC-MG1, AC-DS6): [Migration14To15] replaces `position` with `sort_key` on the four ordered
 * tables. A populated version 14 file is built from the committed `14.json` (identity hash [V14_IDENTITY_HASH],
 * published on main) with ties, gaps and orphans; every other column of every row stays, every parent keeps its visible
 * order and the file ends with the schema of a fresh install. Method names stay short: Robolectric's temporary database
 * paths hit the Windows path limit.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV15Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-27T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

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

    private fun <T> withFile(name: String, block: (SQLiteConnection) -> T): T {
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        return AndroidSQLiteDriver().open(path).use(block)
    }

    /** Creates a file as Room created it from `[version].json`, runs [rows] and sets user_version to [version]. */
    private fun createDatabase(name: String, version: Int, rows: List<String>) {
        val database = schema(version)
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

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }

    private fun userVersion(name: String): Long = withFile(name) { it.rows("PRAGMA user_version").single().single()!!.toLong() }

    /** Each version 14 table's columns, without the `position` of the four ordered tables. */
    private val keptColumns: Map<String, List<String>> by lazy {
        val entities = schema(14).getJSONArray("entities")
        (0 until entities.length()).associate { i ->
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            val fields = entity.getJSONArray("fields")
            val columns = (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
            table to if (table in ORDERED_TABLES) columns - "position" else columns
        }
    }

    private fun keptSelect(table: String) =
        "SELECT ${keptColumns.getValue(table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid"

    /** Parent and id of every row of an ordered [table], by parent and then [order]. */
    private fun orderSelect(table: String, order: String): String {
        val parent = ORDERED_TABLES.getValue(table) ?: "''"
        return "SELECT $parent, id FROM $table ORDER BY 1, $order, id"
    }

    private val now = 1796000000000L
    private val garden = "77777777-0000-4000-8000-000000000001"

    private fun q(value: String?) = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

    private fun category(id: String, name: String, icon: String, color: String, position: Int) =
        "INSERT INTO categories (id, name, name_key, icon, position, created_at, updated_at, color) VALUES (${q(id)}, " +
            "${q(name)}, ${q(searchKey(name))}, ${q(icon)}, $position, $now, ${now + position}, ${q(color)})"

    private fun task(id: String, title: String, category: String, extra: String = "NULL, NULL", mode: String = "checklist") =
        "INSERT INTO tasks (id, title, title_key, category_id, notes, notes_key, week_start, created_at, updated_at, " +
            "completed_at, due_date, series_id, occurrence_date, reminder_at, reopened_at, content_mode, priority, " +
            "planned_time, goal_id) VALUES (${q(id)}, ${q(title)}, ${q(searchKey(title))}, ${q(category)}, NULL, NULL, " +
            "'2026-12-21', $now, $now, NULL, NULL, $extra, NULL, NULL, '$mode', 'high', NULL, NULL)"

    private fun subtask(id: String, task: String, title: String, position: Int, checked: Long? = null) =
        "INSERT INTO task_checklist_items (id, task_id, title, title_key, position, checked_at, checked_by_completion, " +
            "source_list_id, source_item_id, created_at, updated_at) VALUES (${q(id)}, ${q(task)}, ${q(title)}, " +
            "${q(searchKey(title))}, $position, ${checked ?: "NULL"}, ${if (checked == null) 0 else 1}, 'src', NULL, $now, ${now + 7})"

    private fun listItem(id: String, list: String, title: String, position: Int, link: String? = null) =
        "INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) VALUES " +
            "(${q(id)}, ${q(list)}, ${q(title)}, $position, NULL, ${q(link)}, $now, $now)"

    private fun template(id: String, series: String, title: String, position: Int) =
        "INSERT INTO series_checklist_items (id, series_id, title, position, source_list_id, source_item_id, created_at, " +
            "updated_at) VALUES (${q(id)}, ${q(series)}, ${q(title)}, $position, NULL, NULL, $now, $now)"

    private val v14Rows: List<String> = buildList {
        // A user's catalog, not in position order in the file, with a tie (events, fitness) and a gap.
        add(category("random", "Random", "auto_awesome", "plum", 9))
        add(category(garden, "Градина ПРОЛЕТ", "eco", "terracotta", 0))
        add(category("fitness", "Fitness", "sparkles", "ultraviolet", 3))
        add(category("events", "Events", "event", "coral", 3))
        add("INSERT INTO collapsed_categories (category_id) VALUES ('fitness')")
        add("INSERT INTO app_preferences (`key`, value) VALUES ('show_completed', 'false')")
        add(task("t-pack", "Опаковане", garden))
        add(task("t-week", "Витамини", "fitness", extra = "'s-week', '2026-12-21'"))
        // Contiguous, but inserted in another order.
        add(subtask("p3", "t-pack", "Билети", 2))
        add(subtask("p1", "t-pack", "ПАСПОРТ", 0, checked = now + 5))
        add(subtask("p2", "t-pack", "It's a charger", 1))
        // Every row tied, so ids decide; upper case sorts before lower case.
        add(subtask("b", "t-week", "Second", 0))
        add(subtask("a", "t-week", "First", 0))
        add(subtask("Z", "t-week", "Before both", 0))
        // An orphan: its task is gone. Negative and huge positions keep their order too.
        add(subtask("o2", "t-gone", "Orphan two", 2_000_000_000))
        add(subtask("o1", "t-gone", "Orphan one", -5))
        add(
            "INSERT INTO task_series (id, chain_id, title, category_id, notes, repeat_rule, anchor_date, start_date, until_date, " +
                "generated_through, created_at, updated_at, reminder_offset_days, reminder_time, content_mode, weekdays, " +
                "due_offset_days, priority, planned_time, end_count) VALUES ('s-week', 's-week', 'Витамини', 'fitness', NULL, " +
                "'weekly', '2026-12-21', '2026-12-21', NULL, '2026-12-27', $now, $now, NULL, NULL, 'checklist', NULL, NULL, " +
                "'high', NULL, NULL)",
        )
        add(template("tpl-2", "s-week", "Second", 4))
        add(template("tpl-1", "s-week", "First", 1))
        add(template("tpl-x", "s-gone", "Orphan", 0))
        add("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('l-1', 'Идеи', 'list', $now, $now)")
        for (n in 0 until 70) add(listItem("i-" + (69 - n).toString().padStart(2, '0'), "l-1", "Item $n", n, "t-pack".takeIf { n == 3 }))
        add(listItem("i-orphan", "l-gone", "Orphan", 0))
        add("INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at) VALUES ('g', 'Бягане', 'numeric', 1000, 450, 'km', $now, $now)")
        add("INSERT INTO checklist_trips (id, list_id, phase, started_at, updated_at) VALUES ('trip', 'l-1', 'preparing', $now, $now)")
        add("INSERT INTO checklist_trip_items (id, trip_id, source_item_id, title, position, skipped, bought_at) VALUES ('ti', 'trip', NULL, 'Milk', 6, 0, NULL)")
        add("INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES ('d', 4, 'Чернова', NULL, NULL)")
        add("INSERT INTO editor_draft_removed_items (item_id, stack_position, original_index, title, source_list_id, source_item_id) VALUES ('r', 0, 1, 'Махнат', NULL, NULL)")
    }

    private fun populated(): String = databases.newName().also { createDatabase(it, version = 14, rows = v14Rows) }

    /** `sqlite_master` with the quoting a table rename changes made equal. */
    private fun masterOf(name: String): Map<String, String?> = withFile(name) { connection ->
        connection.rows("SELECT type || ' ' || name, sql FROM sqlite_master WHERE name NOT LIKE 'room_%'")
            .associate { (key, sql) -> key!! to sql?.replace('"', '`') }
    }

    private suspend fun DayflowDatabase.seeds() = rawRows("SELECT id, name, name_key, icon, sort_key, color FROM categories ORDER BY sort_key, id")

    @Test
    fun v14RowsKept() = runTest {
        val name = populated()
        val before = withFile(name) { connection -> keptColumns.keys.associateWith { connection.rows(keptSelect(it)) } }
        val database = databases.open(name)

        keptColumns.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(keptSelect(table)), "every other version 14 column of $table")
        }
        assertEquals(listOf(4, 71, 8, 3), ORDERED_TABLES.keys.map { before.getValue(it).size }, "the fixture is populated")
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        assertEquals("ok", withFile(name) { it.rows("PRAGMA integrity_check").single().single() })
    }

    @Test
    fun orderKept() = runTest {
        val name = populated()
        val before = withFile(name) { file -> ORDERED_TABLES.keys.associateWith { file.rows(orderSelect(it, "position")) } }
        val database = databases.open(name)

        ORDERED_TABLES.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(orderSelect(table, "sort_key")), "the order of every parent in $table")
            val keys = database.rawRows("SELECT ${ORDERED_TABLES.getValue(table) ?: "''"}, sort_key FROM $table ORDER BY 1, 2")
            keys.groupBy({ it[0] }, { it[1]!! }).forEach { (parent, siblings) ->
                assertEquals(SortKeys.initial(siblings.size), siblings, "$table of $parent has the initial keys")
            }
        }
        assertEquals(listOf("Z", "a", "b"), before.getValue("task_checklist_items").filter { it[0] == "t-week" }.map { it[1] }, "ties by id")
        assertEquals(listOf("o1", "o2"), before.getValue("task_checklist_items").filter { it[0] == "t-gone" }.map { it[1] }, "orphans")
    }

    @Test
    fun appReadsOldOrder() = runTest {
        val database = databases.open(populated())
        val tasks = TaskRepository(database, clock)

        val catalog = CategoryRepository(database, clock).observeCategories().first()
        assertEquals(listOf(garden, "events", "fitness", "random"), catalog.map { it.id.value })
        assertEquals(listOf(0, 1, 2, 3), catalog.map { it.position })
        assertEquals(listOf("terracotta", "coral", "ultraviolet", "plum"), catalog.map { it.colorKey })
        val pack = assertNotNull(tasks.observeTaskChecklist(TaskId("t-pack")).first()).items
        assertEquals(listOf("ПАСПОРТ", "It's a charger", "Билети"), pack.map { it.title })
        assertEquals(listOf(true, false, false), pack.map { it.isChecked })
        val ideas = assertNotNull(ListRepository(database, clock).observeList(ListId("l-1")).first()).items
        assertEquals((0 until 70).map { "Item $it" }, ideas.map { it.title })
        assertEquals((0 until 70).toList(), ideas.map { it.position })
        assertEquals(TaskId("t-pack"), ideas[3].link?.taskId)

        // The series still generates its template in order.
        tasks.prepareOccurrences(date("2026-12-27"), date("2027-01-03"))
        val next = database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '2026-12-28'").single().single()!!
        assertEquals(listOf("First", "Second"), database.rawItemTitles(TaskId(next)))
    }

    @Test
    fun sameSchemaAsFresh() = runTest {
        val upgraded = populated()
        val fresh = databases.newName()
        listOf(upgraded, fresh).forEach { name -> databases.open(name).also { it.count("tasks") }.let(databases::close) }

        val expected = masterOf(fresh)
        // The text of `goals` differs: version 17 added its columns to the existing table.
        assertEquals(expected.keys, masterOf(upgraded).keys)
        assertEquals(expected - "table goals", masterOf(upgraded) - "table goals")
        assertTrue(expected.keys.none { it.endsWith("_position") || it.endsWith("_new") }, "${expected.keys}")
        assertTrue(
            expected.keys.containsAll(
                listOf(
                    "index index_categories_sort_key", "index index_list_items_list_id_sort_key",
                    "index index_task_checklist_items_task_id_sort_key", "index index_series_checklist_items_series_id_sort_key",
                    "index index_categories_name_key", "index index_list_items_linked_task_id",
                ),
            ),
        )
        ORDERED_TABLES.keys.forEach { table ->
            assertFalse("`position`" in expected.getValue("table $table")!!)
            assertTrue("`sort_key` TEXT NOT NULL" in expected.getValue("table $table")!!)
        }
    }

    @Test
    fun v1ReachesV15() = runTest {
        val old = databases.newName()
        createDatabase(
            old,
            version = 1,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at) " +
                    "VALUES ('t', 'Първа ЗАДАЧА', 'work_tasks', 'Kept', '2026-12-07', $now, $now, NULL)",
            ),
        )
        val fresh = databases.newName()
        val upgraded = databases.open(old)
        val installed = databases.open(fresh)

        assertEquals("Kept", assertNotNull(TaskRepository(upgraded, clock).getTask(TaskId("t"))).notes)
        assertEquals(installed.seeds(), upgraded.seeds(), "the seeds of a migrated and a new file are equal, keys included")
        assertEquals(SortKeys.initial(6), upgraded.seeds().map { it[4] })
        assertEquals(TestCategories.all, CategoryRepository(upgraded, clock).observeCategories().first())
        listOf(upgraded, installed).forEach(databases::close)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(old))
        val expected = masterOf(fresh)
        val actual = masterOf(old)
        assertEquals(expected.keys, actual.keys)
        ORDERED_TABLES.keys.forEach { assertEquals(expected.getValue("table $it"), actual.getValue("table $it")) }
    }

    /** A failure on the last table leaves all four at version 14, and the next open upgrades the file. */
    @Test
    fun failureKeepsV14() = runTest {
        val name = populated()
        withFile(name) { it.execSQL("CREATE TABLE series_checklist_items_new (id TEXT)") }
        val before = withFile(name) { file -> ORDERED_TABLES.keys.map { file.rows("SELECT * FROM $it ORDER BY rowid") } }

        val failing = databases.open(name)
        assertFails { failing.count("tasks") }
        databases.close(failing)

        assertEquals(14L, userVersion(name))
        assertEquals(before, withFile(name) { file -> ORDERED_TABLES.keys.map { file.rows("SELECT * FROM $it ORDER BY rowid") } })
        withFile(name) { it.execSQL("DROP TABLE series_checklist_items_new") }
        assertEquals(4, databases.open(name).count("categories"))
    }

    @Test
    fun editsAfterUpgrade() = runTest {
        val name = populated()
        val first = databases.open(name)
        CategoryRepository(first, clock).moveCategory(CategoryId("random"), 1)
        databases.close(first)

        val catalog = CategoryRepository(databases.open(name), clock).observeCategories().first()
        assertEquals(listOf(garden, "random", "events", "fitness"), catalog.map { it.id.value })
    }

    @Test
    fun newerFileRefused() = runTest {
        val name = populated()
        databases.open(name).also { it.count("tasks") }.let(databases::close)
        withFile(name) { it.execSQL("PRAGMA user_version = 18") }

        val newer = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> { newer.count("tasks") }
        databases.close(newer)

        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(
            reasons.any { it.contains("from 18 to 17") && it.contains("migration", ignoreCase = true) },
            "expected Room's missing-migration failure from 18 to 17 but got $reasons",
        )
        assertEquals(18L, userVersion(name), "the stamp is untouched")
        withFile(name) { connection ->
            assertEquals("2", connection.rows("SELECT COUNT(*) FROM tasks").single().single())
            assertEquals("71", connection.rows("SELECT COUNT(*) FROM list_items").single().single())
        }
    }

    @Test
    fun schemaFiles() {
        val v15 = schema(15)
        assertEquals(15, v15.getInt("version"))
        val entities = v15.getJSONArray("entities")
        val sql = (0 until entities.length()).associate { i ->
            entities.getJSONObject(i).let { it.getString("tableName") to it.getString("createSql") }
        }
        ORDERED_TABLES.keys.forEach { assertTrue("`sort_key` TEXT NOT NULL," in sql.getValue(it) && "position" !in sql.getValue(it), it) }
        assertTrue("`position` INTEGER NOT NULL" in sql.getValue("editor_draft_items"), "device-local tables keep integers")
        assertTrue("`position` INTEGER NOT NULL" in sql.getValue("checklist_trip_items"))

        val v14 = schemaFile(14).readText()
        assertTrue("\"identityHash\": \"$V14_IDENTITY_HASH\"" in v14, "14.json is the schema published on main")
        assertFalse("sort_key" in v14)
    }

    private companion object {
        /** `14.json`'s identity hash as published on main (post-v2 smoke fixes). */
        const val V14_IDENTITY_HASH = "bba421acb912e9d6b7da130edec6f83f"
    }
}
