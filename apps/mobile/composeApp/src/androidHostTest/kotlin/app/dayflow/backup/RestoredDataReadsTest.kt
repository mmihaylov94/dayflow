package app.dayflow.backup

import app.dayflow.data.GoalRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.goals.GoalId
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskSearchQuery
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The app's read paths on a restored database: search (incl. Bulgarian, through the rebuilt search keys) before and
 * after a reopen (AC-BR4), and goal progress counted from the restored links (AC-BR5, AC-BR6).
 */
@RunWith(RobolectricTestRunner::class)
class RestoredDataReadsTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-14T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun query(text: String, categories: Set<CategoryId> = emptySet()) = TaskSearchQuery(
        text, categories, emptySet(), CompletionFilter.ALL, SchedulingFilter.All, PlannedDayFilter.ANY,
    )

    @Test
    fun searchFindsRestoredTasksBeforeAndAfterAReopen() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val name = databases.newName()
            val database = databases.open(name)
            RoomBackupStore(database).replaceAll(readsSnapshot(), 1L)

            suspend fun ids(repository: TaskRepository, query: TaskSearchQuery) =
                repository.observeSearch(query).first().tasks.map { it.id.value }.toSet()

            val tasks = TaskRepository(database, clock)
            assertEquals(setOf("t4"), ids(tasks, query("мляко")))
            assertEquals(setOf("t1"), ids(tasks, query("CAFÉ")))
            assertEquals(setOf("t4"), ids(tasks, query("", setOf(CategoryId("user-1")))))

            databases.close(database)
            val reopened = TaskRepository(databases.open(name), clock)
            assertEquals(setOf("t4"), ids(reopened, query("МЛЯКО")))
        }
    }

    @Test
    fun goalProgressIsCountedFromTheRestoredLinks() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val database = databases.open(databases.newName())
            RoomBackupStore(database).replaceAll(readsSnapshot(), 1L)

            val goals = GoalRepository(database, clock).observeGoals().first().associateBy { it.goal.id }
            val linked = goals.getValue(GoalId("g1"))
            assertEquals(2, linked.linkedCount, "t1 and t4 are linked")
            assertEquals(1, linked.completedCount, "t4 is completed")
            assertEquals(100L, linked.progress.current.hundredths)
            assertEquals(300L, linked.progress.target.hundredths)

            val numeric = goals.getValue(GoalId("g2"))
            assertEquals(450L, numeric.progress.current.hundredths)
            assertEquals(5_000L, numeric.progress.target.hundredths)
        }
    }
}

/** [populatedSnapshot] plus a completed Bulgarian task in the user category linked to a goal, and a goal-linked draft. */
private fun readsSnapshot(): BackupSnapshot {
    val base = populatedSnapshot()
    return base.copy(
        tasks = base.tasks + task("t4", title = "Купи МЛЯКО", categoryId = "user-1", completedAt = 6_000, goalId = "g1"),
        editorDraft = base.editorDraft.copy(draft = draft(categoryId = "user-1", goalId = "g2")),
    )
}
