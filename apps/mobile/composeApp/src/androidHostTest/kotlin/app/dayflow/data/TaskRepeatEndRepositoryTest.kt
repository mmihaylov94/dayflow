package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.task.ChangeScope
import app.dayflow.task.Category
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * V2 repeat ends on the real repository (AC-V2S1-11 to 18 and 22 to 24): a limited series starts at the saved row's
 * own slot (owner decision U2), a count is stored as its Nth slot, generation never passes the end, the end survives a
 * split as the plan says (B13), a restart takes the draft's end (B14), and a cut-back piece reads as a date end.
 */
@RunWith(RobolectricTestRunner::class)
class TaskRepeatEndRepositoryTest {

    private val harness = RepositoryHarness(Instant.parse("2026-12-07T09:00:00Z")) // Monday 7 Dec 2026
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() = harness.close()

    private val daily = RepeatSchedule(RepeatRule.DAILY)
    private val weekly = RepeatSchedule(RepeatRule.WEEKLY)
    private val mwf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

    private fun draft(
        repeat: RepeatSchedule?,
        end: RepeatEnd = RepeatEnd.Never,
        due: String? = "2026-12-07",
        week: String = due ?: "2026-12-07",
        title: String = "Habit",
        reminder: String? = null,
    ) = TaskDraft(
        title = title,
        categoryId = TestCategories.FITNESS.id,
        notes = null,
        weekStart = weekOf(week),
        dueDate = due?.let(::date),
        repeat = repeat,
        reminderAt = reminder?.let(LocalDateTime::parse),
        repeatEnd = end,
    )

    /** The draft that re-saves [task] as it is: its fields, repeat and repeat end. */
    private fun same(task: Task): TaskDraft = TaskDraft(
        title = task.title,
        categoryId = task.categoryId,
        notes = task.notes,
        weekStart = task.weekStart,
        dueDate = task.dueDate,
        repeat = task.occurrence?.takeIf { task.isRecurring }?.schedule,
        reminderAt = task.reminderAt,
        repeatEnd = task.occurrence?.takeIf { task.isRecurring }?.end ?: RepeatEnd.Never,
    )

    private suspend fun edit(task: Task, draft: TaskDraft, scope: ChangeScope, today: String = "2026-12-07") =
        repository.editTask(task.id, draft, scope, date(today))

    private suspend fun rows(title: String? = null): List<Task> =
        harness.tasks(from = "2026-11-30", to = "2027-02-28")
            .filter { title == null || it.title == title }
            .sortedBy { it.occurrence?.occurrenceDate }

    private suspend fun days(title: String? = null): List<LocalDate?> = rows(title).map { it.occurrence?.occurrenceDate }

    private suspend fun seriesEnds(): List<List<String?>> =
        harness.database.rawRows("SELECT anchor_date, start_date, until_date, end_count FROM task_series ORDER BY created_at, start_date")

    private suspend fun prepareFar() {
        repeat(2) {
            harness.prepare(today = "2026-12-07", through = "2027-02-28")
            repository.prepareReminderOccurrences(date("2026-12-07"), date("2027-02-28"))
        }
    }

    // AC-V2S1-12

    @Test
    fun monWedFriAfterFourFromAMondayEndsTheNextMonday() = runTest {
        val created = harness.create(draft(mwf, RepeatEnd.AfterCount(4)))

        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11"), days(), "the first week, capped")
        prepareFar()
        assertEquals(dates("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14"), days())
        assertEquals(listOf(listOf<String?>("2026-12-07", "2026-12-07", "2026-12-14", "4")), seriesEnds())
        assertEquals(RepeatEnd.AfterCount(4), created.occurrence?.end)
        assertEquals(date("2026-12-14"), created.occurrence?.endDate)
        assertEquals(
            listOf(RepeatEnd.AfterCount(4), RepeatEnd.AfterCount(3), RepeatEnd.AfterCount(2), RepeatEnd.AfterCount(1)),
            rows().map { it.occurrence?.end },
            "each row counts the slots left from it",
        )
    }

    // AC-V2S1-11 and 27 (Q4)

    @Test
    fun afterOneGivesOneSlotThatDoesNotRepeatAndNoLaterReminder() = runTest {
        val created = harness.create(draft(daily, RepeatEnd.AfterCount(1), reminder = "2026-12-07T18:00"))

        prepareFar()

        assertEquals(dates("2026-12-07"), days())
        assertFalse(created.isRecurring, "the last slot opens with Repeat None")
        assertEquals(RepeatEnd.AfterCount(1), created.occurrence?.end)
        assertEquals(date("2026-12-07"), created.occurrence?.endDate)
        assertEquals(listOf(created.id), repository.reminderCandidates().map { it.id })
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-08")))
    }

