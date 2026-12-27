package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ChecklistItemId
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
 * Choose-days (weekday) and undated schedules on the real repository (schema v7; plan revision 003 sections A and B):
 * AC-TF28 to AC-TF28e, AC-TF29, AC-TF30, AC-TF30a, AC-TF33 and AC-TF34.
 */
@RunWith(RobolectricTestRunner::class)
class TaskWeekdayScheduleTest {

    private val harnesses = mutableListOf<RepositoryHarness>()

    @AfterTest
    fun tearDown() {
        harnesses.forEach { it.close() }
    }

    /** A harness whose clock (and `today`) is [now], UTC. */
    private fun at(now: String) = RepositoryHarness(Instant.parse(now)).also { harnesses += it }

    private val monday = "2026-12-07T09:00:00Z"
    private val thursday = "2026-12-10T09:00:00Z"
    private val saturday = "2026-12-12T09:00:00Z"

    private val mwf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))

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

    // AC-TF28 and AC-TF33

    @Test
    fun undatedMonWedFriCreatedOnMondayGivesThreeIndependentRows() = runTest {
        val h = at(monday)
        val created = h.create(draft("2026-12-07", checklist = listOf("Warm up", "Stretch")))

        val rows = h.rows()
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11"), rows.map { it.occurrence?.occurrenceDate })
        assertTrue(rows.all { it.dueDate == null && it.weekStart == weekOf("2026-12-07") })
        assertTrue(rows.all { it.occurrence?.schedule == mwf })
        assertEquals(created.id, rows.first().id)
        assertEquals(listOf(listOf<String?>(created.occurrence!!.seriesId.value, "weekdays", "1,3,5", null, "2026-12-13")),
            h.database.rawRows("SELECT id, repeat_rule, weekdays, due_offset_days, generated_through FROM task_series"))
        assertEquals(emptyList(), awaitMatching(h.repository.observeUnfinishedDueThrough(date("2027-12-31"))) { true }, "undated rows are never due")

        // Each row has its own copy of the checklist and completes on its own.
        val itemsByTask = rows.associate { row ->
            row.id to h.database.rawRows("SELECT id, title FROM task_checklist_items WHERE task_id = '${row.id.value}' ORDER BY sort_key, id")
        }
        assertTrue(itemsByTask.values.all { items -> items.map { it[1] } == listOf("Warm up", "Stretch") })
        assertEquals(6, itemsByTask.values.flatten().map { it[0] }.distinct().size)
        val wednesday = rows[1]
        itemsByTask.getValue(wednesday.id).forEach {
            assertIs<ChecklistItemUpdated>(h.repository.setChecklistItemChecked(ChecklistItemId(it[0]!!), true))
        }
        val after = h.rows()
        assertEquals(listOf(false, true, false), after.map { it.isCompleted })
    }

    @Test
    fun revisitingRestartingAndBrowsingAheadAddsThreeRowsPerWeekOnly() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07"))

        h.prepare(today = "2026-12-07", through = "2026-12-20")
        h.prepare(today = "2026-12-07", through = "2026-12-20")
        h.reopen()
        h.prepare(today = "2026-12-07", through = "2026-12-27")

        assertEquals(
            dates(
                "2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18",
                "2026-12-21", "2026-12-23", "2026-12-25",
            ),
            h.occurrences(),
        )
        assertTrue(h.rows().all { it.dueDate == null && it.weekStart == WeekStart.containing(it.occurrence!!.occurrenceDate) })
        h.assertChainInvariant()
    }

    @Test
    fun aDailyUndatedSeriesForAFutureWeekHasSevenRows() = runTest {
        val h = at(thursday)
        h.create(draft("2026-12-14", repeat = RepeatSchedule(RepeatRule.DAILY)))

        assertEquals((14..20).map { date("2026-12-$it") }, h.occurrences())
        assertTrue(h.rows().all { it.dueDate == null })
    }

    // AC-TF28b: undated, today floor

    @Test
    fun onThursdayTheCurrentWeekGetsOnlyFridayAndNeverEarlierDays() = runTest {
        val h = at(thursday)
        h.create(draft("2026-12-07"))
        assertEquals(dates("2026-12-11"), h.occurrences())

        h.prepare(today = "2026-12-10", through = "2026-12-20")
        h.reopen()
        h.prepare(today = "2026-12-10", through = "2026-12-20")
        h.prepare(today = "2026-12-17", through = "2026-12-20")

        assertEquals(dates("2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18"), h.occurrences())
        assertEquals("2026-12-11", h.series().single().anchorDate)
    }

    @Test
    fun aDailySeriesCreatedOnThursdayHasThursdayToSunday() = runTest {
        val h = at(thursday)
        h.create(draft("2026-12-07", repeat = RepeatSchedule(RepeatRule.DAILY)))

        assertEquals(dates("2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13"), h.occurrences())
    }

    @Test
    fun onSaturdayTheRowMovesToNextMonday() = runTest {
        val h = at(saturday)
        val created = h.create(draft("2026-12-07"))

        assertEquals(weekOf("2026-12-14"), created.weekStart)
        assertEquals(date("2026-12-14"), created.occurrence?.occurrenceDate)
        assertEquals(dates("2026-12-14", "2026-12-16", "2026-12-18"), h.occurrences())
    }

    @Test
    fun aNextWeekSeriesCreatedOnThursdayHasAllThreeRows() = runTest {
        val h = at(thursday)
        h.create(draft("2026-12-14"))

        assertEquals(dates("2026-12-14", "2026-12-16", "2026-12-18"), h.occurrences())
    }

    // AC-TF28c: dated Choose days

    @Test
    fun aDatedSeriesCreatedOnMondayIsDueOnEachOccurrenceDay() = runTest {
        val h = at(monday)
        val created = h.create(draft("2026-12-07", due = "2026-12-11"))
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(date("2026-12-11"), created.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-11"), created.dueDate)
        val rows = h.rows()
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18"), rows.map { it.occurrence?.occurrenceDate })
        assertTrue(rows.all { it.dueDate == it.occurrence?.occurrenceDate })
        assertEquals("0", h.database.rawRows("SELECT due_offset_days FROM task_series").single()[0])
    }

    @Test
    fun aDatedNextWeekSeriesAndAThursdayStart() = runTest {
        val next = at(monday)
        next.create(draft("2026-12-14", due = "2026-12-18"))
        assertEquals(dates("2026-12-14", "2026-12-16", "2026-12-18"), next.occurrences())
        assertTrue(next.rows().all { it.dueDate == it.occurrence?.occurrenceDate })

        val late = at(thursday)
        late.create(draft("2026-12-07", due = "2026-12-11"))
        assertEquals(dates("2026-12-11"), late.occurrences())
    }

    @Test
    fun onSaturdayADatedRowMovesAWeekWithItsDeadlineAndReminder() = runTest {
        val h = at(saturday)
        val created = h.create(draft("2026-12-07", due = "2026-12-11", reminder = "2026-12-10T18:00"))

        assertEquals(weekOf("2026-12-14"), created.weekStart)
        assertEquals(date("2026-12-18"), created.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-18"), created.dueDate)
        assertEquals(LocalDateTime.parse("2026-12-17T18:00"), created.reminderAt)
        val rows = h.rows()
        assertEquals(dates("2026-12-14", "2026-12-16", "2026-12-18"), rows.map { it.occurrence?.occurrenceDate })
        assertEquals(
            listOf("2026-12-13T18:00", "2026-12-15T18:00", "2026-12-17T18:00").map(LocalDateTime::parse),
            rows.map { it.reminderAt },
        )
    }

    @Test
    fun aDeadlineOnAnUnselectedDayGivesEachRowTheSameOffsetClampedToItsWeek() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07", due = "2026-12-13"))

        assertEquals("2", h.database.rawRows("SELECT due_offset_days FROM task_series").single()[0])
        val rows = h.rows()
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11"), rows.map { it.occurrence?.occurrenceDate })
        assertEquals(dates("2026-12-13", "2026-12-11", "2026-12-13"), rows.map { it.dueDate }, "the edited Mon row keeps Sun 13")
        assertTrue(rows.all { it.dueDate!! >= it.occurrence!!.occurrenceDate })
    }

    // AC-TF28d: restart and re-enable

    @Test
    fun reEnablingOnWednesdayWithTheClockOnMondayNeverAddsMonday() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07"))
        val wednesday = h.onDate("2026-12-09")
        assertIs<TaskUpdated>(h.repository.editTask(wednesday.id, draft("2026-12-07", repeat = null), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-07")))
        assertEquals(dates("2026-12-07", "2026-12-09"), h.occurrences())

        val resumed = assertIs<TaskUpdated>(h.repository.editTask(wednesday.id, draft("2026-12-07"), today = date("2026-12-07"))).task

        assertEquals(date("2026-12-09"), resumed.occurrence?.occurrenceDate)
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11"), h.occurrences())
        val piece = h.seriesOf(resumed)
        assertEquals("2026-12-09", piece.anchorDate)
        assertEquals("2026-12-09", piece.startDate)
        h.assertChainInvariant()
    }

    @Test
    fun addingARepeatToATaskInAPastWeekMovesItToTheFirstSlotFromToday() = runTest {
        val h = at(thursday)
        val old = h.create(draft("2026-11-23", repeat = null, due = "2026-11-27", reminder = "2026-11-27T08:00"))

        val moved = assertIs<TaskUpdated>(
            h.repository.editTask(old.id, draft("2026-11-23", due = "2026-11-27", reminder = "2026-11-27T08:00"), today = date("2026-12-10")),
        ).task

        assertEquals(weekOf("2026-12-07"), moved.weekStart)
        assertEquals(date("2026-12-11"), moved.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-11"), moved.dueDate)
        assertEquals(LocalDateTime.parse("2026-12-11T08:00"), moved.reminderAt)
        assertEquals(dates("2026-12-11"), h.occurrences(from = "2026-11-23"))
    }

    // AC-TF28e: a past deadline is kept

    @Test
    fun aPastDeadlineStaysOnTheEditedRowAndLaterRowsUseTheOffset() = runTest {
        val dailyHarness = at(thursday)
        val dailyRow = dailyHarness.create(draft("2026-12-07", repeat = RepeatSchedule(RepeatRule.DAILY), due = "2026-12-08"))
        assertEquals(date("2026-12-10"), dailyRow.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-08"), dailyRow.dueDate)
        assertEquals(dates("2026-12-08", "2026-12-11", "2026-12-12", "2026-12-13"), dailyHarness.rows().map { it.dueDate })

        val h = at(thursday)
        val row = h.create(draft("2026-12-07", due = "2026-12-08"))
        h.prepare(today = "2026-12-10", through = "2026-12-20")
        assertEquals(date("2026-12-11"), row.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-08"), row.dueDate)
        assertEquals(dates("2026-12-08", "2026-12-15", "2026-12-17", "2026-12-19"), h.rows().map { it.dueDate })
    }

    // AC-TF30 and AC-TF30a: splits and stops

    @Test
    fun aFridayThisAndFollowingChangeKeepsMondayAndWednesday() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07"))
        h.repository.completeTask(h.onDate("2026-12-07").id)
        val friday = h.onDate("2026-12-11")
        val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

        val split = assertIs<TaskUpdated>(
            h.repository.editTask(friday.id, draft("2026-12-07", repeat = tueThu, title = "Gym B"), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-11")),
        ).task

        val monRow = h.onDate("2026-12-07")
        val wedRow = h.onDate("2026-12-09")
        assertTrue(monRow.isCompleted)
        assertEquals("Gym", wedRow.title)
        assertNull(wedRow.completedAt)
        assertEquals(mwf, wedRow.occurrence?.schedule)
        assertEquals("2026-12-10", h.seriesOf(wedRow).untilDate, "the old series ends Thursday")
        assertEquals("2026-12-11", h.seriesOf(split).startDate, "the new piece begins at Friday's chain position")
        assertEquals(tueThu, split.occurrence?.schedule)
        // Section B: no Tue/Thu slot is left on or after Fri 11 in its week, so the row goes to F = Tue 15 and, as on
        // create, moves to that week (decision 003 item 5).
        assertEquals(date("2026-12-15"), split.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), split.weekStart)
        h.prepare(today = "2026-12-11", through = "2026-12-20")
        assertEquals(0, h.rows().count { it.occurrence?.occurrenceDate == date("2026-12-11") }, "no Friday row is left or regenerated")
        assertEquals(1, h.rows().count { it.occurrence?.occurrenceDate == date("2026-12-15") }, "no duplicate of the moved row")
        assertEquals(
            dates("2026-12-07", "2026-12-09", "2026-12-17"),
            h.rows().filter { it.id != split.id }.map { it.occurrence?.occurrenceDate },
        )
        h.assertChainInvariant()
    }

    /**
     * Mon/Wed/Fri changed on Friday to Tue/Thu with "This and following": no Tue/Thu slot is left in the week of 7 Dec,
     * so the Friday row moves to Tue 15 and to the week of 14 Dec, with its deadline and reminder moved one week
     * (decision 003 item 5). Monday and Wednesday stay exactly as they were.
     */
    private suspend fun fridayToTueThu(due: String?, reminder: String?): Pair<RepositoryHarness, Task> {
        val h = at(monday)
        h.create(draft("2026-12-07", due = due, reminder = reminder))
        h.repository.completeTask(h.onDate("2026-12-07").id)
        // The stored rows (every column) before D; their series' end changes, the rows do not.
        suspend fun earlierRows() = h.database.rawRows("SELECT * FROM tasks WHERE occurrence_date < '2026-12-11' ORDER BY occurrence_date")
        val before = earlierRows()
        assertEquals(2, before.size)
        val friday = h.onDate("2026-12-11")
        val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

        val split = assertIs<TaskUpdated>(
            h.repository.editTask(
                friday.id,
                draft("2026-12-07", repeat = tueThu, due = due, reminder = reminder, title = "Gym B"),
                ChangeScope.THIS_AND_FOLLOWING,
                date("2026-12-11"),
            ),
        ).task

        assertEquals(friday.id, split.id)
        assertEquals(date("2026-12-15"), split.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), split.weekStart)
        assertEquals(tueThu, split.occurrence?.schedule)
        assertEquals(before, earlierRows(), "Mon and Wed unchanged")
        h.prepare(today = "2026-12-11", through = "2026-12-27")
        assertEquals(
            dates("2026-12-07", "2026-12-09", "2026-12-15", "2026-12-17", "2026-12-22", "2026-12-24"),
            h.occurrences(),
        )
        assertTrue(h.rows().all { it.weekStart == WeekStart.containing(it.occurrence!!.occurrenceDate) }, "every row in its own week")
        h.assertChainInvariant()
        return h to split
    }

    @Test
    fun anUndatedFridayChangeToTueThuMovesTheRowToNextWeek() = runTest {
        val (h, split) = fridayToTueThu(due = null, reminder = null)

        assertNull(split.dueDate)
        assertNull(split.reminderAt)
        assertTrue(h.rows().all { it.dueDate == null })
    }

    @Test
    fun aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder() = runTest {
        val (h, split) = fridayToTueThu(due = "2026-12-11", reminder = "2026-12-10T18:00")

        assertEquals(date("2026-12-18"), split.dueDate, "Fri 11 moved one week")
        assertEquals(LocalDateTime.parse("2026-12-17T18:00"), split.reminderAt, "Thu 10 18:00 moved one week")
        // The deadline Fri is one day after the latest Tue/Thu slot (Thu), so each later row is due the day after it,
        // with the unchanged template (the day before the deadline at 18:00).
        val later = h.rows().filter { it.occurrence!!.occurrenceDate > date("2026-12-15") }
        assertEquals(dates("2026-12-18", "2026-12-23", "2026-12-25"), later.map { it.dueDate })
        assertEquals(
            listOf("2026-12-17T18:00", "2026-12-22T18:00", "2026-12-24T18:00").map(LocalDateTime::parse),
            later.map { it.reminderAt },
        )
        assertEquals(dates("2026-12-07", "2026-12-09"), h.rows().take(2).map { it.dueDate })
    }

    @Test
    fun stoppingOnFridayKeepsMondayAndWednesdayAndFridayIsTheLast() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07"))
        val friday = h.onDate("2026-12-11")

        val stopped = assertIs<TaskUpdated>(
            h.repository.editTask(friday.id, draft("2026-12-07", repeat = null), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-11")),
        ).task
        h.prepare(today = "2026-12-11", through = "2026-12-27")

        assertEquals(false, stopped.isRecurring)
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11"), h.occurrences())
    }

    @Test
    fun aWeekdaySplitIntoTheFollowingWeekAnchorsThereAndGeneratesNothingBetween() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07"))
        h.prepare(today = "2026-12-07", through = "2026-12-20")
        val friday = h.onDate("2026-12-11")

        val split = assertIs<TaskUpdated>(
            h.repository.editTask(friday.id, draft("2026-12-14", title = "Gym B"), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-07")),
        ).task

        assertEquals(date("2026-12-14"), split.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), split.weekStart)
        assertEquals("2026-12-14", h.seriesOf(split).anchorDate)
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-14", "2026-12-16", "2026-12-18"), h.occurrences())
        assertEquals(listOf("Gym", "Gym", "Gym B", "Gym B", "Gym B"), h.rows().map { it.title })
        h.assertChainInvariant()
    }

    // AC-TF34: undated reminders

    @Test
    fun anUndatedSeriesGivesEveryRowTheSameReminderOffsetFromItsDate() = runTest {
        val h = at(monday)
        h.create(draft("2026-12-07", reminder = "2026-12-06T20:00"))
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(listOf(listOf<String?>("-1", "20:00")), h.database.rawRows("SELECT reminder_offset_days, reminder_time FROM task_series"))
        h.rows().forEach { row ->
            val day = row.occurrence!!.occurrenceDate
            assertEquals(LocalDateTime(day.minus(1, DateTimeUnit.DAY), LocalTime(20, 0)), row.reminderAt)
        }
    }

    @Test
    fun anUndatedReminderOutsideTheWindowOfTheRowsDateIsRefusedAndWritesNothing() = runTest {
        val h = at(thursday)

        // The row would sit on Fri 11; the reminder is 9 days earlier.
        assertFailsWith<IllegalArgumentException> {
            h.repository.createTask(draft("2026-12-07", reminder = "2026-12-02T08:00"), date("2026-12-10"), h.idFactory())
        }

        assertEquals(emptyList(), h.rows())
        assertEquals(emptyList(), h.series())
    }
}
