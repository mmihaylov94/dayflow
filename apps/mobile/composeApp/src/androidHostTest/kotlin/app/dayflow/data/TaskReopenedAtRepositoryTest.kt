package app.dayflow.data

import app.dayflow.task.DeadlineChoice
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * `reopened_at` (follow-up F001): only reopening a completed task sets it, to the reopen time; every other write keeps
 * it, and newly inserted rows start without one. It is what lets a late reminder tell a reopen from an edit.
 */
@RunWith(RobolectricTestRunner::class)
class TaskReopenedAtRepositoryTest {

    private val harness = RepositoryHarness() // clock: Sat 5 Dec 2026 09:00Z
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun now(): Instant = harness.clock.now

    private fun later() = harness.clock.advanceBy(1.hours)

    /** `reopened_at` as stored, epoch milliseconds, or null. */
    private suspend fun storedReopenedAt(id: TaskId): Long? =
        harness.database.rawRows("SELECT reopened_at FROM tasks WHERE id = '${id.value}'").single().single()?.toLong()

    private suspend fun stored(id: TaskId): Task = checkNotNull(repository.getTask(id))

    /** A completed-then-reopened task: its `reopenedAt` is the returned instant. */
    private suspend fun reopenedTask(): Pair<Task, Instant> {
        val task = harness.create(harness.draft(due = "2026-12-07"))
        later()
        assertIs<TaskUpdated>(repository.completeTask(task.id))
        later()
        val reopened = assertIs<TaskUpdated>(repository.reopenTask(task.id)).task
        assertEquals(now(), reopened.reopenedAt)
        return reopened to now()
    }

    // Set and start

    @Test
    fun reopeningSetsReopenedAtToTheClockTime() = runTest {
        val task = harness.create(harness.draft())
        later()
        repository.completeTask(task.id)
        later()

        val reopened = assertIs<TaskUpdated>(repository.reopenTask(task.id)).task

        assertEquals(now(), reopened.reopenedAt)
        assertEquals(now(), reopened.updatedAt)
        assertNull(reopened.completedAt)
        assertEquals(now(), stored(task.id).reopenedAt)
        assertEquals(now().toEpochMilliseconds(), storedReopenedAt(task.id))
    }

    @Test
    fun reopeningAgainMovesReopenedAtToTheLatestReopen() = runTest {
        val (task, first) = reopenedTask()
        later()
        repository.completeTask(task.id)
        later()

        val second = assertIs<TaskUpdated>(repository.reopenTask(task.id)).task

        assertEquals(now(), second.reopenedAt)
        assertTrue(second.reopenedAt!! > first)
    }

    @Test
    fun reopeningATaskThatWasNeverCompletedLeavesItNull() = runTest {
        val task = harness.create(harness.draft())
        later()

        assertIs<TaskUnchanged>(repository.reopenTask(task.id))

        assertNull(stored(task.id).reopenedAt)
        assertNull(storedReopenedAt(task.id))
    }

    @Test
    fun newTasksAndGeneratedOccurrencesStartWithoutReopenedAt() = runTest {
        harness.create(harness.draft(title = "One-off"))
        harness.createInbox()
        harness.createWeekly("2026-12-05")
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        val all = harness.tasks(from = "2026-11-30", to = "2027-01-31") + harness.inbox()

        assertTrue(all.size > 6, "the series generated occurrences: ${all.size}")
        assertTrue(all.all { it.reopenedAt == null })
        assertEquals(listOf(listOf("0")), harness.database.rawRows("SELECT COUNT(*) FROM tasks WHERE reopened_at IS NOT NULL"))
    }

    @Test
    fun completingATaskNeverSetsReopenedAt() = runTest {
        val task = harness.create(harness.draft())
        later()

        val completed = assertIs<TaskUpdated>(repository.completeTask(task.id)).task

        assertNull(completed.reopenedAt)
        assertNull(storedReopenedAt(task.id))
    }

    // Kept by every other write

    @Test
    fun completingAReopenedTaskKeepsItsReopenedAt() = runTest {
        val (task, reopenedAt) = reopenedTask()
        later()

        val completed = assertIs<TaskUpdated>(repository.completeTask(task.id)).task

        assertEquals(reopenedAt, completed.reopenedAt)
        assertEquals(now(), completed.completedAt)
        assertEquals(reopenedAt.toEpochMilliseconds(), storedReopenedAt(task.id))
    }