    // AC-V2S1-22 (U2)

    @Test
    fun aLimitedDailyPlannedLaterInTheWeekStartsOnItsPlannedDay() = runTest {
        val created = harness.create(draft(daily, RepeatEnd.AfterCount(1), due = "2026-12-09", week = "2026-12-07"))

        prepareFar()

        assertEquals(dates("2026-12-09"), days(), "exactly one row, on Wednesday")
        assertFalse(created.isRecurring)
        assertEquals(listOf(listOf<String?>("2026-12-09", "2026-12-09", "2026-12-09", "1")), seriesEnds())
    }

    @Test
    fun anEndDateBeforeTheFirstSlotIsRefusedWithNothingWritten() = runTest {
        val before = harness.database.rawRows("SELECT COUNT(*) FROM tasks") + harness.database.rawRows("SELECT COUNT(*) FROM task_series")

        val result = repository.createTask(
            draft(daily, RepeatEnd.OnDate(date("2026-12-08")), due = "2026-12-09", week = "2026-12-07"),
            date("2026-12-07"),
            TaskId.random(),
        )

        assertEquals(TaskInputRejected(listOf(TaskInputError.RepeatEndBeforeFirst(date("2026-12-09")))), result)
        assertEquals(before, harness.database.rawRows("SELECT COUNT(*) FROM tasks") + harness.database.rawRows("SELECT COUNT(*) FROM task_series"))
    }

    @Test
    fun theSameDailyWithNoEndStillFillsTheWeekFromToday() = runTest {
        harness.create(draft(daily, RepeatEnd.Never, due = "2026-12-09", week = "2026-12-07"))

        assertEquals((7..13).map { date("2026-12-${it.toString().padStart(2, '0')}") }, days(), "D-67 backfill")
    }

    @Test
    fun aCountOutsideOneToNineHundredNinetyNineIsRefusedWithNothingWritten() = runTest {
        listOf(0, -1, 1000).forEach { count ->
            assertEquals(
                TaskInputRejected(listOf(TaskInputError.RepeatCountOutOfRange(count))),
                repository.createTask(draft(daily, RepeatEnd.AfterCount(count)), date("2026-12-07"), TaskId.random()),
            )
        }
        assertEquals(listOf(listOf<String?>("0")), harness.database.rawRows("SELECT COUNT(*) FROM tasks"))
        harness.create(draft(daily, RepeatEnd.AfterCount(999)))
        assertEquals(listOf(listOf<String?>("2029-08-31", "999")), harness.database.rawRows("SELECT until_date, end_count FROM task_series"))
    }

    @Test
    fun aReminderOutOfWindowComesBeforeTheCount() = runTest {
        // Code review D017 n2 (C-8): the reminder-window precondition throws before the count is refused.
        val undated = draft(daily, RepeatEnd.AfterCount(1000), due = null, reminder = "2026-12-20T08:00")

        assertFailsWith<IllegalArgumentException> { repository.createTask(undated, date("2026-12-07"), TaskId.random()) }
        assertEquals(
            TaskInputRejected(listOf(TaskInputError.RepeatCountOutOfRange(1000))),
            repository.createTask(undated.copy(reminderAt = LocalDateTime.parse("2026-12-07T18:00")), date("2026-12-07"), TaskId.random()),
        )
        assertEquals(listOf(listOf<String?>("0", "0")), harness.database.rawRows("SELECT (SELECT COUNT(*) FROM tasks), (SELECT COUNT(*) FROM task_series)"))
    }

    @Test
    fun anEndWithoutARepeatIsAPrecondition() = runTest {
        assertFailsWith<IllegalArgumentException> {
            repository.createTask(draft(null, RepeatEnd.AfterCount(3)), date("2026-12-07"), TaskId.random())
        }
        assertEquals(listOf(listOf<String?>("0")), harness.database.rawRows("SELECT COUNT(*) FROM tasks"))
    }

    // Code review D014 m2: a count outside 1..999 never reaches series planning, on edit either.

