package app.dayflow.data

import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A task's own reminder on the repository side (AC-46, AC-49 data side): stored as a local date and time to the
 * minute, independent of the week and the deadline, and the candidates the platform schedules from.
 */
@RunWith(RobolectricTestRunner::class)
class TaskReminderRepositoryTest {

    private val harness = RepositoryHarness() // Sat 5 Dec 2026, 09:00 UTC
    private val repository get() = harness.repository
    private val thisWeek = weekOf("2026-12-07")
    private val nextWeek = thisWeek.next()

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun create(reminder: String?, title: String = "Pay rent", due: String? = null, week: WeekStart = thisWeek) =
        harness.create(harness.reminderDraft(reminder, title = title, due = due, week = week))

    private suspend fun edit(task: Task, change: (TaskDraft) -> TaskDraft) =
        repository.editTask(task.id, change(draftOf(task)), today = harness.clock.today())

    private suspend fun candidates() = repository.reminderCandidates()

    // Setting, changing and removing

    @Test
    fun aReminderIsStoredAsLocalDateAndTimeToTheMinute() = runTest {
        val task = harness.create(
            harness.reminderDraft(null).copy(reminderAt = LocalDateTime(2026, 12, 9, 9, 30, 45, 123_000_000)),
        )

        assertEquals(at("2026-12-09T09:30"), task.reminderAt, "seconds and fractions are dropped")
        assertEquals("2026-12-09T09:30", harness.rawTask(task.id)?.reminderAt)
        assertEquals(task, repository.getTask(task.id))
    }

    @Test
    fun aTaskWithoutAReminderHasNullInTheColumn() = runTest {
        val task = create(null)

        assertNull(task.reminderAt)
        assertNull(harness.rawTask(task.id)?.reminderAt)
    }

    @Test
    fun aReminderCanBeSetChangedAndRemovedAndEachChangeIsASave() = runTest {
        val task = create(null)

        harness.clock.advanceBy(1.minutes)
        val set = assertIs<TaskUpdated>(edit(task) { it.copy(reminderAt = at("2026-12-09T09:00")) }).task
        assertEquals(at("2026-12-09T09:00"), set.reminderAt)
        assertEquals(harness.clock.now, set.updatedAt)

        harness.clock.advanceBy(1.minutes)
        val changed = assertIs<TaskUpdated>(edit(set) { it.copy(reminderAt = at("2026-12-10T18:45")) }).task
        assertEquals(at("2026-12-10T18:45"), changed.reminderAt)
        assertEquals("2026-12-10T18:45", harness.rawTask(task.id)?.reminderAt)

        harness.clock.advanceBy(1.minutes)
        val removed = assertIs<TaskUpdated>(edit(changed) { it.copy(reminderAt = null) }).task
        assertNull(removed.reminderAt)
        assertNull(harness.rawTask(task.id)?.reminderAt)
        assertEquals(removed, repository.getTask(task.id))
    }

    @Test
    fun savingTheSameReminderWritesNothing() = runTest {
        val task = create("2026-12-09T09:00")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(5.minutes)

        assertIs<TaskUnchanged>(edit(task) { it })
        assertIs<TaskUnchanged>(edit(task) { it.copy(reminderAt = LocalDateTime(2026, 12, 9, 9, 0, 59)) })

        assertEquals(before, harness.rawSnapshot(), "a different second of the same minute is not a change")
    }

    @Test
    fun aReminderSurvivesReopeningTheDatabase() = runTest {
        val task = create("2026-12-09T09:00")

        harness.reopen()

        assertEquals(task, harness.repository.getTask(task.id))
        assertEquals(listOf(task.id), harness.repository.reminderCandidates().map { it.id })
    }

    // Independence of week and deadline

    @Test
    fun changingTheWeekOrTheDeadlineKeepsTheReminder() = runTest {
        val task = create("2026-12-09T09:00", due = "2026-12-10")

        // The week rule (AC-95): the week and the deadline must change together; an edit never shifts the reminder.
        val otherWeek = assertIs<TaskUpdated>(edit(task) { it.copy(weekStart = nextWeek, dueDate = date("2026-12-16")) }).task
        assertEquals(at("2026-12-09T09:00"), otherWeek.reminderAt)
        assertEquals(nextWeek, otherWeek.weekStart)

        val otherDue = assertIs<TaskUpdated>(edit(otherWeek) { it.copy(dueDate = date("2026-12-17")) }).task
        assertEquals(at("2026-12-09T09:00"), otherDue.reminderAt)
        assertEquals(date("2026-12-17"), otherDue.dueDate)

        val noDue = assertIs<TaskUpdated>(edit(otherDue) { it.copy(dueDate = null) }).task
        assertEquals(at("2026-12-09T09:00"), noDue.reminderAt)

        val inbox = assertIs<TaskUpdated>(edit(noDue) { it.copy(weekStart = null) }).task
        assertEquals(at("2026-12-09T09:00"), inbox.reminderAt)
        assertEquals(inbox, repository.getTask(task.id))
    }

