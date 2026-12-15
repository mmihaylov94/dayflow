package app.dayflow.planner

import app.dayflow.lists.ui.ListsText
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.TaskPriority
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * V2 rows and copy (AC 07, 09; B6, B18): the trailing planned day plus time, the priority marker's spoken text, "Past
 * planned day" by date only, the details lines, the notification label and the Backlog terms.
 */
class V2RowsCopyTest {

    private fun date(text: String) = LocalDate.parse(text)

    private val today = date("2026-12-09")
    private val thisWeek = week("2026-12-07")
    private val names = WeekdayNames.English

    @Test
    fun aRowShowsItsTimeAfterThePlannedWeekdayAndPlannedTodayShowsOnlyTheTime() {
        val timed = testTask("t", weekStart = thisWeek, dueDate = date("2026-12-11"), plannedTime = LocalTime(9, 0))
        assertEquals(
            CompactDueLabel("Fri 09:00", "Planned Friday 11 December, 09:00"),
            compactDueLabel(timed, RowDateStyle.WEEKDAY, today, names, EnglishTaskDateFormat, is24Hour = true),
        )
        val todayTask = timed.copy(dueDate = today)
        assertEquals(
            CompactDueLabel("09:00", "09:00"),
            compactDueLabel(todayTask, RowDateStyle.NONE, today, names, EnglishTaskDateFormat, is24Hour = true),
        )
        assertNull(compactDueLabel(todayTask.copy(plannedTime = null), RowDateStyle.NONE, today, names, EnglishTaskDateFormat))
    }

    @Test
    fun theTimeFollowsTheTwelveHourSetting() {
        assertEquals("9:00 am", EnglishTaskDateFormat.time(LocalTime(9, 0), is24Hour = false))
        assertEquals("5:30 pm", EnglishTaskDateFormat.time(LocalTime(17, 30), is24Hour = false))
        assertEquals("17:30", EnglishTaskDateFormat.time(LocalTime(17, 30), is24Hour = true))
    }

    @Test
    fun onlyHighAndLowHaveASpokenMarker() {
        assertEquals("High priority", PlannerText.priorityLabel(TaskPriority.HIGH))
        assertNull(PlannerText.priorityLabel(TaskPriority.MEDIUM))
        assertEquals("Low priority", PlannerText.priorityLabel(TaskPriority.LOW))
        assertEquals(listOf("High", "Medium", "Low"), TaskPriority.entries.map(PlannerText::priorityName))
    }

    @Test
    fun aSpokenMarkerAlwaysHasAGlyphAndMediumHasNeither() {
        // Post-v2 smoke fixes AC2.1/AC2.3: the glyph and its one spoken label come and go together, so Medium leaves no
        // gap and no silent glyph; High and Low are different shapes.
        TaskPriority.entries.forEach { priority ->
            assertEquals(PlannerText.priorityLabel(priority) == null, priorityMarkerIcon(priority) == null, "$priority")
        }
        kotlin.test.assertNotEquals(priorityMarkerIcon(TaskPriority.HIGH), priorityMarkerIcon(TaskPriority.LOW))
    }

    @Test
    fun aTimeThatPassedTodayIsNotPastItsPlannedDayUntilMidnight() {
        val passed = testTask("p", weekStart = thisWeek, dueDate = today, plannedTime = LocalTime(0, 1))
        assertEquals(false, compactDetail(passed, today, names)?.isOverdue ?: false, "date only (B6)")
        assertEquals(true, compactDetail(passed, date("2026-12-10"), names)?.isOverdue)
        assertEquals("Past planned day", PlannerText.OVERDUE)
        assertEquals("Past planned day (2)", PlannerText.overdueHeader(2))
        assertEquals("Planned today", PlannerText.DUE_TODAY)
    }

    @Test
    fun theNotificationLabelAddsTheTime() {
        assertEquals("Planned today · 09:00", formatPlannedLabel(today, LocalTime(9, 0), today, false, EnglishTaskDateFormat, true))
        assertEquals("Planned Fri 11 Dec", formatPlannedLabel(date("2026-12-11"), null, today, false, EnglishTaskDateFormat, true))
        assertEquals(
            "Past planned day · 4 Dec · 09:00",
            formatPlannedLabel(date("2026-12-04"), LocalTime(9, 0), today, false, EnglishTaskDateFormat, true),
        )
    }

    @Test
    fun theDetailsLinesAddTheTimeAndTheEnd() {
        assertEquals("No week · Backlog · Planned Thu 10 Dec · 09:00", PlannerText.detailWhen("No week · Backlog", "Thu 10 Dec", "09:00"))
        assertEquals("Every day · ends Mon 21 Dec", PlannerText.withRepeatEnd("Every day", "Mon 21 Dec"))
        assertEquals("Every day", PlannerText.withRepeatEnd("Every day", null))

        val limited = testTask(
            "l",
            weekStart = thisWeek,
            occurrence = Occurrence(
                SeriesId("s"),
                today,
                RepeatRule.DAILY,
                date("2026-12-21"),
                end = RepeatEnd.OnDate(date("2026-12-21")),
                endDate = date("2026-12-21"),
            ),
        )
        assertEquals(EnglishTaskDateFormat.weekdayDayMonth(date("2026-12-21"), false), repeatEndDate(limited, today, EnglishTaskDateFormat))
        assertNull(repeatEndDate(testTask("n", weekStart = thisWeek), today, EnglishTaskDateFormat))
    }

    @Test
    fun theBacklogTermsReplaceInbox() {
        assertEquals("Backlog", PlannerText.INBOX)
        assertEquals("Add to Backlog", PlannerText.ADD_TO_INBOX)
        assertEquals("Move to Backlog", PlannerText.MOVE_TO_INBOX)
        assertEquals("No week · Backlog", PlannerText.NO_WEEK_INBOX)
        assertEquals("Nothing in your Backlog. Tasks without a week appear here.", PlannerText.INBOX_EMPTY)
        assertEquals("Planned day", PlannerText.DUE_DATE)
        assertEquals("Scheduled · Backlog", ListsText.SCHEDULED_INBOX)
    }
}