    @Test
    fun anOutOfRangeCountOnEditIsRefused() = runTest {
        harness.create(draft(daily, RepeatEnd.AfterCount(5)))
        val plain = harness.create(draft(null, title = "Plain"))
        val tuesday = rows("Habit").single { it.occurrence?.occurrenceDate == date("2026-12-08") }
        suspend fun stored() = harness.database.rawRows("SELECT * FROM tasks ORDER BY id") + harness.database.rawRows("SELECT * FROM task_series")
        val before = stored()

        assertEquals(
            TaskInputRejected(listOf(TaskInputError.RepeatCountOutOfRange(1000))),
            edit(tuesday, same(tuesday).copy(repeatEnd = RepeatEnd.AfterCount(1000)), ChangeScope.THIS_AND_FOLLOWING),
        )
        assertEquals(
            TaskInputRejected(listOf(TaskInputError.RepeatCountOutOfRange(0))),
            edit(plain, same(plain).copy(repeat = daily, repeatEnd = RepeatEnd.AfterCount(0)), ChangeScope.THIS_OCCURRENCE),
        )
        assertEquals(before, stored())
    }

    // Code review D014 M1: an earlier piece's row can have more than 999 slots left in its chain.

    @Test
    fun aCountPast999ReadsAsADate() = runTest {
        harness.create(draft(daily, RepeatEnd.AfterCount(995)))
        harness.prepare(today = "2026-12-07", through = "2026-12-20")
        val tenth = rows().single { it.occurrence?.occurrenceDate == date("2026-12-16") }
        assertEquals(RepeatEnd.AfterCount(986), tenth.occurrence?.end)
        assertIs<TaskUpdated>(edit(tenth, same(tenth).copy(repeatEnd = RepeatEnd.AfterCount(999)), ChangeScope.THIS_AND_FOLLOWING))

        val fifth = rows().single { it.occurrence?.occurrenceDate == date("2026-12-11") }
        val chainEnd = date("2029-09-09") // the 999th day from 16 Dec 2026
        assertEquals(RepeatEnd.OnDate(chainEnd), fifth.occurrence?.end, "5 + 999 slots left is past the editor's 999")
        assertEquals(chainEnd, fifth.occurrence?.endDate)
        assertEquals(fifth, repository.getTask(fifth.id))
        assertEquals(RepeatEnd.AfterCount(999), rows().single { it.occurrence?.occurrenceDate == date("2026-12-16") }.occurrence?.end)

        val renamed = assertIs<TaskUpdated>(edit(fifth, same(fifth).copy(title = "Just this one"), ChangeScope.THIS_OCCURRENCE)).task
        assertEquals("Just this one" to RepeatEnd.OnDate(chainEnd), renamed.title to renamed.occurrence?.end)
        assertEquals(listOf("Habit"), rows().filter { it.id != fifth.id }.map { it.title }.distinct(), "only that row changed")
        harness.assertChainInvariant("after a rename past 999")
    }

    // AC-V2S1-23

    @Test
    fun generationNeverPassesACountEvenFromTheFirstWeek() = runTest {
        harness.create(draft(daily, RepeatEnd.AfterCount(2), reminder = "2026-12-07T08:00"))

        assertEquals(dates("2026-12-07", "2026-12-08"), days())
        prepareFar()
        assertEquals(dates("2026-12-07", "2026-12-08"), days())
        assertEquals(2, repository.reminderCandidates().size)
    }