    @Test
    fun movingTasksNeverChangesTheirReminders() = runTest {
        val plain = create("2026-12-09T09:00", due = "2026-12-10")
        val inbox = harness.createInbox("Inbox", reminder = "2026-12-12T08:00")

        repository.moveTasks(setOf(plain.id, inbox.id), nextWeek)
        repository.moveTasks(setOf(plain.id), null)

        assertEquals(at("2026-12-09T09:00"), repository.getTask(plain.id)?.reminderAt)
        assertEquals(at("2026-12-12T08:00"), repository.getTask(inbox.id)?.reminderAt)
    }

    @Test
    fun changingTheReminderKeepsTheWeekAndTheDeadline() = runTest {
        val task = create("2026-12-09T09:00", due = "2026-12-10")

        val changed = assertIs<TaskUpdated>(edit(task) { it.copy(reminderAt = at("2026-12-08T07:30")) }).task

        assertEquals(thisWeek, changed.weekStart)
        assertEquals(date("2026-12-10"), changed.dueDate)
    }

    @Test
    fun aOneOffReminderMayBeFarFromTheDeadline() = runTest {
        val far = create("2027-03-01T08:00", due = "2026-12-10")
        val noDue = create("2026-12-20T08:00", title = "No deadline")

        assertEquals(at("2027-03-01T08:00"), repository.getTask(far.id)?.reminderAt)
        assertEquals(at("2026-12-20T08:00"), repository.getTask(noDue.id)?.reminderAt)
    }

    @Test
    fun completingAndReopeningNeverChangeTheStoredReminder() = runTest {
        val task = create("2026-12-09T09:00")

        repository.completeTask(task.id)
        assertEquals(at("2026-12-09T09:00"), repository.getTask(task.id)?.reminderAt)
        repository.reopenTask(task.id)
        assertEquals(at("2026-12-09T09:00"), repository.getTask(task.id)?.reminderAt)
    }

    // Candidates

    @Test
    fun candidatesAreUnfinishedRemindersInAnyWeekOrInbox() = runTest {
        val late = create("2026-12-20T08:00", title = "Late")
        val early = create("2026-12-08T08:00", title = "Early", week = nextWeek)
        val inbox = harness.createInbox("Inbox", reminder = "2026-12-12T08:00")
        create(null, title = "No reminder")
        val done = create("2026-12-09T08:00", title = "Done")
        repository.completeTask(done.id)
        val deleted = create("2026-12-10T08:00", title = "Deleted")
        repository.deleteTask(deleted.id)

        assertEquals(listOf(early.id, inbox.id, late.id), candidates().map { it.id })
        assertEquals(candidates(), awaitMatching(repository.observeReminderCandidates()) { true })
    }

    @Test
    fun candidatesWithTheSameReminderAreOrderedByTaskId() = runTest {
        val ids = listOf("b0000000-0000-4000-8000-000000000002", "a0000000-0000-4000-8000-000000000001")
        val queue = ArrayDeque(ids)
        harness.idFactory = { TaskId(queue.removeFirst()) }
        ids.forEach { create("2026-12-09T09:00", title = "Same minute $it") }

        assertEquals(ids.sorted(), candidates().map { it.id.value })
    }

    @Test
    fun completingRemovesTheCandidateAndReopeningRestoresIt() = runTest {
        val task = create("2026-12-09T09:00")
        assertEquals(listOf(task.id), candidates().map { it.id })

        repository.completeTask(task.id)
        assertEquals(emptyList(), candidates())

        repository.reopenTask(task.id)
        assertEquals(
            listOf(task.id to task.reminderAt),
            candidates().map { it.id to it.reminderAt },
            "the stored value is still there; whether it fires is the planner's decision",
        )
    }

    @Test
    fun deletingOrClearingTheReminderRemovesTheCandidate() = runTest {
        val deleted = create("2026-12-09T09:00", title = "Delete me")
        val cleared = create("2026-12-09T10:00", title = "Clear me")
        val kept = create("2026-12-09T11:00", title = "Keep me")

        assertIs<TaskDeleted>(repository.deleteTask(deleted.id))
        edit(cleared) { it.copy(reminderAt = null) }

        assertEquals(listOf(kept.id), candidates().map { it.id })
    }

