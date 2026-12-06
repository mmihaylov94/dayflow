package app.dayflow.data

import app.dayflow.task.ChangeScope
import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * History on the repository side (AC-43, AC-44; AC-45 is in [TaskMigrationV3Test]). History has no table: it is the
 * completed tasks, read from `completed_at`, so reopening removes an entry, completing again gives one entry at the new
 * time and deleting removes it.
 */
@RunWith(RobolectricTestRunner::class)
class TaskHistoryRepositoryTest {

    private val harness = RepositoryHarness() // Sat 5 Dec 2026, 09:00 UTC
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun complete(task: Task): Task = assertIs<TaskUpdated>(repository.completeTask(task.id)).task

    private fun historyIds(history: List<Task>) = history.map { it.id }

    // AC-43: what the list contains and in what order

    @Test
    fun historyIsEmptyWithNothingCompleted() = runTest {
        harness.create(harness.draft(title = "Open"))
        harness.createInbox("Open inbox")

        assertEquals(emptyList(), harness.completedTasks())
    }

    @Test
    fun historyListsEveryCompletedTask() = runTest {
        val thisWeek = harness.create(harness.draft(title = "This week", week = weekOf("2026-12-07")))
        val old = harness.create(harness.draft(title = "Months ago", week = weekOf("2026-06-01")))
        val inbox = harness.createInbox("Inbox job")
        val occurrence = harness.createWeekly("2026-12-11")
        val open = harness.create(harness.draft(title = "Still open"))
        val completed = listOf(thisWeek, old, inbox, occurrence).map { task ->
            harness.clock.advanceBy(1.minutes)
            complete(task)
        }

        val history = harness.completedTasks()

        assertEquals(completed.reversed(), history, "every completed task, newest completion first")
        assertNull(history.single { it.id == inbox.id }.weekStart, "a completed Inbox task is listed")
        assertEquals(weekOf("2026-06-01"), history.single { it.id == old.id }.weekStart, "an old week is listed")
        assertNotEquals(null, history.single { it.id == occurrence.id }.occurrence, "a completed occurrence is its own entry")
        assertEquals(false, open.id in historyIds(history))
    }

    @Test
    fun historyIsNewestCompletionFirst() = runTest {
        val first = harness.create(harness.draft(title = "Created first"))
        harness.clock.advanceBy(1.minutes)
        val second = harness.create(harness.draft(title = "Created second"))
        val third = harness.create(harness.draft(title = "Created third"))

        harness.clock.advanceBy(10.minutes)
        complete(second)
        harness.clock.advanceBy(10.minutes)
        complete(third)
        harness.clock.advanceBy(10.minutes)
        complete(first)

        assertEquals(listOf(first.id, third.id, second.id), historyIds(harness.completedTasks()))
    }

    @Test
    fun equalCompletionTimesAreOrderedByTaskId() = runTest {
        val ids = listOf("c0000000-0000-4000-8000-000000000003", "a0000000-0000-4000-8000-000000000001", "b0000000-0000-4000-8000-000000000002")
        val queue = ArrayDeque(ids)
        harness.idFactory = { TaskId(queue.removeFirst()) }
        val tasks = ids.map { harness.create(harness.draft(title = "Same instant $it")) }

        tasks.forEach { complete(it) } // the clock does not move: every completion is the same millisecond

        assertEquals(ids.sorted().map(::TaskId), historyIds(harness.completedTasks()))
    }

    // AC-44: times, reopen, complete again, delete

    @Test
    fun historyTimeEqualsTheStoredCompletionTime() = runTest {
        harness.clock.now = Instant.parse("2026-12-05T10:15:30.987654321Z")
        val task = harness.create(harness.draft(title = "Precise"))

        val completed = complete(task)

        val stored = checkNotNull(harness.rawTask(task.id)?.completedAt)
        val fromHistory = harness.completedTasks().single().completedAt
        assertEquals(Instant.fromEpochMilliseconds(stored), fromHistory)
        assertEquals(fromHistory, completed.completedAt)
        assertEquals(fromHistory, repository.getTask(task.id)?.completedAt)
        assertEquals(Instant.parse("2026-12-05T10:15:30.987Z"), fromHistory)
    }

