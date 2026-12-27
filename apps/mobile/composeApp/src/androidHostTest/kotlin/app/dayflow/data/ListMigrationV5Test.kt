package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.TaskId
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade from a real schema-v4 database file to v5 (AC-73): the only change is the four new Lists tables. The v4 file
 * is built with raw SQL copied from the exported `schemas/.../4.json`, so Room's schema validation on open must pass, no
 * task or series row, ID or field may change, and the four new tables must start empty. The v1, v2 and v3 paths to the
 * current version are covered by [TaskMigrationTest], [TaskMigrationV3Test] and [TaskMigrationV4Test], which each also
 * check the empty list tables.
 *
 * The fixture is one series with a reminder template and three rows (one completed, one reopened, one open), a stopped
 * daily series with a completed row, an Inbox task with a deadline and reminder, a completed Inbox task, a plain Inbox
 * task, a completed one-off and a one-off that was reopened and has a reminder.
 */
@RunWith(RobolectricTestRunner::class)
class ListMigrationV5Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private val taskColumns = listOf(
        "id", "title", "category_id", "notes", "week_start", "created_at", "updated_at", "completed_at", "due_date",
        "series_id", "occurrence_date", "reminder_at", "reopened_at",
    )
    private val taskNumbers = setOf("created_at", "updated_at", "completed_at", "reopened_at")
    private val seriesColumns = listOf(
        "id", "chain_id", "title", "category_id", "notes", "repeat_rule", "anchor_date", "start_date", "until_date",
        "generated_through", "created_at", "updated_at", "reminder_offset_days", "reminder_time",
    )
    private val seriesNumbers = setOf("created_at", "updated_at", "reminder_offset_days")

    private val water = "a0000000-0000-4000-8000-00000000000a"
    private val vitamins = "b0000000-0000-4000-8000-00000000000b"

    private fun id(n: Int) = TaskId("00000000-0000-4000-8000-" + n.toString().padStart(12, '0'))

    private val seriesRows: List<List<String?>> = listOf(
        listOf(water, water, "Water plants", "random", "Ficus", "weekly", "2026-11-27", "2026-11-27", null, "2026-12-11", "1795000000000", "1795000000000", "-1", "18:30"),
        listOf(vitamins, vitamins, "Take vitamins", "fitness", null, "daily", "2026-11-30", "2026-11-30", "2026-12-01", "2026-12-01", "1795500000000", "1796000000000", null, null),
    )

    private val taskRows: List<List<String?>> = listOf(
        listOf(id(1).value, "Water plants", "random", "Ficus", weekOf("2026-11-27").toString(), "1795000000001", "1795300000000", "1795300000000", "2026-11-27", water, "2026-11-27", "2026-11-26T18:30", null),
        listOf(id(2).value, "Water plants", "random", "Ficus", weekOf("2026-12-04").toString(), "1795000000002", "1795650000000", null, "2026-12-04", water, "2026-12-04", "2026-12-03T18:30", "1795650000000"),
        listOf(id(3).value, "Water plants", "random", "Ficus", weekOf("2026-12-11").toString(), "1795000000003", "1795000001003", null, "2026-12-11", water, "2026-12-11", "2026-12-10T18:30", null),
        listOf(id(4).value, "Call the bank", "random", "Ask about it's fees\nBring the ID", null, "1795100000000", "1795100001000", null, "2026-12-20", null, null, "2026-12-19T09:00", null),
        listOf(id(5).value, "Stretch", "fitness", null, weekOf("2026-11-30").toString(), "1795200000000", "1795900000000", "1795900000000", null, null, null, null, null),
        listOf(id(6).value, "Book dentist", "personal_development", "Bring\nthe card", weekOf("2026-12-07").toString(), "1795300000000", "1796000000000", null, "2026-12-10", null, null, "2026-12-05T08:00", "1795950000000"),
        listOf(id(7).value, "Buy stamps", "shopping", null, null, "1795400000000", "1795400000000", null, null, null, null, null, null),
        listOf(id(8).value, "Renew passport", "events", null, null, "1795400000001", "1795800000000", "1795800000000", null, null, null, null, null),
        listOf(id(9).value, "Take vitamins", "fitness", null, weekOf("2026-11-30").toString(), "1795500000001", "1795600000000", "1795600000000", "2026-11-30", vitamins, "2026-11-30", null, null),
    )

    private val completed = taskRows.filter { it[7] != null }.associate { TaskId(it[0]!!) to it[7]!!.toLong() }

    private fun literal(value: String?, numeric: Boolean): String = when {
        value == null -> "NULL"
        numeric -> value
        else -> "'" + value.replace("'", "''") + "'"
    }

    private fun insert(table: String, columns: List<String>, numbers: Set<String>, row: List<String?>): String =
        "INSERT INTO $table (${columns.joinToString()}) VALUES (" +
            columns.indices.joinToString { literal(row[it], columns[it] in numbers) } + ")"

    /** Creates the v4 file as Room 2.8.5 created it from `4.json`: tables, indexes, master row, user_version 4. */
    private fun createV4Database(name: String) {
        databases.track(name)
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        AndroidSQLiteDriver().open(path).use { connection ->
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `tasks` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `category_id` TEXT NOT NULL, " +
                    "`notes` TEXT, `week_start` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "`completed_at` INTEGER, `due_date` TEXT, `series_id` TEXT, `occurrence_date` TEXT, `reminder_at` TEXT, " +
                    "`reopened_at` INTEGER, PRIMARY KEY(`id`))",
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
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '82eb8c4e2b3d60ec233996423e0866c7')",
            )
            seriesRows.forEach { connection.execSQL(insert("task_series", seriesColumns, seriesNumbers, it)) }
            taskRows.forEach { connection.execSQL(insert("tasks", taskColumns, taskNumbers, it)) }
            connection.execSQL("PRAGMA user_version = 4")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private suspend fun DayflowDatabase.v4Tasks() = rawRows("SELECT ${taskColumns.joinToString()} FROM tasks ORDER BY id")

    private suspend fun DayflowDatabase.v4Series() = rawRows("SELECT ${seriesColumns.joinToString()} FROM task_series ORDER BY id")

    @Test
    fun keepsEveryTaskAndSeriesRowIdAndField() = runTest {
        val name = databases.newName()
        createV4Database(name)

        val database = databases.open(name)

        assertEquals(taskRows.sortedBy { it[0] }, database.v4Tasks(), "every task row, every v4 column")
        assertEquals(seriesRows.sortedBy { it[0] }, database.v4Series(), "every series row and template, every v4 column")
    }

    @Test
    fun keepsTheReopenedMarksSoLateRemindersStillBehaveAsBefore() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val database = databases.open(name)

        assertEquals(
            taskRows.sortedBy { it[0] }.map { it[0] to it[12] },
            database.rawRows("SELECT id, reopened_at FROM tasks ORDER BY id").map { it[0] to it[1] },
        )
        val repository = TaskRepository(database, clock)
        assertEquals(1_795_650_000_000L, repository.getTask(id(2))?.reopenedAt?.toEpochMilliseconds())
        assertNull(repository.getTask(id(3))?.reopenedAt)
    }

    @Test
    fun everyTaskReadsBackWithItsStoredFields() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val repository = TaskRepository(databases.open(name), clock)

        taskRows.forEach { row ->
            val task = checkNotNull(repository.getTask(TaskId(row[0]!!))) { "task ${row[0]} missing" }
            assertEquals(row[1], task.title)
            assertEquals(row[2], task.categoryId.value)
            assertEquals(row[3], task.notes)
            assertEquals(row[4], task.weekStart?.toString())
            assertEquals(row[5]!!.toLong(), task.createdAt.toEpochMilliseconds())
            assertEquals(row[6]!!.toLong(), task.updatedAt.toEpochMilliseconds())
            assertEquals(row[7]?.toLong(), task.completedAt?.toEpochMilliseconds())
            assertEquals(row[8], task.dueDate?.toString())
            assertEquals(row[9], task.occurrence?.seriesId?.value)
            assertEquals(row[10], task.occurrence?.occurrenceDate?.toString())
            assertEquals(row[11], task.reminderAt?.toString())
            assertEquals(row[12]?.toLong(), task.reopenedAt?.toEpochMilliseconds())
        }
    }

    @Test
    fun theUpgradedPlannerListsHistoryAndRemindersMatchTheOldData() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val repository = TaskRepository(databases.open(name), clock)

        assertEquals(setOf(id(4), id(7), id(8)), awaitMatching(repository.observeInbox()) { true }.map { it.id }.toSet())
        assertEquals(completed.keys, awaitMatching(repository.observeCompleted()) { true }.map { it.id }.toSet())
        awaitMatching(repository.observeCompleted()) { true }.forEach {
            assertEquals(completed.getValue(it.id), it.completedAt?.toEpochMilliseconds(), it.title)
        }
        assertEquals(
            setOf(id(2), id(3), id(4), id(6)),
            repository.reminderCandidates().map { it.id }.toSet(),
            "the unfinished tasks with a reminder",
        )
        assertTrue(repository.hasActiveReminderTemplate(date("2026-12-07")))
    }

    @Test
    fun theSeriesKeepsGeneratingWithoutDuplicates() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val repository = TaskRepository(databases.open(name), clock)

        repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))
        repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))

        val dueDates = awaitMatching(repository.observeUnfinishedDueThrough(date("2027-02-01"))) { true }
            .filter { it.occurrence?.seriesId?.value == water }.map { it.dueDate }.sortedBy { it }
        assertEquals(dates("2026-12-04", "2026-12-11", "2026-12-18", "2026-12-25", "2027-01-01", "2027-01-08"), dueDates)
    }

    @Test
    fun createsTheFourListTablesEmpty() = runTest {
        val name = databases.newName()
        createV4Database(name)

        val database = databases.open(name)

        database.assertListTablesAreNewAndUsable(clock)
    }

    @Test
    fun theNewTablesKeepTheirUniqueLinksAfterTheUpgrade() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val database = databases.open(name)
        database.rawExecute("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('l1', 'Ideas', 'list', 1, 1)")
        database.rawExecute("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('l2', 'Shop', 'shopping', 1, 1)")
        fun item(id: String, link: String?) =
            "INSERT INTO list_items (id, list_id, title, sort_key, checked_at, linked_task_id, created_at, updated_at) " +
                "VALUES ('$id', 'l1', '$id', 'V', NULL, ${link?.let { "'$it'" } ?: "NULL"}, 1, 1)"

        database.rawExecute(item("a", null))
        database.rawExecute(item("b", null))
        database.rawExecute(item("c", id(1).value))
        assertFailsWith<Exception>("one task can be linked to one item only") { database.rawExecute(item("d", id(1).value)) }

        database.rawExecute("INSERT INTO checklist_trips (id, list_id, phase, started_at, updated_at) VALUES ('t1', 'l2', 'preparing', 1, 1)")
        assertFailsWith<Exception>("one active trip per list") {
            database.rawExecute("INSERT INTO checklist_trips (id, list_id, phase, started_at, updated_at) VALUES ('t2', 'l2', 'preparing', 1, 1)")
        }
        assertEquals(3, database.count("list_items"))
        assertEquals(1, database.count("checklist_trips"))
    }

    @Test
    fun leavesVersionFiveAndWipesNothingOnTheNextOpen() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val database = databases.open(name)
        TaskRepository(database, clock).getTask(id(1)) // forces the open and the migration
        databases.close(database)

        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        val reopened = databases.open(name)
        assertEquals(taskRows.sortedBy { it[0] }, reopened.v4Tasks())
        assertEquals(seriesRows.sortedBy { it[0] }, reopened.v4Series())
    }

    @Test
    fun listDataWrittenAfterTheUpgradeSurvivesReopeningAndLeavesTasksIntact() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val first = databases.open(name)
        val lists = ListRepository(first, clock)
        val list = assertIs<ListCreated>(lists.createList("Dayflow features", ListKind.LIST)).list
        val item = assertIs<ItemAdded>(lists.addItem(list.id, "Write roadmap")).item
        val scheduled = assertIs<ItemScheduled>(lists.scheduleItem(item.id, TestCategories.WORK_TASKS.id, weekOf("2026-12-14")))
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(taskRows.size + 1, reopened.count("tasks"))
        assertEquals(
            taskRows.sortedBy { it[0] },
            reopened.v4Tasks().filter { it[0] != scheduled.task.id.value },
            "every migrated row is exactly as before; only the scheduled task is new",
        )
        val reread = awaitMatching(ListRepository(reopened, clock).observeList(list.id)) { true }
        assertEquals(scheduled.task.id, reread?.items?.single()?.link?.taskId)
    }

    @Test
    fun aDatabaseFromANewerVersionIsNotWipedAndFailsWithTheDowngradeError() = runTest {
        val name = databases.newName()
        createV4Database(name)
        val first = databases.open(name)
        val lists = ListRepository(first, clock)
        val list = assertIs<ListCreated>(lists.createList("Keep me", ListKind.CHECKLIST)).list
        lists.addItem(list.id, "Passport")
        databases.close(first)
        // current schema version (16) + 1: a file written by a newer app version than this build knows
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { it.execSQL("PRAGMA user_version = 17") }

        val newer = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> { ListRepository(newer, clock).observeLists().let { awaitMatching(it) { true } } }
        databases.close(newer)

        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(
            reasons.any { it.contains("from 17 to 16") && it.contains("migration", ignoreCase = true) },
            "expected Room's missing-migration failure from 17 to 16 but got $reasons",
        )
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            fun count(sql: String) = connection.prepare(sql).use { statement ->
                statement.step()
                statement.getLong(0)
            }
            assertEquals(taskRows.size.toLong(), count("SELECT COUNT(*) FROM tasks"))
            assertEquals(1L, count("SELECT COUNT(*) FROM lists"))
            assertEquals(1L, count("SELECT COUNT(*) FROM list_items"))
            assertEquals(17L, count("PRAGMA user_version"), "the newer file keeps its version")
        }
    }
}
