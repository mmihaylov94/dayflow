package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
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
 * Upgrade to schema v8, which adds `editor_draft.checklist_pending` (F001 FU2, review R1). Version 7 was published with
 * identity hash cb7f832b266f6dc6d5ce32689c7187e6, so a version 7 file is built from the committed, unchanged
 * `schemas/.../7.json` and Room's schema validation of the 7 to 8 auto-migration runs on open; the 6 to 8 path chains the
 * unchanged 6 to 7 migration. The app is now at version 9 (`TaskMigrationV9Test`), so the files these tests open end at
 * `user_version` 9 after the unchanged 8 to 9 step; `8.json` is unchanged and still checked below.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV8Test {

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

    /** The stored version 7 draft: an edit of a checklist task with two rows, More open. */
    private val v7DraftRows = listOf(
        "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
            "series_id, occurrence_date, reminder_at, reopened_at, content_mode) VALUES ('$editedTask', 'Groceries', " +
            "'random', NULL, '2026-12-07', 1795000000001, 1795000000001, NULL, NULL, NULL, NULL, NULL, NULL, 'checklist')",
        "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
            "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, reminder_at, " +
            "more_expanded, initial_category_id, initial_week_start, updated_at) VALUES (1, '$editedTask', NULL, 'detail', " +
            "'week', NULL, 'week', '2026-12-07', 'Weekly shop', 'random', '', 'checklist', '2026-12-07', '2026-12-10', " +
            "NULL, NULL, '2026-12-10T09:00', 1, 'random', '2026-12-07', 1795000000500)",
        "INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES " +
            "('${item(2)}', 0, 'Milk', NULL, NULL), ('${item(1)}', 1, 'Bread', 'list-1', 'list-1-item')",
    )

    private val v7Draft = EditorDraft(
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
    fun aVersionSevenDraftAndItsItemsSurviveAndReadAsNotPending() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 7, rows = v7DraftRows)

        val database = databases.open(name)

        val loaded = RoomEditorDraftStore(database).load()
        assertEquals(v7Draft, loaded, "every field and both items in order")
        assertFalse(assertNotNull(loaded).checklistPending)
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT checklist_pending FROM editor_draft"))
        assertEquals(
            listOf(listOf<String?>(item(2), "0", "Milk"), listOf(item(1), "1", "Bread")),
            database.rawRows("SELECT item_id, position, title FROM editor_draft_items ORDER BY position"),
        )
        assertEquals(listOf(listOf<String?>("Groceries")), database.rawRows("SELECT title FROM tasks"))
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aMigratedVersionSevenFileStoresAndReadsAPendingDraft() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 7, rows = v7DraftRows)
        val database = databases.open(name)
        val store = RoomEditorDraftStore(database)
        val pending = v7Draft.copy(items = emptyList(), checklistPending = true)

        store.save(pending)

        assertEquals(pending, store.load())
        assertEquals(listOf(listOf<String?>("1")), database.rawRows("SELECT checklist_pending FROM editor_draft"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
    }

    @Test
    fun aVersionSixFileReachesVersionEightWithEmptyDraftTablesAndThePendingColumn() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 6,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, " +
                    "due_date, series_id, occurrence_date, reminder_at, reopened_at, content_mode) VALUES ('$editedTask', " +
                    "'Groceries', 'random', NULL, '2026-12-07', 1795000000001, 1795000000001, NULL, NULL, NULL, NULL, " +
                    "NULL, NULL, 'checklist')",
            ),
        )

        val database = databases.open(name)

        assertEquals(listOf(listOf<String?>("Groceries", "checklist")), database.rawRows("SELECT title, content_mode FROM tasks"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
        assertNull(RoomEditorDraftStore(database).load())
        val column = database.rawRows(
            "SELECT type, \"notnull\", dflt_value FROM pragma_table_info('editor_draft') WHERE name = 'checklist_pending'",
        )
        assertEquals(listOf(listOf<String?>("INTEGER", "1", "0")), column)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun theCommittedSchemaFileDescribesVersionEightWithThePendingColumn() {
        val json = schemaFile(8).readText()

        assertTrue("\"version\": 8" in json)
        assertTrue("`checklist_pending` INTEGER NOT NULL DEFAULT 0" in json, "8.json creates checklist_pending")
    }

    @Test
    fun thePublishedVersionSevenSchemaIsUnchanged() {
        val json = schemaFile(7).readText()

        assertTrue("\"identityHash\": \"cb7f832b266f6dc6d5ce32689c7187e6\"" in json, "7.json keeps the published identity hash")
        assertFalse("checklist_pending" in json, "the new column is not in version 7")
    }
}
