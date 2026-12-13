package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.task.deadlineFitsWeek
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The week-bounded deadline rule on the real repository (plan 003 section 9): the write boundary (AC-95), Inbox
 * scheduling and bulk-move conflicts with their resolutions (AC-98, AC-99, U-3), recurrence (AC-100), grandfathered
 * v5 rows (AC-101, C-1) and the reminder shift with its later edit, repeat and restart sequence (AC-109, C-4).
 *
 * The harness clock starts on Sat 5 Dec 2026. Weeks: 30 Nov to 6 Dec ([lastWeek]), 7 to 13 Dec ([current]),
 * 14 to 20 Dec ([nextWeek]) and 21 to 27 Dec.
 */
@RunWith(RobolectricTestRunner::class)
class TaskDeadlineWeekRepositoryTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val lastWeek = weekOf("2026-11-30")
    private val current = weekOf("2026-12-07")
    private val nextWeek = weekOf("2026-12-14")
    private val christmasWeek = weekOf("2026-12-21")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun useIds(vararg ids: String) {
        val queue = ArrayDeque(ids.toList())
        harness.idFactory = { TaskId(queue.removeFirst()) }
    }

    private fun idOf(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private suspend fun create(title: String, week: WeekStart?, due: String?, reminder: String? = null): Task =
        harness.create(
            TaskDraft(title, CategoryId("random"), null, week, due?.let(::date), reminderAt = reminder?.let(::at)),
        )

    private fun outside(week: WeekStart, due: String) = TaskInputRejected(listOf(TaskInputError.DueOutsideWeek(week, date(due))))

    // AC-95: the write boundary

    @Test
    fun createRejectsMonday7DecInTheWeekOf30NovAndWritesNothing() = runTest {
        var idCalls = 0
        harness.idFactory = { idCalls++; TaskId.random() }

        val result = repository.createTask(harness.draft(due = "2026-12-07", week = lastWeek), harness.clock.today(), TaskId.random())

        assertEquals(outside(lastWeek, "2026-12-07"), result)
        assertEquals(emptyMap(), harness.rawTasks())
        assertEquals(emptyList(), harness.series())
        assertEquals(0, idCalls, "nothing was generated or written")
    }

    @Test
    fun createAcceptsMonday7DecInTheWeekOf7DecAndTheEdgesOfTheWeekOf30Nov() = runTest {
        assertIs<TaskCreated>(repository.createTask(harness.draft(due = "2026-12-07", week = current), harness.clock.today(), TaskId.random()))
        assertIs<TaskCreated>(repository.createTask(harness.draft(due = "2026-12-06", week = lastWeek), harness.clock.today(), TaskId.random()), "Sunday 6 Dec")
        assertIs<TaskCreated>(repository.createTask(harness.draft(due = "2026-11-30", week = lastWeek), harness.clock.today(), TaskId.random()), "Monday 30 Nov")
        assertEquals(outside(lastWeek, "2026-11-29"), repository.createTask(harness.draft(due = "2026-11-29", week = lastWeek), harness.clock.today(), TaskId.random()), "Sunday 29 Nov")
        assertEquals(3, harness.rawTasks().size)
    }

    @Test
    fun editRejectsADueDateOutsideTheWeekAndLeavesTheStoredRowByteIdentical() = runTest {
        val task = create("Pay rent", lastWeek, "2026-12-02")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(3.minutes)

        val result = repository.editTask(task.id, draftOf(task).copy(dueDate = date("2026-12-07")), today = harness.clock.today())

        assertEquals(outside(lastWeek, "2026-12-07"), result)
        assertEquals(before, harness.rawSnapshot(), "not even updated_at changed")
    }

    @Test
    fun editRejectsMovingTheWeekAwayFromAnUnchangedDeadlineAndAllowsClearingIt() = runTest {
        val task = create("Pay rent", lastWeek, "2026-12-02")
        val before = harness.rawSnapshot()

        assertEquals(outside(current, "2026-12-02"), repository.editTask(task.id, draftOf(task).copy(weekStart = current), today = harness.clock.today()))
        assertEquals(before, harness.rawSnapshot())

        val cleared = assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(weekStart = current, dueDate = null), today = harness.clock.today())).task
        assertEquals(current, cleared.weekStart)
        assertNull(cleared.dueDate)
    }

    @Test
    fun anInboxTaskAcceptsAnyDateOnCreateAndEdit() = runTest {
        val task = harness.createInbox(title = "Someday", due = "2031-06-15")

        assertEquals(date("2031-06-15"), task.dueDate)
        val edited = assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(dueDate = date("2019-01-01")), today = harness.clock.today())).task
        assertEquals(date("2019-01-01"), edited.dueDate)
        assertNull(edited.weekStart)
    }

    @Test
    fun rejectedFieldsAreReportedInEditorOrder() = runTest {
        val result = repository.createTask(harness.draft(title = "  ", due = "2026-12-07", week = lastWeek), harness.clock.today(), TaskId.random())

        assertEquals(
            TaskInputRejected(listOf(TaskInputError.TitleBlank, TaskInputError.DueOutsideWeek(lastWeek, date("2026-12-07")))),
            result,
        )
        assertEquals(emptyMap(), harness.rawTasks())
    }

    @Test
    fun aRepeatingCreateWithADeadlineOutsideItsWeekWritesNeitherTaskNorSeries() = runTest {
        val result = repository.createTask(harness.draft(due = "2026-12-07", week = lastWeek, repeat = RepeatRule.WEEKLY), harness.clock.today(), TaskId.random())

        assertEquals(outside(lastWeek, "2026-12-07"), result)
        assertEquals(emptyMap(), harness.rawTasks())
        assertEquals(emptyList(), harness.series())
    }

    @Test
    fun theRepositoryHasNoMoveTaskMethod() {
        val names = TaskRepository::class.java.methods.map { it.name }

        // Functions taking a value class (TaskId) get a mangled JVM name such as moveTasks-abc123.
        fun has(name: String) = names.any { it == name || it.startsWith("$name-") }

        assertTrue(!has("moveTask"), "moveTasks is the only way to change a week (plan 003 finding 5)")
        assertTrue(has("moveTasks"))
    }

    // AC-98: scheduling one Inbox task

    @Test
    fun schedulingAnInboxTaskOutsideItsDeadlineWeekReturnsTheConflict() = runTest {
        val inbox = harness.createInbox(title = "Plan the trip", due = "2026-12-30", reminder = "2026-12-28T10:00")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(5.minutes)

        val result = assertIs<DeadlineConflicts>(repository.moveTasks(setOf(inbox.id), current))

        assertEquals(listOf(inbox), result.conflicts, "the task as stored")
        assertEquals(emptySet(), result.missing)
        assertEquals(before, harness.rawSnapshot(), "Cancel: nothing changed, updatedAt included")
        assertEquals(listOf(inbox), harness.inbox())
    }

    @Test
    fun chooseDateSchedulesWithTheDeadlineInTheNewWeekAndShiftsTheReminder() = runTest {
        val inbox = harness.createInbox(title = "Plan the trip", due = "2026-12-30", reminder = "2026-12-28T10:00")
        harness.clock.advanceBy(5.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(inbox.id), current, mapOf(inbox.id to DeadlineChoice.SetTo(date("2026-12-10")))))

        val moved = result.moved.single()
        assertEquals(current, moved.weekStart)
        assertEquals(date("2026-12-10"), moved.dueDate)
        assertEquals(at("2026-12-08T10:00"), moved.reminderAt, "20 days earlier, same time of day")
        assertEquals(moved, repository.getTask(inbox.id))
        assertEquals(harness.clock.now, moved.updatedAt)
    }

    // Review finding 2: a choice applies to every moving row, also one whose deadline already fits the week

    @Test
    fun aDateChoiceAppliesToARowThatAlreadyFitsAndShiftsItsReminder() = runTest {
        val inbox = harness.createInbox(title = "Fits", due = "2026-12-09", reminder = "2026-12-08T10:00")

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(inbox.id), current, mapOf(inbox.id to DeadlineChoice.SetTo(date("2026-12-11"))))).moved.single()

        assertEquals(date("2026-12-11"), moved.dueDate, "the choice wins over the deadline that already fit")
        assertEquals(at("2026-12-10T10:00"), moved.reminderAt)
        assertEquals(moved, repository.getTask(inbox.id))
    }

    @Test
    fun aClearChoiceAppliesToARowThatAlreadyFitsAndKeepsItsReminder() = runTest {
        val inbox = harness.createInbox(title = "Fits", due = "2026-12-09", reminder = "2026-12-08T10:00")

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(inbox.id), current, mapOf(inbox.id to DeadlineChoice.Clear))).moved.single()

        assertNull(moved.dueDate)
        assertEquals(at("2026-12-08T10:00"), moved.reminderAt)
    }

    @Test
    fun aDateChoiceOutsideTheWeekConflictsEvenForARowThatAlreadyFits() = runTest {
        val inbox = harness.createInbox(title = "Fits", due = "2026-12-09")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        val result = repository.moveTasks(setOf(inbox.id), current, mapOf(inbox.id to DeadlineChoice.SetTo(date("2026-12-20"))))

        assertEquals(listOf(inbox.id), assertIs<DeadlineConflicts>(result).conflicts.map { it.id })
        assertEquals(before, harness.rawSnapshot(), "nothing is written")
    }

    @Test
    fun clearDeadlineSchedulesWithoutADeadlineAndKeepsTheReminder() = runTest {
        val inbox = harness.createInbox(title = "Plan the trip", due = "2026-12-30", reminder = "2026-12-28T10:00")

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(inbox.id), current, mapOf(inbox.id to DeadlineChoice.Clear))).moved.single()

        assertEquals(current, moved.weekStart)
        assertNull(moved.dueDate)
        assertEquals(at("2026-12-28T10:00"), moved.reminderAt, "clearing the deadline leaves the reminder (D-38)")
    }

    @Test
    fun aChosenDateOutsideTheDestinationWeekIsStillAConflictAndWritesNothing() = runTest {
        val inbox = harness.createInbox(title = "Plan the trip", due = "2026-12-30")
        val before = harness.rawSnapshot()

        val result = repository.moveTasks(setOf(inbox.id), current, mapOf(inbox.id to DeadlineChoice.SetTo(date("2026-12-14"))))

        assertEquals(listOf(inbox), assertIs<DeadlineConflicts>(result).conflicts)
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun anInboxTaskWhoseDeadlineFitsSchedulesWithoutAChoice() = runTest {
        val inbox = harness.createInbox(title = "Fits", due = "2026-12-10", reminder = "2026-12-09T10:00")
        harness.clock.advanceBy(1.minutes)

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(inbox.id), current)).moved.single()

        assertEquals(inbox.copy(weekStart = current, updatedAt = harness.clock.now), moved)
    }

    @Test
    fun movingToTheInboxNeverConflictsAndKeepsDeadlineAndReminder() = runTest {
        val task = create("Pay rent", lastWeek, "2026-12-02", reminder = "2026-12-01T18:00")
        harness.clock.advanceBy(1.minutes)

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(task.id), null)).moved.single()

        assertNull(moved.weekStart)
        assertEquals(date("2026-12-02"), moved.dueDate)
        assertEquals(at("2026-12-01T18:00"), moved.reminderAt)
    }

    @Test
    fun aMissingIdIsReportedWithTheConflicts() = runTest {
        val inbox = harness.createInbox(title = "Plan", due = "2026-12-30")
        val gone = TaskId("00000000-0000-4000-8000-0000000000ee")

        val result = assertIs<DeadlineConflicts>(repository.moveTasks(setOf(inbox.id, gone), current))

        assertEquals(setOf(gone), result.missing)
        assertEquals(listOf(inbox.id), result.conflicts.map { it.id })
    }

    // AC-99: bulk move in the review (U-3)

    private suspend fun reviewFixture(): Triple<Task, Task, Task> {
        useIds(idOf(1), idOf(2), idOf(3))
        val a = create("A", lastWeek, "2026-12-02", reminder = "2026-12-01T08:00") // Wed
        val b = create("B", lastWeek, "2026-12-04") // Fri
        val plain = create("No deadline", lastWeek, null)
        return Triple(a, b, plain)
    }

    @Test
    fun aBulkMoveWithConflictsReturnsThemOrderedByIdAndWritesNothing() = runTest {
        val (a, b, plain) = reviewFixture()
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(2.minutes)

        val result = assertIs<DeadlineConflicts>(repository.moveTasks(setOf(plain.id, b.id, a.id), current))

        assertEquals(listOf(a, b), result.conflicts)
        assertEquals(before, harness.rawSnapshot(), "Cancel writes nothing; the task without a conflict did not move either")
    }

    @Test
    fun useTheSameWeekdayMovesEveryTaskInOneTransactionAndShiftsReminders() = runTest {
        val (a, b, plain) = reviewFixture()
        harness.clock.advanceBy(2.minutes)
        val sameWeekday = mapOf(a.id to DeadlineChoice.SetTo(date("2026-12-09")), b.id to DeadlineChoice.SetTo(date("2026-12-11")))

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(a.id, b.id, plain.id), current, sameWeekday))

        assertEquals(setOf(a.id, b.id, plain.id), result.moved.map { it.id }.toSet())
        val tasks = harness.rawTasks()
        assertEquals(listOf(current.toString(), current.toString(), current.toString()), listOf(a, b, plain).map { tasks.getValue(it.id.value).weekStart })
        assertEquals("2026-12-09", tasks.getValue(a.id.value).dueDate)
        assertEquals("2026-12-08T08:00", tasks.getValue(a.id.value).reminderAt, "the reminder moved with its deadline")
        assertEquals("2026-12-11", tasks.getValue(b.id.value).dueDate)
        assertNull(tasks.getValue(plain.id.value).dueDate)
        assertEquals(setOf(harness.clock.now.toEpochMilliseconds()), tasks.values.map { it.updatedAt }.toSet())
    }

    @Test
    fun aFailureWhileMovingTheSelectionRollsBackTheDeadlineChangesToo() = runTest {
        val (a, b, _) = reviewFixture()
        harness.database.rawExecute(
            "CREATE TRIGGER refuse_b BEFORE UPDATE ON tasks WHEN NEW.id = '${b.id.value}' BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<Exception> {
            repository.moveTasks(
                setOf(a.id, b.id),
                current,
                mapOf(a.id to DeadlineChoice.SetTo(date("2026-12-09")), b.id to DeadlineChoice.SetTo(date("2026-12-11"))),
            )
        }

        assertEquals(before, harness.rawSnapshot(), "the first task's week, deadline and reminder were rolled back")
    }

    @Test
    fun clearDeadlinesWorksForTasksOutsideSeriesAndSetsNoReminder() = runTest {
        val (a, b, plain) = reviewFixture()

        val result = assertIs<TasksMoved>(
            repository.moveTasks(setOf(a.id, b.id, plain.id), current, mapOf(a.id to DeadlineChoice.Clear, b.id to DeadlineChoice.Clear)),
        )

        assertTrue(result.moved.all { it.dueDate == null && it.weekStart == current })
        assertEquals(at("2026-12-01T08:00"), repository.getTask(a.id)?.reminderAt, "Clear leaves the reminder unchanged (D-38)")
    }

    @Test
    fun clearIsNotAValidChoiceForASeriesTask() = runTest {
        val series = harness.createWeekly("2026-12-04")
        val plain = create("Plain", lastWeek, "2026-12-02")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        val result = repository.moveTasks(
            setOf(series.id, plain.id),
            current,
            mapOf(series.id to DeadlineChoice.Clear, plain.id to DeadlineChoice.Clear),
        )

        assertEquals(listOf(series.id), assertIs<DeadlineConflicts>(result).conflicts.map { it.id })
        assertEquals(before, harness.rawSnapshot(), "the plain task did not move without the series task")
    }

    @Test
    fun aConflictThatAppearsAfterTheChooserOpenedReturnsConflictsWithNoWrite() = runTest {
        val (a, _, plain) = reviewFixture()
        val choices = mapOf(a.id to DeadlineChoice.SetTo(date("2026-12-09")))
        // After the dialog was built, the task without a deadline got one outside the destination week.
        repository.editTask(plain.id, draftOf(plain).copy(dueDate = date("2026-12-05")), today = harness.clock.today())
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        val result = repository.moveTasks(setOf(a.id, plain.id), current, choices)

        assertEquals(listOf(plain.id), assertIs<DeadlineConflicts>(result).conflicts.map { it.id })
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun aTaskAlreadyInTheDestinationWeekIsNeverAConflict() = runTest {
        val legacy = harness.insertLegacyRow(idOf(40), week = current.toString(), due = "2026-12-05")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(legacy.id), current))

        assertEquals(listOf(legacy), result.moved)
        assertEquals(before, harness.rawSnapshot())
    }

    // AC-100: recurrence

    @Test
    fun generatedOccurrencesAlwaysFitTheirWeekAcrossSplitStopRestart() = runTest {
        val weekly = harness.createWeekly("2026-12-04")
        val daily = harness.createDaily("2026-12-28")
        harness.prepare("2026-12-05", "2027-02-20")
        assertEveryRowFits("generation")

        harness.prepare("2027-03-01", "2027-05-30") // a long catch-up after months away
        assertEveryRowFits("catch-up")

        val third = harness.tasks().first { it.occurrence?.seriesId == weekly.occurrence?.seriesId && it.dueDate == date("2026-12-18") }
        assertIs<TaskUpdated>(repository.editTask(third.id, draftOf(third).copy(title = "Renamed"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        harness.prepare("2026-12-05", "2027-02-20")
        assertEveryRowFits("split")

        val stopAt = harness.tasks().first { it.occurrence?.seriesId == daily.occurrence?.seriesId && it.dueDate == date("2027-01-10") }
        assertIs<TaskUpdated>(repository.editTask(stopAt.id, draftOf(stopAt).copy(repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        val stopped = checkNotNull(repository.getTask(stopAt.id))
        assertIs<TaskUpdated>(repository.editTask(stopped.id, draftOf(stopped).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), today = harness.clock.today()))
        harness.prepare("2026-12-05", "2027-02-20")
        assertEveryRowFits("re-enable")
        harness.assertChainInvariant("rule property")
    }

    private suspend fun assertEveryRowFits(stage: String) {
        val rows = harness.tasks(from = "2026-09-28", to = "2027-06-30")
        assertTrue(rows.size > 30, "$stage: the property needs real data, found ${rows.size} rows")
        rows.forEach {
            assertTrue(deadlineFitsWeek(it.weekStart, it.dueDate), "$stage: ${it.title} due ${it.dueDate} sits in ${it.weekStart}")
        }
    }

    @Test
    fun movingAnOccurrenceNeedsADateInTheDestinationWeek() = runTest {
        val series = harness.createWeekly("2026-12-04")
        harness.prepare("2026-12-05", "2026-12-25")
        val row = harness.tasks().single { it.dueDate == date("2026-12-04") }

        assertEquals(listOf(row.id), assertIs<DeadlineConflicts>(repository.moveTasks(setOf(row.id), nextWeek)).conflicts.map { it.id })
        assertEquals(
            listOf(row.id),
            assertIs<DeadlineConflicts>(repository.moveTasks(setOf(row.id), nextWeek, mapOf(row.id to DeadlineChoice.Clear))).conflicts.map { it.id },
            "no Clear option for an occurrence",
        )
        val moved = assertIs<TasksMoved>(
            repository.moveTasks(setOf(row.id), nextWeek, mapOf(row.id to DeadlineChoice.SetTo(date("2026-12-15")))),
        ).moved.single()

        assertEquals(series.occurrence, moved.occurrence, "series and occurrence date are kept")
        assertEquals(date("2026-12-15"), moved.dueDate)
        assertEquals(nextWeek, moved.weekStart)
    }

    @Test
    fun aMovedOccurrenceMayShareADayWithTheNextOccurrenceAndNeitherIsADuplicate() = runTest {
        harness.createWeekly("2026-12-04")
        harness.prepare("2026-12-05", "2026-12-25")
        val first = harness.tasks().single { it.dueDate == date("2026-12-04") }
        val second = harness.tasks().single { it.dueDate == date("2026-12-11") }

        // Fri 4 Dec moves to Fri 11 Dec: the same day as the next occurrence of its own series.
        assertIs<TasksMoved>(repository.moveTasks(setOf(first.id), current, mapOf(first.id to DeadlineChoice.SetTo(date("2026-12-11")))))
        harness.prepare("2026-12-05", "2026-12-25")
        harness.reopen()
        harness.prepare("2026-12-05", "2026-12-25")

        val sameDay = harness.tasks().filter { it.dueDate == date("2026-12-11") }
        assertEquals(setOf(first.id, second.id), sameDay.map { it.id }.toSet(), "two rows, both expected")
        assertEquals(
            listOf(date("2026-12-04"), date("2026-12-11"), date("2026-12-18"), date("2026-12-25")),
            harness.tasks().mapNotNull { it.occurrence?.occurrenceDate }.sorted(),
            "one row per occurrence date: the move did not create or regenerate a row",
        )
    }

    // AC-101 and C-1: grandfathered rows

    private suspend fun legacy(): Task = harness.insertLegacyRow(idOf(50), week = lastWeek.toString(), due = "2026-12-07", reminder = "2026-12-06T09:00")

    @Test
    fun aGrandfatheredRowIsReadAsStoredAndIsInItsWeekListAndTheDueQuery() = runTest {
        val row = legacy()

        assertEquals(lastWeek, row.weekStart)
        assertEquals(date("2026-12-07"), row.dueDate)
        assertEquals(listOf(row), harness.weekTasks(lastWeek))
        assertEquals(listOf(row), harness.dueThrough("2026-12-07"))
    }

    @Test
    fun editsThatChangeNeitherWeekNorDueDateKeepTheMismatch() = runTest {
        val row = legacy()
        harness.clock.advanceBy(1.minutes)

        val titled = assertIs<TaskUpdated>(repository.editTask(row.id, draftOf(row).copy(title = "Pay the rent", notes = "Bank"), today = harness.clock.today())).task
        val reminded = assertIs<TaskUpdated>(repository.editTask(row.id, draftOf(titled).copy(reminderAt = at("2026-12-06T21:00")), today = harness.clock.today())).task
        val done = assertIs<TaskUpdated>(repository.completeTask(row.id)).task
        val reopened = assertIs<TaskUpdated>(repository.reopenTask(row.id)).task

        listOf(titled, reminded, done, reopened).forEach {
            assertEquals(lastWeek, it.weekStart)
            assertEquals(date("2026-12-07"), it.dueDate)
        }
        assertEquals("Pay the rent", reopened.title)
    }

    @Test
    fun aWriteThatChangesTheDueDateOrTheWeekMustBeValid() = runTest {
        val row = legacy()
        val before = harness.rawSnapshot()

        assertEquals(outside(lastWeek, "2026-12-08"), repository.editTask(row.id, draftOf(row).copy(dueDate = date("2026-12-08")), today = harness.clock.today()))
        assertEquals(outside(nextWeek, "2026-12-07"), repository.editTask(row.id, draftOf(row).copy(weekStart = nextWeek), today = harness.clock.today()))
        assertEquals(before, harness.rawSnapshot())

        val moved = assertIs<TaskUpdated>(repository.editTask(row.id, draftOf(row).copy(weekStart = current), today = harness.clock.today())).task
        assertEquals(current, moved.weekStart, "the week that holds the deadline is valid")
        assertEquals(date("2026-12-07"), moved.dueDate)
    }

    @Test
    fun movingAGrandfatheredRowIsCheckedLikeAnyOtherAndTheInboxNeverConflicts() = runTest {
        val row = legacy()

        assertEquals(listOf(row.id), assertIs<DeadlineConflicts>(repository.moveTasks(setOf(row.id), nextWeek)).conflicts.map { it.id })
        val toInbox = assertIs<TasksMoved>(repository.moveTasks(setOf(row.id), null)).moved.single()
        assertEquals(date("2026-12-07"), toInbox.dueDate)
        val fits = assertIs<TasksMoved>(repository.moveTasks(setOf(row.id), current)).moved.single()
        assertEquals(current, fits.weekStart)
    }

    // Review finding 1: saving a task that was deleted while its editor was open

    @Test
    fun savingADeletedGrandfatheredRowIsNotFoundAndWritesNothing() = runTest {
        val row = legacy()
        assertEquals(TaskDeleted(row.id), repository.deleteTask(row.id))
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        val result = repository.editTask(row.id, draftOf(row).copy(title = "Pay the rent"), today = harness.clock.today())

        assertEquals(TaskNotFound(row.id), result, "not DueOutsideWeek: the week rule needs the stored row")
        assertEquals(before, harness.rawSnapshot())
        assertEquals(emptyMap(), harness.rawTasks())
    }

    @Test
    fun savingADeletedRowIsNotFoundInEveryScope() = runTest {
        val row = legacy()
        repository.deleteTask(row.id)

        ChangeScope.entries.forEach { scope ->
            assertEquals(TaskNotFound(row.id), repository.editTask(row.id, draftOf(row), scope, harness.clock.today()), "scope $scope")
        }
    }

    @Test
    fun savingADeletedGrandfatheredRowWithInvalidInputIsStillRejected() = runTest {
        val row = legacy()
        repository.deleteTask(row.id)
        val before = harness.rawSnapshot()

        val result = repository.editTask(row.id, draftOf(row).copy(title = "   "), today = harness.clock.today())

        val rejected = assertIs<TaskInputRejected>(result)
        assertTrue(TaskInputError.TitleBlank in rejected.errors, "${rejected.errors}")
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun savingAnExistingGrandfatheredRowStillKeepsItsMismatch() = runTest {
        val row = legacy()

        val saved = assertIs<TaskUpdated>(repository.editTask(row.id, draftOf(row).copy(title = "Pay the rent"), today = harness.clock.today())).task

        assertEquals(lastWeek, saved.weekStart)
        assertEquals(date("2026-12-07"), saved.dueDate)
    }

    @Test
    fun aPreconditionStillComesAheadOfInvalidInputForAnExistingRow() = runTest {
        val series = harness.create(harness.draft(due = "2026-12-08", week = current, repeat = RepeatRule.WEEKLY))
        val before = harness.rawSnapshot()

        assertFailsWith<IllegalArgumentException>("a series row cannot go to the Inbox") {
            repository.editTask(series.id, draftOf(series).copy(title = "   ", weekStart = null), today = harness.clock.today())
        }
        assertFailsWith<IllegalArgumentException>("this occurrence cannot change the repeat") {
            repository.editTask(series.id, draftOf(series).copy(title = "   ", repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_OCCURRENCE, harness.clock.today())
        }
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun aPreconditionStillComesAheadOfAnOutsideWeekDueDateForAnExistingRow() = runTest {
        val series = harness.create(harness.draft(due = "2026-12-08", week = current, repeat = RepeatRule.WEEKLY))
        val before = harness.rawSnapshot()

        assertFailsWith<IllegalArgumentException> {
            repository.editTask(
                series.id,
                draftOf(series).copy(dueDate = date("2026-12-20"), repeat = RepeatSchedule(RepeatRule.DAILY)),
                ChangeScope.THIS_OCCURRENCE,
                harness.clock.today(),
            )
        }
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun recurrenceIsUnaffectedByAGrandfatheredOccurrenceRow() = runTest {
        // R-4: a split anchor taken from a row whose week and due date are both unchanged.
        val series = harness.createWeekly("2026-12-04")
        harness.prepare("2026-12-05", "2026-12-25")
        val row = harness.tasks().single { it.dueDate == date("2026-12-11") }
        harness.database.rawExecute("UPDATE tasks SET week_start = '${lastWeek}' WHERE id = '${row.id.value}'")
        val grandfathered = checkNotNull(repository.getTask(row.id))
        assertEquals(lastWeek, grandfathered.weekStart)

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(row.id, draftOf(grandfathered).copy(title = "Renamed"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals(lastWeek, renamed.weekStart, "the unchanged mismatch is kept")
        assertEquals(date("2026-12-11"), renamed.dueDate)
        harness.prepare("2026-12-05", "2027-01-20")
        val later = harness.tasks().filter { it.occurrence != null && it.dueDate!! > date("2026-12-11") }
        assertTrue(later.isNotEmpty() && later.all { it.title == "Renamed" && deadlineFitsWeek(it.weekStart, it.dueDate) }, "$later")
        harness.assertChainInvariant("grandfathered split")
        assertEquals(series.occurrence?.rule, renamed.occurrence?.rule)
    }

    // AC-109: the reminder shifts with a deadline-changing move

    @Test
    fun aMoveThatSetsTheSameWeekdayShiftsTheReminderByTheSameDays() = runTest {
        val task = create("Report", lastWeek, "2026-12-03", reminder = "2026-12-02T18:00") // due Thu, reminder Wed 18:00

        val moved = assertIs<TasksMoved>(
            repository.moveTasks(setOf(task.id), current, mapOf(task.id to DeadlineChoice.SetTo(date("2026-12-10")))),
        ).moved.single()

        assertEquals(date("2026-12-10"), moved.dueDate)
        assertEquals(at("2026-12-09T18:00"), moved.reminderAt)
        assertEquals("2026-12-09T18:00", harness.rawTask(task.id)?.reminderAt)
        assertEquals(listOf(task.id), repository.reminderCandidates().map { it.id }, "the new reminder is what is scheduled")
        assertEquals(at("2026-12-09T18:00"), repository.reminderCandidates().single().reminderAt)
    }

    @Test
    fun clearingTheDeadlineAndMovesThatKeepItLeaveTheReminderAlone() = runTest {
        val cleared = create("Cleared", lastWeek, "2026-12-03", reminder = "2026-12-02T18:00")
        val keptByInbox = create("Inbox", lastWeek, "2026-12-03", reminder = "2026-12-02T18:00")
        val sameWeek = create("Same", current, "2026-12-10", reminder = "2026-12-09T18:00")

        repository.moveTasks(setOf(cleared.id), current, mapOf(cleared.id to DeadlineChoice.Clear))
        repository.moveTasks(setOf(keptByInbox.id), null)
        repository.moveTasks(setOf(sameWeek.id), current)

        assertEquals("2026-12-02T18:00", harness.rawTask(cleared.id)?.reminderAt)
        assertEquals("2026-12-02T18:00", harness.rawTask(keptByInbox.id)?.reminderAt)
        assertEquals("2026-12-09T18:00", harness.rawTask(sameWeek.id)?.reminderAt)
    }

    @Test
    fun aTaskWithoutAReminderGainsNoneFromAMove() = runTest {
        val task = create("No reminder", lastWeek, "2026-12-03")

        val moved = assertIs<TasksMoved>(
            repository.moveTasks(setOf(task.id), current, mapOf(task.id to DeadlineChoice.SetTo(date("2026-12-10")))),
        ).moved.single()

        assertNull(moved.reminderAt)
    }

    /** A weekly series due Thursdays with a reminder the evening before, its first row moved three weeks on (AC-109). */
    private suspend fun movedOccurrence(): Task {
        harness.create(harness.reminderDraft("2026-12-02T18:00", due = "2026-12-03", repeat = RepeatRule.WEEKLY))
        harness.prepare("2026-12-05", "2026-12-17")
        val first = harness.tasks().single { it.dueDate == date("2026-12-03") }
        assertEquals(mapOf(first.occurrence!!.seriesId.value to RawTemplate(-1, "18:00")), harness.rawTemplates())
        // Thu 24 Dec is in the 21 to 27 Dec week; without the shift the reminder would stay 22 days from its deadline.
        val moved = assertIs<TasksMoved>(
            repository.moveTasks(setOf(first.id), christmasWeek, mapOf(first.id to DeadlineChoice.SetTo(date("2026-12-24")))),
        ).moved.single()
        assertEquals(at("2026-12-23T18:00"), moved.reminderAt, "still one day before the deadline")
        return moved
    }

    @Test
    fun aLaterThisAndFollowingEditWithoutAReminderChangeKeepsTheTemplate() = runTest {
        val moved = movedOccurrence()

        val saved = assertIs<TaskUpdated>(
            repository.editTask(moved.id, draftOf(moved).copy(title = "Renamed"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals("Renamed", saved.title)
        assertEquals(setOf(RawTemplate(-1, "18:00")), harness.rawTemplates().values.toSet(), "the new piece keeps the old template")
    }

    @Test
    fun aLaterThisAndFollowingEditWithAReminderChangeTakesTheNewTemplate() = runTest {
        val moved = movedOccurrence()

        assertIs<TaskUpdated>(
            repository.editTask(moved.id, draftOf(moved).copy(reminderAt = at("2026-12-23T07:30")), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        )

        assertTrue(RawTemplate(-1, "07:30") in harness.rawTemplates().values, "the template stays at -1 day with the new time: ${harness.rawTemplates()}")
    }

    @Test
    fun afterAStopTheRepeatCanBeReEnabledOnTheMovedRowWithoutThrowing() = runTest {
        val moved = movedOccurrence()
        assertIs<TaskUpdated>(repository.editTask(moved.id, draftOf(moved).copy(repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        val stopped = checkNotNull(repository.getTask(moved.id))

        val restarted = assertIs<TaskUpdated>(repository.editTask(stopped.id, draftOf(stopped).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today())).task

        assertTrue(restarted.isRecurring)
        assertEquals(at("2026-12-23T18:00"), restarted.reminderAt)
        assertTrue(RawTemplate(-1, "18:00") in harness.rawTemplates().values)
    }
}
