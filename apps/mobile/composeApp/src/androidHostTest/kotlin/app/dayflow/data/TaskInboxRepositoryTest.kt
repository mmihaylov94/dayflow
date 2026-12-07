package app.dayflow.data

import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Inbox on the repository side (AC-35 to AC-38): a task with no week is stored with a NULL week, sits in no week
 * list, shows in the cross-week due query, keeps every field when it is scheduled, and the preconditions that keep a
 * repeating or series-linked task out of the Inbox fire before anything is written.
 */
@RunWith(RobolectricTestRunner::class)
class TaskInboxRepositoryTest {

    private val harness = RepositoryHarness() // clock: Sat 5 Dec 2026, 09:00 UTC
    private val repository get() = harness.repository
    private val thisWeek = weekOf("2026-12-07")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    /** Every task in the weekly lists from 2 Nov 2026 to 28 Feb 2027. */
    private suspend fun everyWeekListed() = harness.tasks(from = "2026-11-02", to = "2027-02-28")

    // AC-35: storing a week-less task

    @Test
    fun aWeeklessTaskIsStoredWithANullWeekAndListedInTheInbox() = runTest {
        val task = harness.createInbox(title = "Call the bank", notes = "Ask about the card\nBring ID")

        assertNull(task.weekStart)
        assertTrue(task.isInInbox)
        assertNull(harness.rawTask(task.id)?.weekStart, "week_start is SQL NULL")
        assertEquals(task, repository.getTask(task.id))
        assertEquals(listOf(task), harness.inbox())
    }

    @Test
    fun anInboxTaskIsInNoWeekListAndNoReview() = runTest {
        val inbox = harness.createInbox(title = "Someday")
        val scheduled = harness.create(harness.draft(title = "Planned", week = thisWeek))

        assertEquals(listOf(scheduled), everyWeekListed())
        assertEquals(listOf(scheduled), harness.weekTasks(thisWeek))
        assertEquals(
            listOf(scheduled.id),
            harness.unfinishedBefore(weekOf("2099-01-04")).map { it.id },
            "the review lists the week-assigned task and never the Inbox task",
        )
        assertEquals(listOf(inbox), harness.inbox())
    }

    @Test
    fun anInboxTaskSurvivesReopeningTheDatabase() = runTest {
        val task = harness.createInbox(title = "Survive", notes = "kept", due = "2026-12-20", reminder = "2026-12-19T09:00")

        harness.reopen()

        assertEquals(task, harness.repository.getTask(task.id))
        assertEquals(listOf(task), harness.inbox())
        assertNull(harness.rawTask(task.id)?.weekStart)
    }

    @Test
    fun theInboxOrdersDueFirstThenUndatedThenCompleted() = runTest {
        harness.clock.advanceBy(1.minutes)
        val undated = harness.createInbox(title = "Undated")
        harness.clock.advanceBy(1.minutes)
        val later = harness.createInbox(title = "Later", due = "2026-12-30")
        harness.clock.advanceBy(1.minutes)
        val sooner = harness.createInbox(title = "Sooner", due = "2026-12-08")
        harness.clock.advanceBy(1.minutes)
        val done = harness.createInbox(title = "Done", due = "2026-12-01")
        repository.completeTask(done.id)
        val completed = checkNotNull(repository.getTask(done.id))

        assertEquals(listOf(sooner, later, undated, completed), harness.inbox())
        assertTrue(harness.inbox().last().isCompleted, "a completed Inbox task stays in the Inbox list")
    }

    // AC-37: the due overview

    @Test
    fun aDueInboxTaskAppearsInTheDueOverviewAndInNoWeekList() = runTest {
        val today = harness.createInbox(title = "Due today", due = "2026-12-05")
        val overdue = harness.createInbox(title = "Overdue", due = "2026-12-01")
        val future = harness.createInbox(title = "Next month", due = "2027-01-15")
        val undated = harness.createInbox(title = "No deadline")
        val scheduledDue = harness.create(harness.draft(title = "Scheduled", due = "2026-12-04"))

        val overview = harness.dueThrough("2026-12-05")

        assertEquals(listOf(overdue, scheduledDue, today).map { it.id }, overview.map { it.id }, "due order: date, then creation")
        assertTrue(future.id !in overview.map { it.id } && undated.id !in overview.map { it.id })
        assertEquals(listOf(scheduledDue), everyWeekListed(), "no Inbox task is in any week list")
    }

