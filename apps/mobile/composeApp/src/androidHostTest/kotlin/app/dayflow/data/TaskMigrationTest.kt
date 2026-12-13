package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.categoryPositions
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade from a real schema-v1 database file to the current schema. The v1 file is built with raw SQL copied from
 * the exported `schemas/.../1.json`, so the test needs no v1 product code and does not assume whether the migration
 * is an AutoMigration or a hand-written one: Room's own schema validation on open must pass either way.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private class V1Task(
        val id: String,
        val title: String,
        val category: Category,
        val notes: String?,
        val week: String,
        val createdAt: Long,
        val updatedAt: Long,
        val completedAt: Long?,
    ) {
        fun expected() = Task(
            id = TaskId(id),
            title = title,
            categoryId = category.id,
            notes = notes,
            weekStart = WeekStart.containing(date(week)),
            createdAt = Instant.fromEpochMilliseconds(createdAt),
            updatedAt = Instant.fromEpochMilliseconds(updatedAt),
            completedAt = completedAt?.let(Instant::fromEpochMilliseconds),
        )
    }

    private val tied = 1_796_634_000_000L // the same creation millisecond for two tasks: ordering falls to the id

    private val completed = V1Task(
        "c3333333-0000-4000-8000-000000000003", "Book dentist", TestCategories.PERSONAL_DEVELOPMENT, "Ask about the 9am slot",
        "2026-12-07", createdAt = tied - 60_000, updatedAt = tied + 120_000, completedAt = tied + 120_000,
    )
    private val withoutNotes = V1Task(
        "b2222222-0000-4000-8000-000000000002", "Gym", TestCategories.FITNESS, null,
        "2026-12-07", createdAt = tied, updatedAt = tied, completedAt = null,
    )
    private val withNotes = V1Task(
        "a1111111-0000-4000-8000-000000000001", "Stretch", TestCategories.FITNESS, "Hamstrings, 10 min",
        "2026-12-07", createdAt = tied, updatedAt = tied + 5_000, completedAt = null,
    )
    private val nextWeek = V1Task(
        "d4444444-0000-4000-8000-000000000004", "Plan trip", TestCategories.EVENTS, null,
        "2026-12-14", createdAt = tied + 1, updatedAt = tied + 1, completedAt = null,
    )
    private val v1Tasks = listOf(completed, withoutNotes, withNotes, nextWeek)

    private fun sqlText(value: String?): String = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

    /** Creates the v1 file exactly as Room 2.8.5 created it from `1.json`: tables, index, master row, user_version 1. */
    private fun createV1Database(name: String) {
        databases.track(name)
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        AndroidSQLiteDriver().open(path).use { connection ->
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `tasks` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `category_id` TEXT NOT NULL, " +
                    "`notes` TEXT, `week_start` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "`completed_at` INTEGER, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_week_start` ON `tasks` (`week_start`)")
            connection.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            connection.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'cc7d3475a13d6f02ece35fd1546ccf53')",
            )
            v1Tasks.forEach { task ->
                connection.execSQL(
                    "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at) VALUES (" +
                        "${sqlText(task.id)}, ${sqlText(task.title)}, ${sqlText(task.category.id.value)}, ${sqlText(task.notes)}, " +
                        "${sqlText(task.week)}, ${task.createdAt}, ${task.updatedAt}, ${task.completedAt ?: "NULL"})",
                )
            }
            connection.execSQL("PRAGMA user_version = 1")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private fun rowCount(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("SELECT COUNT(*) FROM tasks").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    @Test
    fun upgradeKeepsEveryTaskFieldAndAddsNoDeadlineOrSeries() = runTest {
        val name = databases.newName()
        createV1Database(name)

        val repository = TaskRepository(databases.open(name), clock)

        v1Tasks.forEach { stored ->
            val task = repository.getTask(TaskId(stored.id))
            assertEquals(stored.expected(), task, "task ${stored.title}")
            assertNull(task?.dueDate, "no deadline for ${stored.title}")
            assertNull(task?.occurrence, "no series for ${stored.title}")
        }
    }

    @Test
    fun upgradeKeepsWeekGroupingAndDisplayOrderIncludingTiesOnCreationTime() = runTest {
        val name = databases.newName()
        createV1Database(name)
        val repository = TaskRepository(databases.open(name), clock)

        val thisWeek = awaitMatching(repository.observeWeek(WeekStart.containing(date("2026-12-07")))) { true }
        val following = awaitMatching(repository.observeWeek(WeekStart.containing(date("2026-12-14")))) { true }

        // Same category and same creation millisecond: the id breaks the tie, so "a1111111" precedes "b2222222".
        assertEquals(listOf(completed, withNotes, withoutNotes).map { it.expected() }, thisWeek)
        assertEquals(thisWeek.sortedWith(taskDisplayOrder(TestCategories.all.categoryPositions())), thisWeek)
        assertEquals(listOf(nextWeek.expected()), following)
        assertEquals(emptyList(), awaitMatching(repository.observeWeek(WeekStart.containing(date("2026-12-21")))) { true })
    }

    @Test
    fun migratedTasksHaveNoDeadlineSoTheDueQueryIsEmptyUntilOneIsSet() = runTest {
        val name = databases.newName()
        createV1Database(name)
        val repository = TaskRepository(databases.open(name), clock)

        assertEquals(emptyList(), awaitMatching(repository.observeUnfinishedDueThrough(date("2099-12-31"))) { true })

        val dated = assertIs<TaskUpdated>(
            repository.editTask(
                TaskId(withNotes.id),
                draftFor(withNotes, due = "2026-12-10"),
                today = clock.today(),
            ),
        ).task
        assertEquals(date("2026-12-10"), dated.dueDate)
        assertEquals(listOf(dated), awaitMatching(repository.observeUnfinishedDueThrough(date("2026-12-31"))) { true })
    }

    @Test
    fun migratedDatabaseAcceptsRecurringSeriesAndKeepsEverythingAfterReopen() = runTest {
        val name = databases.newName()
        createV1Database(name)
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)

        val created = assertIs<TaskCreated>(
            repository.createTask(
                draftFor(withNotes, due = "2026-12-12", repeat = RepeatRule.WEEKLY, title = "Water plants"),
                clock.today(),
                TaskId.random(),
            ),
        ).task
        repository.prepareOccurrences(date("2026-12-12"), date("2026-12-27"))
        databases.close(database)

        val reopenedDatabase = databases.open(name)
        val reopened = TaskRepository(reopenedDatabase, clock)

        assertEquals(created, reopened.getTask(created.id))
        v1Tasks.forEach { assertEquals(it.expected(), reopened.getTask(TaskId(it.id))) }
        val recurring = listOf("2026-12-07", "2026-12-14", "2026-12-21").flatMap { monday ->
            awaitMatching(reopened.observeWeek(WeekStart.containing(date(monday)))) { true }
        }.filter { it.occurrence != null }
        assertEquals(dates("2026-12-12", "2026-12-19", "2026-12-26"), recurring.mapNotNull { it.dueDate }.sorted())
    }

    @Test
    fun upgradeDoesNotWipeAndLeavesTheCurrentSchemaVersion() = runTest {
        val name = databases.newName()
        createV1Database(name)
        val database = databases.open(name)
        TaskRepository(database, clock).getTask(TaskId(withNotes.id)) // forces the open and the migration
        databases.close(database)

        assertEquals(4L, rowCount(name))
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    private fun draftFor(
        source: V1Task,
        due: String? = null,
        repeat: RepeatRule? = null,
        title: String = source.title,
    ) = TaskDraft(
        title = title,
        categoryId = source.category.id,
        notes = source.notes,
        weekStart = WeekStart.containing(date(source.week)),
        dueDate = due?.let(::date),
        repeat = repeat?.let(::RepeatSchedule),
    )

    @Test
    fun upgradeToTheCurrentVersionCreatesTheEmptyListTables() = runTest {
        val name = databases.newName()
        createV1Database(name)

        val database = databases.open(name)

        // AC-73: the v1 file reaches v8 with the Lists and checklist tables empty and usable (the Lists migration test covers v4).
        database.assertListTablesAreNewAndUsable(clock)
    }
}