    @Test
    fun anEditOfNotesKeepsReopenedAt() = runTest {
        val (task, reopenedAt) = reopenedTask()
        later()

        val edited = assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(notes = "Ask about fees"), today = harness.clock.today())).task

        assertEquals("Ask about fees", edited.notes)
        assertEquals(now(), edited.updatedAt)
        assertEquals(reopenedAt, edited.reopenedAt)
        assertEquals(reopenedAt.toEpochMilliseconds(), storedReopenedAt(task.id))
    }

    @Test
    fun aReminderChangeKeepsReopenedAt() = runTest {
        val (task, reopenedAt) = reopenedTask()
        later()

        val edited = assertIs<TaskUpdated>(
            repository.editTask(task.id, draftOf(task).copy(reminderAt = at("2026-12-09T10:00")), today = harness.clock.today()),
        ).task

        assertEquals(at("2026-12-09T10:00"), edited.reminderAt)
        assertEquals(reopenedAt, edited.reopenedAt)
    }

    @Test
    fun movingToAnotherWeekKeepsReopenedAt() = runTest {
        val (task, reopenedAt) = reopenedTask()
        later()

        val next = checkNotNull(task.weekStart).next()
        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(task.id), next, mapOf(task.id to DeadlineChoice.SetTo(date("2026-12-14")))))

        val moved = result.moved.single()
        assertEquals(task.id, moved.id)
        assertEquals(task.weekStart!!.next(), moved.weekStart)
        assertEquals(reopenedAt, moved.reopenedAt)
        assertEquals(reopenedAt, stored(task.id).reopenedAt)
        assertEquals(reopenedAt.toEpochMilliseconds(), storedReopenedAt(task.id))
    }

    @Test
    fun movingToTheInboxKeepsReopenedAt() = runTest {
        val (task, reopenedAt) = reopenedTask()
        later()

        repository.moveTasks(setOf(task.id), null)

        val inInbox = stored(task.id)
        assertNull(inInbox.weekStart)
        assertEquals(reopenedAt, inInbox.reopenedAt)
    }

    @Test
    fun aThisAndFollowingSplitKeepsTheEditedRowsReopenedAt() = runTest {
        harness.createDaily("2026-12-05")
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        val eighth = harness.taskOn("2026-12-08")
        later()
        repository.completeTask(eighth.id)
        later()
        repository.reopenTask(eighth.id)
        val reopenedAt = now()
        later()

        val reopened = harness.taskOn("2026-12-08")
        assertEquals(reopenedAt, reopened.reopenedAt)
        val split = assertIs<TaskUpdated>(
            repository.editTask(reopened.id, draftOf(reopened).copy(title = "Vitamins"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals(eighth.id, split.id)
        assertEquals("Vitamins", split.title)
        assertNotNull(split.occurrence)
        assertEquals(reopenedAt, split.reopenedAt)
        assertEquals(reopenedAt, harness.taskOn("2026-12-08").reopenedAt)
        assertEquals(reopenedAt.toEpochMilliseconds(), storedReopenedAt(eighth.id))
        val others = harness.tasks().filter { it.id != eighth.id }
        assertTrue(others.all { it.reopenedAt == null }, "the other occurrences were never reopened")
    }

    @Test
    fun adoptingAReopenedStrayRowKeepsItsReopenedAt() = runTest {
        // Daily from 5 Dec; 8 Dec is completed, then 6 Dec and following become weekly, which leaves 8 Dec as a stray row of
        // the ended daily series. Reopen it, then 6 Dec and following back to daily: the daily series adopts the stray row.
        harness.createDaily("2026-12-05")
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        val eighth = harness.taskOn("2026-12-08")
        later()
        repository.completeTask(eighth.id)
        val sixth = harness.taskOn("2026-12-06")
        repository.editTask(sixth.id, draftOf(sixth).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())
        later()
        repository.reopenTask(eighth.id)
        val reopenedAt = now()
        assertEquals(reopenedAt, harness.taskOn("2026-12-08").reopenedAt)
        later()

        val weeklySixth = harness.taskOn("2026-12-06")
        assertIs<TaskUpdated>(
            repository.editTask(weeklySixth.id, draftOf(weeklySixth).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        )
        harness.prepare(today = "2026-12-10", through = "2026-12-20")

        val adopted = harness.taskOn("2026-12-08")
        assertEquals(eighth.id, adopted.id, "the row is kept, not replaced")
        assertEquals(harness.taskOn("2026-12-06").occurrence?.seriesId, adopted.occurrence?.seriesId, "and now belongs to the new series")
        assertEquals(reopenedAt, adopted.reopenedAt)
        assertEquals(reopenedAt.toEpochMilliseconds(), storedReopenedAt(eighth.id))
    }

    // Persistence

    @Test
    fun reopenedAtSurvivesReopeningTheDatabase() = runTest {
        val (task, reopenedAt) = reopenedTask()
        val neverReopened = harness.create(harness.draft(title = "Other"))

        harness.reopen()

        assertEquals(reopenedAt, stored(task.id).reopenedAt)
        assertEquals(reopenedAt.toEpochMilliseconds(), storedReopenedAt(task.id))
        assertNull(stored(neverReopened.id).reopenedAt)
        assertNull(storedReopenedAt(neverReopened.id))
    }
}
