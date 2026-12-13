package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * F001 FU1: the reminder of a "This and following" split that moves the row to a later week. A reminder whose date was
 * picked in this save (there is no stored reminder, or its date differs from the stored one's) is kept as entered and is
 * the series template, measured from the row's new occurrence date (undated) or moved deadline. An inherited date (the
 * stored one, unchanged or with only the time changed, review repair R3) keeps its offset from its base, so an undated
 * row's moves by the days from D to the new occurrence date S, at the entered time. The dated inherited case (moves k
 * weeks with its deadline) is `TaskWeekdayScheduleTest.aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder`.
 *
 * Fixture: an undated Daily series "Stretch" created on Mon 7 Dec 2026 (clock) with the reminder 09:00 on the row's own
 * day (template offset 0), generated through Sun 13 Dec. Fri 11 Dec's row is changed to Tue and Thu, which leaves no
 * slot in its week: it goes to Tue 15 Dec in the week of 14 Dec (k = 1).
 */
@RunWith(RobolectricTestRunner::class)
class TaskSplitReminderTest {

    private val h = RepositoryHarness(Instant.parse("2026-12-07T09:00:00Z"))
    private val repository get() = h.repository
    private val today = date("2026-12-07")
    private val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

    @AfterTest
    fun tearDown() {
        h.close()
    }

    /** The fixture; [seriesReminder] is the first row's reminder, null for a series without one. */
    private suspend fun friday(seriesReminder: String? = "2026-12-07T09:00"): Task {
        val draft = TaskDraft("Stretch", CategoryId("fitness"), null, weekOf("2026-12-07"), null, RepeatSchedule(RepeatRule.DAILY))
        h.create(draft.copy(reminderAt = seriesReminder?.let(::at)), today)
        h.prepare(today = "2026-12-07", through = "2026-12-13")
        return h.tasks(from = "2026-12-07", to = "2026-12-13").single { it.occurrence!!.occurrenceDate == date("2026-12-11") }
    }

    private suspend fun splitToTueThu(friday: Task, reminder: String?): Task =
        assertIs<TaskUpdated>(
            repository.editTask(
                friday.id,
                draftOf(friday).copy(repeat = tueThu, reminderAt = reminder?.let(::at)),
                ChangeScope.THIS_AND_FOLLOWING,
                today,
            ),
        ).task

    private suspend fun rowOn(day: String): Task =
        h.tasks(from = "2026-12-07", to = "2026-12-27").single { it.occurrence!!.occurrenceDate == date(day) }

    private suspend fun alarms(): List<LocalDateTime> = repository.reminderCandidates().mapNotNull { it.reminderAt }

    // An explicitly picked reminder (AC: the reproduction)

