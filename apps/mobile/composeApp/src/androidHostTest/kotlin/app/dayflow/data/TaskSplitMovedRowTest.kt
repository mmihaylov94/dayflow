package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Decision 004 M1: a "This and following" edit of an occurrence that Review moved to a later week, which does not
 * change the row's week in this save, anchors at its occurrence date D as in v6. No unfinished slot after D is lost and
 * no `(series_id, occurrence_date)` is ever duplicated. Daily and Choose days, dated and undated. Clock: Mon 7 Dec 2026;
 * each series was created on Mon 30 Nov, so the week of 30 Nov holds unfinished rows after D.
 */
@RunWith(RobolectricTestRunner::class)
class TaskSplitMovedRowTest {

    private val h = RepositoryHarness(Instant.parse("2026-12-07T09:00:00Z"))
    private val repository get() = h.repository
    private val today = date("2026-12-07")
    private val thisWeek = weekOf("2026-12-07")
    private val mwf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

    @AfterTest
    fun tearDown() {
        h.close()
    }

    private fun draft(week: String, schedule: RepeatSchedule, due: String? = null, title: String = "Stretch") =
        TaskDraft(title, CategoryId("fitness"), null, weekOf(week), due?.let(::date), schedule)

    /** Creates the series on Mon 30 Nov and generates through Sun 13 Dec. */
    private suspend fun series(schedule: RepeatSchedule, due: String? = null) {
        h.create(draft("2026-11-30", schedule, due), today = date("2026-11-30"))
        h.prepare(today = "2026-12-07", through = "2026-12-13")
    }

    private suspend fun rows(): List<Task> = h.tasks(from = "2026-11-30", to = "2026-12-20").sortedBy { it.occurrence!!.occurrenceDate }

    private suspend fun onDate(day: String): Task = rows().single { it.occurrence!!.occurrenceDate == date(day) }

    /** Review's "Move to…" of [row] to the week of 7 Dec; a dated row gets [deadline]. */
    private suspend fun moveToThisWeek(row: Task, deadline: String? = null) {
        val choices = deadline?.let { mapOf(row.id to DeadlineChoice.SetTo(date(it))) } ?: emptyMap()
        assertIs<TasksMoved>(repository.moveTasks(setOf(row.id), thisWeek, choices))
    }