    @Test
    fun aRestartWithAfterThreeGeneratesExactlyThreeSlotsFromTheRow() = runTest {
        harness.create(draft(daily))
        val wednesday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-09") }
        assertIs<TaskUpdated>(edit(wednesday, same(wednesday).copy(repeat = null, repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING))
        val stopped = assertNotNull(repository.getTask(wednesday.id))
        assertFalse(stopped.isRecurring)

        val restarted = assertIs<TaskUpdated>(
            edit(stopped, same(stopped).copy(repeat = daily, repeatEnd = RepeatEnd.AfterCount(3)), ChangeScope.THIS_OCCURRENCE, today = "2026-12-09"),
        ).task
        prepareFar()

        assertEquals(dates("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11"), days())
        assertEquals(RepeatEnd.AfterCount(3), restarted.occurrence?.end)
        assertEquals(listOf<String?>("2026-12-09", "2026-12-09", "2026-12-11", "3"), seriesEnds().last())
        harness.assertChainInvariant("after a limited restart")
    }

    // AC-V2S1-13 and 16

    @Test
    fun deletingAnOccurrenceNeverCreatesAFifthSlot() = runTest {
        harness.create(draft(mwf, RepeatEnd.AfterCount(4)))
        val wednesday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-09") }

        repository.deleteTask(wednesday.id, ChangeScope.THIS_OCCURRENCE)
        prepareFar()
        harness.reopen()
        prepareFar()

        assertEquals(dates("2026-12-07", "2026-12-11", "2026-12-14"), days())
        assertEquals("2026-12-14", seriesEnds().single()[2])
    }

    // AC-V2S1-14

    @Test
    fun anEndDateIsInclusiveAndLimitsOccurrenceDatesNotPlannedDays() = runTest {
        harness.create(draft(daily, RepeatEnd.OnDate(date("2026-12-10")), title = "Daily"))
        harness.create(draft(tueThu, RepeatEnd.OnDate(date("2026-12-10")), due = "2026-12-11", week = "2026-12-07", title = "Offset"))
        prepareFar()

        assertEquals(dates("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10"), days("Daily"), "a row on the end date, none after")
        val offset = rows("Offset")
        assertEquals(dates("2026-12-08", "2026-12-10"), offset.map { it.occurrence?.occurrenceDate })
        assertEquals(date("2026-12-11"), offset.last().dueDate, "a planned day may fall after the end date")
    }

    // AC-V2S1-15

    @Test
    fun aSplitKeepsAnUnchangedDateEndAndItsCompletedHistory() = runTest {
        harness.create(draft(daily, RepeatEnd.OnDate(date("2026-12-20"))))
        prepareFar()
        val tuesday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-08") }
        repository.completeTask(tuesday.id)
        val thursday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-10") }
        assertEquals(RepeatEnd.OnDate(date("2026-12-20")), thursday.occurrence?.end)

        assertIs<TaskUpdated>(edit(thursday, same(thursday).copy(title = "Renamed"), ChangeScope.THIS_AND_FOLLOWING))
        prepareFar()

        assertEquals((7..20).map { date("2026-12-${it.toString().padStart(2, '0')}") }, days())
        assertTrue(rows().single { it.id == tuesday.id }.isCompleted)
        assertEquals(listOf<String?>("2026-12-07", "2026-12-07", "2026-12-09", null), seriesEnds().first())
        assertEquals(listOf<String?>("2026-12-10", "2026-12-10", "2026-12-20", null), seriesEnds().last())
        harness.assertChainInvariant("after a date-end split")
    }

    @Test
    fun aSplitWithAnUnchangedCountKeepsTheRemainingSlotsOnTheNewSchedule() = runTest {
        harness.create(draft(daily, RepeatEnd.AfterCount(10)))
        prepareFar()
        val thursday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-10") }
        assertEquals(RepeatEnd.AfterCount(7), thursday.occurrence?.end, "10 to 16 Dec")

        val moved = assertIs<TaskUpdated>(edit(thursday, same(thursday).copy(repeat = mwf), ChangeScope.THIS_AND_FOLLOWING)).task
        prepareFar()

        assertEquals(date("2026-12-11"), moved.occurrence?.occurrenceDate, "the row goes to the first Mon/Wed/Fri slot")
        assertEquals(RepeatEnd.AfterCount(7), moved.occurrence?.end)
        assertEquals(
            dates("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18", "2026-12-21", "2026-12-23", "2026-12-25"),
            days(),
        )
        assertEquals(listOf<String?>("2026-12-11", "2026-12-10", "2026-12-25", "7"), seriesEnds().last())
        // AC-V2S1-24: the cut-back piece lost its count; its rows count through the new piece's end.
        assertEquals(listOf<String?>("2026-12-07", "2026-12-07", "2026-12-09", null), seriesEnds().first())
        val monday = rows().first()
        assertEquals(RepeatEnd.AfterCount(3 + 7), monday.occurrence?.end)
        assertEquals(date("2026-12-25"), monday.occurrence?.endDate)
        harness.assertChainInvariant("after a count split")
    }

    @Test
    fun aNewEndIsCountedFromTheSplitAndShorteningRemovesLaterRowsAndReminders() = runTest {
        harness.create(draft(daily, RepeatEnd.Never, reminder = "2026-12-07T08:00"))
        prepareFar()
        val thursday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-10") }

        assertIs<TaskUpdated>(edit(thursday, same(thursday).copy(repeatEnd = RepeatEnd.AfterCount(3)), ChangeScope.THIS_AND_FOLLOWING))
        prepareFar()

        assertEquals((7..12).map { date("2026-12-${it.toString().padStart(2, '0')}") }, days())
        assertEquals(listOf<String?>("2026-12-10", "2026-12-10", "2026-12-12", "3"), seriesEnds().last())
        assertTrue(repository.reminderCandidates().all { it.reminderAt!!.date <= date("2026-12-12") }, "no stray reminders")
        assertEquals(emptyList(), awaitMatching(repository.observeWeek(weekOf("2026-12-14"))) { true }, "nothing past the end")
        harness.assertChainInvariant("after shortening")
    }

    @Test
    fun anExplicitNeverMayExtendALimitedChain() = runTest {
        harness.create(draft(daily, RepeatEnd.AfterCount(5)))
        prepareFar()
        val tuesday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-08") }

        assertIs<TaskUpdated>(edit(tuesday, same(tuesday).copy(repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING))
        harness.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals((7..20).map { date("2026-12-${it.toString().padStart(2, '0')}") }, days())
        harness.assertChainInvariant("after extending")
    }

    @Test
    fun anUnchangedEndDateBeforeTheSplitsFirstSlotIsRefused() = runTest {
        val monday = harness.create(draft(daily, RepeatEnd.OnDate(date("2026-12-09"))))
        val before = harness.database.rawRows("SELECT * FROM tasks ORDER BY id") + harness.database.rawRows("SELECT * FROM task_series")

        val result = edit(
            monday,
            same(monday).copy(weekStart = weekOf("2026-12-14"), dueDate = date("2026-12-14")),
            ChangeScope.THIS_AND_FOLLOWING,
        )

        assertEquals(TaskInputRejected(listOf(TaskInputError.RepeatEndBeforeFirst(date("2026-12-14")))), result)
        assertEquals(before, harness.database.rawRows("SELECT * FROM tasks ORDER BY id") + harness.database.rawRows("SELECT * FROM task_series"))
    }

    @Test
    fun thisOccurrenceCannotChangeTheEnd() = runTest {
        val monday = harness.create(draft(daily, RepeatEnd.AfterCount(5)))
        val before = harness.database.rawRows("SELECT * FROM tasks ORDER BY id")

        assertFailsWith<IllegalArgumentException> {
            edit(monday, same(monday).copy(repeatEnd = RepeatEnd.AfterCount(3)), ChangeScope.THIS_OCCURRENCE)
        }
        assertEquals(before, harness.database.rawRows("SELECT * FROM tasks ORDER BY id"))
        assertIs<TaskUpdated>(edit(monday, same(monday).copy(title = "Only this one"), ChangeScope.THIS_OCCURRENCE))
    }

    // AC-V2S1-17 and 24

    @Test
    fun aStopCutsACountedPieceBackAndItsRowsReadADateEnd() = runTest {
        harness.create(draft(daily, RepeatEnd.AfterCount(5)))
        val wednesday = rows().single { it.occurrence?.occurrenceDate == date("2026-12-09") }

        assertIs<TaskUpdated>(edit(wednesday, same(wednesday).copy(repeat = null, repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING))
        prepareFar()

        assertEquals(dates("2026-12-07", "2026-12-08", "2026-12-09"), days())
        assertEquals(listOf(listOf<String?>("2026-12-07", "2026-12-07", "2026-12-09", null)), seriesEnds())
        assertEquals(RepeatEnd.OnDate(date("2026-12-09")), rows().first().occurrence?.end)
        assertEquals(emptyList(), awaitMatching(repository.observeWeek(weekOf("2026-12-14"))) { true })
    }

    // AC-V2S1-18

    @Test
    fun limitsApplyToUndatedChooseDaysAndToOncePerWeekDatedAndUndated() = runTest {
        harness.create(draft(mwf, RepeatEnd.AfterCount(2), due = null, title = "Undated choose"))
        harness.create(draft(weekly, RepeatEnd.AfterCount(3), due = "2026-12-10", week = "2026-12-07", title = "Dated weekly"))
        harness.create(draft(weekly, RepeatEnd.OnDate(date("2026-12-21")), due = null, title = "Undated weekly"))
        prepareFar()

        assertEquals(dates("2026-12-07", "2026-12-09"), days("Undated choose"))
        assertEquals(dates("2026-12-10", "2026-12-17", "2026-12-24"), days("Dated weekly"))
        assertEquals(dates("2026-12-07", "2026-12-14", "2026-12-21"), days("Undated weekly"))
        assertEquals(RepeatEnd.AfterCount(3), rows("Dated weekly").first().occurrence?.end)
    }

    @Test
    fun aRepeatAddedToAPlainTaskWithAnEndStartsAtItsSlot() = runTest {
        val plain = harness.create(draft(null, due = "2026-12-09", week = "2026-12-07"))

        val added = assertIs<TaskUpdated>(
            edit(plain, same(plain).copy(repeat = daily, repeatEnd = RepeatEnd.AfterCount(2)), ChangeScope.THIS_OCCURRENCE),
        ).task
        prepareFar()

        assertEquals(dates("2026-12-09", "2026-12-10"), days())
        assertEquals(RepeatEnd.AfterCount(2), added.occurrence?.end)
    }
}
