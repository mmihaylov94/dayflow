package app.dayflow.data

import app.dayflow.task.CategoryId
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.ChangeScope
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade from a real schema-v2 database file to v3 (AC-45, AC-55; plan 003 section 4.3). The v2 file is built with raw
 * SQL copied from the exported `schemas/.../2.json`, so the test needs no v2 product code and does not assume how the
 * migration is written: Room's schema validation on open must pass, no row or field may change, and the recurring
 * series that existed before the upgrade must keep generating without duplicates. (The v1 to v3 path is covered by
 * [TaskMigrationTest], which upgrades a real v1 file through 2 to 3.)
 *
 * The fixture, all weekly on Fridays unless noted:
 * - a "Water plants" chain split in two pieces: piece A (6 Nov to 19 Nov, two completed rows) and piece B (from 20 Nov,
 *   open-ended, one completed row and open rows on 27 Nov, 4 Dec and 11 Dec, generated through 11 Dec);
 * - a stopped daily series "Take vitamins" (30 Nov to 3 Dec, two completed rows, two open ones);
 * - four one-off tasks: two completed, one with a deadline, one with multi-line notes, one with neither.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV3Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    // The v2 fixture, one list of text values per row, in column order. Numeric columns are written as numbers.

    private val taskColumns = listOf(
        "id", "title", "category_id", "notes", "week_start", "created_at", "updated_at", "completed_at", "due_date",
        "series_id", "occurrence_date",
    )
    private val taskNumbers = setOf("created_at", "updated_at", "completed_at")
    private val seriesColumns = listOf(
        "id", "chain_id", "title", "category_id", "notes", "repeat_rule", "anchor_date", "start_date", "until_date",
        "generated_through", "created_at", "updated_at",
    )
    private val seriesNumbers = setOf("created_at", "updated_at")

    private val pieceA = "a0000000-0000-4000-8000-00000000000a"
    private val pieceB = "b0000000-0000-4000-8000-00000000000b"
    private val vitamins = "c0000000-0000-4000-8000-00000000000c"

    private val seriesRows: List<List<String?>> = listOf(
        listOf(pieceA, pieceA, "Water plants", "random", "Ficus\nFern", "weekly", "2026-11-06", "2026-11-06", "2026-11-19", "2026-12-11", "1793000000000", "1795000000000"),
        listOf(pieceB, pieceA, "Water the plants", "random", "Ficus\nFern\nCactus", "weekly", "2026-11-20", "2026-11-20", null, "2026-12-11", "1795000000000", "1795000000000"),
        listOf(vitamins, vitamins, "Take vitamins", "fitness", null, "daily", "2026-11-30", "2026-11-30", "2026-12-03", "2026-12-03", "1795500000000", "1796000000000"),
    )

    private fun week(day: String) = weekOf(day).toString()

    private fun task(
        id: Int,
        title: String,
        category: String,
        notes: String?,
        week: String,
        createdAt: Long,
        completedAt: Long?,
        due: String?,
        series: String? = null,
        occurrence: String? = null,
    ): List<String?> = listOf(
        "00000000-0000-4000-8000-" + id.toString().padStart(12, '0'),
        title, category, notes, week, createdAt.toString(), (completedAt ?: createdAt + 1_000).toString(), completedAt?.toString(),
        due, series, occurrence,
    )

    private fun occurrenceOf(id: Int, series: String, due: String, title: String, notes: String?, completedAt: Long?) =
        task(id, title, "random", notes, week(due), 1_794_000_000_000L + id, completedAt, due, series, due)

    private val taskRows: List<List<String?>> = listOf(
        occurrenceOf(1, pieceA, "2026-11-06", "Water plants", "Ficus\nFern", 1_794_100_000_000L),
        occurrenceOf(2, pieceA, "2026-11-13", "Water plants", "Ficus\nFern", 1_794_700_000_000L),
        occurrenceOf(3, pieceB, "2026-11-20", "Water the plants", "Ficus\nFern\nCactus", 1_795_300_000_000L),
        occurrenceOf(4, pieceB, "2026-11-27", "Water the plants", "Ficus\nFern\nCactus", null),
        occurrenceOf(5, pieceB, "2026-12-04", "Water the plants", "Ficus\nFern\nCactus", null),
        occurrenceOf(6, pieceB, "2026-12-11", "Water the plants", "Ficus\nFern\nCactus", null),
        occurrenceOf(7, vitamins, "2026-11-30", "Take vitamins", null, 1_795_600_000_000L),
        occurrenceOf(8, vitamins, "2026-12-01", "Take vitamins", null, 1_795_700_000_000L),
        occurrenceOf(9, vitamins, "2026-12-02", "Take vitamins", null, null),
        occurrenceOf(10, vitamins, "2026-12-03", "Take vitamins", null, null),
        task(11, "Book dentist", "personal_development", "Ask about the 9am slot\nBring the card", week("2026-12-07"), 1_794_200_000_000L, 1_795_800_000_000L, "2026-12-10"),
        task(12, "Gym", "fitness", null, week("2026-12-07"), 1_794_300_000_000L, null, null),
        task(13, "Plan trip", "events", null, week("2026-12-14"), 1_794_400_000_000L, null, "2026-12-20"),
        task(14, "Stretch", "fitness", "Hamstrings, 10 min", week("2026-11-30"), 1_794_500_000_000L, 1_795_900_000_000L, null),
    )

    private val completedFixture = taskRows.filter { it[7] != null }.associate { TaskId(it[0]!!) to it[7]!!.toLong() }

    private fun id(n: Int) = TaskId("00000000-0000-4000-8000-" + n.toString().padStart(12, '0'))

    private fun literal(value: String?, numeric: Boolean): String = when {
        value == null -> "NULL"
        numeric -> value
        else -> "'" + value.replace("'", "''") + "'"
    }

    private fun insert(table: String, columns: List<String>, numbers: Set<String>, row: List<String?>): String =
        "INSERT INTO $table (${columns.joinToString()}) VALUES (" +
            columns.indices.joinToString { literal(row[it], columns[it] in numbers) } + ")"

    /** Creates the v2 file as Room 2.8.5 created it from `2.json`: tables, indexes, master row, user_version 2. */
    private fun createV2Database(name: String) {
        databases.track(name)
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        AndroidSQLiteDriver().open(path).use { connection ->
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `tasks` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `category_id` TEXT NOT NULL, " +
                    "`notes` TEXT, `week_start` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "`completed_at` INTEGER, `due_date` TEXT, `series_id` TEXT, `occurrence_date` TEXT, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_week_start` ON `tasks` (`week_start`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_due_date` ON `tasks` (`due_date`)")
            connection.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tasks_series_id_occurrence_date` ON `tasks` (`series_id`, `occurrence_date`)",
            )
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `task_series` (`id` TEXT NOT NULL, `chain_id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, `notes` TEXT, `repeat_rule` TEXT NOT NULL, `anchor_date` TEXT NOT NULL, " +
                    "`start_date` TEXT NOT NULL, `until_date` TEXT, `generated_through` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_task_series_chain_id` ON `task_series` (`chain_id`)")
            connection.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            connection.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '00082b7445d88d81d02f0982c07b7168')",
            )
            seriesRows.forEach { connection.execSQL(insert("task_series", seriesColumns, seriesNumbers, it)) }
            taskRows.forEach { connection.execSQL(insert("tasks", taskColumns, taskNumbers, it)) }
            connection.execSQL("PRAGMA user_version = 2")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private class Opened(val database: DayflowDatabase, val repository: TaskRepository)

    private fun open(name: String): Opened {
        val database = databases.open(name)
        return Opened(database, TaskRepository(database, clock))
    }

    private suspend fun DayflowDatabase.v2Tasks() =
        rawRows("SELECT ${taskColumns.joinToString()} FROM tasks ORDER BY id")

    private suspend fun DayflowDatabase.v2Series() =
        rawRows("SELECT ${seriesColumns.joinToString()} FROM task_series ORDER BY id")

    private suspend fun TaskRepository.weeks(from: String = "2026-11-02", to: String = "2027-02-28"): List<Task> {
        var week = weekOf(from)
        val last = weekOf(to)
        val all = mutableListOf<Task>()
        while (week <= last) {
            all += awaitMatching(observeWeek(week)) { true }
            week = week.next()
        }
        return all.sortedWith(compareBy({ it.dueDate }, { it.id.value }))
    }

    // AC-55: every row, ID and series field survives

    @Test
    fun upgradeKeepsEveryRowIdSeriesFieldAndCompletion() = runTest {
        val name = databases.newName()
        createV2Database(name)

        val opened = open(name)

        assertEquals(taskRows.sortedBy { it[0] }, opened.database.v2Tasks(), "every task row, every v2 column")
        assertEquals(seriesRows.sortedBy { it[0] }, opened.database.v2Series(), "every series row, every v2 column")
    }

    @Test
    fun upgradeAddsNoReminderToAnyTaskAndNoTemplateToAnySeries() = runTest {
        val name = databases.newName()
        createV2Database(name)

        val opened = open(name)

        assertEquals(taskRows.size, opened.database.rawTasks().size)
        assertTrue(opened.database.rawTasks().values.all { it.reminderAt == null })
        assertEquals(
            List(seriesRows.size) { listOf<String?>(null, null) },
            opened.database.rawRows("SELECT reminder_offset_days, reminder_time FROM task_series"),
        )
        assertFalse(opened.repository.hasActiveReminderTemplate(date("2026-12-07")))
        assertEquals(emptyList(), opened.repository.reminderCandidates())
    }

    @Test
    fun upgradeLeavesTheCurrentUserVersionAndWipesNothing() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val opened = open(name)
        opened.repository.getTask(id(1)) // forces the open and the migration
        databases.close(opened.database)

        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        val reopened = open(name)
        assertEquals(taskRows.sortedBy { it[0] }, reopened.database.v2Tasks())
    }

    @Test
    fun everyTaskReadsBackWithItsStoredFieldsAndSeriesLink() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository

        val tasks = taskRows.map { checkNotNull(repository.getTask(TaskId(it[0]!!))) { "task ${it[0]} missing" } }

        taskRows.zip(tasks).forEach { (row, task) ->
            assertEquals(row[1], task.title)
            assertEquals(row[2], task.categoryId.value)
            assertEquals(row[3], task.notes)
            assertEquals(row[4], task.weekStart.toString())
            assertEquals(row[5]!!.toLong(), task.createdAt.toEpochMilliseconds())
            assertEquals(row[6]!!.toLong(), task.updatedAt.toEpochMilliseconds())
            assertEquals(row[7]?.toLong(), task.completedAt?.toEpochMilliseconds())
            assertEquals(row[8], task.dueDate?.toString())
            assertEquals(row[9], task.occurrence?.seriesId?.value)
            assertEquals(row[10], task.occurrence?.occurrenceDate?.toString())
            assertNull(task.reminderAt, "no reminder after the upgrade: ${task.title}")
            assertFalse(task.isInInbox, "no task moves to the Inbox")
        }
        // The split chain still reads as one recurring task: the stopped first piece continues into the second.
        assertTrue(checkNotNull(repository.getTask(id(2))).isRecurring, "piece A's last row repeats into piece B")
        assertTrue(checkNotNull(repository.getTask(id(5))).isRecurring)
        assertFalse(checkNotNull(repository.getTask(id(10))).isRecurring, "the stopped vitamins series")
    }

    // AC-45: history

    @Test
    fun completedTasksAreInHistoryWithTheirOriginalTimes() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository

        val history = awaitMatching(repository.observeCompleted()) { true }

        assertEquals(7, completedFixture.size)
        assertEquals(completedFixture.keys, history.map { it.id }.toSet())
        history.forEach { assertEquals(completedFixture.getValue(it.id), it.completedAt?.toEpochMilliseconds(), it.title) }
        assertEquals(history.sortedWith(compareByDescending<Task> { it.completedAt }.thenBy { it.id.value }), history, "newest first")
        assertEquals(id(14), history.first().id, "the latest completion is first")
    }

    @Test
    fun theUpgradedWeekAndInboxListsMatchTheOldWeeks() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository

        assertEquals(emptyList(), awaitMatching(repository.observeInbox()) { true })
        taskRows.groupBy { it[4]!! }.forEach { (week, rows) ->
            val listed = awaitMatching(repository.observeWeek(weekOf(week))) { true }
            assertEquals(rows.map { it[0]!! }.sorted(), listed.map { it.id.value }.sorted(), "week $week")
        }
        assertEquals(
            setOf(id(4), id(5), id(6), id(9), id(10), id(13)),
            awaitMatching(repository.observeUnfinishedDueThrough(date("2099-12-31"))) { true }.map { it.id }.toSet(),
            "the open tasks with a deadline",
        )
    }

    // AC-55: the series continues

    @Test
    fun theOpenSeriesContinuesWithoutDuplicates() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository
        val before = repository.weeks().map { it.id }

        repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))

        val after = repository.weeks()
        val added = after.filter { it.id !in before }
        assertEquals(dates("2026-12-18", "2026-12-25", "2027-01-01", "2027-01-08"), added.map { it.dueDate }.sortedBy { it })
        assertTrue(added.all { it.occurrence?.seriesId?.value == pieceB && it.reminderAt == null && !it.isCompleted })
        assertEquals(before.size + 4, after.size)
        val series = after.filter { it.occurrence != null }.map { it.occurrence?.seriesId to it.dueDate }
        assertEquals(series.distinct(), series, "no (series, date) twice")
        val dueDates = after.filter { it.occurrence != null }.filter { it.occurrence?.seriesId?.value != vitamins }.map { it.dueDate }
        assertEquals(dueDates.distinct(), dueDates, "one row per Friday across both pieces of the chain")
    }

    @Test
    fun generationIsIdempotentAndSurvivesReopeningTheDatabase() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val first = open(name)
        first.repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))
        val dump = first.database.v2Tasks()
        val series = first.database.v2Series()

        first.repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))
        databases.close(first.database)
        val reopened = open(name)
        reopened.repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))
        reopened.repository.prepareOccurrences(date("2026-12-14"), date("2026-12-31"))

        assertEquals(dump, reopened.database.v2Tasks(), "no row was added, changed or removed")
        assertEquals(series, reopened.database.v2Series())
    }

    @Test
    fun aSplitOfAMigratedOccurrenceLeavesOneRowPerDate() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository
        repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))
        val target = checkNotNull(repository.getTask(id(4)))

        val saved = assertIs<TaskUpdated>(
            repository.editTask(id(4), draftOf(target).copy(title = "Garden watering"), ChangeScope.THIS_AND_FOLLOWING, clock.today()),
        ).task

        assertEquals(id(4), saved.id)
        val fridays = repository.weeks().filter { it.occurrence?.seriesId?.value != vitamins && it.dueDate != null && it.occurrence != null }
        assertEquals(
            dates("2026-11-06", "2026-11-13", "2026-11-20", "2026-11-27", "2026-12-04", "2026-12-11", "2026-12-18", "2026-12-25", "2027-01-01", "2027-01-08"),
            fridays.map { it.dueDate },
            "one row per Friday",
        )
        assertEquals(setOf(id(1), id(2), id(3)), fridays.filter { it.isCompleted }.map { it.id }.toSet(), "the completed rows are untouched")
        assertEquals("Water the plants", checkNotNull(repository.getTask(id(3))).title, "history before the split keeps its fields")
        assertTrue(fridays.filter { it.dueDate!! >= date("2026-11-27") }.all { it.title == "Garden watering" })
    }

    @Test
    fun completedHistoryCanBeReopenedAfterTheUpgrade() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository
        val original = completedFixture.getValue(id(2))
        clock.advanceBy(10.minutes)

        val reopened = assertIs<TaskUpdated>(repository.reopenTask(id(2))).task
        assertNull(reopened.completedAt)
        assertFalse(id(2) in awaitMatching(repository.observeCompleted()) { true }.map { it.id })

        clock.advanceBy(10.minutes)
        val again = assertIs<TaskUpdated>(repository.completeTask(id(2))).task
        assertNotNull(again.completedAt)
        assertTrue(again.completedAt!!.toEpochMilliseconds() > original)
        assertEquals(1, awaitMatching(repository.observeCompleted()) { true }.count { it.id == id(2) })
    }

    @Test
    fun theUpgradedDatabaseAcceptsInboxAndTemplates() = runTest {
        val name = databases.newName()
        createV2Database(name)
        val repository = open(name).repository

        val inbox = assertIs<TaskCreated>(
            repository.createTask(
                TaskDraft("Call the bank", CategoryId("random"), null, null, reminderAt = at("2026-12-09T09:00")),
                clock.today(),
                TaskId.random(),
            ),
        ).task
        val withTemplate = checkNotNull(repository.getTask(id(5)))
        assertIs<TaskUpdated>(
            repository.editTask(id(5), draftOf(withTemplate).copy(reminderAt = at("2026-12-03T08:00")), ChangeScope.THIS_AND_FOLLOWING, clock.today()),
        )

        assertNull(inbox.weekStart)
        assertEquals(listOf(inbox.id), awaitMatching(repository.observeInbox()) { true }.map { it.id })
        assertTrue(repository.hasActiveReminderTemplate(date("2026-12-07")))
        assertEquals(
            setOf(at("2026-12-09T09:00"), at("2026-12-03T08:00"), at("2026-12-10T08:00")),
            repository.reminderCandidates().map { it.reminderAt }.toSet(),
            "the Inbox task, the edited row and the 11 Dec row regenerated from the new template",
        )
    }

    @Test
    fun aNewerDatabaseVersionIsNotWiped() = runTest {
        val name = databases.newName()
        createV2Database(name)
        // current schema version (13) + 1: a file written by a newer app version than this build knows (AC-73)
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { it.execSQL("PRAGMA user_version = 14") }

        val database = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> { TaskRepository(database, clock).getTask(id(1)) }
        // Room's missing-migration (downgrade) failure, not some other error: it names the two versions.
        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(
            reasons.any { it.contains("from 14 to 13") && it.contains("migration", ignoreCase = true) },
            "expected Room's missing-migration failure from 14 to 13 but got $reasons",
        )
        databases.close(database)

        val rows = AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("SELECT COUNT(*) FROM tasks").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }
        assertEquals(taskRows.size.toLong(), rows, "no destructive fallback: the rows are still there")
    }

    @Test
    fun upgradeToTheCurrentVersionCreatesTheEmptyListTables() = runTest {
        val name = databases.newName()
        createV2Database(name)

        val database = databases.open(name)

        // AC-73: the v2 file reaches v8 with the Lists and checklist tables empty and usable (the Lists migration test covers v4).
        database.assertListTablesAreNewAndUsable(clock)
    }
}
