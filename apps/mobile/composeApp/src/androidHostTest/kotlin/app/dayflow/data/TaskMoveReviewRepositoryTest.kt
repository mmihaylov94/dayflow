package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.task.ChangeScope
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.categoryPositions
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The weekly review on the repository side (AC-39 to AC-42, C-7): which tasks the review lists, that reading it writes
 * nothing, that moving changes only the week and update time, in one transaction, and that a moved occurrence is never
 * generated again.
 *
 * The harness clock starts on Sat 5 Dec 2026; the review is opened in the week of Mon 7 Dec 2026.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMoveReviewRepositoryTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val current = weekOf("2026-12-07")
    private val lastWeek = weekOf("2026-11-30")
    private val weekBefore = weekOf("2026-11-23")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    /** The next tasks created get these ids, in order. */
    private fun useIds(vararg ids: String) {
        val queue = ArrayDeque(ids.toList())
        harness.idFactory = { TaskId(queue.removeFirst()) }
    }

    private suspend fun create(title: String, week: WeekStart?, due: String? = null, reminder: String? = null, notes: String? = null): Task =
        harness.create(
            harness.draft(title = title, due = due, week = week ?: current, notes = notes).copy(
                weekStart = week,
                reminderAt = reminder?.let(::at),
            ),
        )

    // AC-39 and AC-40: what the review lists, and reading writes nothing

    @Test
    fun theReviewListsUnfinishedEarlierWeeksOldestFirstOnly() = runTest {
        val old = create("Old", weekBefore)
        val missedB = create("Missed B", lastWeek)
        val missedA = create("Missed A", lastWeek)
        create("This week", current)
        create("Next week", current.next())
        create("In the Inbox", null)
        val done = create("Done last week", lastWeek)
        repository.completeTask(done.id)

        val review = harness.unfinishedBefore(current)

        val expected = listOf(old) + listOf(missedA, missedB).sortedWith(taskDisplayOrder(TestCategories.all.categoryPositions()))
        assertEquals(expected.map { it.id }, review.map { it.id })
        assertTrue(review.none { it.isCompleted || it.isInInbox })
        assertEquals(review.sortedWith(compareBy<Task> { it.weekStart }.then(taskDisplayOrder(TestCategories.all.categoryPositions()))), review)
    }

    @Test
    fun theReviewIsEmptyWhenNothingIsMissed() = runTest {
        create("This week", current)
        create("Inbox", null)

        assertEquals(emptyList(), harness.unfinishedBefore(current))
    }

    @Test
    fun openingTheReviewChangesNoRowAndGeneratesNothing() = runTest {
        create("Missed", lastWeek, due = "2026-12-02", reminder = "2026-12-01T08:00")
        harness.createWeekly("2026-11-27")
        harness.prepare("2026-11-27", "2026-12-04")
        val rows = harness.rawSnapshot()
        harness.clock.advanceBy(10.minutes)

        val first = harness.unfinishedBefore(current)
        val second = harness.unfinishedBefore(current)

        assertEquals(first, second)
        assertEquals(3, first.size, "the missed one-off and two series occurrences are listed: $first")
        assertEquals(rows, harness.rawSnapshot(), "no row of tasks or task_series changed, including updated_at and the high-water mark")
    }

    // AC-41: moving

    @Test
    fun movingSelectedTasksChangesOnlyTheirWeekDeadlineReminderAndUpdateTime() = runTest {
        // Both deadlines fall outside the destination week, so each is resolved with a date in it (AC-99, AC-109): A's
        // reminder shifts with its deadline (+7 days), B has none.
        val a = create("A", lastWeek, due = "2026-12-02", reminder = "2026-12-01T08:00", notes = "note A")
        val b = create("B", weekBefore, due = "2026-11-25", notes = "multi\nline")
        val untouched = create("Untouched", lastWeek)
        repository.completeTask(b.id)
        val completedB = checkNotNull(repository.getTask(b.id))
        val before = harness.rawTasks()
        harness.clock.advanceBy(7.minutes)
        val choices = mapOf(a.id to DeadlineChoice.SetTo(date("2026-12-09")), b.id to DeadlineChoice.SetTo(date("2026-12-08")))

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(a.id, b.id), current, choices))

        assertEquals(emptySet(), result.missing)
        val movedA = a.copy(weekStart = current, dueDate = date("2026-12-09"), reminderAt = at("2026-12-08T08:00"), updatedAt = harness.clock.now)
        val movedB = completedB.copy(weekStart = current, dueDate = date("2026-12-08"), updatedAt = harness.clock.now)
        assertEquals(
            listOf(movedA, movedB).sortedBy { it.id.value },
            result.moved,
            "moved tasks come back as stored, ordered by id",
        )
        val after = harness.rawTasks()
        val now = harness.clock.now.toEpochMilliseconds()
        assertEquals(
            before.getValue(a.id.value).copy(weekStart = current.toString(), dueDate = "2026-12-09", reminderAt = "2026-12-08T08:00", updatedAt = now),
            after[a.id.value],
        )
        assertEquals(before.getValue(b.id.value).copy(weekStart = current.toString(), dueDate = "2026-12-08", updatedAt = now), after[b.id.value])
        assertEquals(before[untouched.id.value], after[untouched.id.value])
        assertEquals(before.keys, after.keys, "no row was added or removed")
        assertEquals(listOf(a.id, b.id).sortedBy { it.value }, harness.weekTasks(current).map { it.id }.sortedBy { it.value })
        assertEquals(listOf(untouched.id), harness.unfinishedBefore(current).map { it.id })
    }

    @Test
    fun movingToAnyWeekIsAllowedIncludingALaterOne() = runTest {
        val task = create("Postpone", lastWeek)
        val target = current.next().next()

        repository.moveTasks(setOf(task.id), target)

        assertEquals(target, repository.getTask(task.id)?.weekStart)
        assertEquals(emptyList(), harness.unfinishedBefore(current))
    }

    @Test
    fun movingToTheSameWeekWritesNothing() = runTest {
        val here = create("Already here", current, due = "2026-12-08", reminder = "2026-12-08T07:00")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(3.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(here.id), current))

        assertEquals(listOf(here), result.moved, "reported unchanged")
        assertEquals(emptySet(), result.missing)
        assertEquals(before, harness.rawSnapshot(), "not even updated_at changed")
    }

    @Test
    fun aMixedSelectionWritesOnlyTheTasksThatActuallyMove() = runTest {
        val here = create("Already here", current)
        val missed = create("Missed", lastWeek)
        val before = harness.rawTasks()
        harness.clock.advanceBy(3.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(here.id, missed.id), current))

        assertEquals(setOf(here.id, missed.id), result.moved.map { it.id }.toSet())
        val after = harness.rawTasks()
        assertEquals(before[here.id.value], after[here.id.value])
        assertEquals(harness.clock.now.toEpochMilliseconds(), after.getValue(missed.id.value).updatedAt)
        assertEquals(current.toString(), after.getValue(missed.id.value).weekStart)
    }

    @Test
    fun anEmptySelectionWritesNothingAndReturnsNothing() = runTest {
        create("Missed", lastWeek)
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(emptySet(), current))

        assertEquals(emptyList(), result.moved)
        assertEquals(emptySet(), result.missing)
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun idsWithNoTaskAreSkippedAndReported() = runTest {
        val real = create("Real", lastWeek)
        val gone = create("Deleted meanwhile", lastWeek)
        repository.deleteTask(gone.id)
        val neverExisted = TaskId("00000000-0000-4000-8000-0000000000ff")

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(real.id, gone.id, neverExisted), current))

        assertEquals(listOf(real.id), result.moved.map { it.id })
        assertEquals(setOf(gone.id, neverExisted), result.missing)
        assertEquals(current, repository.getTask(real.id)?.weekStart)
        assertNull(repository.getTask(gone.id), "a missing id is not recreated")
    }

    @Test
    fun aSelectionOfOnlyMissingIdsWritesNothing() = runTest {
        create("Real", lastWeek)
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)
        val ids = setOf(TaskId("00000000-0000-4000-8000-0000000000aa"), TaskId("00000000-0000-4000-8000-0000000000bb"))

        val result = assertIs<TasksMoved>(repository.moveTasks(ids, current))

        assertEquals(emptyList(), result.moved)
        assertEquals(ids, result.missing)
        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun movingToTheInboxClearsTheWeekOfPlainTasksOnly() = runTest {
        val plain = create("Plain", lastWeek, due = "2026-12-02", reminder = "2026-12-01T09:00")
        harness.clock.advanceBy(2.minutes)

        val result = assertIs<TasksMoved>(repository.moveTasks(setOf(plain.id), null))

        assertEquals(listOf(plain.copy(weekStart = null, updatedAt = harness.clock.now)), result.moved)
        assertNull(harness.rawTask(plain.id)?.weekStart)
        assertEquals(listOf(plain.id), harness.inbox().map { it.id })
        assertEquals(emptyList(), harness.unfinishedBefore(current), "the review never lists the Inbox")
    }

    @Test
    fun aSeriesTaskCannotMoveToTheInbox() = runTest {
        // Ids sort so that the plain task is handled first: if it moved before the check, the rollback would show.
        useIds("00000000-0000-4000-8000-000000000001", "ffffffff-0000-4000-8000-000000000002")
        val plain = create("Plain", lastWeek)
        val series = harness.createWeekly("2026-11-27")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> { repository.moveTasks(setOf(plain.id, series.id), null) }

        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun aSeriesTaskMovesFreelyBetweenWeeks() = runTest {
        val series = harness.createWeekly("2026-11-27")

        val result = assertIs<TasksMoved>(
            repository.moveTasks(setOf(series.id), current, mapOf(series.id to DeadlineChoice.SetTo(date("2026-12-11")))),
        )

        assertEquals(current, result.moved.single().weekStart)
        assertEquals(date("2026-12-11"), result.moved.single().dueDate)
        assertEquals(series.occurrence, result.moved.single().occurrence)
    }

    @Test
    fun aMoveFailingMidwayLeavesEveryTaskWhereItWas() = runTest {
        useIds("00000000-0000-4000-8000-000000000001", "ffffffff-0000-4000-8000-000000000002")
        val first = create("First", lastWeek)
        val last = create("Last", lastWeek)
        // The second update (ids are updated in id order) is refused by the database after the first one succeeded.
        harness.database.rawExecute(
            "CREATE TRIGGER refuse_last BEFORE UPDATE OF week_start ON tasks WHEN NEW.id = '${last.id.value}' " +
                "BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<Exception> { repository.moveTasks(setOf(first.id, last.id), current) }

        assertEquals(before, harness.rawSnapshot(), "the first task's move was rolled back with the failed one")
        assertEquals(lastWeek, repository.getTask(first.id)?.weekStart)

        harness.database.rawExecute("DROP TRIGGER refuse_last")
        assertEquals(setOf(first.id, last.id), assertIs<TasksMoved>(repository.moveTasks(setOf(first.id, last.id), current)).moved.map { it.id }.toSet())
    }

    // AC-42 and C-7: occurrences

    /** Weekly Friday series from 20 Nov 2026, generated through 11 Dec: rows due 20 and 27 Nov and 4 and 11 Dec. */
    private suspend fun fridayFixture(): Map<String, Task> {
        harness.createWeekly("2026-11-20")
        harness.prepare("2026-11-20", "2026-12-11")
        return harness.tasks("2026-11-01", "2026-12-31").associateBy { it.dueDate.toString() }
    }

    private suspend fun dueDatesIn(from: String = "2026-11-01", to: String = "2027-02-28") =
        harness.tasks(from, to).map { it.dueDate.toString() }

    /** The occurrence dates of the series rows, which identify a row even after a move changed its deadline (AC-100). */
    private suspend fun occurrenceDatesIn(from: String = "2026-11-01", to: String = "2027-02-28") =
        harness.tasks(from, to).mapNotNull { it.occurrence?.occurrenceDate?.toString() }.sorted()

    private suspend fun taskOfOccurrence(day: String): Task =
        harness.tasks("2026-11-01", "2027-02-28").filter { it.occurrence?.occurrenceDate == date(day) }.also {
            check(it.size == 1) { "Expected exactly one row for occurrence $day but found ${it.size}" }
        }.single()

    /** Moves [task] into the current week on Tue 8 Dec, a day no Friday occurrence of the fixture uses. */
    private suspend fun moveToCurrentWeek(task: Task, day: String = "2026-12-08") =
        repository.moveTasks(setOf(task.id), current, mapOf(task.id to DeadlineChoice.SetTo(date(day))))

    @Test
    fun movingAMissedOccurrenceKeepsItsSeriesAndOccurrenceDate() = runTest {
        val rows = fridayFixture()
        val missed = rows.getValue("2026-11-27")
        val seriesBefore = harness.series()
        harness.clock.advanceBy(2.minutes)

        val moved = assertIs<TasksMoved>(moveToCurrentWeek(missed)).moved.single()

        assertEquals(missed.id, moved.id)
        assertEquals(current, moved.weekStart)
        assertEquals(missed.occurrence, moved.occurrence, "series, occurrence date and rule are kept")
        assertEquals(date("2026-12-08"), moved.dueDate, "the deadline moved into the destination week")
        assertEquals(seriesBefore, harness.series(), "the series row, including its high-water mark, is untouched")
        assertEquals(listOf("2026-11-20", "2026-12-04"), harness.unfinishedBefore(current).map { it.dueDate.toString() })
        assertEquals(listOf("2026-11-20", "2026-12-04", "2026-12-08", "2026-12-11"), dueDatesIn())
        assertEquals(listOf("2026-11-20", "2026-11-27", "2026-12-04", "2026-12-11"), occurrenceDatesIn())
    }

    @Test
    fun theTargetWeekHoldsTheMovedAndItsOwnOccurrence() = runTest {
        val rows = fridayFixture()

        moveToCurrentWeek(rows.getValue("2026-12-04"), day = "2026-12-09")

        val inWeek = harness.weekTasks(current)
        assertEquals(setOf("2026-12-09", "2026-12-11"), inWeek.map { it.dueDate.toString() }.toSet())
        assertEquals(2, inWeek.size)
        assertEquals(2, inWeek.map { it.id }.toSet().size)
    }

    @Test
    fun aMovedOccurrenceIsNeverGeneratedAgain() = runTest {
        val rows = fridayFixture()
        val moved = rows.getValue("2026-11-27")
        moveToCurrentWeek(moved)
        val expected = listOf("2026-11-20", "2026-11-27", "2026-12-04", "2026-12-11")
        assertEquals(expected, occurrenceDatesIn())

        // Browsing forward, backward and with the date far ahead.
        harness.prepare("2026-12-07", "2027-01-08")
        harness.prepare("2026-11-20", "2026-12-11")
        harness.prepare("2026-12-14", "2027-01-22")
        harness.prepare("2026-12-07", "2027-01-08")
        val generated = listOf("2026-12-18", "2026-12-25", "2027-01-01", "2027-01-08", "2027-01-15", "2027-01-22")
        assertEquals(expected + generated, occurrenceDatesIn(), "one row per occurrence date, 27 Nov included once")

        // Relaunch: the same database file reopened, then prepared again.
        harness.reopen()
        harness.prepare("2026-12-07", "2027-01-08")
        harness.prepare("2026-12-14", "2027-01-22")
        assertEquals(expected + generated, occurrenceDatesIn(), "still one row per occurrence date after reopening")
        harness.assertChainInvariant("after moving, browsing and reopening")

        // The moved row is the very same row, still in its new week with its new deadline.
        assertEquals(moved.id, taskOfOccurrence("2026-11-27").id)
        assertEquals(current, taskOfOccurrence("2026-11-27").weekStart)
        assertEquals(date("2026-12-08"), taskOfOccurrence("2026-11-27").dueDate)
        assertEquals(moved.occurrence, taskOfOccurrence("2026-11-27").occurrence)
    }

    @Test
    fun aMovedCompletedOccurrenceIsNeverGeneratedAgain() = runTest {
        val rows = fridayFixture()
        val moved = rows.getValue("2026-11-27")
        moveToCurrentWeek(moved)
        repository.completeTask(moved.id)

        harness.prepare("2026-12-07", "2027-01-08")
        harness.reopen()
        harness.prepare("2026-12-14", "2027-01-15")

        assertEquals(1, occurrenceDatesIn().count { it == "2026-11-27" })
        assertEquals(moved.id, taskOfOccurrence("2026-11-27").id)
    }

    @Test
    fun aLaterSplitReplacesTheMovedRowInItsOriginalWeek() = runTest {
        val rows = fridayFixture()
        val moved = rows.getValue("2026-11-27")
        moveToCurrentWeek(moved)
        val first = rows.getValue("2026-11-20")

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(first.id, draftOf(first).copy(title = "Garden watering"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals(first.id, renamed.id)
        assertNull(repository.getTask(moved.id), "the moved row counted as individually changed and was replaced")
        val replacement = taskOfOccurrence("2026-11-27")
        assertNotEquals(moved.id, replacement.id)
        assertEquals(date("2026-11-27"), replacement.dueDate, "the regenerated row has its own Friday deadline")
        assertEquals(weekOf("2026-11-27"), replacement.weekStart, "the new row sits in its original week")
        assertEquals("Garden watering", replacement.title)
        assertEquals(listOf("2026-11-20", "2026-11-27", "2026-12-04", "2026-12-11"), dueDatesIn())
        harness.assertChainInvariant("after the split")
    }

    @Test
    fun thisOccurrenceEditsOfAMovedRowKeepItWhereItWasMoved() = runTest {
        val rows = fridayFixture()
        val moved = rows.getValue("2026-11-27")
        moveToCurrentWeek(moved)
        val stored = checkNotNull(repository.getTask(moved.id))

        val edited = assertIs<TaskUpdated>(
            repository.editTask(moved.id, draftOf(stored).copy(title = "Only this one"), ChangeScope.THIS_OCCURRENCE, harness.clock.today()),
        ).task

        assertEquals(current, edited.weekStart)
        assertEquals(moved.id, edited.id)
        assertEquals(rows.getValue("2026-12-04").title, harness.taskOn("2026-12-04").title)
    }

    @Test
    fun aDailySeriesMoveLeavesTheOtherDaysAlone() = runTest {
        harness.createDaily("2026-11-30", today = "2026-11-30")
        harness.prepare("2026-11-30", "2026-12-06")
        val missed = harness.taskOn("2026-12-02")
        val daysBefore = occurrenceDatesIn()

        // 9 Dec is also the day of the daily occurrence generated for that date: two distinct rows (AC-100).
        moveToCurrentWeek(missed, day = "2026-12-09")
        harness.prepare("2026-12-07", "2026-12-13")

        val expected = daysBefore + listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
        assertEquals(expected, occurrenceDatesIn())
        assertEquals(1, occurrenceDatesIn().count { it == "2026-12-02" })
        assertEquals(RepeatRule.DAILY, taskOfOccurrence("2026-12-02").occurrence?.rule)
        assertEquals(2, dueDatesIn().count { it == "2026-12-09" }, "the moved row and the 9 Dec occurrence are both expected")
        assertEquals(setOf(date("2026-12-09")), harness.tasks().filter { it.occurrence?.occurrenceDate == date("2026-12-09") }.map { it.dueDate }.toSet())
    }
}
