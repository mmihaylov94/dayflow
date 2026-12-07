package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/** The schedule-aware grid and the series-start rule (plan revision 003 section A; AC-TF28 to AC-TF28e, AC-TF33). */
class SeriesStartTest {

    private fun date(text: String) = LocalDate.parse(text)

    private fun dates(vararg text: String) = text.map(::date)

    private fun week(text: String) = WeekStart.containing(date(text))

    private val monWedFri = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val daily = RepeatSchedule(RepeatRule.DAILY)

    // The weekday grid

    @Test
    fun aWeekdayGridHasOnlyTheSelectedDaysOnOrAfterItsAnchor() {
        assertEquals(
            dates("2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18"),
            occurrenceDates(monWedFri, date("2026-12-09"), after = date("2026-12-01"), through = date("2026-12-20")),
        )
        assertEquals(dates("2026-12-11"), occurrenceDates(monWedFri, date("2026-12-07"), date("2026-12-09"), date("2026-12-13")))
    }

    @Test
    fun theNextWeekdayOccurrenceSkipsUnselectedDaysAndWeekends() {
        assertEquals(date("2026-12-09"), nextOccurrenceDate(monWedFri, date("2026-12-07")))
        assertEquals(date("2026-12-14"), nextOccurrenceDate(monWedFri, date("2026-12-11")))
        assertEquals(date("2026-12-08"), nextOccurrenceDate(daily, date("2026-12-07")))
        assertEquals(date("2026-12-14"), nextOccurrenceDate(RepeatSchedule(RepeatRule.WEEKLY), date("2026-12-07")))
    }

    @Test
    fun aWeekdayOccurrenceIsOnTheGridOnlyOnSelectedDaysFromTheAnchor() {
        assertTrue(isOccurrenceDate(monWedFri, date("2026-12-07"), date("2026-12-16")))
        assertFalse(isOccurrenceDate(monWedFri, date("2026-12-07"), date("2026-12-15")))
        assertFalse(isOccurrenceDate(monWedFri, date("2026-12-09"), date("2026-12-07")), "never before the anchor")
    }

    @Test
    fun repeatsAfterUsesTheWeekdayGrid() {
        val friday = Occurrence(SeriesId("s"), date("2026-12-11"), RepeatRule.WEEKDAYS, date("2026-12-13"), weekdays = monWedFri.weekdays)
        assertFalse(friday.repeatsAfter, "no selected day after Fri 11 up to Sun 13")
        assertTrue(friday.copy(seriesUntil = date("2026-12-14")).repeatsAfter)
    }

    @Test
    fun onceAWeekHasNoSlots() {
        assertFailsWith<IllegalArgumentException> { isSlot(RepeatSchedule(RepeatRule.WEEKLY), date("2026-12-07")) }
        assertFailsWith<IllegalArgumentException> {
            seriesStart(RepeatSchedule(RepeatRule.WEEKLY), week("2026-12-07"), date("2026-12-07"), null, null)
        }
    }

    // Deadline offset and generated deadlines

    @Test
    fun theOffsetIsZeroOnASelectedDayAndMeasuredFromTheLatestEarlierSlotOtherwise() {
        assertEquals(0, dueOffsetDays(monWedFri, date("2026-12-11")))
        assertEquals(0, dueOffsetDays(daily, date("2026-12-13")))
        assertEquals(1, dueOffsetDays(monWedFri, date("2026-12-08")), "Tue: base Mon")
        assertEquals(2, dueOffsetDays(monWedFri, date("2026-12-13")), "Sun: base Fri")
        val wedFri = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
        assertEquals(0, dueOffsetDays(wedFri, date("2026-12-07")), "Mon before every slot: base is the first slot, offset never negative")
    }

    @Test
    fun aGeneratedDeadlineIsTheOccurrencePlusTheOffsetClampedToItsSunday() {
        assertEquals(date("2026-12-09"), generatedDueDate(date("2026-12-07"), 2))
        assertEquals(date("2026-12-13"), generatedDueDate(date("2026-12-11"), 2), "Fri + 2 = Sun")
        assertEquals(date("2026-12-13"), generatedDueDate(date("2026-12-12"), 3), "clamped to Sunday")
        assertEquals(date("2026-12-07"), generatedDueDate(date("2026-12-07"), 0))
        assertNull(generatedDueDate(date("2026-12-07"), null), "undated series")
    }

