package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/**
 * [seriesStart] across week 52, week 53 and the year rollover (AC-TF28 to AC-TF28c), where relocating by whole weeks
 * has to cross 31 December and 1 January, plus the Daily and dated cases of AC-TF33.
 */
class SeriesStartYearBoundaryTest {

    private fun date(text: String) = LocalDate.parse(text)

    private fun week(text: String) = WeekStart.containing(date(text))

    private val monWedFri = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val daily = RepeatSchedule(RepeatRule.DAILY)

    @Test
    fun onSaturdayOfWeek52AnUndatedSeriesMovesToMondayOfWeek53() {
        assertEquals(
            SeriesStart(date("2026-12-28"), date("2026-12-28"), 1, null),
            seriesStart(monWedFri, week("2026-12-21"), today = date("2026-12-26"), deadline = null, position = null),
        )
    }

    @Test
    fun onSundayOfWeek53AnUndatedSeriesMovesToMondayOfWeek1() {
        assertEquals(
            SeriesStart(date("2027-01-04"), date("2027-01-04"), 1, null),
            seriesStart(monWedFri, week("2026-12-28"), today = date("2027-01-03"), deadline = null, position = null),
        )
    }

    @Test
    fun aDatedSeriesMovesItsDeadlineOverTheYearEnd() {
        // Created Sat 2 Jan 2027 for the week of 28 Dec, due Fri 1 Jan: F is Mon 4 Jan, the deadline moves to Fri 8 Jan.
        assertEquals(
            SeriesStart(date("2027-01-04"), date("2027-01-08"), 1, 0),
            seriesStart(monWedFri, week("2026-12-28"), today = date("2027-01-02"), deadline = date("2027-01-01"), position = null),
        )
    }

    @Test
    fun aWeekThatStraddlesTheYearEndKeepsItsDaysInOneWeek() {
        // Fri 1 Jan 2027 belongs to the week of 28 Dec 2026, which is what its deadline offset is clamped against.
        assertEquals(
            SeriesStart(date("2026-12-30"), date("2026-12-30"), 0, 0),
            seriesStart(monWedFri, week("2026-12-28"), today = date("2026-12-29"), deadline = date("2026-12-30"), position = null),
        )
        assertEquals(date("2027-01-03"), generatedDueDate(date("2026-12-30"), 5), "clamped to Sunday of its own week")
        assertEquals(date("2027-01-01"), generatedDueDate(date("2026-12-30"), 2))
    }

    @Test
    fun anUndatedDailySeriesStartsTodayOnTheLastDayOfAWeekAndOnTheFirstOfTheNext() {
        assertEquals(
            SeriesStart(date("2026-12-27"), date("2026-12-27"), 0, null),
            seriesStart(daily, week("2026-12-21"), today = date("2026-12-27"), deadline = null, position = null),
        )
        assertEquals(
            SeriesStart(date("2026-12-28"), date("2026-12-28"), 0, null),
            seriesStart(daily, week("2026-12-28"), today = date("2026-12-27"), deadline = null, position = null),
            "a future week starts on its Monday",
        )
    }

    @Test
    fun aDatedDailySeriesInAFutureWeekIsOffsetZero() {
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-16"), 0, 0),
            seriesStart(daily, week("2026-12-14"), today = date("2026-12-10"), deadline = date("2026-12-16"), position = null),
        )
    }
}
