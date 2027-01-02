package app.dayflow.acceptance

import android.util.Log
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.backup.RestoreIntoAccountException
import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DAYFLOW_DATABASE_NAME
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.SyncSchema
import app.dayflow.data.TaskRepository
import app.dayflow.data.buildDayflowDatabase
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.deleteCategoryAsShown
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Change capture of schema 16 on the device's own SQLite; run it on API 26, whose 3.18 is the floor the host tests cannot
 * reproduce. Every test uses its own temporary database file and deletes it: it never opens the app's.
 */
@RunWith(AndroidJUnit4::class)
class SyncCaptureDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "sync-capture-${Uuid.random()}.db".also { assertNotEquals(DAYFLOW_DATABASE_NAME, it) }
    private val database: DayflowDatabase by lazy { buildDayflowDatabase(context, name) }
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val today = LocalDate(2026, 12, 7)
    private val garden = CategoryId("events")

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(name)
    }

    private suspend fun rows(sql: String): List<List<String?>> = database.useWriterConnection { connection ->
        connection.usePrepared(sql) { statement ->
            buildList {
                while (statement.step()) add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }

    private suspend fun execute(sql: String) = database.useWriterConnection { connection -> connection.usePrepared(sql) { it.step() }; Unit }

    private suspend fun enableCapture() = execute("UPDATE sync_state SET capture_enabled = 1, binding_state = 'migrating' WHERE id = 1")

    private suspend fun untouched() = rows("SELECT id FROM sync_row_state WHERE generated_untouched = 1")

    private suspend fun triggers() =
        rows("SELECT name, sql FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'").associate { it[0]!! to it[1]!! }

    private fun draft(title: String, vararg items: String) = TaskDraft(
        title, garden, null, WeekStart.containing(today), today, RepeatSchedule(RepeatRule.DAILY),
        contentMode = TaskContentMode.CHECKLIST,
        checklist = items.map { ChecklistDraftItem(ChecklistItemId("$title-$it"), it) },
    )

    /** Real writes with capture on: create, generate, split, complete, delete, category delete; then a refused restore, a replacement and a restore. */
    private suspend fun captureEveryKindOfWrite() {
        assertEquals(SyncSchema.triggerSql(), triggers())
        enableCapture()
        assertTrue("sync context missing" in assertFails { execute("DELETE FROM categories") }.message.orEmpty())

        val tasks = TaskRepository(database, clock, OccurrenceIds(AndroidSha1Digest))
        suspend fun on(day: String) = TaskId(rows("SELECT id FROM tasks WHERE occurrence_date = '$day'").single().single()!!)
        assertIs<TaskCreated>(tasks.createTask(draft("Tea", "Cup", "Water"), today, TaskId("first")))
        tasks.prepareOccurrences(today, LocalDate(2026, 12, 20))
        val series = rows("SELECT id FROM task_series").single().single()!!
        assertEquals(OccurrenceIds(AndroidSha1Digest).occurrence(series, LocalDate(2026, 12, 20)), on("2026-12-20").value)
        assertIs<TaskUpdated>(tasks.completeTask(on("2026-12-09"), OpenSubtaskChoice.COMPLETE_ALL))
        val split = on("2026-12-10")
        val week = WeekStart.containing(today)
        val edit = draft("Coffee", "Beans").copy(weekStart = week, dueDate = LocalDate(2026, 12, 10))
        assertIs<TaskUpdated>(tasks.editTask(split, edit, ChangeScope.THIS_AND_FOLLOWING, today))
        assertIs<TaskDeleted>(tasks.deleteTask(on("2026-12-12")))
        assertTrue(untouched().isNotEmpty())
        // The user moves every generated task to another category, so none stays untouched.
        assertIs<DeleteCategoryResult.CategoryDeleted>(CategoryRepository(database, clock).deleteCategoryAsShown(garden, CategoryId("random")))

        assertEquals(emptyList(), rows("SELECT * FROM sync_tx_context"))
        assertEquals(
            setOf("complete", "category_delete", "series_create", "series_split", "task_delete"),
            rows("SELECT DISTINCT intent FROM sync_outbox WHERE group_id IS NOT NULL")
                .map { Regex("\"type\":\"(\\w+)\"").find(it.single()!!)!!.groupValues[1] }.toSet(),
        )
        assertEquals(emptyList(), rows("SELECT seq FROM sync_outbox WHERE kind != 'update' AND seq NOT IN (SELECT seq FROM sync_row_images)"))
        // The newest create of every task that still exists, changed by its later entries, is the stored title.
        assertEquals(
            rows("SELECT id, title FROM tasks ORDER BY id"),
            rows(
                "SELECT t.id, COALESCE((SELECT u.to_value FROM sync_outbox u WHERE u.entity = 'task' AND u.entity_id = t.id AND u.column_name = 'title' " +
                    "ORDER BY u.seq DESC LIMIT 1), (SELECT i.value FROM sync_outbox c JOIN sync_row_images i ON i.seq = c.seq WHERE c.entity = 'task' " +
                    "AND c.entity_id = t.id AND c.kind = 'create' AND i.column_name = 'title')) FROM tasks t ORDER BY t.id",
            ),
        )
        assertEquals(emptyList(), untouched())

        suspend fun entries() = rows("SELECT * FROM sync_outbox ORDER BY seq")
        val captured = entries()
        val store = RoomBackupStore(database)
        val snapshot = store.readSnapshot()
        // The data belongs to an account now, so a local restore is refused and changes nothing.
        assertFailsWith<RestoreIntoAccountException> { store.replaceAll(snapshot, 1) }
        assertEquals(snapshot, store.readSnapshot())
        assertEquals(captured, entries(), "a refused restore is not captured")

        PlannerWriter(database, DataEpochCounter()).replace { execute("UPDATE tasks SET title = 'Replaced'") }
        assertEquals(listOf(listOf<String?>("Replaced")), rows("SELECT DISTINCT title FROM tasks"))
        assertEquals(captured, entries(), "a replacement is not captured")

        execute("UPDATE sync_state SET capture_enabled = 0, binding_state = 'none' WHERE id = 1")
        store.replaceAll(snapshot, 1)
        assertEquals(snapshot, store.readSnapshot())
        assertEquals(captured, entries(), "a restore is not captured")
    }

    @Test
    fun aNewFileCaptures() = runBlocking {
        val version = rows("SELECT sqlite_version()").single().single()
        Log.i("SyncCapture", "SQLite $version")
        assertEquals(listOf(listOf<String?>("0", "none")), rows("SELECT capture_enabled, binding_state FROM sync_state"))
        captureEveryKindOfWrite()
    }

    /** Takes a new file back to version 15 and lets the real 15 to 16 and 16 to 17 migrations run on this SQLite. */
    @Test
    fun aVersion15FileUpgradesAndCaptures() = runBlocking {
        val added = listOf(
            "sync_state", "sync_row_state", "sync_outbox", "sync_row_images", "sync_tx_context", "sync_tombstones", "sync_conflicts",
            "sync_stage_rows", "sync_stage_meta", "sync_replace_journal", "editor_draft_baseline",
        )
        buildDayflowDatabase(context, name).apply { useWriterConnection { connection -> connection.usePrepared("SELECT 1") { it.step() } } }.close()
        AndroidSQLiteDriver().open(context.getDatabasePath(name).absolutePath).use { file ->
            SyncSchema.triggerSql().keys.forEach { file.execSQL("DROP TRIGGER $it") }
            added.forEach { file.execSQL("DROP TABLE $it") }
            // A new file has no goals yet, so the table can simply lose what version 17 added.
            file.execSQL("DROP TABLE goals")
            file.execSQL(
                "CREATE TABLE goals (id TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, target_hundredths INTEGER NOT NULL, " +
                    "current_hundredths INTEGER NOT NULL, unit TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(id))",
            )
            file.execSQL("UPDATE room_master_table SET identity_hash = 'dc9108d8cb93a128e68bfe8f3a16762e'")
            file.execSQL("PRAGMA user_version = 15")
        }
        assertEquals(6, rows("SELECT id FROM categories").size)
        assertEquals("17", rows("PRAGMA user_version").single().single())
        captureEveryKindOfWrite()
    }
}
