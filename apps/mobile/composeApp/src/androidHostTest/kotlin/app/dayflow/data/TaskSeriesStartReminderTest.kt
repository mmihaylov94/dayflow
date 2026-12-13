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
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * F001 FU1 on the other paths that move a row whole weeks: a create, a repeat added to a task that never had a series and
 * a restart of a stopped series ([app.dayflow.task.startReminder]). An undated reminder picked in this save (every
 * reminder on create) is kept as entered and measured from the row's slot; an unchanged one still moves with the row.
 * Dated reminders move with their deadline (`TaskWeekdayScheduleTest.onSaturdayADatedRowMovesAWeekWithItsDeadlineAndReminder`
 * and `addingARepeatToATaskInAPastWeekMovesItToTheFirstSlotFromToday`).
 *
 * Clock: Fri 11 Dec 2026. A Tue/Thu repeat set in the week of 7 Dec has no slot left there, so the row goes to Tue 15
 * Dec in the week of 14 Dec (k = 1).
 */
@RunWith(RobolectricTestRunner::class)
class TaskSeriesStartReminderTest {

    private val h = RepositoryHarness(Instant.parse("2026-12-11T09:00:00Z"))
    private val repository get() = h.repository
    private val today = date("2026-12-11")
    private val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

    @AfterTest
    fun tearDown() {
        h.close()
    }

    private fun draft(repeat: RepeatSchedule?, reminder: String?) =
        TaskDraft("Stretch", CategoryId("fitness"), null, weekOf("2026-12-07"), null, repeat, reminderAt = reminder?.let(::at))

    private suspend fun rowOn(day: String): Task =
        h.tasks(from = "2026-12-07", to = "2026-12-27").single { it.occurrence?.occurrenceDate == date(day) }

    private suspend fun edit(task: Task, draft: TaskDraft): Task =
        assertIs<TaskUpdated>(repository.editTask(task.id, draft, ChangeScope.THIS_OCCURRENCE, today)).task

    private fun assertOnTuesday15(task: Task) {
        assertEquals(date("2026-12-15"), task.occurrence?.occurrenceDate)
        assertEquals(weekOf("2026-12-14"), task.weekStart)
    }

    @Test
    fun aCreateKeepsAnUndatedReminderAsEnteredWhenTheRowMovesAWeek() = runTest {
        val created = h.create(draft(tueThu, reminder = "2026-12-15T09:00"), today)

        assertOnTuesday15(created)
        assertEquals(at("2026-12-15T09:00"), created.reminderAt, "as entered, not moved to Tue 22 Dec and refused")
        assertEquals(at("2026-12-17T09:00"), rowOn("2026-12-17").reminderAt, "the template is 09:00 on the day itself")
    }

    @Test
    fun addingARepeatKeepsAnUndatedReminderPickedInTheSameSave() = runTest {
        val task = h.create(draft(repeat = null, reminder = "2026-12-11T18:00"), today)

        val saved = edit(task, draftOf(task).copy(repeat = tueThu, reminderAt = at("2026-12-15T09:00")))

        assertOnTuesday15(saved)
        assertEquals(at("2026-12-15T09:00"), repository.getTask(task.id)?.reminderAt)
        assertEquals(at("2026-12-17T09:00"), rowOn("2026-12-17").reminderAt)
        h.assertChainInvariant("after the repeat was added")
    }

    @Test
    fun addingARepeatStillMovesAnUnchangedUndatedReminderWithTheRow() = runTest {
        val task = h.create(draft(repeat = null, reminder = "2026-12-11T18:00"), today)

        val saved = edit(task, draftOf(task).copy(repeat = tueThu))

        assertOnTuesday15(saved)
        assertEquals(at("2026-12-18T18:00"), saved.reminderAt, "moved one week with the row, as before")
        // Three days after Tue 15, so Thu 17 gets Sun 20.
        assertEquals(at("2026-12-20T18:00"), rowOn("2026-12-17").reminderAt)
    }

    @Test
    fun aRestartKeepsAnUndatedReminderPickedInTheSameSave() = runTest {
        h.create(draft(RepeatSchedule(RepeatRule.DAILY), reminder = null), date("2026-12-07"))
        val friday = rowOn("2026-12-11")
        val stopped = assertIs<TaskUpdated>(
            repository.editTask(friday.id, draftOf(friday).copy(repeat = null), ChangeScope.THIS_AND_FOLLOWING, today),
        ).task
        assertEquals(false, stopped.isRecurring)

        val restarted = edit(stopped, draftOf(stopped).copy(repeat = tueThu, reminderAt = at("2026-12-15T09:00")))

        assertOnTuesday15(restarted)
        assertEquals(at("2026-12-15T09:00"), repository.getTask(friday.id)?.reminderAt)
        assertEquals(at("2026-12-17T09:00"), rowOn("2026-12-17").reminderAt)
        h.assertChainInvariant("after the restart")
    }
}