    private fun days(from: String, through: String, schedule: RepeatSchedule): List<LocalDate> =
        generateSequence(date(from)) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= date(through) }
            .filter { schedule.rule == RepeatRule.DAILY || it.dayOfWeek in schedule.weekdays }.toList()

    private suspend fun assertNoDuplicateOccurrence() {
        assertEquals(
            emptyList(),
            h.database.rawRows(
                "SELECT series_id, occurrence_date, COUNT(*) FROM tasks WHERE series_id IS NOT NULL " +
                    "GROUP BY series_id, occurrence_date HAVING COUNT(*) > 1",
            ),
        )
        val dates = rows().map { it.occurrence!!.occurrenceDate }
        assertEquals(dates.distinct(), dates, "one row per occurrence date across the chain")
        h.assertChainInvariant()
    }

    @Test
    fun renamingAnUndatedDailyRowMovedByReviewKeepsEveryLaterDay() = runTest {
        series(RepeatSchedule(RepeatRule.DAILY))
        val wednesday = onDate("2026-12-02")
        moveToThisWeek(wednesday)

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(wednesday.id, draft("2026-12-07", RepeatSchedule(RepeatRule.DAILY), title = "Yoga"), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task

        assertEquals(date("2026-12-02"), renamed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, renamed.weekStart, "no relocation")
        assertEquals(listOf(renamed.id), rows().filter { it.occurrence!!.occurrenceDate == date("2026-12-02") }.map { it.id }, "no second Wed 2 row")
        assertEquals(days("2026-11-30", "2026-12-13", RepeatSchedule(RepeatRule.DAILY)), rows().map { it.occurrence!!.occurrenceDate })
        val later = rows().filter { it.occurrence!!.occurrenceDate > date("2026-12-02") }
        assertTrue(later.all { !it.isCompleted && it.title == "Yoga" }, "Thu 3 to Sun 13 are still there, renamed")
        assertEquals("Stretch", onDate("2026-12-01").title)
        assertNoDuplicateOccurrence()
    }

    @Test
    fun renamingADatedDailyRowMovedByReviewKeepsEveryLaterDayAndItsDeadline() = runTest {
        series(RepeatSchedule(RepeatRule.DAILY), due = "2026-11-30")
        val wednesday = onDate("2026-12-02")
        moveToThisWeek(wednesday, deadline = "2026-12-09")

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(
                wednesday.id,
                draft("2026-12-07", RepeatSchedule(RepeatRule.DAILY), due = "2026-12-09", title = "Yoga"),
                ChangeScope.THIS_AND_FOLLOWING,
                today,
            ),
        ).task

        assertEquals(date("2026-12-02"), renamed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, renamed.weekStart)
        assertEquals(date("2026-12-09"), renamed.dueDate)
        assertEquals(days("2026-11-30", "2026-12-13", RepeatSchedule(RepeatRule.DAILY)), rows().map { it.occurrence!!.occurrenceDate })
        assertTrue(
            rows().filter { it.id != renamed.id }.all { it.dueDate == it.occurrence!!.occurrenceDate },
            "every other row is due on its own day",
        )
        assertNoDuplicateOccurrence()
    }

    @Test
    fun changingTheDeadlineOfADailyRowMovedByReviewKeepsItOnItsOccurrenceDate() = runTest {
        // Decision 005 R1: Daily Wed 2 moved to the week of 7 Dec with deadline Wed 9, then the deadline changed to Thu 10.
        series(RepeatSchedule(RepeatRule.DAILY), due = "2026-11-30")
        val wednesday = onDate("2026-12-02")
        moveToThisWeek(wednesday, deadline = "2026-12-09")

        val changed = assertIs<TaskUpdated>(
            repository.editTask(wednesday.id, draft("2026-12-07", RepeatSchedule(RepeatRule.DAILY), due = "2026-12-10"), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task

        assertEquals(date("2026-12-02"), changed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, changed.weekStart)
        assertEquals(date("2026-12-10"), changed.dueDate, "the deadline as entered")
        assertEquals(listOf(changed.id), rows().filter { it.occurrence!!.occurrenceDate == date("2026-12-02") }.map { it.id }, "no second Wed 2 row")
        val thursday10 = onDate("2026-12-10")
        assertTrue(thursday10.id != changed.id && !thursday10.isCompleted, "Thu 10 is its own generated row")
        assertEquals(date("2026-12-10"), thursday10.dueDate)
        assertEquals(days("2026-11-30", "2026-12-13", RepeatSchedule(RepeatRule.DAILY)), rows().map { it.occurrence!!.occurrenceDate })
        assertTrue(rows().filter { it.id != changed.id }.all { it.dueDate == it.occurrence!!.occurrenceDate })
        assertNoDuplicateOccurrence()
    }

    @Test
    fun aDatedChooseDaysRowMovedByReviewWhoseDateIsASlotStaysOnIt() = runTest {
        // MWF Mon 30 Nov moved to the week of 7 Dec (due Tue 8), changed to Mon/Thu with deadline Thu 10: Mon 30 is a
        // Mon/Thu slot, so the row stays on it with the new deadline; Thu 3, Mon 7 and Thu 10 are generated.
        series(mwf, due = "2026-11-30")
        val monday = onDate("2026-11-30")
        moveToThisWeek(monday, deadline = "2026-12-08")
        val monThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))

        val changed = assertIs<TaskUpdated>(
            repository.editTask(monday.id, draft("2026-12-07", monThu, due = "2026-12-10"), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task

        assertEquals(date("2026-11-30"), changed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, changed.weekStart)
        assertEquals(date("2026-12-10"), changed.dueDate)
        assertEquals(days("2026-11-30", "2026-12-13", monThu), rows().map { it.occurrence!!.occurrenceDate })
        assertTrue(rows().filter { it.id != changed.id }.all { it.dueDate == it.occurrence!!.occurrenceDate && !it.isCompleted })
        assertNoDuplicateOccurrence()
    }

    @Test
    fun renamingAnUndatedChooseDaysRowMovedByReviewKeepsWednesdayAndFriday() = runTest {
        series(mwf)
        val monday = onDate("2026-11-30")
        moveToThisWeek(monday)

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(monday.id, draft("2026-12-07", mwf, title = "Yoga"), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task

        assertEquals(date("2026-11-30"), renamed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, renamed.weekStart)
        assertEquals(dates("2026-11-30", "2026-12-02", "2026-12-04", "2026-12-07", "2026-12-09", "2026-12-11"), rows().map { it.occurrence!!.occurrenceDate })
        assertTrue(rows().all { it.title == "Yoga" && !it.isCompleted })
        assertNoDuplicateOccurrence()
    }

    @Test
    fun changingADatedChooseDaysRowMovedByReviewToTueThuKeepsTheSlotsAfterIt() = runTest {
        series(mwf, due = "2026-11-30")
        val monday = onDate("2026-11-30")
        moveToThisWeek(monday, deadline = "2026-12-08")

        val changed = assertIs<TaskUpdated>(
            repository.editTask(monday.id, draft("2026-12-07", tueThu, due = "2026-12-08"), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task

        // Decision 005 R1: the save keeps the moved row's week, and Mon 30 Nov is no Tue/Thu slot, so the row goes to
        // F = Tue 1 Dec, the first Tue/Thu on or after D. It keeps its week and the deadline Tue 8 as entered, and Tue 8
        // is generated as its own row instead of being taken over.
        assertEquals(date("2026-12-01"), changed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, changed.weekStart)
        assertEquals(date("2026-12-08"), changed.dueDate)
        assertEquals("2026-12-01", h.seriesOf(changed).anchorDate)
        assertEquals(days("2026-12-01", "2026-12-13", tueThu), rows().map { it.occurrence!!.occurrenceDate })
        assertTrue(rows().filter { it.id != changed.id }.all { it.dueDate == it.occurrence!!.occurrenceDate && !it.isCompleted })
        assertEquals(2, rows().count { it.dueDate == date("2026-12-08") }, "the moved row and the generated Tue 8")
        assertNoDuplicateOccurrence()
    }

    @Test
    fun aRowMovedByReviewKeepsItsWeekWhenItsScheduleChangeLeavesNoSlotInIt() = runTest {
        // A Daily row for Wed 2 moved to the week of 7 Dec, changed to Mon only: F = Mon 7 is in the row's week, so the
        // row goes there; nothing between D and F is lost because Mon-only has no slot there.
        series(RepeatSchedule(RepeatRule.DAILY))
        val wednesday = onDate("2026-12-02")
        moveToThisWeek(wednesday)
        val mondays = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY))

        val changed = assertIs<TaskUpdated>(
            repository.editTask(wednesday.id, draft("2026-12-07", mondays), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(date("2026-12-07"), changed.occurrence?.occurrenceDate)
        assertEquals(thisWeek, changed.weekStart)
        assertEquals(dates("2026-11-30", "2026-12-01", "2026-12-07", "2026-12-14"), rows().map { it.occurrence!!.occurrenceDate })
        assertNoDuplicateOccurrence()
    }
}