    // Series start (AC-TF28 to AC-TF28e)

    @Test
    fun undatedMonWedFriCreatedOnMondayStartsThatMonday() {
        assertEquals(
            SeriesStart(floor = date("2026-12-07"), slot = date("2026-12-07"), weekShift = 0, dueOffset = null),
            seriesStart(monWedFri, week("2026-12-07"), today = date("2026-12-07"), deadline = null, position = null),
        )
    }

    @Test
    fun undatedOnThursdayStartsOnFridayAndOnSaturdayMovesToNextMonday() {
        assertEquals(
            SeriesStart(date("2026-12-11"), date("2026-12-11"), 0, null),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-10"), null, null),
        )
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-14"), 1, null),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-12"), null, null),
        )
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-14"), 0, null),
            seriesStart(monWedFri, week("2026-12-14"), date("2026-12-10"), null, null),
            "a future week starts on its Monday",
        )
    }

    @Test
    fun aDailySeriesStartsTodayInTheCurrentWeek() {
        assertEquals(
            SeriesStart(date("2026-12-10"), date("2026-12-10"), 0, null),
            seriesStart(daily, week("2026-12-07"), date("2026-12-10"), null, null),
        )
    }

    @Test
    fun aDatedChooseDaysSeriesPlacesTheRowOnItsDeadline() {
        assertEquals(
            SeriesStart(date("2026-12-07"), date("2026-12-11"), 0, 0),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-07"), date("2026-12-11"), null),
        )
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-18"), 0, 0),
            seriesStart(monWedFri, week("2026-12-14"), date("2026-12-07"), date("2026-12-18"), null),
        )
        assertEquals(
            SeriesStart(date("2026-12-11"), date("2026-12-11"), 0, 0),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-10"), date("2026-12-11"), null),
        )
    }

    @Test
    fun onSaturdayADatedSeriesMovesOneWeekWithItsDeadline() {
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-18"), 1, 0),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-12"), date("2026-12-11"), null),
        )
    }

    @Test
    fun aDeadlineOnAnUnselectedDayKeepsItsOffset() {
        assertEquals(
            SeriesStart(date("2026-12-07"), date("2026-12-07"), 0, 2),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-07"), date("2026-12-13"), null),
        )
    }

    @Test
    fun aPastDeadlineIsKeptAndTheRowGoesToTheFirstSlotFromToday() {
        // AC-TF28e: Daily due Tue 8 on Thu 10 sits on Thu 10; Mon/Wed/Fri due Tue 8 sits on Fri 11 with offset +1.
        assertEquals(SeriesStart(date("2026-12-10"), date("2026-12-10"), 0, 0), seriesStart(daily, week("2026-12-07"), date("2026-12-10"), date("2026-12-08"), null))
        assertEquals(SeriesStart(date("2026-12-11"), date("2026-12-11"), 0, 1), seriesStart(monWedFri, week("2026-12-07"), date("2026-12-10"), date("2026-12-08"), null))
    }

    @Test
    fun aRestartIsRaisedToTheChainPosition() {
        // AC-TF28d: re-enabling on Wed 9 with the clock on Mon 7 starts on Wed 9, never Monday.
        assertEquals(
            SeriesStart(date("2026-12-09"), date("2026-12-09"), 0, null),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-07"), null, position = date("2026-12-09")),
        )
    }

    @Test
    fun aWeekEntirelyBeforeTodayMovesToTheFirstSlotFromTodayByWholeWeeks() {
        // P-34 case c: the week of 23 Nov, today Thu 10 Dec: F is Fri 11, two weeks later, and the deadline Fri 27 Nov
        // moves to Fri 11 Dec.
        assertEquals(
            SeriesStart(date("2026-12-11"), date("2026-12-11"), 2, 0),
            seriesStart(monWedFri, week("2026-11-23"), date("2026-12-10"), date("2026-11-27"), null),
        )
    }
}
