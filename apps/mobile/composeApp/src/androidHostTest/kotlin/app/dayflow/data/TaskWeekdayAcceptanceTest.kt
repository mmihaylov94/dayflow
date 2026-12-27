package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The acceptance cases of the weekday and undated schedules that [TaskWeekdayScheduleTest] does not already pin, on the
 * real repository with fixed clocks (plan revisions 001 section 3 and 003 section E): AC-TF28 to AC-TF28e (not due or
 * Overdue, copies, browsing back, offsets in later weeks), AC-TF29 (no duplicates, dated and Daily), AC-TF30 and
 * AC-TF30a (a title-only split, a stop with an unfinished Wednesday, the Once-per-week re-anchor), AC-TF32 (no relink),
 * AC-TF33 (Once per week and Daily) and AC-TF34 (dated and undated reminders).
 *
 * Days: Mon 7, Wed 9, Thu 10, Fri 11, Sat 12 Dec 2026.
 */
@RunWith(RobolectricTestRunner::class)
class TaskWeekdayAcceptanceTest {

    private val harnesses = mutableListOf<RepositoryHarness>()

    @AfterTest
    fun tearDown() {
        harnesses.forEach { it.close() }
    }

    private fun clockAt(now: String) = RepositoryHarness(Instant.parse(now)).also { harnesses += it }

    private fun december(day: Int) = date("2026-12-" + day.toString().padStart(2, '0'))

    private val monday = "2026-12-07T09:00:00Z"
    private val thursday = "2026-12-10T09:00:00Z"

    private val mwf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val daily = RepeatSchedule(RepeatRule.DAILY)
    private val weekly = RepeatSchedule(RepeatRule.WEEKLY)

    private fun draft(
        week: String,
        repeat: RepeatSchedule? = mwf,
        due: String? = null,
        reminder: String? = null,
        title: String = "Gym",
        checklist: List<String> = emptyList(),
    ) = TaskDraft(
        title = title,
        categoryId = CategoryId("fitness"),
        notes = null,
        weekStart = weekOf(week),
        dueDate = due?.let(::date),
        repeat = repeat,
        reminderAt = reminder?.let(LocalDateTime::parse),
        contentMode = if (checklist.isEmpty()) TaskContentMode.NOTES else TaskContentMode.CHECKLIST,
        checklist = checklist.map { checklistDraftItem(it) },
    )

    private suspend fun RepositoryHarness.rows(from: String = "2026-11-30", to: String = "2027-01-03"): List<Task> =
        tasks(from, to).sortedBy { it.occurrence?.occurrenceDate }

    private suspend fun RepositoryHarness.occurrences(from: String = "2026-11-30", to: String = "2027-01-03") =
        rows(from, to).map { it.occurrence?.occurrenceDate }

    private suspend fun RepositoryHarness.onDate(day: String): Task = rows().single { it.occurrence?.occurrenceDate == date(day) }

    /** `(series_id, occurrence_date)` pairs that more than one task holds: always empty (the unique index). */
    private suspend fun RepositoryHarness.duplicateOccurrences() =
        database.rawRows("SELECT series_id, occurrence_date FROM tasks WHERE series_id IS NOT NULL GROUP BY series_id, occurrence_date HAVING COUNT(*) > 1")

    // AC-TF28: undated rows are not due and have their own checklists

    @Test
    fun undatedRowsAreNeverDueOrOverdueEvenAfterTheirWeek() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07"))
        h.clock.now = Instant.parse("2026-12-22T09:00:00Z")
        h.prepare(today = "2026-12-22", through = "2026-12-27")

