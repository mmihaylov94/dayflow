package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.testing.TestCategories
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.categoryPositions
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TaskStoragePersistenceTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun draft(
        title: String,
        categoryId: String = TestCategories.WORK_TASKS.id.value,
        notes: String? = null,
        weekStart: WeekStart = week,
    ) = TaskDraft(title, CategoryId(categoryId), notes, weekStart)

    private suspend fun TaskRepository.create(draft: TaskDraft): Task = assertIs<TaskCreated>(createTask(draft, clock.today(), TaskId.random())).task

    private suspend fun TaskRepository.snapshot(weekStart: WeekStart): List<Task> =
        awaitMatching(observeWeek(weekStart)) { true }

    private fun File.isInside(directory: File): Boolean =
        canonicalFile.toPath().startsWith(directory.canonicalFile.toPath())

    @Test
    fun tasksSurviveCloseAndReopen() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)

        val multiline = repository.create(draft("Plan sprint", notes = "Goals:\n- ship storage\n\n- review"))
        clock.advanceBy(1.minutes)
        val edited = repository.create(draft("Buy milk", categoryId = TestCategories.SHOPPING.id.value))
        clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(
            repository.editTask(edited.id, draft("Buy oat milk", categoryId = TestCategories.SHOPPING.id.value, notes = null), today = clock.today()),
        )
        val completed = repository.create(draft("Run 5k", categoryId = TestCategories.FITNESS.id.value))
        clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(completed.id))
        val reopened = repository.create(draft("Call venue", categoryId = TestCategories.EVENTS.id.value, notes = "Ask about parking"))
        clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(reopened.id))
        clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.reopenTask(reopened.id))
        val moved = repository.create(draft("Read book", categoryId = TestCategories.PERSONAL_DEVELOPMENT.id.value))
        clock.advanceBy(1.minutes)
        assertEquals(week.next(), assertIs<TasksMoved>(repository.moveTasks(setOf(moved.id), week.next())).moved.single().weekStart)
        val deleted = repository.create(draft("Old idea", categoryId = TestCategories.RANDOM.id.value))
        assertEquals(TaskDeleted(deleted.id), repository.deleteTask(deleted.id))

        val ids = listOf(multiline.id, edited.id, completed.id, reopened.id, moved.id)
        val beforeClose = ids.associateWith { assertIs<Task>(repository.getTask(it)) }
        val weekBefore = repository.snapshot(week)
        val nextWeekBefore = repository.snapshot(week.next())
        databases.close(database)

        val reopenedRepository = TaskRepository(databases.open(name), clock)

        ids.forEach { id -> assertEquals(beforeClose.getValue(id), reopenedRepository.getTask(id)) }
        assertNull(reopenedRepository.getTask(deleted.id))
        assertEquals(weekBefore, reopenedRepository.snapshot(week))
        assertEquals(nextWeekBefore, reopenedRepository.snapshot(week.next()))
        assertEquals(
            listOf(multiline.id, edited.id, completed.id, reopened.id).map(beforeClose::getValue).sortedWith(taskDisplayOrder(TestCategories.all.categoryPositions())),
            reopenedRepository.snapshot(week),
        )
        assertEquals(listOf(beforeClose.getValue(moved.id)), reopenedRepository.snapshot(week.next()))

        val restored = reopenedRepository.getTask(multiline.id)
        assertEquals("Goals:\n- ship storage\n\n- review", restored?.notes)
        assertNull(reopenedRepository.getTask(edited.id)?.notes)
        assertEquals("Buy oat milk", reopenedRepository.getTask(edited.id)?.title)
        assertTrue(reopenedRepository.getTask(completed.id)?.isCompleted == true)
        assertNull(reopenedRepository.getTask(reopened.id)?.completedAt)
    }

    @Test
    fun assignedWeekSurvivesReopenUnderDifferentDefaultTimeZone() = runTest {
        val originalDefault = java.util.TimeZone.getDefault()
        try {
            clock.now = Instant.parse("2026-12-06T12:00:00Z")
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Kiritimati"))
            val assigned = WeekStart.current(clock, TimeZone.currentSystemDefault())
            assertEquals(LocalDate.parse("2026-12-07"), assigned.date)

            val name = databases.newName()
            val database = databases.open(name)
            val task = TaskRepository(database, clock).create(draft("Dentist", weekStart = assigned))
            databases.close(database)

            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Pago_Pago"))
            assertEquals(LocalDate.parse("2026-11-30"), WeekStart.current(clock, TimeZone.currentSystemDefault()).date)
            val reopened = TaskRepository(databases.open(name), clock)

            assertEquals(task, reopened.getTask(task.id))
            assertEquals(assigned, reopened.getTask(task.id)?.weekStart)
            assertEquals(listOf(task), reopened.snapshot(assigned))
            assertEquals(emptyList(), reopened.snapshot(assigned.previous()))
        } finally {
            java.util.TimeZone.setDefault(originalDefault)
        }
    }

    @Test
    fun databaseFileLivesInAppPrivateStorage() = runTest {
        val context = databases.context
        val expected = context.getDatabasePath("dayflow.db")
        assertEquals(DAYFLOW_DATABASE_NAME, expected.name)
        assertFalse(expected.exists())

        val database = databases.open(DAYFLOW_DATABASE_NAME)
        database.writeFixture {
            taskDao().insert(
                TaskEntity(
                    id = TaskId.random().value,
                    title = "Seed",
                    titleKey = "seed",
                    categoryId = TestCategories.RANDOM.id.value,
                    notes = null,
                    notesKey = null,
                    weekStart = "2026-12-07",
                    createdAt = 0L,
                    updatedAt = 0L,
                    completedAt = null,
                ),
            )
        }

        assertTrue(expected.exists(), "expected database at $expected")
        assertTrue(expected.isInside(context.dataDir), "$expected is not under ${context.dataDir}")
        assertEquals(1, database.taskDao().findByWeek("2026-12-07").size)
    }

    @Test
    fun createTaskRepositoryUsesAppPrivateDatabase() = runTest {
        val context = databases.context
        databases.track(DAYFLOW_DATABASE_NAME)
        val expected = context.getDatabasePath(DAYFLOW_DATABASE_NAME)
        val repository = createTaskRepository(context, clock)
        try {
            val task = repository.create(draft("Created through the Android factory"))

            assertEquals(clock.now, task.createdAt)
            assertEquals(task, repository.getTask(task.id))
            assertTrue(expected.exists(), "expected database at $expected")
            assertTrue(expected.isInside(context.dataDir), "$expected is not under ${context.dataDir}")
        } finally {
            repository.close()
        }
    }

    @Test
    fun databaseAtUnknownVersionIsNotWiped() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val task = TaskRepository(database, clock).create(draft("Keep me"))
        databases.close(database)
        val path = databases.context.getDatabasePath(name).absolutePath

        AndroidSQLiteDriver().open(path).use { connection -> connection.execSQL("PRAGMA user_version = 99") }

        val reopenedDatabase = databases.open(name, refused = true)
        val reopened = TaskRepository(reopenedDatabase, clock)
        assertFailsWith<IllegalStateException> { reopened.getTask(task.id) }
        databases.close(reopenedDatabase)

        AndroidSQLiteDriver().open(path).use { connection ->
            val rows = connection.prepare("SELECT COUNT(*) FROM tasks").use { statement ->
                statement.step()
                statement.getLong(0)
            }
            val version = connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
            assertEquals(1L, rows)
            assertEquals(99L, version)
        }
    }
}
