package app.dayflow.data

import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade from a real schema-v6 database file to v7, and on to the current v8 (AC-TF35; plan revision 003 sections A to
 * C; [TaskMigrationV8Test] covers 7 to 8). The v6 file is built from the committed `schemas/.../6.json` (its create
 * statements, indexes and identity hash), so Room's schema validation of the 6 to 7 auto-migration runs on open.
 *
 * The fixture: a notes task; a completed checklist task with a user tick and a completion tick; an Inbox task; a daily
 * series with a reminder template and three rows; a weekly checklist series with a reminder template and template
 * items; a split chain (a stopped piece and an open one); a stopped daily series with completed history; a task linked
 * from a list item.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV7Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z")) // Monday 7 Dec 2026

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private val daily = "d0000000-0000-4000-8000-000000000001"
    private val weekly = "d0000000-0000-4000-8000-000000000002"
    private val splitOld = "d0000000-0000-4000-8000-000000000003"
    private val splitNew = "d0000000-0000-4000-8000-000000000004"
    private val stopped = "d0000000-0000-4000-8000-000000000005"
    private val list = "11111111-0000-4000-8000-000000000001"

    private class Table(val name: String, val columns: List<String>, val numbers: Set<String>, val rows: List<List<String?>>)

    private val tasks = Table(
        "tasks",
        listOf(
            "id", "title", "category_id", "notes", "week_start", "created_at", "updated_at", "completed_at", "due_date",
            "series_id", "occurrence_date", "reminder_at", "reopened_at", "content_mode",
        ),
        setOf("created_at", "updated_at", "completed_at", "reopened_at"),
        listOf(
            // One-off tasks: notes, a completed checklist, the Inbox and a list-linked one.
            listOf(id(1), "Call mum", "random", "Sunday", "2026-12-07", "1795000000001", "1795000000001", null, "2026-12-09", null, null, null, null, "notes"),
            listOf(id(2), "Pack", "events", null, "2026-12-07", "1795000000002", "1795000000900", "1795000000900", null, null, null, null, null, "checklist"),
            listOf(id(3), "Pay rent", "random", null, null, "1795000000003", "1795000000003", null, "2026-12-20", null, null, "2026-12-19T09:00", null, "notes"),
            listOf(id(4), "Write roadmap", "work_tasks", null, "2026-12-07", "1795000000004", "1795000000004", null, null, null, null, null, null, "notes"),
            // Daily series, reminder 08:00 on the day.
            listOf(id(10), "Take vitamins", "fitness", null, "2026-11-30", "1795000000010", "1795000000910", "1795000000910", "2026-12-06", daily, "2026-12-06", "2026-12-06T08:00", null, "notes"),
            listOf(id(11), "Take vitamins", "fitness", null, "2026-12-07", "1795000000011", "1795000000011", null, "2026-12-07", daily, "2026-12-07", "2026-12-07T08:00", null, "notes"),
            listOf(id(12), "Take vitamins", "fitness", null, "2026-12-07", "1795000000012", "1795000000012", null, "2026-12-08", daily, "2026-12-08", "2026-12-08T08:00", null, "notes"),
            // Weekly checklist series on Saturdays, reminder the day before at 18:30.
            listOf(id(20), "Water plants", "random", null, "2026-11-23", "1795000000020", "1795000000920", "1795000000920", "2026-11-28", weekly, "2026-11-28", "2026-11-27T18:30", null, "checklist"),
            listOf(id(21), "Water plants", "random", null, "2026-11-30", "1795000000021", "1795000000021", null, "2026-12-05", weekly, "2026-12-05", "2026-12-04T18:30", null, "checklist"),
            listOf(id(22), "Water plants", "random", null, "2026-12-07", "1795000000022", "1795000000022", null, "2026-12-12", weekly, "2026-12-12", "2026-12-11T18:30", null, "checklist"),
            // Split chain: Mondays until 15 Nov, then Wednesdays.
            listOf(id(30), "Team sync", "work_tasks", null, "2026-11-09", "1795000000030", "1795000000930", "1795000000930", "2026-11-09", splitOld, "2026-11-09", null, null, "notes"),
            listOf(id(31), "Team sync", "work_tasks", null, "2026-11-16", "1795000000031", "1795000000931", "1795000000931", "2026-11-18", splitNew, "2026-11-18", null, null, "notes"),
            listOf(id(32), "Team sync", "work_tasks", null, "2026-11-30", "1795000000032", "1795000000032", null, "2026-12-02", splitNew, "2026-12-02", null, null, "notes"),
            listOf(id(33), "Team sync", "work_tasks", null, "2026-12-07", "1795000000033", "1795000000033", null, "2026-12-09", splitNew, "2026-12-09", null, null, "notes"),
            // Stopped daily series: completed history only.
            listOf(id(40), "Old habit", "personal_development", null, "2026-10-26", "1795000000040", "1795000000940", "1795000000940", "2026-11-01", stopped, "2026-11-01", null, null, "notes"),
            listOf(id(41), "Old habit", "personal_development", null, "2026-11-02", "1795000000041", "1795000000941", "1795000000941", "2026-11-02", stopped, "2026-11-02", null, null, "notes"),
        ),
    )

    private val series = Table(
        "task_series",
        listOf(
            "id", "chain_id", "title", "category_id", "notes", "repeat_rule", "anchor_date", "start_date", "until_date",
            "generated_through", "created_at", "updated_at", "reminder_offset_days", "reminder_time", "content_mode",
        ),
        setOf("created_at", "updated_at", "reminder_offset_days"),
        listOf(
            listOf(daily, daily, "Take vitamins", "fitness", null, "daily", "2026-12-06", "2026-12-06", null, "2026-12-08", "1795000000100", "1795000000100", "0", "08:00", "notes"),
            listOf(weekly, weekly, "Water plants", "random", null, "weekly", "2026-11-28", "2026-11-28", null, "2026-12-12", "1795000000101", "1795000000101", "-1", "18:30", "checklist"),
            listOf(splitOld, splitOld, "Team sync", "work_tasks", null, "weekly", "2026-11-09", "2026-11-09", "2026-11-15", "2026-11-16", "1795000000102", "1795000000102", null, null, "notes"),
            listOf(splitNew, splitOld, "Team sync", "work_tasks", null, "weekly", "2026-11-18", "2026-11-16", null, "2026-12-09", "1795000000103", "1795000000103", null, null, "notes"),
            listOf(stopped, stopped, "Old habit", "personal_development", null, "daily", "2026-11-01", "2026-11-01", "2026-11-02", "2026-11-02", "1795000000104", "1795000000104", null, null, "notes"),
        ),
    )

    private fun item(n: Int) = "55555555-0000-4000-8000-" + n.toString().padStart(12, '0')

    private val taskItems = Table(
        "task_checklist_items",
        listOf("id", "task_id", "title", "position", "checked_at", "checked_by_completion", "source_list_id", "source_item_id", "created_at", "updated_at"),
        setOf("position", "checked_at", "checked_by_completion", "created_at", "updated_at"),
        listOf(
            listOf(item(1), id(2), "Passport", "0", "1795000000800", "0", null, null, "1795000000002", "1795000000800"), // user tick
            listOf(item(2), id(2), "Charger", "1", "1795000000900", "1", null, null, "1795000000002", "1795000000900"), // completion tick
            listOf(item(3), id(20), "Ficus", "0", "1795000000920", "1", null, null, "1795000000020", "1795000000920"),
            listOf(item(4), id(21), "Ficus", "0", null, "0", null, null, "1795000000021", "1795000000021"),
            listOf(item(5), id(22), "Ficus", "0", null, "0", null, null, "1795000000022", "1795000000022"),
        ),
    )

    private val seriesItems = Table(
        "series_checklist_items",
        listOf("id", "series_id", "title", "position", "source_list_id", "source_item_id", "created_at", "updated_at"),
        setOf("position", "created_at", "updated_at"),
        listOf(listOf(item(10), weekly, "Ficus", "0", null, null, "1795000000101", "1795000000101")),
    )

    private val lists = Table(
        "lists",
        listOf("id", "name", "kind", "created_at", "updated_at"),
        setOf("created_at", "updated_at"),
        listOf(listOf(list, "Dayflow features", "list", "1795000000200", "1795000000200")),
    )

    private val listItems = Table(
        "list_items",
        listOf("id", "list_id", "title", "position", "checked_at", "linked_task_id", "created_at", "updated_at"),
        setOf("position", "checked_at", "created_at", "updated_at"),
        listOf(
            listOf("22222222-0000-4000-8000-000000000001", list, "Write roadmap", "0", null, id(4), "1795000000201", "1795000000201"),
            listOf("22222222-0000-4000-8000-000000000002", list, "Plain idea", "1", null, null, "1795000000202", "1795000000202"),
        ),
    )

    private val tables = listOf(tasks, series, taskItems, seriesItems, lists, listItems)

    private fun literal(value: String?, numeric: Boolean): String = when {
        value == null -> "NULL"
        numeric -> value
        else -> "'" + value.replace("'", "''") + "'"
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

    /** Creates the v6 file as Room created it from `6.json`, with the fixture rows and user_version 6. */
    private fun createV6Database(name: String) {
        val database = JSONObject(schemaFile(6).readText()).getJSONObject("database")
        assertEquals(6, database.getInt("version"))
        databases.track(name)
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        AndroidSQLiteDriver().open(path).use { connection ->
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
            tables.forEach { table ->
                table.rows.forEach { row ->
                    connection.execSQL(
                        "INSERT INTO ${table.name} (${table.columns.joinToString()}) VALUES (" +
                            table.columns.indices.joinToString { literal(row[it], table.columns[it] in table.numbers) } + ")",
                    )
                }
            }
            connection.execSQL("PRAGMA user_version = 6")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private suspend fun upgraded(): Pair<String, DayflowDatabase> {
        val name = databases.newName()
        createV6Database(name)
        return name to databases.open(name)
    }

    @Test
    fun keepsEveryRowAndColumnOfTheSixTablesAndReachesVersionEight() = runTest {
        val (name, database) = upgraded()

        tables.forEach { table ->
            assertEquals(
                table.rows.sortedBy { it[0] },
                database.rawRows("SELECT ${table.columns.joinToString()} FROM ${table.name} ORDER BY id".withVisiblePosition(table.name)),
                "every ${table.name} row, every v6 column",
            )
        }
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun everySeriesGetsOffsetZeroAndNoWeekdaysAndTheDraftTablesAreEmpty() = runTest {
        val (_, database) = upgraded()

        assertEquals(
            series.rows.map { listOf(it[0], null, "0") }.sortedBy { it[0] },
            database.rawRows("SELECT id, weekdays, due_offset_days FROM task_series ORDER BY id"),
        )
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
        assertEquals(null, RoomEditorDraftStore(database).load())
    }

    @Test
    fun migratedTasksReadBackWithTheirSchedulesUnchanged() = runTest {
        val (_, database) = upgraded()
        val repository = TaskRepository(database, clock)

        val dailyRow = checkNotNull(repository.getTask(TaskId(id(11))))
        assertEquals(RepeatRule.DAILY, dailyRow.occurrence?.rule)
        assertEquals(emptySet(), dailyRow.occurrence?.weekdays)
        val weeklyRow = checkNotNull(repository.getTask(TaskId(id(22))))
        assertEquals(RepeatRule.WEEKLY, weeklyRow.occurrence?.rule)
        assertEquals(TaskContentMode.CHECKLIST, weeklyRow.contentMode)
        val pack = checkNotNull(repository.getTask(TaskId(id(2))))
        assertTrue(pack.isCompleted)
    }

    @Test
    fun generationAfterTheMigrationMatchesTheVersionSixRules() = runTest {
        val (_, database) = upgraded()
        val repository = TaskRepository(database, clock)

        repository.prepareOccurrences(today = date("2026-12-07"), through = date("2026-12-20"))

        // v6 rules: daily every day after its high-water mark (8 Dec), due that day, reminder 08:00 that day; weekly
        // Saturdays after 12 Dec, reminder the day before at 18:30, with a fresh checklist copy; the open split piece on
        // Wednesdays after 9 Dec; nothing for the stopped pieces.
        val generated = database.rawRows(
            "SELECT series_id, occurrence_date, due_date, reminder_at, content_mode FROM tasks WHERE id NOT IN (" +
                tasks.rows.joinToString { "'${it[0]}'" } + ") ORDER BY series_id, occurrence_date",
        )
        val expected = (9..20).map { day ->
            val date = "2026-12-" + day.toString().padStart(2, '0')
            listOf(daily, date, date, "${date}T08:00", "notes")
        } + listOf(
            listOf(weekly, "2026-12-19", "2026-12-19", "2026-12-18T18:30", "checklist"),
            listOf(splitNew, "2026-12-16", "2026-12-16", null, "notes"),
        )
        assertEquals(expected.sortedWith(compareBy({ it[0] }, { it[1] })), generated)
        val weeklyNew = database.rawRows("SELECT id FROM tasks WHERE series_id = '$weekly' AND occurrence_date = '2026-12-19'").single()[0]
        assertEquals(
            listOf(listOf<String?>("Ficus", "0", null, "0")),
            database.rawRows("SELECT title, ${positionSql("task_checklist_items")}, checked_at, checked_by_completion FROM task_checklist_items WHERE task_id = '$weeklyNew'"),
        )
        assertEquals(
            listOf(listOf<String?>(daily, "2026-12-20"), listOf(weekly, "2026-12-20"), listOf(splitNew, "2026-12-20")),
            database.rawRows(
                "SELECT id, generated_through FROM task_series WHERE id IN ('$daily', '$weekly', '$splitNew') " +
                    "ORDER BY CASE id WHEN '$daily' THEN 0 WHEN '$weekly' THEN 1 ELSE 2 END",
            ),
        )
    }

    @Test
    fun theCommittedSchemaFileDescribesVersionSevenWithTheNewColumnsAndTables() {
        val json = schemaFile(7).readText()

        assertTrue("\"version\": 7" in json)
        listOf("weekdays", "due_offset_days", "editor_draft", "editor_draft_items", "new_task_id", "detail_return", "more_expanded")
            .forEach { assertTrue("`$it`" in json || "\"$it\"" in json, "7.json mentions $it") }
    }
}
