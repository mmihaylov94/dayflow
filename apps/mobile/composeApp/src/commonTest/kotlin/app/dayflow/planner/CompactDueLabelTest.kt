package app.dayflow.planner

import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

/**
 * The compact row's deadline (AC-102): the weekday in a week, a date outside it, the year only when it differs. Dates
 * come from a [TaskDateFormat] (F001 FU3) and weekdays from [WeekdayNames]; the cases use the en-GB-shaped test instance.
 */
class CompactDueLabelTest {

    private val today = LocalDate.parse("2026-12-09")
    private val thisWeek = week("2026-12-07")
    private val names = WeekdayNames.English

    private fun task(due: String?, week: WeekStart? = thisWeek) =
        testTask("t", weekStart = week, dueDate = due?.let(LocalDate::parse))

    private fun label(task: app.dayflow.task.Task, style: RowDateStyle) = compactDueLabel(task, style, today, names, EnglishTaskDateFormat)

    @Test
    fun aWeeklyRowShowsOnlyTheShortWeekdayAndSpeaksTheFullDate() {
        val label = label(task("2026-12-11"), RowDateStyle.WEEKDAY)

        assertEquals("Fri", label?.text)
        assertEquals("Planned Friday 11 December", label?.spoken)
    }

    @Test
    fun aGrandfatheredDeadlineOutsideTheWeekNeverShowsABareWeekday() {
        val label = label(task("2026-12-14"), RowDateStyle.WEEKDAY)

        assertEquals("14 Dec", label?.text)
        assertEquals("Planned Monday 14 December, outside this week", label?.spoken)
    }

    @Test
    fun datesAndSpokenFormsComeFromTheFormatterAndTheWeekdayFromTheNames() {
        val dates = app.dayflow.testing.TaggingTaskDateFormat
        fun tagged(task: app.dayflow.task.Task, style: RowDateStyle) = compactDueLabel(task, style, today, names, dates)

        assertEquals(CompactDueLabel("Fri", "Planned spoken(2026-12-11)"), tagged(task("2026-12-11"), RowDateStyle.WEEKDAY))
        assertEquals(
            CompactDueLabel("dm(2026-12-14)", "Planned spoken(2026-12-14), outside this week"),
            tagged(task("2026-12-14"), RowDateStyle.WEEKDAY),
        )
        assertEquals(CompactDueLabel("wdm(2026-12-07)", "Planned spoken(2026-12-07)"), tagged(task("2026-12-07", null), RowDateStyle.DATE))
        assertEquals(
            CompactDueLabel("wdm+y(2027-01-04)", "Planned spoken+y(2027-01-04)"),
            tagged(task("2027-01-04", null), RowDateStyle.DATE),
        )
    }

    @Test
    fun aDeadlineOnTheFirstDayOutsideTheWeekIsADateAndOnTheLastDayInsideItIsAWeekday() {
        assertEquals("Sun", label(task("2026-12-13"), RowDateStyle.WEEKDAY)?.text)
        assertEquals("6 Dec", label(task("2026-12-06"), RowDateStyle.WEEKDAY)?.text)
        assertEquals("Mon", label(task("2026-12-07"), RowDateStyle.WEEKDAY)?.text)
    }

    @Test
    fun theDateStyleShowsTheWeekdayDayAndMonth() {
        val label = label(task("2026-12-07", week = null), RowDateStyle.DATE)

        assertEquals("Mon 7 Dec", label?.text)
        assertEquals("Planned Monday 7 December", label?.spoken)
    }

    @Test
    fun aDifferentYearIsAddedToEveryDateForm() {
        assertEquals("Mon 4 Jan 2027", label(task("2027-01-04", week = null), RowDateStyle.DATE)?.text)
        assertEquals("Planned Monday 4 January 2027", label(task("2027-01-04", week = null), RowDateStyle.DATE)?.spoken)
        assertEquals("1 Jan 2027", label(task("2027-01-01"), RowDateStyle.WEEKDAY)?.text, "outside its week, in another year")
    }

    @Test
    fun aWeeklyStyleRowWithoutAWeekFallsBackToTheDateStyle() {
        assertEquals("Mon 7 Dec", label(task("2026-12-07", week = null), RowDateStyle.WEEKDAY)?.text)
    }

    @Test
    fun noDeadlineAndTheNoneStyleShowNothingNotEvenAWeekday() {
        assertNull(label(task(null), RowDateStyle.WEEKDAY))
        assertNull(label(task(null), RowDateStyle.DATE))
        assertNull(label(task("2026-12-09"), RowDateStyle.NONE))
    }

    @Test
    fun theStyleOfEachRowKind() {
        val t = task("2026-12-09")

        assertEquals(RowDateStyle.WEEKDAY, PlannerRow.TaskItem(t).dateStyle())
        assertEquals(RowDateStyle.DATE, PlannerRow.DueItem(t, DueSection.OVERDUE).dateStyle())
        assertEquals(RowDateStyle.NONE, PlannerRow.DueItem(t, DueSection.TODAY).dateStyle())
    }

    // "Scheduled Mon" for an undated weekday occurrence (slice B2, prototype line 260)

    private fun occurrenceTask(rule: app.dayflow.task.RepeatRule, date: String, dueDate: LocalDate? = null) = testTask(
        "o",
        weekStart = WeekStart.containing(LocalDate.parse(date)),
        dueDate = dueDate,
        occurrence = app.dayflow.task.Occurrence(
            app.dayflow.task.SeriesId("s"),
            LocalDate.parse(date),
            rule,
            seriesUntil = null,
            weekdays = if (rule == app.dayflow.task.RepeatRule.WEEKDAYS) setOf(kotlinx.datetime.DayOfWeek.MONDAY) else emptySet(),
        ),
    )

    @Test
    fun anUndatedDailyOrChosenDayOccurrenceShowsItsScheduledDay() {
        val today = LocalDate.parse("2026-12-09")
        val daily = compactDetail(occurrenceTask(app.dayflow.task.RepeatRule.DAILY, "2026-12-10"), today, WeekdayNames.English)
        assertEquals("Scheduled Thu", daily?.scheduled)
        assertEquals("Scheduled Thursday", daily?.scheduledSpoken)
        val chosen = compactDetail(occurrenceTask(app.dayflow.task.RepeatRule.WEEKDAYS, "2026-12-14"), today, WeekdayNames.English)
        assertEquals("Scheduled Mon", chosen?.scheduled)
    }

    @Test
    fun oncePerWeekAndDatedOccurrencesShowNoScheduledDay() {
        val today = LocalDate.parse("2026-12-09")
        assertNull(compactDetail(occurrenceTask(app.dayflow.task.RepeatRule.WEEKLY, "2026-12-10"), today, WeekdayNames.English))
        val dated = occurrenceTask(app.dayflow.task.RepeatRule.DAILY, "2026-12-10", dueDate = LocalDate.parse("2026-12-10"))
        assertNull(compactDetail(dated, today, WeekdayNames.English)?.scheduled)
    }
}