    @Test
    fun anExplicitReminderOnTheNewDayIsPersisted() = runTest {
        val friday = friday(seriesReminder = null)

        val saved = splitToTueThu(friday, reminder = "2026-12-15T09:00")

        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), saved.weekStart)
        assertEquals(at("2026-12-15T09:00"), saved.reminderAt)
        assertEquals(at("2026-12-15T09:00"), repository.getTask(friday.id)?.reminderAt, "as stored")
        assertTrue(at("2026-12-15T09:00") in alarms(), "the reconciler's candidates hold that alarm: ${alarms()}")
    }

    @Test
    fun anExplicitReminderReplacingADifferentStoredOneIsPersisted() = runTest {
        val friday = friday() // stored: Fri 11 Dec 09:00

        val saved = splitToTueThu(friday, reminder = "2026-12-15T09:00")

        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(at("2026-12-15T09:00"), repository.getTask(friday.id)?.reminderAt)
        assertTrue(at("2026-12-15T09:00") in alarms() && at("2026-12-18T09:00") !in alarms(), "alarms: ${alarms()}")
    }

    @Test
    fun theNextOccurrenceAfterAnExplicitReminderGetsItsOwnDayAt0900() = runTest {
        val friday = friday(seriesReminder = null)
        splitToTueThu(friday, reminder = "2026-12-15T09:00")

        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(at("2026-12-15T09:00"), rowOn("2026-12-15").reminderAt)
        assertEquals(at("2026-12-17T09:00"), rowOn("2026-12-17").reminderAt, "the template is 09:00 on the day itself")
        h.assertChainInvariant("after the explicit reminder split")
    }

    @Test
    fun anExplicitReminderOnTheOldDayIsKeptAndMeasuredFromTheNewDay() = runTest {
        val friday = friday(seriesReminder = null)

        val saved = splitToTueThu(friday, reminder = "2026-12-11T09:00")
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(at("2026-12-11T09:00"), repository.getTask(friday.id)?.reminderAt, "as entered, not moved to Fri 18 Dec")
        // The template is 4 days before the row's day, so Thu 17 Dec gets Sun 13 Dec.
        assertEquals(at("2026-12-13T09:00"), rowOn("2026-12-17").reminderAt)
    }

    @Test
    fun anExplicitReminderOutsideTheWindowOfTheNewDayIsRefusedWritingNothing() = runTest {
        val friday = friday()
        val before = h.rawSnapshot()
        h.clock.advanceBy(1.minutes)

        // Wed 23 Dec is 8 days after Tue 15 Dec.
        assertFailsWith<IllegalArgumentException> { splitToTueThu(friday, reminder = "2026-12-23T09:00") }

        assertEquals(before, h.rawSnapshot())
    }

    // An inherited reminder

    @Test
    fun anInheritedReminderMovesWithTheUndatedRowToItsNewDay() = runTest {
        val friday = friday() // stored: Fri 11 Dec 09:00, left alone in this save

        val saved = splitToTueThu(friday, reminder = "2026-12-11T09:00")

        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), saved.weekStart)
        assertEquals(at("2026-12-15T09:00"), repository.getTask(friday.id)?.reminderAt, "9:00 on the new day, not Fri 18 Dec")
        assertTrue(at("2026-12-15T09:00") in alarms() && at("2026-12-18T09:00") !in alarms(), "alarms: ${alarms()}")
    }

    @Test
    fun theNextOccurrenceAfterAnInheritedReminderGetsItsOwnDayAt0900() = runTest {
        val friday = friday()
        splitToTueThu(friday, reminder = "2026-12-11T09:00")

        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(at("2026-12-17T09:00"), rowOn("2026-12-17").reminderAt)
        h.assertChainInvariant("after the inherited reminder split")
    }

    // Review repair R3: only the time changed

    @Test
    fun aReminderWhoseTimeAloneChangedMovesWithTheRowAtTheNewTime() = runTest {
        val friday = friday() // stored: Fri 11 Dec 09:00

        val saved = splitToTueThu(friday, reminder = "2026-12-11T10:00")
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(at("2026-12-15T10:00"), repository.getTask(friday.id)?.reminderAt, "the new time on the new day, not Fri 11")
        assertEquals(at("2026-12-17T10:00"), rowOn("2026-12-17").reminderAt, "the template takes the new time")
        assertTrue(at("2026-12-15T10:00") in alarms() && at("2026-12-11T10:00") !in alarms(), "alarms: ${alarms()}")
        h.assertChainInvariant("after the time-only split")
    }

    @Test
    fun anOldDayPickedOverADifferentStoredDateIsKeptAndMeasuredFromTheNewDay() = runTest {
        // The series reminds the evening before, so Fri 11's stored reminder is Thu 10 Dec 18:00.
        val friday = friday(seriesReminder = "2026-12-06T18:00")
        assertEquals(at("2026-12-10T18:00"), friday.reminderAt)

        val saved = splitToTueThu(friday, reminder = "2026-12-11T09:00")
        h.prepare(today = "2026-12-07", through = "2026-12-20")

        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(at("2026-12-11T09:00"), repository.getTask(friday.id)?.reminderAt, "a newly picked date, kept as entered")
        // The template is 4 days before the row's day, so Thu 17 Dec gets Sun 13 Dec.
        assertEquals(at("2026-12-13T09:00"), rowOn("2026-12-17").reminderAt)
    }

    // F002 G1: a dated split measures an explicit reminder from the deadline the row has after the split, not from the
    // draft's unmoved deadline. Clock Wed 9 Dec 2026. Fri 11 Dec's dated Daily row (due Fri 11 Dec) is changed to Tue and
    // Thu: no slot is left in its week, so it goes to Tue 15 Dec (week of 14 Dec) and its deadline to Fri 18 Dec (k = 1).

    private val wednesday = Instant.parse("2026-12-09T09:00:00Z")

    /** The dated Daily fixture on Wed 9 Dec; [storedReminder] is the series' reminder (the day before each deadline). */
    private suspend fun datedFriday(storedReminder: String? = null): Task {
        h.clock.now = wednesday
        val draft = TaskDraft("Stretch", CategoryId("fitness"), null, weekOf("2026-12-07"), date("2026-12-11"), RepeatSchedule(RepeatRule.DAILY))
        h.create(draft.copy(reminderAt = storedReminder?.let(::at)), date("2026-12-09"))
        h.prepare(today = "2026-12-09", through = "2026-12-27")
        return h.taskOn("2026-12-11").also {
            assertEquals(date("2026-12-11"), it.occurrence?.occurrenceDate)
            assertEquals(storedReminder?.let(::at), it.reminderAt)
        }
    }

    private suspend fun splitDatedToTueThu(friday: Task, reminder: String?): Task =
        assertIs<TaskUpdated>(
            repository.editTask(
                friday.id,
                draftOf(friday).copy(repeat = tueThu, reminderAt = reminder?.let(::at)),
                ChangeScope.THIS_AND_FOLLOWING,
                date("2026-12-09"),
            ),
        ).task

    private suspend fun assertPlacedOnTuesday15(saved: Task) {
        assertEquals(date("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), saved.weekStart)
        assertEquals(date("2026-12-18"), saved.dueDate)
    }

    /** The edit is refused with the existing precondition and every row and series is as before (the clock moves on first). */
    private suspend fun assertDatedSplitRefused(reminder: String, storedReminder: String? = null) {
        val friday = datedFriday(storedReminder)
        val rowsBefore = h.tasks(from = "2026-12-07", to = "2027-01-03")
        val seriesBefore = h.series()
        val before = h.rawSnapshot()
        h.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException>("$reminder is outside 6 days of Fri 18 Dec") { splitDatedToTueThu(friday, reminder) }

        assertEquals(before, h.rawSnapshot(), "no column of any row or series changed")
        assertEquals(rowsBefore, h.tasks(from = "2026-12-07", to = "2027-01-03"), "dates, deadlines, reminders and series links")
        assertEquals(seriesBefore, h.series())
        assertEquals(storedReminder?.let(::at), repository.getTask(friday.id)?.reminderAt, "the stored reminder is unchanged")
        h.assertChainInvariant("after the refused split")
    }

    @Test
    fun aDatedSplitWithoutAReminderSavesOnTuesdayWithTheMovedDeadline() = runTest {
        val friday = datedFriday()

        val saved = splitDatedToTueThu(friday, reminder = null)

        assertPlacedOnTuesday15(saved)
        assertEquals(null, saved.reminderAt)
    }

    @Test
    fun aDatedSplitReminderOnTheMovedDeadlineIsSavedAndSurvivesAReopen() = runTest {
        val friday = datedFriday()

        val saved = splitDatedToTueThu(friday, reminder = "2026-12-18T09:00")

        assertPlacedOnTuesday15(saved)
        assertEquals(at("2026-12-18T09:00"), saved.reminderAt, "exactly as entered")
        h.reopen()
        val reloaded = assertNotNull(repository.getTask(friday.id))
        assertPlacedOnTuesday15(reloaded)
        assertEquals(at("2026-12-18T09:00"), reloaded.reminderAt)
        assertTrue(at("2026-12-18T09:00") in alarms(), "alarms: ${alarms()}")
        h.assertChainInvariant("after the dated split")
    }

    @Test
    fun aDatedSplitReminderSixDaysAfterTheMovedDeadlineIsSavedAndSurvivesAReopen() = runTest {
        val friday = datedFriday()

        val saved = splitDatedToTueThu(friday, reminder = "2026-12-24T09:00")

        assertPlacedOnTuesday15(saved)
        assertEquals(at("2026-12-24T09:00"), saved.reminderAt)
        h.reopen()
        val reloaded = assertNotNull(repository.getTask(friday.id))
        assertPlacedOnTuesday15(reloaded)
        assertEquals(at("2026-12-24T09:00"), reloaded.reminderAt)
    }

    @Test
    fun aDatedSplitReminderSevenDaysBeforeTheMovedDeadlineIsRefusedChangingNothing() = runTest {
        assertDatedSplitRefused("2026-12-11T09:00")
    }

    @Test
    fun aDatedSplitReminderSevenDaysAfterTheMovedDeadlineIsRefusedChangingNothing() = runTest {
        assertDatedSplitRefused("2026-12-25T09:00")
    }

    @Test
    fun aRefusedDatedSplitLeavesADifferentStoredReminderAndItsSeriesAsTheyWere() = runTest {
        assertDatedSplitRefused("2026-12-25T09:00", storedReminder = "2026-12-10T18:00")
    }

    // The dated inherited case (a deadline moving k weeks moves the reminder k weeks) is covered by
    // TaskWeekdayScheduleTest.aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder; not repeated here.
}
