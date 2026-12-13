package app.dayflow.reminder

import app.dayflow.task.CategoryId
import app.dayflow.task.ReconcileReason
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import app.dayflow.data.awaitMatching
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The reminder reconciler with Choose-days schedules (AC-TF34, plan revision 001 section 3): an undated series gives
 * every occurrence its reminder at the same offset from its own date, a dated one keeps the offset from each deadline,
 * and the real alarms are set for the generated rows and delivered once each.
 */
@RunWith(RobolectricTestRunner::class)
class ReminderReconcilerWeekdayTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))
    private val mwf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))

    @AfterTest
    fun tearDown() = h.close()

    private suspend fun createMwf(due: String?, reminder: String): Task = assertIs<TaskCreated>(
        h.repository.createTask(
            TaskDraft(
                title = "Gym",
                categoryId = CategoryId("fitness"),
                notes = null,
                weekStart = WeekStart.containing(LocalDate.parse("2026-12-07")),
                dueDate = due?.let(LocalDate::parse),
                repeat = mwf,
                reminderAt = LocalDateTime.parse(reminder),
            ),
            h.clock.today(h.zone),
            TaskId.random(),
        ),
    ).task

    /** Runs only the alarms (the reminder alarms and the daily wake) for [days] days, as the platform would. */
    private suspend fun runAlarmsFor(days: Int) {
        val end = instant("2026-12-07T08:00:00Z") + days.days
        while (true) {
            val next = (h.reminderAlarms() + listOfNotNull(h.dailyAlarm())).minByOrNull { it.triggerAtTime } ?: break
            val at = Instant.fromEpochMilliseconds(next.triggerAtTime)
            if (at > end) break
            h.clock.now = at
            h.fire(next)
        }
    }

    @Test
    fun anUndatedWeekdaySeriesSetsOneAlarmPerRowAtItsOwnDateAndDeliversEachOnce() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // Reminder 09:00 on the row's own day (offset 0); the rows of the week of 7 Dec are Mon, Wed and Fri.
        val first = createMwf(due = null, reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        // The week of 7 Dec is complete at once; the reconciler's check also generated the weeks ahead. Every row with
        // a reminder still to come has exactly one scheduled reminder, at 09:00 on that row's own Mon, Wed or Fri.
        val rows = (0..3).flatMap { awaitMatching(h.repository.observeWeek(WeekStart.containing(LocalDate.parse("2026-12-07")).let { w -> (0 until it).fold(w) { acc, _ -> acc.next() } })) { true } }
        val scheduled = h.store.scheduled()
        assertEquals(rows.mapNotNull { it.reminderAt }.sorted(), scheduled.values.sorted())
        assertEquals(
            listOf("2026-12-07T09:00", "2026-12-09T09:00", "2026-12-11T09:00").map(LocalDateTime::parse),
            scheduled.values.sorted().take(3),
        )
        assertTrue(scheduled.values.all { it.time.hour == 9 && it.date.dayOfWeek in mwf.weekdays }, "$scheduled")
        assertNotNull(h.alarmFor(first.id))
        assertEquals(scheduled.size, h.reminderAlarms().size)

        runAlarmsFor(days = 10)

        val expected = listOf(
            "2026-12-07T09:00", "2026-12-09T09:00", "2026-12-11T09:00", "2026-12-14T09:00", "2026-12-16T09:00",
        ).map(LocalDateTime::parse)
        assertEquals(expected, h.store.delivered().values.sorted(), "each row once, including next week's, none twice")
        assertEquals(expected.size, h.posts.get())
    }

    @Test
    fun anUndatedReminderTheDayBeforeFiresTheDayBeforeEachRowsDate() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // 20:00 on the day before: Sun 6 Dec is already past, so the first live reminder is Tue 8 Dec for Wed 9.
        createMwf(due = null, reminder = "2026-12-06T20:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        runAlarmsFor(days = 10)

        assertEquals(
            listOf("2026-12-08T20:00", "2026-12-10T20:00", "2026-12-13T20:00", "2026-12-15T20:00").map(LocalDateTime::parse),
            h.store.delivered().values.sorted(),
        )
    }

    @Test
    fun aDatedWeekdaySeriesKeepsItsReminderOffsetFromEachDeadline() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // Due Fri 11 (selected, offset 0): each row is due on its own day, the reminder the day before at 09:00.
        createMwf(due = "2026-12-11", reminder = "2026-12-10T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        runAlarmsFor(days = 10)

        // Mon 7's reminder (6 Dec) was already past when the series was created; the rest follow their deadlines.
        assertEquals(
            listOf("2026-12-08T09:00", "2026-12-10T09:00", "2026-12-13T09:00", "2026-12-15T09:00").map(LocalDateTime::parse),
            h.store.delivered().values.sorted(),
        )
    }
}
