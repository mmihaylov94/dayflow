package app.dayflow.data

import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade from a real schema-v3 database file to v4 (follow-up F001, F1-1): the only change is the nullable
 * `tasks.reopened_at` column. The v3 file is built with raw SQL copied from the exported `schemas/.../3.json`, so Room's
 * schema validation on open must pass, no row, ID, series or template field may change, and every existing row starts
 * with `reopened_at` NULL (a reopen before the upgrade is not recorded, which only keeps the earlier late-delivery
 * behaviour for it). The v2 to v4 path is covered by [TaskMigrationV3Test] and v1 to v4 by [TaskMigrationTest], which
 * both upgrade to the current version.
 *
 * The fixture: a weekly series with a reminder template and three rows (one completed, two with reminders), an Inbox
 * task with a reminder, a completed one-off, and a one-off edited after its reminder time.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV4Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private val taskColumns = listOf(
        "id", "title", "category_id", "notes", "week_start", "created_at", "updated_at", "completed_at", "due_date",
        "series_id", "occurrence_date", "reminder_at",
    )
    private val taskNumbers = setOf("created_at", "updated_at", "completed_at")
    private val seriesColumns = listOf(
        "id", "chain_id", "title", "category_id", "notes", "repeat_rule", "anchor_date", "start_date", "until_date",
        "generated_through", "created_at", "updated_at", "reminder_offset_days", "reminder_time",
    )
    private val seriesNumbers = setOf("created_at", "updated_at", "reminder_offset_days")

    private val series = "a0000000-0000-4000-8000-00000000000a"

    private val seriesRows: List<List<String?>> = listOf(
        listOf(series, series, "Water plants", "random", "Ficus", "weekly", "2026-11-27", "2026-11-27", null, "2026-12-11", "1795000000000", "1795000000000", "-1", "18:30"),
    )

    private fun id(n: Int) = TaskId("00000000-0000-4000-8000-" + n.toString().padStart(12, '0'))

    private val taskRows: List<List<String?>> = listOf(
        listOf(id(1).value, "Water plants", "random", "Ficus", weekOf("2026-11-27").toString(), "1795000000001", "1795300000000", "1795300000000", "2026-11-27", series, "2026-11-27", "2026-11-26T18:30"),
        listOf(id(2).value, "Water plants", "random", "Ficus", weekOf("2026-12-04").toString(), "1795000000002", "1795000001002", null, "2026-12-04", series, "2026-12-04", "2026-12-03T18:30"),
        listOf(id(3).value, "Water plants", "random", "Ficus", weekOf("2026-12-11").toString(), "1795000000003", "1795000001003", null, "2026-12-11", series, "2026-12-11", "2026-12-10T18:30"),
        listOf(id(4).value, "Call the bank", "random", "Ask about it's fees", null, "1795100000000", "1795100001000", null, null, null, null, "2026-12-08T09:00"),
        listOf(id(5).value, "Stretch", "fitness", null, weekOf("2026-11-30").toString(), "1795200000000", "1795900000000", "1795900000000", null, null, null, null),
        listOf(id(6).value, "Book dentist", "personal_development", "Bring\nthe card", weekOf("2026-12-07").toString(), "1795300000000", "1796000000000", null, "2026-12-10", null, null, "2026-12-05T08:00"),
    )

    private fun literal(value: String?, numeric: Boolean): String = when {
        value == null -> "NULL"
        numeric -> value
        else -> "'" + value.replace("'", "''") + "'"
    }

    private fun insert(table: String, columns: List<String>, numbers: Set<String>, row: List<String?>): String =
        "INSERT INTO $table (${columns.joinToString()}) VALUES (" +
            columns.indices.joinToString { literal(row[it], columns[it] in numbers) } + ")"

    /** Creates the v3 file as Room 2.8.5 created it from `3.json`: tables, indexes, master row, user_version 3. */
    private fun createV3Database(name: String) {
        databases.track(name)
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        AndroidSQLiteDriver().open(path).use { connection ->
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `tasks` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `category_id` TEXT NOT NULL, " +
                    "`notes` TEXT, `week_start` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "`completed_at` INTEGER, `due_date` TEXT, `series_id` TEXT, `occurrence_date` TEXT, `reminder_at` TEXT, " +
                    "PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_week_start` ON `tasks` (`week_start`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_due_date` ON `tasks` (`due_date`)")
            connection.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tasks_series_id_occurrence_date` ON `tasks` (`series_id`, `occurrence_date`)",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_completed_at` ON `tasks` (`completed_at`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_reminder_at` ON `tasks` (`reminder_at`)")
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `task_series` (`id` TEXT NOT NULL, `chain_id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, `notes` TEXT, `repeat_rule` TEXT NOT NULL, `anchor_date` TEXT NOT NULL, " +
                    "`start_date` TEXT NOT NULL, `until_date` TEXT, `generated_through` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, `reminder_offset_days` INTEGER, `reminder_time` TEXT, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_task_series_chain_id` ON `task_series` (`chain_id`)")
            connection.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            connection.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'c053cff890f22db3d3b8bee53b2a56af')",
            )
            seriesRows.forEach { connection.execSQL(insert("task_series", seriesColumns, seriesNumbers, it)) }
            taskRows.forEach { connection.execSQL(insert("tasks", taskColumns, taskNumbers, it)) }
            connection.execSQL("PRAGMA user_version = 3")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private suspend fun DayflowDatabase.v3Tasks() = rawRows("SELECT ${taskColumns.joinToString()} FROM tasks ORDER BY id")

    private suspend fun DayflowDatabase.v3Series() = rawRows("SELECT ${seriesColumns.joinToString()} FROM task_series ORDER BY id")

    private suspend fun DayflowDatabase.reopenedAt() = rawRows("SELECT reopened_at FROM tasks ORDER BY id").map { it.single() }

    @Test
    fun keepsEveryRowAndField() = runTest {
        val name = databases.newName()
        createV3Database(name)

        val database = databases.open(name)

        assertEquals(taskRows.sortedBy { it[0] }, database.v3Tasks(), "every task row, every v3 column")
        assertEquals(seriesRows, database.v3Series(), "every series row and template, every v3 column")
        assertEquals(List(taskRows.size) { null }, database.reopenedAt(), "no existing row was reopened after the upgrade")
    }

    @Test
    fun readsBackWithoutReopenedAt() = runTest {
        val name = databases.newName()
        createV3Database(name)
        val repository = TaskRepository(databases.open(name), clock)

        taskRows.forEach { row ->
            val task = checkNotNull(repository.getTask(TaskId(row[0]!!))) { "task ${row[0]} missing" }
            assertEquals(row[0], task.id.value)
            assertEquals(row[4], task.weekStart?.toString())
            assertEquals(row[6]!!.toLong(), task.updatedAt.toEpochMilliseconds())
            assertEquals(row[7]?.toLong(), task.completedAt?.toEpochMilliseconds())
            assertEquals(row[9], task.occurrence?.seriesId?.value)
            assertEquals(row[11], task.reminderAt?.toString())
            assertNull(task.reopenedAt, task.title)
        }
    }

    @Test
    fun leavesVersionFourAndWipesNothing() = runTest {
        val name = databases.newName()
        createV3Database(name)
        val database = databases.open(name)
        TaskRepository(database, clock).getTask(id(1)) // forces the open and the migration
        databases.close(database)

        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        val reopened = databases.open(name)
        assertEquals(taskRows.sortedBy { it[0] }, reopened.v3Tasks())
        assertEquals(seriesRows, reopened.v3Series())
    }

    @Test
    fun onlyAReopenSetsTheNewColumn() = runTest {
        val name = databases.newName()
        createV3Database(name)
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        clock.advanceBy(10.minutes)

        val reopened = assertIs<TaskUpdated>(repository.reopenTask(id(5))).task
        assertIs<TaskUpdated>(repository.completeTask(id(6)))

        assertEquals(clock.now, reopened.reopenedAt)
        assertEquals(
            listOf(null, null, null, null, clock.now.toEpochMilliseconds().toString(), null),
            database.reopenedAt(),
            "only the reopened row (5) has a value",
        )
    }

    @Test
    fun upgradeToTheCurrentVersionCreatesTheEmptyListTables() = runTest {
        val name = databases.newName()
        createV3Database(name)

        val database = databases.open(name)

        // AC-73: the v3 file reaches v8 with the Lists and checklist tables empty and usable (the Lists migration test covers v4).
        database.assertListTablesAreNewAndUsable(clock)
    }
}