    @Test
    fun completingADueInboxTaskLeavesTheOverviewNotTheInbox() = runTest {
        val task = harness.createInbox(title = "Due today", due = "2026-12-05")
        assertEquals(listOf(task.id), harness.dueThrough("2026-12-05").map { it.id })

        repository.completeTask(task.id)

        assertEquals(emptyList(), harness.dueThrough("2026-12-05"))
        assertEquals(listOf(task.id), harness.inbox().map { it.id })
        assertNull(harness.inbox().single().weekStart)
    }

    // AC-36: scheduling

    @Test
    fun movingAnInboxTaskToAWeekKeepsEveryFieldAndTheRowCount() = runTest {
        val inbox = harness.createInbox(
            title = "Plan the trip",
            notes = "Flights\n\nHotel",
            due = "2026-12-10", // inside the destination week, so the move needs no deadline choice
            reminder = "2026-12-09T10:00",
        )
        val other = harness.createInbox(title = "Stays")
        val before = harness.rawTasks()
        harness.clock.advanceBy(5.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(inbox.id), thisWeek))

        assertEquals(listOf(inbox.copy(weekStart = thisWeek, updatedAt = harness.clock.now)), result.moved)
        val after = harness.rawTasks()
        assertEquals(before.size, after.size)
        assertEquals(before.getValue(inbox.id.value).copy(weekStart = thisWeek.toString(), updatedAt = harness.clock.now.toEpochMilliseconds()), after[inbox.id.value])
        assertEquals(before[other.id.value], after[other.id.value], "the other Inbox task is untouched")
        assertEquals(listOf(inbox.id), harness.weekTasks(thisWeek).map { it.id })
        assertEquals(listOf(other.id), harness.inbox().map { it.id })
    }

    @Test
    fun schedulingThroughTheEditorKeepsTheIdAndCompletion() = runTest {
        val inbox = harness.createInbox(title = "Plan", due = "2026-12-10", reminder = "2026-12-09T10:00")
        repository.completeTask(inbox.id)
        val completed = checkNotNull(repository.getTask(inbox.id))
        harness.clock.advanceBy(1.minutes)

        val scheduled = assertIs<TaskUpdated>(repository.editTask(inbox.id, draftOf(completed).copy(weekStart = thisWeek), today = harness.clock.today())).task

        assertEquals(inbox.id, scheduled.id)
        assertEquals(thisWeek, scheduled.weekStart)
        assertEquals(completed.completedAt, scheduled.completedAt)
        assertEquals(completed.createdAt, scheduled.createdAt)
        assertEquals(completed.reminderAt, scheduled.reminderAt)
        assertEquals(completed.dueDate, scheduled.dueDate)
        assertEquals(1, harness.rawTasks().size)
        assertEquals(emptyList(), harness.inbox())
    }

    @Test
    fun savingAWeekTaskToNoWeekMovesItToTheInbox() = runTest {
        val task = harness.create(harness.draft(title = "Park it", due = "2026-12-10", week = thisWeek, notes = "n"))
        harness.clock.advanceBy(1.minutes)

        val parked = assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(weekStart = null), today = harness.clock.today())).task

        assertNull(parked.weekStart)
        assertEquals(task.copy(weekStart = null, updatedAt = harness.clock.now), parked)
        assertEquals(emptyList(), harness.weekTasks(thisWeek))
        assertEquals(listOf(parked), harness.inbox())
    }

    // AC-38: preconditions fire before any write

    @Test
    fun aWeeklessRepeatingDraftIsRejectedBeforeWriting() = runTest {
        var idCalls = 0
        harness.idFactory = { idCalls++; TaskId.random() }
        val draft = harness.inboxDraft(title = "Water plants", due = "2026-12-11").copy(repeat = RepeatSchedule(RepeatRule.WEEKLY))

        assertFailsWith<IllegalArgumentException> { repository.createTask(draft, harness.clock.today(), TaskId.random()) }

        assertEquals(emptyMap(), harness.rawTasks())
        assertEquals(emptyList(), harness.series())
        assertEquals(0, idCalls, "no id was generated")
    }

    @Test
    fun aRepeatOnAWeeklessInboxTaskIsRejectedAndNothingChanges() = runTest {
        val inbox = harness.createInbox(title = "Water plants", due = "2026-12-11")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> {
            repository.editTask(inbox.id, draftOf(inbox).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today())
        }

        assertEquals(before, harness.rawSnapshot())
        assertEquals(inbox, repository.getTask(inbox.id))
    }

    @Test
    fun aRepeatWithTheFirstDueWeekSavesTheInboxTaskAsAnOccurrence() = runTest {
        val inbox = harness.createInbox(title = "Water plants", due = "2026-12-11", reminder = "2026-12-10T18:00")
        val week = weekOf("2026-12-11")

        val saved = assertIs<TaskUpdated>(
            repository.editTask(inbox.id, draftOf(inbox).copy(weekStart = week, repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today()),
        ).task

        assertEquals(inbox.id, saved.id)
        assertEquals(week, saved.weekStart)
        assertNotNull(saved.occurrence)
        assertEquals(RepeatRule.WEEKLY, saved.occurrence?.rule)
        assertEquals(emptyList(), harness.inbox())
        assertEquals(listOf(saved), harness.weekTasks(week))
    }

    @Test
    fun aSeriesTaskCannotBeSavedToNoWeekAndNothingChanges() = runTest {
        val weekly = harness.createWeekly("2026-12-11")
        harness.prepare("2026-12-05", "2026-12-25")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        ChangeScope.entries.forEach { scope ->
            assertFailsWith<IllegalArgumentException>("$scope") {
                repository.editTask(weekly.id, draftOf(weekly).copy(weekStart = null), scope, harness.clock.today())
            }
        }
        assertFailsWith<IllegalArgumentException>("without a repeat") {
            repository.editTask(weekly.id, draftOf(weekly).copy(weekStart = null, repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())
        }

        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun aTaskOfAStoppedSeriesStillCannotLeaveItsWeek() = runTest {
        val weekly = harness.createWeekly("2026-12-11")
        harness.prepare("2026-12-05", "2026-12-25")
        val stopped = assertIs<TaskUpdated>(
            repository.editTask(weekly.id, draftOf(weekly).copy(repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task
        assertNotNull(stopped.occurrence)
        assertTrue(!stopped.isRecurring)
        val before = harness.rawSnapshot()

        assertFailsWith<IllegalArgumentException> { repository.editTask(stopped.id, draftOf(stopped).copy(weekStart = null), today = harness.clock.today()) }

        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun theWeeklessPreconditionWinsOverInvalidInputAndMissingTask() = runTest {
        val weekly = harness.createWeekly("2026-12-11")
        val missing = TaskId("00000000-0000-4000-8000-000000000000")

        // A precondition violation wins over a rejected title (C-8), whether the task exists or not.
        assertFailsWith<IllegalArgumentException> {
            repository.editTask(weekly.id, draftOf(weekly).copy(title = "  ", weekStart = null), today = harness.clock.today())
        }
        assertFailsWith<IllegalArgumentException> {
            repository.editTask(missing, harness.inboxDraft(due = "2026-12-11").copy(repeat = RepeatSchedule(RepeatRule.DAILY)), today = harness.clock.today())
        }
        // With no violation the same invalid title is a normal rejection.
        assertIs<TaskInputRejected>(repository.editTask(weekly.id, draftOf(weekly).copy(title = "  "), today = harness.clock.today()))
    }
}
