package app.dayflow.goals.ui

import app.dayflow.planner.WeekdayNames
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * The day in Goals rows (D018 M-1): the link sheet's results and a goal's linked tasks reuse the planner's compact-row
 * labels as Search shows them, so occurrences of one week can be told apart on screen and when spoken.
 */
class GoalRowDayTest {

    private val today = LocalDate.parse("2026-12-16")
    private val week = WeekStart.containing(LocalDate.parse("2026-12-14"))
    private val weekText = "Dec 14–20, 2026"

    private fun day(task: Task) = goalRowDayParts(task, today, WeekdayNames.English, EnglishTaskDateFormat)

    private fun daily(id: String, date: String, dueDate: LocalDate? = null) = testTask(
        id,
        title = "Morning run",
        weekStart = week,
        dueDate = dueDate,
        occurrence = Occurrence(SeriesId("run"), LocalDate.parse(date), RepeatRule.DAILY, seriesUntil = null),
    )

    private fun visible(parts: List<GoalRowPart>) = parts.joinToString(" · ") { it.text }

    private fun linkLabel(task: Task) = GoalsText.linkRowLabel(
        title = task.title,
        linkedHere = false,
        details = linkRowParts("Fitness", weekText, day(task), task.isCompleted, status = null).map { it.spoken },
    )

    @Test
    fun twoUndatedOccurrencesOfOneWeekShowAndSpeakDifferentDays() {
        val monday = daily("mon", "2026-12-14")
        val tuesday = daily("tue", "2026-12-15")

        assertEquals("Fitness · Dec 14–20, 2026 · Scheduled Mon", visible(linkRowParts("Fitness", weekText, day(monday), false, null)))
        assertEquals("Fitness · Dec 14–20, 2026 · Scheduled Tue", visible(linkRowParts("Fitness", weekText, day(tuesday), false, null)))
        assertEquals("Link Morning run, Fitness, Dec 14–20, 2026, Scheduled Monday", linkLabel(monday))
        assertEquals("Link Morning run, Fitness, Dec 14–20, 2026, Scheduled Tuesday", linkLabel(tuesday))
        assertNotEquals(linkLabel(monday), linkLabel(tuesday))
    }

    @Test
    fun aDatedTaskShowsItsPlannedDayAndTimeAndPastPlannedDayWhenUnfinished() {
        val past = testTask("p", title = "Dentist", weekStart = week, dueDate = LocalDate.parse("2026-12-15"), plannedTime = LocalTime(9, 0))
        val parts = day(past)

        assertEquals(listOf("Tue 15 Dec 09:00", "Past planned day"), parts.map { it.text })
        assertEquals(listOf("Planned Tuesday 15 December, 09:00", "Past planned day"), parts.map { it.spoken })
        assertTrue(parts.last().isError)

        val done = past.copy(completedAt = Instant.parse("2026-12-15T10:00:00Z"))
        assertEquals(listOf("Tue 15 Dec 09:00"), day(done).map { it.text }, "a completed task is never past its day")
        assertEquals(
            "Link Dentist, Fitness, Dec 14–20, 2026, Planned Tuesday 15 December, 09:00, Completed",
            linkLabel(done),
        )
    }

    @Test
    fun aDatedOccurrenceShowsOnlyItsDateAndABacklogTaskNoDay() {
        val dated = daily("d", "2026-12-17", dueDate = LocalDate.parse("2026-12-17"))
        assertEquals(listOf("Thu 17 Dec"), day(dated).map { it.text }, "no Scheduled when the date already shows the day")
        assertTrue(day(testTask("b", weekStart = null)).isEmpty())
        assertFalse(day(dated).any { it.isError })
    }

    @Test
    fun aLinkedTaskRowShowsTheWeekTheDayAndCompleted() {
        val monday = daily("mon", "2026-12-14").copy(completedAt = Instant.parse("2026-12-14T08:00:00Z"))
        val parts = linkedTaskParts("14 – 20 Dec", weekText, day(monday), monday.isCompleted)

        assertEquals("14 – 20 Dec · Scheduled Mon · Completed", visible(parts))
        assertEquals("Dec 14–20, 2026, Scheduled Monday, Completed", parts.joinToString(", ") { it.spoken })
        assertEquals("Backlog", visible(linkedTaskParts(null, null, emptyList(), completed = false)))
    }
}