        assertEquals(emptyList(), awaitMatching(h.repository.observeUnfinishedDueThrough(date("2027-12-31"))) { true })
        assertEquals(emptyList(), awaitMatching(h.repository.observeInbox()) { true }, "a row with a week is not in the Inbox")
        assertTrue(h.rows().all { it.dueDate == null })
        assertTrue(h.rows().size >= 3)
    }

    @Test
    fun everyGeneratedRowHasItsOwnChecklistCopy() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07", checklist = listOf("Warm up", "Stretch")))
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        val rows = h.rows()
        assertEquals(6, rows.size)
        val items = h.database.rawRows("SELECT id, task_id, title FROM task_checklist_items ORDER BY task_id, sort_key, id")
        assertEquals(12, items.map { it[0] }.distinct().size, "no item is shared between rows")
        assertEquals(rows.map { it.id.value }.toSet(), items.map { it[1] }.toSet())
        assertTrue(rows.all { row -> items.filter { it[1] == row.id.value }.map { it[2] } == listOf("Warm up", "Stretch") })

        // Finish the generated week-14 Wednesday only.
        val target = h.onDate("2026-12-16")
        items.filter { it[1] == target.id.value }.forEach {
            assertIs<ChecklistItemUpdated>(h.repository.setChecklistItemChecked(ChecklistItemId(it[0]!!), true))
        }
        assertEquals(listOf(target.id), h.rows().filter { it.isCompleted }.map { it.id })
    }

    // AC-TF28b: browsing back never adds an earlier row

    @Test
    fun onThursdayBrowsingBackAddsNoMondayOrWednesday() = runTest {
        val h = clockAt(thursday)
        h.create(draft("2026-12-07"))

        h.prepare(today = "2026-12-07", through = "2026-12-13")
        h.reopen()
        h.prepare(today = "2026-12-02", through = "2026-12-13")

        assertEquals(dates("2026-12-11"), h.occurrences(to = "2026-12-13"))
        assertEquals(emptyList(), h.occurrences(from = "2026-11-30", to = "2026-12-06"))
    }

    // AC-TF28c: offsets of an unselected deadline in later weeks

    @Test
    fun anUnselectedDeadlineIsOffsetAndClampedInLaterWeeks() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07", due = "2026-12-13"))
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        val rows = h.rows()
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18"), rows.map { it.occurrence?.occurrenceDate })
        // Base Fri (offset +2): next week Mon is due Wed, Wed is due Fri, Fri is due Sun (the end of the week).
        assertEquals(dates("2026-12-13", "2026-12-11", "2026-12-13", "2026-12-16", "2026-12-18", "2026-12-20"), rows.map { it.dueDate })
        assertTrue(rows.all { it.dueDate!! >= it.occurrence!!.occurrenceDate })
        assertTrue(rows.all { WeekStart.containing(it.dueDate!!) == it.weekStart }, "no deadline leaves its row's week")
    }

    // AC-TF29: no duplicates, ever

    @Test
    fun aDatedSeriesKeepsThreeRowsPerWeekWhateverIsRevisited() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07", due = "2026-12-11"))

        h.prepare(today = "2026-12-07", through = "2026-12-20")
        h.prepare(today = "2026-12-07", through = "2026-12-20")
        h.reopen()
        h.clock.now = Instant.parse("2026-12-14T09:00:00Z")
        h.prepare(today = "2026-12-14", through = "2026-12-27")
        h.prepare(today = "2026-12-14", through = "2026-12-27")

        val rows = h.rows()
        assertEquals(
            dates("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18", "2026-12-21", "2026-12-23", "2026-12-25"),
            rows.map { it.occurrence?.occurrenceDate },
        )
        assertTrue(rows.all { it.dueDate == it.occurrence?.occurrenceDate })
        assertEquals(emptyList(), h.duplicateOccurrences())
        h.assertChainInvariant()
    }

    @Test
    fun anUndatedDailySeriesKeepsOneRowPerDay() = runTest {
        val h = clockAt(thursday)
        h.create(draft("2026-12-07", repeat = daily))

        h.prepare(today = "2026-12-10", through = "2026-12-20")
        h.prepare(today = "2026-12-10", through = "2026-12-20")
        h.reopen()
        h.prepare(today = "2026-12-10", through = "2026-12-20")

        assertEquals((10..20).map { december(it) }, h.occurrences())
        assertEquals(emptyList(), h.duplicateOccurrences())
        assertTrue(h.rows().all { it.dueDate == null })
    }

    // AC-TF30: Friday and following

    @Test
    fun aTitleOnlyFridayChangeKeepsMondayAndWednesday() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07"))
        h.repository.completeTask(h.onDate("2026-12-07").id)
        suspend fun earlierRows() = h.database.rawRows("SELECT * FROM tasks WHERE occurrence_date < '2026-12-11' ORDER BY occurrence_date")
        val before = earlierRows()
        val friday = h.onDate("2026-12-11")

        val renamed = assertIs<TaskUpdated>(
            h.repository.editTask(friday.id, draft("2026-12-07", title = "Gym B"), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-11")),
        ).task
        h.prepare(today = "2026-12-11", through = "2026-12-27")

        assertEquals(friday.id, renamed.id)
        assertEquals(date("2026-12-11"), renamed.occurrence?.occurrenceDate, "the row stays on Friday")
        assertEquals(weekOf("2026-12-07"), renamed.weekStart)
        assertEquals(before, earlierRows(), "Monday (completed) and Wednesday (unfinished) are unchanged")
        assertEquals("2026-12-10", h.seriesOf(h.onDate("2026-12-09")).untilDate, "the old series ends Thursday")
        assertEquals("2026-12-11", h.seriesOf(renamed).startDate)
        assertEquals(
            dates("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18", "2026-12-21", "2026-12-23", "2026-12-25"),
            h.occurrences(),
        )
        assertEquals(listOf("Gym", "Gym") + List(7) { "Gym B" }, h.rows().map { it.title })
        assertEquals(emptyList(), h.duplicateOccurrences())
        h.assertChainInvariant()
    }

    @Test
    fun stoppingOnFridayKeepsMondayAndTheUnfinishedWednesday() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07"))
        h.prepare(today = "2026-12-07", through = "2026-12-20")
        h.repository.completeTask(h.onDate("2026-12-07").id)
        suspend fun earlierRows() = h.database.rawRows("SELECT * FROM tasks WHERE occurrence_date < '2026-12-11' ORDER BY occurrence_date")
        val before = earlierRows()
        val friday = h.onDate("2026-12-11")

        val stopped = assertIs<TaskUpdated>(
            h.repository.editTask(friday.id, draft("2026-12-07", repeat = null), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-11")),
        ).task
        h.prepare(today = "2026-12-11", through = "2026-12-27")

        assertEquals(false, stopped.isRecurring)
        assertEquals(before, earlierRows(), "Monday and the unfinished Wednesday are unchanged")
        assertNull(h.onDate("2026-12-09").completedAt)
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11"), h.occurrences(to = "2026-12-27").filterNotNull())
        assertEquals(stopped.id, h.onDate("2026-12-11").id, "Friday stays as the last occurrence")
        assertEquals("2026-12-11", h.seriesOf(h.onDate("2026-12-11")).untilDate)
    }

    // AC-TF30a: a dated Once-per-week split re-anchors as in v6

    @Test
    fun aDatedWeeklySplitFromFridayToWednesdayReAnchors() = runTest {
        val h = clockAt(monday)
        val first = h.create(draft("2026-12-07", repeat = weekly, due = "2026-12-11"))
        h.prepare(today = "2026-12-07", through = "2026-12-27")
        assertEquals(dates("2026-12-11", "2026-12-18", "2026-12-25"), h.rows().map { it.dueDate })

        val moved = assertIs<TaskUpdated>(
            h.repository.editTask(first.id, draft("2026-12-07", repeat = weekly, due = "2026-12-09"), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-07")),
        ).task
        h.prepare(today = "2026-12-07", through = "2026-12-27")

        val piece = h.seriesOf(moved)
        assertEquals("2026-12-09", piece.anchorDate, "the grid is anchored on the new deadline, as v6 does")
        assertEquals(null, piece.weekdays)
        assertEquals(dates("2026-12-09", "2026-12-16", "2026-12-23"), h.rows().map { it.dueDate })
        assertEquals(h.rows().map { it.dueDate }, h.rows().map { it.occurrence?.occurrenceDate })
        h.assertChainInvariant()
    }

    // AC-TF32: re-enabling does not relink completed history

    @Test
    fun reEnablingOnWednesdayLeavesTheCompletedMondayAlone() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07"))
        val monday7 = h.onDate("2026-12-07")
        h.repository.completeTask(monday7.id)
        val originalSeries = h.seriesOf(h.onDate("2026-12-07")).id
        val wednesday = h.onDate("2026-12-09")
        assertIs<TaskUpdated>(h.repository.editTask(wednesday.id, draft("2026-12-07", repeat = null), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-09")))
        val mondayBefore = h.database.rawRows("SELECT * FROM tasks WHERE id = '${monday7.id.value}'")

        val resumed = assertIs<TaskUpdated>(h.repository.editTask(wednesday.id, draft("2026-12-07"), today = date("2026-12-07"))).task
        h.prepare(today = "2026-12-07", through = "2026-12-27")

        assertEquals(mondayBefore, h.database.rawRows("SELECT * FROM tasks WHERE id = '${monday7.id.value}'"), "the completed Monday row is untouched")
        assertEquals(originalSeries, h.seriesOf(h.onDate("2026-12-07")).id)
        assertNotEquals(originalSeries, h.seriesOf(resumed).id, "the resumed rows are a new piece")
        assertEquals("2026-12-09", h.seriesOf(resumed).startDate)
        assertEquals(
            dates("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18", "2026-12-21", "2026-12-23", "2026-12-25"),
            h.occurrences(),
            "one row per day, none added before Wednesday",
        )
        assertEquals(1, h.rows().count { it.isCompleted })
        assertEquals(emptyList(), h.duplicateOccurrences())
        h.assertChainInvariant()
    }

    // AC-TF33: Once per week and Daily

    @Test
    fun anUndatedWeeklySeriesHasOneRowPerWeek() = runTest {
        val h = clockAt(monday)
        val created = h.create(draft("2026-12-07", repeat = weekly))
        h.prepare(today = "2026-12-07", through = "2026-12-27")
        h.prepare(today = "2026-12-07", through = "2026-12-27")

        assertEquals(date("2026-12-07"), created.occurrence?.occurrenceDate)
        assertEquals(dates("2026-12-07", "2026-12-14", "2026-12-21"), h.occurrences())
        assertTrue(h.rows().all { it.dueDate == null && it.occurrence?.schedule == weekly })
        assertEquals(listOf(weekOf("2026-12-07"), weekOf("2026-12-14"), weekOf("2026-12-21")), h.rows().map { it.weekStart })
        val series = h.series().single()
        assertEquals("2026-12-07", series.anchorDate)
        assertNull(series.dueOffsetDays)
        assertNull(series.weekdays)
        assertEquals(emptyList(), awaitMatching(h.repository.observeUnfinishedDueThrough(date("2027-12-31"))) { true })
    }

    @Test
    fun aDatedWeeklySeriesIsDueSevenDaysApart() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07", repeat = weekly, due = "2026-12-09"))
        h.prepare(today = "2026-12-07", through = "2026-12-27")

        assertEquals(dates("2026-12-09", "2026-12-16", "2026-12-23"), h.rows().map { it.dueDate })
        assertEquals(h.rows().map { it.dueDate }, h.rows().map { it.occurrence?.occurrenceDate })
        assertEquals("2026-12-09", h.series().single().anchorDate)
    }

    @Test
    fun aDatedDailySeriesIsDueOnEachOfItsDays() = runTest {
        val current = clockAt(monday)
        current.create(draft("2026-12-07", repeat = daily, due = "2026-12-09"))
        assertEquals((7..13).map { december(it) }, current.rows().map { it.occurrence?.occurrenceDate })
        assertEquals((7..13).map { december(it) }, current.rows().map { it.dueDate }, "each row is due on its own day")

        val future = clockAt(thursday)
        future.create(draft("2026-12-14", repeat = daily, due = "2026-12-16"))
        assertEquals((14..20).map { december(it) }, future.rows().map { it.occurrence?.occurrenceDate })
        assertEquals((14..20).map { december(it) }, future.rows().map { it.dueDate }, "each row is due on its own day")
    }

    // AC-TF34: reminders

    @Test
    fun aDatedSeriesKeepsTheReminderOffsetFromEachDeadline() = runTest {
        val h = clockAt(monday)
        h.create(draft("2026-12-07", due = "2026-12-13", reminder = "2026-12-12T18:00"))
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(listOf(listOf<String?>("-1", "18:00")), h.database.rawRows("SELECT reminder_offset_days, reminder_time FROM task_series"))
        h.rows().forEach { row ->
            assertEquals(LocalDateTime(row.dueDate!!.minus(1, DateTimeUnit.DAY), LocalTime(18, 0)), row.reminderAt, "row ${row.occurrence?.occurrenceDate}")
        }
        assertEquals(dates("2026-12-13", "2026-12-11", "2026-12-13", "2026-12-16", "2026-12-18", "2026-12-20"), h.rows().map { it.dueDate })
    }

    @Test
    fun anUndatedReminderMayBeSixDaysFromTheRowsDate() = runTest {
        // The first row sits on Mon 7 Dec.
        listOf("2026-12-01T18:00", "2026-12-13T18:00").forEach { reminder ->
            val h = clockAt(monday)
            val created = h.create(draft("2026-12-07", reminder = reminder))
            assertEquals(LocalDateTime.parse(reminder), created.reminderAt, reminder)
        }
        listOf("2026-11-30T18:00", "2026-12-14T18:00").forEach { reminder ->
            val h = clockAt(monday)
            assertFailsWith<IllegalArgumentException>(reminder) {
                h.repository.createTask(draft("2026-12-07", reminder = reminder), date("2026-12-07"), h.idFactory())
            }
            assertEquals(emptyList(), h.series(), "$reminder wrote nothing")
        }
    }

    @Test
    fun anUndatedDailyReminderFollowsEachDay() = runTest {
        val h = clockAt(thursday)
        h.create(draft("2026-12-07", repeat = daily, reminder = "2026-12-10T07:30"))

        val rows = h.rows()
        assertEquals((10..13).map { december(it) }, rows.map { it.occurrence?.occurrenceDate })
        assertEquals(
            rows.map { LocalDateTime(it.occurrence!!.occurrenceDate, LocalTime(7, 30)) },
            rows.map { it.reminderAt },
            "an offset of 0 days from each row's own date",
        )
    }
}
