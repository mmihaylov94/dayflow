package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v10 (v2 scheduling): `priority` (NOT NULL DEFAULT 'medium') and `planned_time` on `tasks` and
 * `task_series`, `task_series.end_count`, and five nullable `editor_draft` columns, all added by Room's 9 to 10
 * auto-migration as `ALTER TABLE ... ADD COLUMN` with no data step (AC-V2S1-01, 02a, 26). Version 9 was published with
 * identity hash 2349f6d8d649e8f7389039ee28f276d4, so a version 9 file is built from the committed, unchanged `9.json`
 * and Room validates the upgraded file against `10.json` on open. The 6 to 10 and 1 to 10 paths chain the unchanged
 * earlier migrations.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV10Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-10T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private fun item(n: Int) = "66666666-0000-4000-8000-" + n.toString().padStart(12, '0')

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

    /** Each version 9 table's columns as `9.json` declares them. */
    private val v9Columns: Map<String, List<String>> by lazy {
        val entities = schema(9).getJSONArray("entities")
        (0 until entities.length()).associate { i ->
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            entity.getString("tableName") to (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
        }
    }

    private fun v9Select(table: String) =
        "SELECT ${v9Columns.getValue(table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid"

    // The populated version 9 file.

    private val created = 1795000000000L
    private val dailySeries = id(100)
    private val chooseSeries = id(101)
    private val onceSeries = id(102)
    private val stoppedSeries = id(103)
    private val earlierPiece = id(104)
    private val laterPiece = id(105)
    private val editedOccurrence = id(12)

    private fun task(
        n: Int,
        title: String,
        week: String?,
        due: String?,
        series: String? = null,
        occurrence: String? = null,
        reminder: String? = null,
        completed: Long? = null,
        mode: String = "notes",
        notes: String? = null,
    ) = "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
        "series_id, occurrence_date, reminder_at, reopened_at, content_mode) VALUES ('${id(n)}', '$title', 'random', " +
        "${notes?.let { "'$it'" } ?: "NULL"}, ${week?.let { "'$it'" } ?: "NULL"}, ${created + n}, ${created + n}, " +
        "${completed ?: "NULL"}, ${due?.let { "'$it'" } ?: "NULL"}, ${series?.let { "'$it'" } ?: "NULL"}, " +
        "${occurrence?.let { "'$it'" } ?: "NULL"}, ${reminder?.let { "'$it'" } ?: "NULL"}, NULL, '$mode')"

    private fun series(
        id: String,
        chain: String,
        rule: String,
        anchor: String,
        start: String,
        until: String?,
        generated: String,
        weekdays: String? = null,
        dueOffset: Int? = null,
        reminder: Pair<Int, String>? = null,
    ) = "INSERT INTO task_series (id, chain_id, title, category_id, notes, repeat_rule, anchor_date, start_date, " +
        "until_date, generated_through, created_at, updated_at, reminder_offset_days, reminder_time, content_mode, " +
        "weekdays, due_offset_days) VALUES ('$id', '$chain', 'Series', 'random', NULL, '$rule', '$anchor', '$start', " +
        "${until?.let { "'$it'" } ?: "NULL"}, '$generated', $created, $created, ${reminder?.first ?: "NULL"}, " +
        "${reminder?.second?.let { "'$it'" } ?: "NULL"}, 'notes', ${weekdays?.let { "'$it'" } ?: "NULL"}, " +
        "${dueOffset ?: "NULL"})"

    private val v9Rows: List<String> = buildList {
        // A weekly task with a planned day and a reminder; a Backlog checklist task with a planned day.
        add(task(1, "Weekly plan", week = "2026-12-07", due = "2026-12-10", reminder = "2026-12-10T08:00", notes = "Plan"))
        add(task(2, "Backlog shop", week = null, due = "2026-12-20", mode = "checklist"))
        add(
            "INSERT INTO task_checklist_items (id, task_id, title, position, checked_at, checked_by_completion, " +
                "source_list_id, source_item_id, created_at, updated_at) VALUES ('${item(1)}', '${id(2)}', 'Milk', 0, " +
                "NULL, 0, NULL, NULL, $created, $created)",
        )
        // A dated Daily series with a reminder template; 9 Dec was deleted below the high-water mark.
        add(series(dailySeries, dailySeries, "daily", "2026-12-07", "2026-12-07", null, "2026-12-13", dueOffset = 0, reminder = 0 to "09:00"))
        add(task(10, "Vitamins", "2026-12-07", "2026-12-07", dailySeries, "2026-12-07", "2026-12-07T09:00", completed = created + 500))
        add(task(11, "Vitamins", "2026-12-07", "2026-12-08", dailySeries, "2026-12-08", "2026-12-08T09:00"))
        add(task(12, "Vitamins", "2026-12-07", "2026-12-10", dailySeries, "2026-12-10", "2026-12-10T09:00"))
        add(task(13, "Vitamins", "2026-12-07", "2026-12-11", dailySeries, "2026-12-11", "2026-12-11T09:00"))
        add(task(14, "Vitamins", "2026-12-07", "2026-12-12", dailySeries, "2026-12-12", "2026-12-12T09:00"))
        add(task(15, "Vitamins", "2026-12-07", "2026-12-13", dailySeries, "2026-12-13", "2026-12-13T09:00"))
        // An undated Choose-days series (Mon/Wed).
        add(series(chooseSeries, chooseSeries, "weekdays", "2026-12-07", "2026-12-07", null, "2026-12-13", weekdays = "1,3"))
        add(task(20, "Gym", "2026-12-07", null, chooseSeries, "2026-12-07"))
        add(task(21, "Gym", "2026-12-07", null, chooseSeries, "2026-12-09"))
        // A dated Once-per-week series.
        add(series(onceSeries, onceSeries, "weekly", "2026-12-08", "2026-12-08", null, "2026-12-08", dueOffset = 0))
        add(task(30, "Bins", "2026-12-07", "2026-12-08", onceSeries, "2026-12-08"))
        // A Daily series stopped on 3 Dec.
        add(series(stoppedSeries, stoppedSeries, "daily", "2026-12-01", "2026-12-01", "2026-12-03", "2026-12-03", dueOffset = 0))
        add(task(40, "Stretch", "2026-11-30", "2026-12-01", stoppedSeries, "2026-12-01", completed = created + 600))
        add(task(41, "Stretch", "2026-11-30", "2026-12-03", stoppedSeries, "2026-12-03"))
        // A two-piece chain: Daily until 25 Nov, then Once per week from 26 Nov, with completed history in the first.
        add(series(earlierPiece, earlierPiece, "daily", "2026-11-23", "2026-11-23", "2026-11-25", "2026-11-29", dueOffset = 0))
        add(series(laterPiece, earlierPiece, "weekly", "2026-11-26", "2026-11-26", null, "2026-12-03", dueOffset = 0))
        add(task(50, "Read", "2026-11-23", "2026-11-24", earlierPiece, "2026-11-24", completed = created + 700))
        add(task(51, "Read", "2026-11-23", "2026-11-26", laterPiece, "2026-11-26"))
        add(task(52, "Read", "2026-11-30", "2026-12-03", laterPiece, "2026-12-03"))
        // A list with an item linked to the weekly task.
        add("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('list-1', 'Ideas', 'list', $created, $created)")
        add(
            "INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) " +
                "VALUES ('list-item-1', 'list-1', 'Weekly plan', 0, NULL, '${id(1)}', $created, $created)",
        )
        // An edit draft of the 10 Dec occurrence, with items and a removed subtask.
        add(
            "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
                "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, " +
                "reminder_at, more_expanded, initial_category_id, initial_week_start, updated_at, checklist_pending) VALUES " +
                "(1, '$editedOccurrence', NULL, 'week', NULL, NULL, 'week', '2026-12-07', 'Vitamins D', 'random', '', " +
                "'checklist', '2026-12-07', '2026-12-10', 'daily', NULL, '2026-12-10T09:00', 0, 'random', '2026-12-07', " +
                "1795000000900, 0)",
        )
        add(
            "INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES " +
                "('${item(3)}', 0, 'Take with food', NULL, NULL)",
        )
        add(
            "INSERT INTO editor_draft_removed_items (item_id, stack_position, original_index, title, source_list_id, " +
                "source_item_id) VALUES ('${item(4)}', 0, 1, 'Water', NULL, NULL)",
        )
    }

    private val v9Draft = EditorDraft(
        targetTaskId = TaskId(editedOccurrence),
        newTaskId = null,
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = weekOf("2026-12-07"),
        title = "Vitamins D",
        category = TestCategories.RANDOM.id,
        notes = "",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = weekOf("2026-12-07"),
        dueDate = date("2026-12-10"),
        repeatRule = RepeatRule.DAILY,
        weekdays = emptySet(),
        reminderAt = LocalDateTime.parse("2026-12-10T09:00"),
        moreExpanded = false,
        initialCategory = TestCategories.RANDOM.id,
        initialWeekStart = weekOf("2026-12-07"),
        updatedAt = Instant.fromEpochMilliseconds(1795000000900),
        items = listOf(ChecklistDraftItem(ChecklistItemId(item(3)), "Take with food", null, null)),
        removedItems = listOf(RemovedSubtask(ChecklistDraftItem(ChecklistItemId(item(4)), "Water", null, null), 1)),
    )

    /** A populated version 9 file, its every version 9 row as stored, and the file opened at version 10. */
    private suspend fun upgraded(): Triple<String, Map<String, List<List<String?>>>, DayflowDatabase> {
        val name = databases.newName()
        createDatabase(name, version = 9, rows = v9Rows)
        val before = withFile(name) { connection -> v9Columns.keys.associateWith { connection.rows(v9Select(it)) } }
        return Triple(name, before, databases.open(name))
    }

    // AC-V2S1-01

    @Test
    fun everyVersionNineRowKeepsEveryFieldAndTasksAndSeriesBecomeMediumWithNoTimeOrCount() = runTest {
        val (name, before, database) = upgraded()

        v9Columns.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(v9Select(table).withVisiblePosition(table)), "every version 9 field of $table")
        }
        assertEquals(16, before.getValue("tasks").size, "the fixture is populated")
        assertEquals(
            listOf(listOf<String?>("medium", null)),
            database.rawRows("SELECT DISTINCT priority, planned_time FROM tasks"),
        )
        assertEquals(
            listOf(listOf<String?>("medium", null, null)),
            database.rawRows("SELECT DISTINCT priority, planned_time, end_count FROM task_series"),
        )
        assertEquals(
            listOf(listOf<String?>(null, null, null, null, null)),
            database.rawRows("SELECT priority, planned_time, repeat_end, repeat_until, repeat_count FROM editor_draft"),
        )
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun upgradedTasksReadAsMediumUntimedWithTheirRepeatEnds() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)

        val all = listOf(1, 2, 12, 20, 30, 41, 50, 52).associateWith { assertNotNull(repository.getTask(TaskId(id(it)))) }

        assertTrue(all.values.all { it.priority == TaskPriority.MEDIUM && it.plannedTime == null })
        assertNull(all.getValue(1).occurrence)
        assertEquals(RepeatEnd.Never, all.getValue(12).occurrence?.end, "an open series never ends")
        assertEquals(RepeatEnd.Never, all.getValue(20).occurrence?.end)
        assertEquals(RepeatEnd.Never, all.getValue(30).occurrence?.end)
        assertEquals(RepeatEnd.OnDate(date("2026-12-03")), all.getValue(41).occurrence?.end, "a stopped series ends on its stop")
        assertEquals(date("2026-12-03"), all.getValue(41).occurrence?.endDate)
        assertEquals(RepeatEnd.Never, all.getValue(50).occurrence?.end, "an earlier piece of an open chain never ends")
        assertEquals(RepeatEnd.Never, all.getValue(52).occurrence?.end)
    }

    @Test
    fun generationAfterTheUpgradeAddsNoDuplicateAndNeverBringsBackTheDeletedOccurrence() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)

        repository.prepareOccurrences(date("2026-12-10"), date("2026-12-20"))
        repository.prepareOccurrences(date("2026-12-10"), date("2026-12-20"))

        val daily = database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$dailySeries' ORDER BY occurrence_date")
            .map { it.single() }
        assertEquals(
            listOf("2026-12-07", "2026-12-08", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13") +
                (14..20).map { "2026-12-$it" },
            daily,
            "9 Dec stays deleted",
        )
        assertEquals(
            emptyList(),
            database.rawRows(
                "SELECT series_id, occurrence_date FROM tasks WHERE series_id IS NOT NULL " +
                    "GROUP BY series_id, occurrence_date HAVING COUNT(*) > 1",
            ),
        )
        assertEquals(
            listOf(listOf<String?>("medium", "2026-12-14T09:00")),
            database.rawRows(
                "SELECT priority, reminder_at FROM tasks WHERE series_id = '$dailySeries' AND occurrence_date = '2026-12-14'",
            ),
            "generated rows are Medium and keep the reminder template",
        )
        assertEquals(
            listOf("2026-12-07", "2026-12-09", "2026-12-14", "2026-12-16"),
            database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$chooseSeries' ORDER BY occurrence_date")
                .map { it.single() },
        )
        assertEquals(
            listOf("2026-12-01", "2026-12-03"),
            database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$stoppedSeries' ORDER BY occurrence_date")
                .map { it.single() },
            "a stopped series generates nothing",
        )
    }

    @Test
    fun theReminderCandidatesAreTheVersionNineOnes() = runTest {
        val (_, before, database) = upgraded()
        val columns = v9Columns.getValue("tasks")
        val expected = before.getValue("tasks")
            .filter { it[columns.indexOf("completed_at")] == null && it[columns.indexOf("reminder_at")] != null }
            .map { it[columns.indexOf("id")] to it[columns.indexOf("reminder_at")] }
            .sortedWith(compareBy({ it.second }, { it.first }))

        val candidates = TaskRepository(database, clock).reminderCandidates()

        assertEquals(expected, candidates.map { it.id.value to it.reminderAt?.let { at -> "${at.date}T${at.time}" } })
        assertEquals(6, candidates.size)
    }

    // AC-V2S1-02a

    @Test
    fun aVersionNineDraftLoadsWithNullPriorityTimeAndEndKindAndEverythingElseIntact() = runTest {
        val (_, _, database) = upgraded()

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())

        assertEquals(v9Draft, loaded, "every version 9 field, the items and the removed subtask")
        assertNull(loaded.priority)
        assertNull(loaded.plannedTime)
        assertNull(loaded.repeatEndKind)
        assertNull(loaded.repeatUntil)
        assertNull(loaded.repeatCount)
    }

    @Test
    fun aVersionTenDraftWriteStoresItsPriorityAndEndKindAndSurvivesReopening() = runTest {
        val (name, _, first) = upgraded()
        val v10 = v9Draft.copy(
            priority = TaskPriority.HIGH,
            plannedTime = LocalTime(7, 30),
            repeatEndKind = RepeatEndKind.COUNT,
            repeatUntil = date("2027-01-31"),
            repeatCount = 12,
        )
        RoomEditorDraftStore(first).save(v10)
        assertEquals(
            listOf(listOf<String?>("high", "07:30", "count", "2027-01-31", "12")),
            first.rawRows("SELECT priority, planned_time, repeat_end, repeat_until, repeat_count FROM editor_draft"),
        )
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(v10, RoomEditorDraftStore(reopened).load())
    }

    // AC-V2S1-26

    @Test
    fun theNewColumnsHaveTheAgreedTypesAndDefaults() = runTest {
        val (_, _, database) = upgraded()

        suspend fun columns(table: String, names: List<String>) = database.rawRows(
            "SELECT name, type, \"notnull\", dflt_value FROM pragma_table_info('$table')",
        ).filter { it[0] in names }.associate { row ->
            // Room's auto-migration adds a nullable column as `DEFAULT NULL`; that is the same as no default.
            row[0]!! to row.drop(1).map { value -> value.takeUnless { it == "NULL" } }
        }

        assertEquals(
            mapOf(
                "priority" to listOf<String?>("TEXT", "1", "'medium'"),
                "planned_time" to listOf<String?>("TEXT", "0", null),
            ),
            columns("tasks", listOf("priority", "planned_time")),
        )
        assertEquals(
            mapOf(
                "priority" to listOf<String?>("TEXT", "1", "'medium'"),
                "planned_time" to listOf<String?>("TEXT", "0", null),
                "end_count" to listOf<String?>("INTEGER", "0", null),
            ),
            columns("task_series", listOf("priority", "planned_time", "end_count")),
        )
        assertEquals(
            mapOf(
                "priority" to listOf<String?>("TEXT", "0", null),
                "planned_time" to listOf<String?>("TEXT", "0", null),
                "repeat_end" to listOf<String?>("TEXT", "0", null),
                "repeat_until" to listOf<String?>("TEXT", "0", null),
                "repeat_count" to listOf<String?>("INTEGER", "0", null),
            ),
            columns("editor_draft", listOf("priority", "planned_time", "repeat_end", "repeat_until", "repeat_count")),
        )
    }

    @Test
    fun aVersionSixFileReachesVersionTenAsMediumUntimedTasks() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 6,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, " +
                    "due_date, series_id, occurrence_date, reminder_at, reopened_at, content_mode) VALUES ('${id(1)}', " +
                    "'Groceries', 'random', NULL, '2026-12-07', $created, $created, NULL, '2026-12-09', NULL, NULL, NULL, " +
                    "NULL, 'notes')",
            ),
        )

        val database = databases.open(name)

        val task = assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1))))
        assertEquals("Groceries" to date("2026-12-09"), task.title to task.dueDate)
        assertEquals(TaskPriority.MEDIUM to null, task.priority to task.plannedTime)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aVersionOneFileReachesVersionTenAsMediumUntimedTasks() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 1,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at) " +
                    "VALUES ('${id(1)}', 'First task', 'work_tasks', 'Kept', '2026-12-07', $created, $created, NULL)",
            ),
        )

        val database = databases.open(name)

        val task = assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1))))
        assertEquals(listOf("First task", "Kept"), listOf(task.title, task.notes))
        assertEquals(TaskPriority.MEDIUM to null, task.priority to task.plannedTime)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun theCommittedVersionTenSchemaHasTheNewColumnsAndVersionNineIsUnchanged() {
        val v10 = schemaFile(10).readText()
        assertTrue("\"version\": 10" in v10)
        assertTrue("`priority` TEXT NOT NULL DEFAULT 'medium', `planned_time` TEXT, PRIMARY KEY(`id`)" in v10, "tasks")
        assertTrue("`priority` TEXT NOT NULL DEFAULT 'medium', `planned_time` TEXT, `end_count` INTEGER" in v10, "task_series")
        assertTrue(
            "`priority` TEXT, `planned_time` TEXT, `repeat_end` TEXT, `repeat_until` TEXT, `repeat_count` INTEGER" in v10,
            "editor_draft",
        )

        val v9 = schemaFile(9).readText()
        assertTrue("\"identityHash\": \"2349f6d8d649e8f7389039ee28f276d4\"" in v9, "9.json keeps the published identity hash")
        assertFalse("planned_time" in v9)
        assertFalse("end_count" in v9)
    }
}
