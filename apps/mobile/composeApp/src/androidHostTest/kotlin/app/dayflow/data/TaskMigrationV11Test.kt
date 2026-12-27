package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v11 (v2 task actions): two nullable `editor_draft` columns, `convert_item_id` and `convert_task_id`,
 * that remember which subtask an unsaved "Convert to task" editor came from (D-89). Room's 10 to 11 auto-migration adds
 * them as `ALTER TABLE ... ADD COLUMN` with no data step. Version 10 was published with identity hash
 * 81b47a8197b4c109ab88a3b360c2ac44, so a version 10 file is built from the committed, unchanged `10.json` and Room
 * validates the upgraded file against `11.json` on open. The 6 to 11 and 1 to 11 paths chain the earlier migrations.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV11Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-12T09:00:00Z"))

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

    /** Each version 10 table's columns as `10.json` declares them. */
    private val v10Columns: Map<String, List<String>> by lazy {
        val entities = schema(10).getJSONArray("entities")
        (0 until entities.length()).associate { i ->
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            entity.getString("tableName") to (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
        }
    }

    private fun v10Select(table: String) =
        "SELECT ${v10Columns.getValue(table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid"

    // The populated version 10 file.

    private val created = 1795000000000L
    private val dailySeries = id(100)
    private val countedSeries = id(101)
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
        priority: String = "medium",
        plannedTime: String? = null,
    ) = "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
        "series_id, occurrence_date, reminder_at, reopened_at, content_mode, priority, planned_time) VALUES ('${id(n)}', " +
        "'$title', 'random', NULL, ${week?.let { "'$it'" } ?: "NULL"}, ${created + n}, ${created + n}, " +
        "${completed ?: "NULL"}, ${due?.let { "'$it'" } ?: "NULL"}, ${series?.let { "'$it'" } ?: "NULL"}, " +
        "${occurrence?.let { "'$it'" } ?: "NULL"}, ${reminder?.let { "'$it'" } ?: "NULL"}, NULL, '$mode', '$priority', " +
        "${plannedTime?.let { "'$it'" } ?: "NULL"})"

    private fun series(
        id: String,
        rule: String,
        start: String,
        until: String?,
        generated: String,
        endCount: Int? = null,
        reminder: Pair<Int, String>? = null,
    ) = "INSERT INTO task_series (id, chain_id, title, category_id, notes, repeat_rule, anchor_date, start_date, " +
        "until_date, generated_through, created_at, updated_at, reminder_offset_days, reminder_time, content_mode, " +
        "weekdays, due_offset_days, priority, planned_time, end_count) VALUES ('$id', '$id', 'Series', 'random', NULL, " +
        "'$rule', '$start', '$start', ${until?.let { "'$it'" } ?: "NULL"}, '$generated', $created, $created, " +
        "${reminder?.first ?: "NULL"}, ${reminder?.second?.let { "'$it'" } ?: "NULL"}, 'notes', NULL, 0, 'high', " +
        "'07:30', ${endCount ?: "NULL"})"

    private fun checklistItem(n: Int, task: Int, title: String, position: Int, checkedAt: Long?, byCompletion: Boolean) =
        "INSERT INTO task_checklist_items (id, task_id, title, position, checked_at, checked_by_completion, " +
            "source_list_id, source_item_id, created_at, updated_at) VALUES ('${item(n)}', '${id(task)}', '$title', " +
            "$position, ${checkedAt ?: "NULL"}, ${if (byCompletion) 1 else 0}, NULL, NULL, $created, $created)"

    private val v10Rows: List<String> = buildList {
        // A weekly High task with a planned time and a reminder; a completed checklist task whose completion ticked an item.
        add(task(1, "Weekly plan", "2026-12-07", "2026-12-10", reminder = "2026-12-10T08:00", priority = "high", plannedTime = "08:30"))
        add(task(2, "Packing", "2026-12-07", null, completed = created + 400, mode = "checklist"))
        add(checklistItem(1, 2, "Passport", 0, created + 100, byCompletion = false))
        add(checklistItem(2, 2, "Charger", 1, created + 400, byCompletion = true))
        add(task(3, "Backlog shop", null, null, mode = "checklist", priority = "low"))
        add(checklistItem(3, 3, "Milk", 0, null, byCompletion = false))
        // A dated Daily series with a reminder template generated through 13 Dec; 9, 12 and 13 Dec were deleted.
        add(series(dailySeries, "daily", "2026-12-07", null, "2026-12-13", reminder = 0 to "09:00"))
        add(task(10, "Vitamins", "2026-12-07", "2026-12-07", dailySeries, "2026-12-07", "2026-12-07T09:00", completed = created + 500))
        add(task(11, "Vitamins", "2026-12-07", "2026-12-08", dailySeries, "2026-12-08", "2026-12-08T09:00"))
        add(task(12, "Vitamins", "2026-12-07", "2026-12-10", dailySeries, "2026-12-10", "2026-12-10T09:00"))
        add(task(13, "Vitamins", "2026-12-07", "2026-12-11", dailySeries, "2026-12-11", "2026-12-11T09:00"))
        // A Daily series that ends after a count.
        add(series(countedSeries, "daily", "2026-12-07", "2026-12-09", "2026-12-09", endCount = 3))
        add(task(20, "Stretch", "2026-12-07", "2026-12-07", countedSeries, "2026-12-07"))
        add(task(21, "Stretch", "2026-12-07", "2026-12-08", countedSeries, "2026-12-08"))
        add(task(22, "Stretch", "2026-12-07", "2026-12-09", countedSeries, "2026-12-09"))
        // A list with an item linked to the weekly task.
        add("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('list-1', 'Ideas', 'list', $created, $created)")
        add(
            "INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) " +
                "VALUES ('list-item-1', 'list-1', 'Weekly plan', 0, NULL, '${id(1)}', $created, $created)",
        )
        // An edit draft of the 10 Dec occurrence, with v10 fields, items and a removed subtask.
        add(
            "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
                "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, " +
                "reminder_at, more_expanded, initial_category_id, initial_week_start, updated_at, checklist_pending, " +
                "priority, planned_time, repeat_end, repeat_until, repeat_count) VALUES " +
                "(1, '$editedOccurrence', NULL, 'week', NULL, NULL, 'week', '2026-12-07', 'Vitamins D', 'random', '', " +
                "'checklist', '2026-12-07', '2026-12-10', 'daily', NULL, '2026-12-10T09:00', 0, 'random', '2026-12-07', " +
                "1795000000900, 0, 'high', '07:30', 'count', '2027-01-31', 12)",
        )
        add(
            "INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES " +
                "('${item(5)}', 0, 'Take with food', NULL, NULL)",
        )
        add(
            "INSERT INTO editor_draft_removed_items (item_id, stack_position, original_index, title, source_list_id, " +
                "source_item_id) VALUES ('${item(6)}', 0, 1, 'Water', NULL, NULL)",
        )
    }

    private val v10Draft = EditorDraft(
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
        items = listOf(ChecklistDraftItem(ChecklistItemId(item(5)), "Take with food", null, null)),
        removedItems = listOf(RemovedSubtask(ChecklistDraftItem(ChecklistItemId(item(6)), "Water", null, null), 1)),
        priority = TaskPriority.HIGH,
        plannedTime = LocalTime(7, 30),
        repeatEndKind = RepeatEndKind.COUNT,
        repeatUntil = date("2027-01-31"),
        repeatCount = 12,
    )

    /** A populated version 10 file, its every version 10 row as stored, and the file opened at version 11. */
    private suspend fun upgraded(): Triple<String, Map<String, List<List<String?>>>, DayflowDatabase> {
        val name = databases.newName()
        createDatabase(name, version = 10, rows = v10Rows)
        val before = withFile(name) { connection -> v10Columns.keys.associateWith { connection.rows(v10Select(it)) } }
        return Triple(name, before, databases.open(name))
    }

    @Test
    fun everyVersionTenRowKeepsEveryFieldAndTheDraftHasNoConversion() = runTest {
        val (name, before, database) = upgraded()

        v10Columns.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(v10Select(table).withVisiblePosition(table)), "every version 10 field of $table")
        }
        assertEquals(10, before.getValue("tasks").size, "the fixture is populated")
        assertEquals(3, before.getValue("task_checklist_items").size)
        assertEquals(
            listOf(listOf<String?>(null, null)),
            database.rawRows("SELECT convert_item_id, convert_task_id FROM editor_draft"),
        )
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun upgradedTasksSeriesAndChecklistsReadAsBefore() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)

        val weekly = assertNotNull(repository.getTask(TaskId(id(1))))
        assertEquals(TaskPriority.HIGH to LocalTime(8, 30), weekly.priority to weekly.plannedTime)
        assertEquals(RepeatEnd.Never, repository.getTask(TaskId(editedOccurrence))?.occurrence?.end)
        assertEquals(RepeatEnd.AfterCount(3), repository.getTask(TaskId(id(20)))?.occurrence?.end)
        val packing = assertNotNull(repository.observeTaskChecklist(TaskId(id(2))).first())
        assertEquals(listOf(false, true), packing.items.map { it.checkedByCompletion }, "the completion flag survives")
        assertTrue(packing.items.all { it.isChecked })
    }

    @Test
    fun generationAfterTheUpgradeAddsNoDuplicateAndNeverBringsBackTheDeletedOccurrence() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)

        repository.prepareOccurrences(date("2026-12-12"), date("2026-12-16"))
        repository.prepareOccurrences(date("2026-12-12"), date("2026-12-16"))

        assertEquals(
            listOf("2026-12-07", "2026-12-08", "2026-12-10", "2026-12-11", "2026-12-14", "2026-12-15", "2026-12-16"),
            database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$dailySeries' ORDER BY occurrence_date")
                .map { it.single() },
            "9, 12 and 13 Dec stay deleted below the high-water mark",
        )
        assertEquals(
            listOf("2026-12-07", "2026-12-08", "2026-12-09"),
            database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$countedSeries' ORDER BY occurrence_date")
                .map { it.single() },
            "a counted series that has ended generates nothing",
        )
    }

    @Test
    fun theReminderCandidatesAreTheVersionTenOnes() = runTest {
        val (_, before, database) = upgraded()
        val columns = v10Columns.getValue("tasks")
        val expected = before.getValue("tasks")
            .filter { it[columns.indexOf("completed_at")] == null && it[columns.indexOf("reminder_at")] != null }
            .map { it[columns.indexOf("id")] to it[columns.indexOf("reminder_at")] }
            .sortedWith(compareBy({ it.second }, { it.first }))

        val candidates = TaskRepository(database, clock).reminderCandidates()

        assertEquals(expected, candidates.map { it.id.value to it.reminderAt?.let { at -> "${at.date}T${at.time}" } })
        assertEquals(4, candidates.size)
    }

    @Test
    fun aVersionTenDraftLoadsWithEveryFieldAndNoConversion() = runTest {
        val (_, _, database) = upgraded()

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())

        assertEquals(v10Draft, loaded, "every version 10 field, the items and the removed subtask")
        assertNull(loaded.conversion)
    }

    @Test
    fun aConversionDraftStoresItsSourceAndSurvivesReopening() = runTest {
        val (name, _, first) = upgraded()
        val conversion = v10Draft.copy(
            targetTaskId = null,
            newTaskId = TaskId(id(99)),
            contentMode = TaskContentMode.NOTES,
            repeatRule = null,
            reminderAt = null,
            repeatEndKind = null,
            repeatUntil = null,
            repeatCount = null,
            items = emptyList(),
            removedItems = emptyList(),
            conversion = ConversionSource(ChecklistItemId(item(3)), TaskId(id(3))),
        )
        RoomEditorDraftStore(first).save(conversion)
        assertEquals(
            listOf(listOf<String?>(item(3), id(3))),
            first.rawRows("SELECT convert_item_id, convert_task_id FROM editor_draft"),
        )
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(conversion, RoomEditorDraftStore(reopened).load())
    }

    @Test
    fun theNewColumnsAreNullableText() = runTest {
        val (_, _, database) = upgraded()

        val columns = database.rawRows("SELECT name, type, \"notnull\", dflt_value FROM pragma_table_info('editor_draft')")
            .filter { it[0] in listOf("convert_item_id", "convert_task_id") }
            // Room's auto-migration adds a nullable column as `DEFAULT NULL`; that is the same as no default.
            .associate { row -> row[0]!! to row.drop(1).map { value -> value.takeUnless { it == "NULL" } } }

        assertEquals(
            mapOf(
                "convert_item_id" to listOf<String?>("TEXT", "0", null),
                "convert_task_id" to listOf<String?>("TEXT", "0", null),
            ),
            columns,
        )
    }

    @Test
    fun aVersionSixFileReachesVersionEleven() = runTest {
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
        assertEquals(TaskPriority.MEDIUM, task.priority)
        assertNull(RoomEditorDraftStore(database).load())
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aVersionOneFileReachesVersionEleven() = runTest {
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
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun theCommittedVersionElevenSchemaHasTheNewColumnsAndVersionTenIsUnchanged() {
        val v11 = schemaFile(11).readText()
        assertTrue("\"version\": 11" in v11)
        assertTrue("`repeat_count` INTEGER, `convert_item_id` TEXT, `convert_task_id` TEXT, PRIMARY KEY(`id`)" in v11)

        val v10 = schemaFile(10).readText()
        assertTrue("\"identityHash\": \"81b47a8197b4c109ab88a3b360c2ac44\"" in v10, "10.json keeps the published identity hash")
        assertFalse("convert_item_id" in v10)
        assertFalse("convert_task_id" in v10)
    }
}
