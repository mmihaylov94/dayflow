package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Deadlines on stored tasks: the due field, the cross-week due query and the repeat precondition (D1, D2, O2, AC-24;
 * since plan revision 003 section A a repeat needs a week, not a deadline).
 * Since plan 003 a deadline of a task with a week lies in that week (AC-95), so the cross-week reads use an Inbox task
 * or a grandfathered raw row ([insertLegacyRow]); the rule itself is covered by [TaskDeadlineWeekRepositoryTest].
 */
@RunWith(RobolectricTestRunner::class)
class TaskDeadlineRepositoryTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val thisWeek = WeekStart.containing(date("2026-11-30")) // 30 Nov to 6 Dec; contains today, Sat 5 Dec 2026
    private val nextWeek = thisWeek.next() // 7 to 13 Dec

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun dueThrough(day: String) = awaitMatching(repository.observeUnfinishedDueThrough(date(day))) { true }

    private suspend fun week(week: WeekStart) = awaitMatching(repository.observeWeek(week)) { true }

    // Storing a deadline

    @Test
    fun createStoresTheDueDateAndNoSeries() = runTest {
        val task = harness.create(harness.draft(due = "2026-12-11"))

        assertEquals(date("2026-12-11"), task.dueDate)
        assertNull(task.occurrence)
        assertEquals(task, repository.getTask(task.id))
        assertEquals(listOf(task), week(WeekStart.containing(date("2026-12-11"))))
    }

    @Test
    fun aTaskWithOnlyAWeekHasNoDueDate() = runTest {
        val task = harness.create(harness.draft(week = thisWeek))

        assertNull(task.dueDate)
        assertNull(repository.getTask(task.id)?.dueDate)
    }

    @Test
    fun aTaskWithAWeekCannotHaveADeadlineInAnotherWeek() = runTest {
        // Supersedes "week and due date are independent" (D-34): the deadline must lie in the week.
        val rejected = repository.createTask(harness.draft(due = "2026-12-05", week = nextWeek), harness.clock.today(), TaskId.random())

        assertEquals(TaskInputRejected(listOf(TaskInputError.DueOutsideWeek(nextWeek, date("2026-12-05")))), rejected)
        assertEquals(emptyList(), week(nextWeek))
        assertEquals(emptyList(), harness.tasks())
    }

    @Test
    fun anInboxTaskKeepsAnyDeadlineIndependentOfWeeks() = runTest {
        val task = harness.createInbox(title = "Pay rent", due = "2026-12-05")

        assertNull(task.weekStart)
        assertEquals(date("2026-12-05"), task.dueDate)
        assertEquals(emptyList(), week(thisWeek))
        assertEquals(emptyList(), week(nextWeek))
    }

    @Test
    fun editingTheDueDateInsideTheWeekKeepsItAndMovingNeedsAFittingDeadline() = runTest {
        val task = harness.create(harness.draft(due = "2026-12-08", week = nextWeek))
        harness.clock.advanceBy(1.minutes)

        val dueMoved = assertIs<TaskUpdated>(repository.editTask(task.id, harness.draft(due = "2026-12-12", week = nextWeek), today = harness.clock.today())).task
        assertEquals(nextWeek, dueMoved.weekStart)
        assertEquals(date("2026-12-12"), dueMoved.dueDate)
        assertEquals(harness.clock.now, dueMoved.updatedAt)

        harness.clock.advanceBy(1.minutes)
        val refused = repository.editTask(task.id, harness.draft(due = "2026-12-12", week = thisWeek), today = harness.clock.today())
        assertEquals(TaskInputRejected(listOf(TaskInputError.DueOutsideWeek(thisWeek, date("2026-12-12")))), refused)
        assertEquals(dueMoved, repository.getTask(task.id), "a rejected edit wrote nothing")

        val weekMoved = assertIs<TaskUpdated>(repository.editTask(task.id, harness.draft(due = "2026-12-04", week = thisWeek), today = harness.clock.today())).task
        assertEquals(thisWeek, weekMoved.weekStart)
        assertEquals(date("2026-12-04"), weekMoved.dueDate)
        assertEquals(weekMoved, repository.getTask(task.id))
    }

    @Test
    fun aDueDateChangeIsAChangeAndTheSameDueDateIsUnchanged() = runTest {
        val task = harness.create(harness.draft(due = "2026-12-05", week = thisWeek))
        harness.clock.advanceBy(5.minutes)

        assertEquals(TaskUnchanged(task), repository.editTask(task.id, harness.draft(due = "2026-12-05", week = thisWeek), today = harness.clock.today()))
        assertIs<TaskUpdated>(repository.editTask(task.id, harness.draft(due = "2026-12-06", week = thisWeek), today = harness.clock.today()))
    }

    @Test
    fun theDueDateCanBeClearedAndAddedLater() = runTest {
        val task = harness.create(harness.draft(due = "2026-12-05", week = thisWeek))

        val cleared = assertIs<TaskUpdated>(repository.editTask(task.id, harness.draft(week = thisWeek), today = harness.clock.today())).task
        assertNull(cleared.dueDate)
        assertEquals(emptyList(), dueThrough("2026-12-31"))

        val dated = assertIs<TaskUpdated>(repository.editTask(task.id, harness.draft(due = "2026-12-03", week = thisWeek), today = harness.clock.today())).task
        assertEquals(date("2026-12-03"), dated.dueDate)
    }

    @Test
    fun completingAndReopeningKeepTheDueDate() = runTest {
        val task = harness.create(harness.draft(due = "2026-12-03", week = thisWeek))

        val done = assertIs<TaskUpdated>(repository.completeTask(task.id)).task
        assertEquals(date("2026-12-03"), done.dueDate)
        val reopened = assertIs<TaskUpdated>(repository.reopenTask(task.id)).task
        assertEquals(date("2026-12-03"), reopened.dueDate)
    }

    // observeUnfinishedDueThrough (O2)

    @Test
    fun dueQueryFindsAnInboxTaskAndAGrandfatheredTaskAssignedToAnotherWeek() = runTest {
        val inInbox = harness.createInbox(title = "Pay rent", due = "2026-12-05")
        val grandfathered = harness.insertLegacyRow("00000000-0000-4000-8000-0000000000a1", week = nextWeek.toString(), due = "2026-12-04", title = "Old mismatch")
        val inThisWeek = harness.create(harness.draft(title = "Call mum", week = thisWeek))

        assertEquals(listOf(grandfathered, inInbox), dueThrough("2026-12-05"), "found whatever the assigned week, ordered by due date")
        assertEquals(listOf(inThisWeek), week(thisWeek))
        assertEquals(listOf(grandfathered), week(nextWeek))
        assertEquals(listOf(inInbox), harness.inbox())
    }

    @Test
    fun theDueQueryIsInclusiveAndFindsOverdueTasksFromAnyWeek() = runTest {
        val overdue = harness.create(harness.draft(title = "Overdue", due = "2026-11-12", week = WeekStart.containing(date("2026-11-12"))))
        val today = harness.create(harness.draft(title = "Today", due = "2026-12-05", week = thisWeek))
        harness.create(harness.draft(title = "Tomorrow", due = "2026-12-06", week = thisWeek))
        harness.create(harness.draft(title = "Undated", week = thisWeek))

        assertEquals(listOf(overdue, today), dueThrough("2026-12-05"))
    }

    @Test
    fun dueQueryLeavesOutCompletedUntilReopened() = runTest {
        val done = harness.create(harness.draft(due = "2026-12-01", week = thisWeek))
        val open = harness.create(harness.draft(due = "2026-12-02", week = thisWeek))
        assertIs<TaskUpdated>(repository.completeTask(done.id))

        assertEquals(listOf(open), dueThrough("2026-12-05"))

        val reopened = assertIs<TaskUpdated>(repository.reopenTask(done.id)).task
        assertEquals(listOf(reopened, open), dueThrough("2026-12-05"))
    }

    @Test
    fun theDueQueryIsOrderedByDueDateThenIdNotCreationTime() = runTest {
        // V2 (U1, B19): the plan order breaks ties on day, priority and time by id; the creation time plays no part.
        val laterDue = harness.create(harness.draft(title = "Later", due = "2026-12-04", week = thisWeek))
        harness.clock.advanceBy(1.minutes)
        val earlierDueCreatedSecond = harness.createInbox(title = "B", due = "2026-12-01")
        harness.clock.advanceBy(1.minutes)
        val earlierDueCreatedThird = harness.create(harness.draft(title = "C", due = "2026-12-01", week = thisWeek))

        assertEquals(
            listOf(earlierDueCreatedSecond, earlierDueCreatedThird).sortedBy { it.id.value } + laterDue,
            dueThrough("2026-12-05"),
        )
    }

    @Test
    fun theDueQueryTiesOnCreationTimeAreBrokenById() = runTest {
        val ids = ArrayDeque(listOf(TaskId("b0000000-0000-4000-8000-000000000000"), TaskId("a0000000-0000-4000-8000-000000000000")))
        harness.idFactory = { ids.removeFirst() }
        val first = harness.create(harness.draft(title = "First created", due = "2026-12-01", week = thisWeek))
        val second = harness.create(harness.draft(title = "Second created", due = "2026-12-01", week = thisWeek))

        assertEquals(listOf(second, first), dueThrough("2026-12-05"))
    }

    @Test
    fun theDueQueryFollowsEditsCompletionAndDeletes() = runTest {
        val task = harness.createInbox(title = "Later", due = "2026-12-20")
        val flow = FlowRecorder(CoroutineScope(Dispatchers.Default), repository.observeUnfinishedDueThrough(date("2026-12-05")))
        try {
            assertEquals(emptyList(), flow.awaitMatching { true })

            repository.editTask(task.id, harness.draft(due = "2026-12-04", week = thisWeek), today = harness.clock.today())
            assertEquals(listOf(date("2026-12-04")), flow.awaitMatching { it.isNotEmpty() }.map { it.dueDate })

            repository.completeTask(task.id)
            assertEquals(emptyList(), flow.awaitMatching { it.isEmpty() })

            repository.reopenTask(task.id)
            flow.awaitMatching { it.size == 1 }
            assertEquals(TaskDeleted(task.id), repository.deleteTask(task.id))
            assertEquals(emptyList(), flow.awaitMatching { it.isEmpty() })
        } finally {
            flow.cancel()
        }
    }

    // Preconditions (C-8)

    /** A repeating draft with no week (the Inbox), [due] optional. Since plan revision 003 a repeat needs only a week. */
    private fun weeklessRepeat(title: String = "Water plants", due: String? = null, rule: RepeatRule = RepeatRule.WEEKLY, categoryId: String? = TestCategories.RANDOM.id.value) =
        TaskDraft(title, categoryId?.let(::CategoryId), null, null, due?.let(::date), RepeatSchedule(rule))

    @Test
    fun aRepeatWithoutAWeekThrowsAndWritesNothing() = runTest {
        var idCalls = 0
        harness.idFactory = { idCalls++; TaskId.random() }

        assertFailsWith<IllegalArgumentException> {
            repository.createTask(weeklessRepeat(), harness.clock.today(), TaskId.random())
        }
        assertFailsWith<IllegalArgumentException> {
            repository.createTask(weeklessRepeat(due = "2026-12-05"), harness.clock.today(), TaskId.random())
        }

        assertEquals(0, idCalls)
        assertEquals(emptyList(), harness.tasks())
        assertEquals(emptyList(), harness.inbox())
        assertEquals(emptyList(), harness.series())
    }

    @Test
    fun repeatPreconditionComesBeforeValidationAndLookup() = runTest {
        val missing = TaskId.random()

        assertFailsWith<IllegalArgumentException> {
            repository.editTask(missing, weeklessRepeat(rule = RepeatRule.DAILY), today = harness.clock.today())
        }
        assertFailsWith<IllegalArgumentException> {
            repository.createTask(weeklessRepeat(title = "   ", rule = RepeatRule.DAILY), harness.clock.today(), TaskId.random())
        }
        assertFailsWith<IllegalArgumentException> {
            repository.editTask(
                missing,
                weeklessRepeat(title = "   ", categoryId = null, rule = RepeatRule.DAILY),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            )
        }
    }

    @Test
    fun anEditWithARepeatButNoWeekLeavesTheTaskUntouched() = runTest {
        val task = harness.createInbox(title = "Pay rent", due = "2026-12-05")
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> {
            repository.editTask(task.id, weeklessRepeat(title = "Changed", due = "2026-12-05"), today = harness.clock.today())
        }

        assertEquals(task, repository.getTask(task.id))
        assertEquals(emptyList(), harness.series())
    }

    @Test
    fun missingAndInvalidStillReturnResultsWithoutRepeat() = runTest {
        val missing = TaskId.random()

        assertEquals(TaskNotFound(missing), repository.editTask(missing, harness.draft(due = "2026-12-05", week = thisWeek), today = harness.clock.today()))
        assertEquals(
            TaskInputRejected(listOf(TaskInputError.TitleBlank)),
            repository.createTask(harness.draft(title = " ", due = "2026-12-05", week = thisWeek), harness.clock.today(), TaskId.random()),
        )
    }
}
