package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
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
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v9, which adds the table `editor_draft_removed_items` (AC-TF59), so a removed subtask can still be
 * undone after the process was killed. Version 8 was published with identity hash 91c3c18ef7812ce81128d6f24ad0c9dc, so a
 * version 8 file is built from the committed, unchanged `schemas/.../8.json` and Room's schema validation of the 8 to 9
 * auto-migration (one `CREATE TABLE`) runs on open. The 7 to 9 and 6 to 9 paths chain the unchanged earlier migrations.
 * Nothing else may change: tasks, a stored draft and its items survive, and the new table starts empty.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV9Test {

    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private val editedTask = "00000000-0000-4000-8000-000000000001"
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

    /** Creates a file as Room created it from `[version].json`, runs [rows] and sets user_version to [version]. */
    private fun createDatabase(name: String, version: Int, rows: List<String>) {
        val database = JSONObject(schemaFile(version).readText()).getJSONObject("database")
        assertEquals(version, database.getInt("version"))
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
            rows.forEach(connection::execSQL)
            connection.execSQL("PRAGMA user_version = $version")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private val taskRow =
        "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
            "series_id, occurrence_date, reminder_at, reopened_at, content_mode) VALUES ('$editedTask', 'Groceries', " +
            "'random', NULL, '2026-12-07', 1795000000001, 1795000000001, NULL, NULL, NULL, NULL, NULL, NULL, 'checklist')"

    private val itemRows =
        "INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES " +
            "('${item(2)}', 0, 'Milk', NULL, NULL), ('${item(1)}', 1, 'Bread', 'list-1', 'list-1-item')"

    private fun draftRow(pending: Int) =
        "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
            "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, reminder_at, " +
            "more_expanded, initial_category_id, initial_week_start, updated_at, checklist_pending) VALUES (1, '$editedTask', " +
            "NULL, 'detail', 'week', NULL, 'week', '2026-12-07', 'Weekly shop', 'random', '', 'checklist', '2026-12-07', " +
            "'2026-12-10', NULL, NULL, '2026-12-10T09:00', 1, 'random', '2026-12-07', 1795000000500, $pending)"

    /** The stored version 8 draft: an edit of a checklist task with two rows, More open, its checklist known. */
    private val v8Rows = listOf(taskRow, draftRow(pending = 0), itemRows)

    private val v8Draft = EditorDraft(
        targetTaskId = TaskId(editedTask),
        newTaskId = null,
        editorReturn = EditorReturn.DETAIL,
        detailReturn = EditorReturn.WEEK,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = weekOf("2026-12-07"),
        title = "Weekly shop",
        category = TestCategories.RANDOM.id,
        notes = "",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = weekOf("2026-12-07"),
        dueDate = date("2026-12-10"),
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = LocalDateTime.parse("2026-12-10T09:00"),
        moreExpanded = true,
        initialCategory = TestCategories.RANDOM.id,
        initialWeekStart = weekOf("2026-12-07"),
        updatedAt = Instant.fromEpochMilliseconds(1795000000500),
        items = listOf(
            ChecklistDraftItem(ChecklistItemId(item(2)), "Milk", null, null),
            ChecklistDraftItem(ChecklistItemId(item(1)), "Bread", "list-1", "list-1-item"),
        ),
    )

    @Test
    fun aVersionEightDraftItsItemsAndTheTaskSurviveWithNoRemovals() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 8, rows = v8Rows)

        val database = databases.open(name)

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())
        assertEquals(v8Draft, loaded, "every field and both items in order")
        assertEquals(emptyList(), loaded.removedItems)
        assertFalse(loaded.checklistPending)
        assertEquals(
            listOf(listOf<String?>(item(2), "0", "Milk"), listOf(item(1), "1", "Bread")),
            database.rawRows("SELECT item_id, position, title FROM editor_draft_items ORDER BY position"),
        )
        assertEquals(listOf(listOf<String?>("Groceries", "checklist")), database.rawRows("SELECT title, content_mode FROM tasks"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"), "starts empty")
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aVersionEightPendingDraftStaysPending() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 8, rows = listOf(taskRow, draftRow(pending = 1)))

        val database = databases.open(name)

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())
        assertTrue(loaded.checklistPending)
        assertEquals(emptyList(), loaded.items)
        assertEquals(emptyList(), loaded.removedItems)
        assertEquals("Weekly shop", loaded.title)
    }

    @Test
    fun aMigratedVersionEightFileStoresReadsAndClearsRemovedSubtasks() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 8, rows = v8Rows)
        val database = databases.open(name)
        val store = RoomEditorDraftStore(database)
        val removals = listOf(
            RemovedSubtask(ChecklistDraftItem(ChecklistItemId(item(5)), "Eggs", null, null), 2),
            RemovedSubtask(ChecklistDraftItem(ChecklistItemId(item(4)), "Apples", "list-1", "list-1-item"), 0),
        )

        store.save(v8Draft.copy(removedItems = removals))

        assertEquals(v8Draft.copy(removedItems = removals), store.load(), "stack order and indexes survive")
        assertEquals(
            listOf(listOf<String?>(item(5), "0", "2", "Eggs", null, null), listOf(item(4), "1", "0", "Apples", "list-1", "list-1-item")),
            database.rawRows(
                "SELECT item_id, stack_position, original_index, title, source_list_id, source_item_id " +
                    "FROM editor_draft_removed_items ORDER BY stack_position",
            ),
        )
        store.clear()
        assertNull(store.load())
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
    }

    @Test
    fun theNewTableHasTheAgreedColumns() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 8, rows = v8Rows)
        val database = databases.open(name)

        val columns = database.rawRows(
            "SELECT name, type, \"notnull\", pk FROM pragma_table_info('editor_draft_removed_items')",
        ).associate { it[0]!! to it.drop(1) }

        assertEquals(
            mapOf(
                "item_id" to listOf<String?>("TEXT", "1", "1"),
                "stack_position" to listOf<String?>("INTEGER", "1", "0"),
                "original_index" to listOf<String?>("INTEGER", "1", "0"),
                "title" to listOf<String?>("TEXT", "1", "0"),
                "source_list_id" to listOf<String?>("TEXT", "0", "0"),
                "source_item_id" to listOf<String?>("TEXT", "0", "0"),
            ),
            columns,
        )
    }

    @Test
    fun aVersionSevenDraftReachesVersionNineNotPendingWithNoRemovals() = runTest {
        val name = databases.newName()
        val v7Rows = listOf(
            taskRow,
            "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
                "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, reminder_at, " +
                "more_expanded, initial_category_id, initial_week_start, updated_at) VALUES (1, '$editedTask', NULL, 'detail', " +
                "'week', NULL, 'week', '2026-12-07', 'Weekly shop', 'random', '', 'checklist', '2026-12-07', '2026-12-10', " +
                "NULL, NULL, '2026-12-10T09:00', 1, 'random', '2026-12-07', 1795000000500)",
            itemRows,
        )
        createDatabase(name, version = 7, rows = v7Rows)

        val database = databases.open(name)

        assertEquals(v8Draft, RoomEditorDraftStore(database).load())
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aVersionSixFileReachesVersionNineWithEmptyDraftTables() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 6, rows = listOf(taskRow))

        val database = databases.open(name)

        assertEquals(listOf(listOf<String?>("Groceries", "checklist")), database.rawRows("SELECT title, content_mode FROM tasks"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
        assertNull(RoomEditorDraftStore(database).load())
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun reopeningAVersionNineFileKeepsTheStoredRemovals() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 8, rows = v8Rows)
        val removals = listOf(RemovedSubtask(ChecklistDraftItem(ChecklistItemId(item(5)), "Eggs", null, null), 2))
        val first = databases.open(name)
        RoomEditorDraftStore(first).save(v8Draft.copy(removedItems = removals))
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(v8Draft.copy(removedItems = removals), RoomEditorDraftStore(reopened).load())
        databases.close(reopened)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun theCommittedSchemaFileDescribesVersionNineWithTheRemovedItemsTable() {
        val json = schemaFile(9).readText()

        assertTrue("\"version\": 9" in json)
        assertTrue("\"tableName\": \"editor_draft_removed_items\"" in json, "9.json creates the table")
        listOf("item_id", "stack_position", "original_index", "title", "source_list_id", "source_item_id").forEach {
            assertTrue("`$it`" in json, "9.json has the column $it")
        }
        assertTrue("`item_id` TEXT NOT NULL" in json)
        assertTrue("PRIMARY KEY(`item_id`)" in json, "item_id is the primary key")
    }

    @Test
    fun thePublishedVersionEightSchemaIsUnchanged() {
        val json = schemaFile(8).readText()

        assertTrue("\"identityHash\": \"91c3c18ef7812ce81128d6f24ad0c9dc\"" in json, "8.json keeps the published identity hash")
        assertFalse("editor_draft_removed_items" in json, "the new table is not in version 8")
        assertTrue("`checklist_pending` INTEGER NOT NULL DEFAULT 0" in json)
    }
}