    @Test
    fun reopeningRemovesTheEntryAndKeepsTheTask() = runTest {
        val keep = harness.create(harness.draft(title = "Stays done"))
        val task = harness.create(harness.draft(title = "Reopened"))
        complete(keep)
        harness.clock.advanceBy(1.minutes)
        complete(task)
        harness.clock.advanceBy(1.minutes)

        val reopened = assertIs<TaskUpdated>(repository.reopenTask(task.id)).task

        assertNull(reopened.completedAt)
        assertEquals(listOf(keep.id), historyIds(harness.completedTasks()))
        assertNull(harness.rawTask(task.id)?.completedAt)
        assertEquals(reopened, repository.getTask(task.id))
    }

    @Test
    fun completingAgainShowsExactlyOneEntryAtTheNewTime() = runTest {
        val task = harness.create(harness.draft(title = "Twice"))
        val firstTime = checkNotNull(complete(task).completedAt)
        harness.clock.advanceBy(30.minutes)
        repository.reopenTask(task.id)
        harness.clock.advanceBy(30.minutes)

        val secondTime = checkNotNull(complete(task).completedAt)

        val history = harness.completedTasks()
        assertEquals(listOf(task.id), historyIds(history), "exactly one entry")
        assertEquals(secondTime, history.single().completedAt)
        assertNotEquals(firstTime, secondTime)
        assertEquals(harness.clock.now, secondTime)
    }

    @Test
    fun completingACompletedTaskKeepsItsOriginalTime() = runTest {
        val task = harness.create(harness.draft(title = "Done once"))
        val firstTime = checkNotNull(complete(task).completedAt)
        harness.clock.advanceBy(1.minutes)

        assertIs<TaskUnchanged>(repository.completeTask(task.id))

        assertEquals(firstTime, harness.completedTasks().single().completedAt)
    }

    @Test
    fun deletingRemovesTheEntry() = runTest {
        val keep = harness.create(harness.draft(title = "Keep"))
        val gone = harness.create(harness.draft(title = "Delete"))
        complete(keep)
        complete(gone)

        assertIs<TaskDeleted>(repository.deleteTask(gone.id))

        assertEquals(listOf(keep.id), historyIds(harness.completedTasks()))
    }

    @Test
    fun completedOccurrencesStayInHistoryAfterDeleteFollowing() = runTest {
        val first = harness.createWeekly("2026-12-04")
        harness.prepare("2026-12-04", "2026-12-25")
        val second = harness.taskOn("2026-12-11")
        val third = harness.taskOn("2026-12-18")
        complete(first)
        complete(third)

        repository.deleteTask(second.id, ChangeScope.THIS_AND_FOLLOWING)

        assertEquals(setOf(first.id, third.id), historyIds(harness.completedTasks()).toSet(), "completed occurrences are kept")
        assertNull(repository.getTask(second.id))
    }

    @Test
    fun movingACompletedTaskKeepsItsHistoryTime() = runTest {
        val task = harness.create(harness.draft(title = "Done", week = weekOf("2026-11-23")))
        val completed = complete(task)
        harness.clock.advanceBy(1.minutes)

        repository.moveTasks(setOf(task.id), weekOf("2026-12-07"))

        assertEquals(completed.completedAt, harness.completedTasks().single().completedAt)
    }

    @Test
    fun theHistoryFlowEmitsOnCollectionAndAfterEveryChange() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val task = harness.create(harness.draft(title = "Watched"))
        val recorder = FlowRecorder(scope, repository.observeCompleted())
        try {
            assertEquals(emptyList(), recorder.awaitMatching { true })

            complete(task)
            assertEquals(listOf(task.id), historyIds(recorder.awaitMatching { it.isNotEmpty() }))

            harness.clock.advanceBy(1.minutes)
            repository.reopenTask(task.id)
            assertEquals(emptyList(), recorder.awaitMatching { it.isEmpty() })

            harness.clock.advanceBy(1.minutes)
            complete(task)
            assertEquals(listOf(task.id), historyIds(recorder.awaitMatching { it.isNotEmpty() }))

            repository.deleteTask(task.id)
            assertEquals(emptyList(), recorder.awaitMatching { it.isEmpty() })
        } finally {
            recorder.cancel()
            scope.cancel()
        }
    }

    @Test
    fun historySurvivesReopeningTheDatabaseWithTheSameTimes() = runTest {
        val a = complete(harness.create(harness.draft(title = "A")))
        harness.clock.advanceBy(5.minutes)
        val b = complete(harness.createInbox("B"))

        harness.reopen()

        assertEquals(listOf(b, a), harness.completedTasks())
    }
}