    @Test
    fun theCandidateFlowFollowsEveryChange() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val task = create("2026-12-09T09:00")
        val recorder = FlowRecorder(scope, repository.observeReminderCandidates())
        try {
            assertEquals(listOf(task.id), recorder.awaitMatching { true }.map { it.id })

            repository.completeTask(task.id)
            assertEquals(emptyList(), recorder.awaitMatching { it.isEmpty() })

            harness.clock.advanceBy(1.minutes)
            repository.reopenTask(task.id)
            assertEquals(listOf(task.id), recorder.awaitMatching { it.isNotEmpty() }.map { it.id })

            harness.clock.advanceBy(1.minutes)
            val reminded = checkNotNull(repository.getTask(task.id))
            edit(reminded) { it.copy(reminderAt = at("2026-12-11T09:00")) }
            assertEquals(
                listOf(at("2026-12-11T09:00")),
                recorder.awaitMatching { list -> list.any { it.reminderAt == at("2026-12-11T09:00") } }.map { it.reminderAt },
            )

            harness.clock.advanceBy(1.minutes)
            repository.deleteTask(task.id)
            assertEquals(emptyList(), recorder.awaitMatching { it.isEmpty() })
        } finally {
            recorder.cancel()
            scope.cancel()
        }
    }

    @Test
    fun readingCandidatesWritesNothing() = runTest {
        create("2026-12-09T09:00")
        harness.createWeekly("2026-12-11")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(5.minutes)

        candidates()
        awaitMatching(repository.observeReminderCandidates()) { true }
        repository.hasActiveReminderTemplate(date("2026-12-05"))

        assertEquals(before, harness.rawSnapshot())
    }

    // Review finding 3: a checklist tick re-runs the query but must not re-run the reminder reconciliation

    private suspend fun reminderChecklistTask(vararg items: String): Task =
        harness.create(harness.reminderDraft("2026-12-09T09:00", title = "Trip").withChecklist(*items))

    @Test
    fun candidatesNeverCarryChecklistProgress() = runTest {
        val task = reminderChecklistTask("Bread", "Milk")
        harness.tick(harness.checklist(task.id).first())

        assertEquals(listOf(task.id), candidates().map { it.id })
        assertNull(candidates().single().checklistProgress)
        assertNull(awaitMatching(repository.observeReminderCandidates()) { true }.single().checklistProgress)
    }

    @Test
    fun aTickThatLeavesTheTaskUnfinishedDoesNotEmitTheCandidateFlow() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val task = reminderChecklistTask("Bread", "Eggs", "Milk")
        val recorder = FlowRecorder(scope, repository.observeReminderCandidates())
        try {
            assertEquals(listOf(task.id), recorder.awaitMatching { true }.map { it.id })
            val items = harness.checklist(task.id)

            harness.tick(items[0])
            harness.tick(items[1])
            harness.tick(items[1], checked = false)
            // A change that does alter the list. The next emission must be this one, so no tick emitted before it.
            harness.clock.advanceBy(1.minutes)
            val sentinel = create("2026-12-10T09:00", title = "Sentinel")

            val next = recorder.awaitMatching { true }
            assertEquals(setOf(task.id, sentinel.id), next.map { it.id }.toSet())
            assertTrue(next.all { it.checklistProgress == null })
        } finally {
            recorder.cancel()
            scope.cancel()
        }
    }

    @Test
    fun aCompletingTickEmitsTheCandidateFlowWithoutTheTask() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val task = reminderChecklistTask("Bread", "Milk")
        val recorder = FlowRecorder(scope, repository.observeReminderCandidates())
        try {
            recorder.awaitMatching { true }
            val items = harness.checklist(task.id)
            harness.tick(items[0])

            harness.tick(items[1])

            assertEquals(emptyList(), recorder.awaitMatching { true })
            assertEquals(emptyList(), candidates())
        } finally {
            recorder.cancel()
            scope.cancel()
        }
    }

    @Test
    fun aReopeningUntickEmitsTheCandidateFlowWithTheTaskAgain() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val task = reminderChecklistTask("Bread", "Milk")
        val items = harness.checklist(task.id)
        items.forEach { harness.tick(it) }
        assertEquals(emptyList(), candidates(), "completed by the last tick")
        val recorder = FlowRecorder(scope, repository.observeReminderCandidates())
        try {
            assertEquals(emptyList(), recorder.awaitMatching { true })
            harness.clock.advanceBy(1.minutes)

            harness.tick(items[0], checked = false)

            val reopened = recorder.awaitMatching { true }
            assertEquals(listOf(task.id), reopened.map { it.id })
            assertNull(reopened.single().checklistProgress)
            assertEquals(task.reminderAt, reopened.single().reminderAt)
        } finally {
            recorder.cancel()
            scope.cancel()
        }
    }
}
