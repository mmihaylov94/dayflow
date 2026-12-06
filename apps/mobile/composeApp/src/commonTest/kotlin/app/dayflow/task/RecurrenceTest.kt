package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

class RecurrenceTest {

    private fun date(text: String) = LocalDate.parse(text)

    private fun dates(vararg text: String) = text.map(::date)

    // occurrenceDates: bounds

    @Test
    fun includesTheAnchorWhenAfterIsBeforeIt() {
        assertEquals(
            dates("2026-12-26", "2027-01-02"),
            occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-25"), through = date("2027-01-02")),
        )
    }

    @Test
    fun excludesAfterAndIncludesThrough() {
        // after is exclusive: the anchor itself is skipped. through is inclusive: 2027-01-09 is on the grid and kept.
        assertEquals(
            dates("2027-01-02", "2027-01-09"),
            occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-26"), through = date("2027-01-09")),
        )
    }

    @Test
    fun anAfterThatIsNotOnTheGridStillStartsAtTheNextGridDate() {
        assertEquals(
            dates("2027-01-02", "2027-01-09"),
            occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-27"), through = date("2027-01-10")),
        )
    }

    @Test
    fun neverReturnsDatesBeforeTheAnchorWhateverAfterIs() {
        assertEquals(
            dates("2026-12-26", "2026-12-27", "2026-12-28"),
            occurrenceDates(RepeatRule.DAILY, date("2026-12-26"), after = date("2020-01-01"), through = date("2026-12-28")),
        )
    }

    @Test
    fun returnsNothingWhenNoGridDateFallsInTheRange() {
        // The next Saturday after the anchor (2 Jan) is past through.
        assertEquals(
            emptyList(),
            occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-26"), through = date("2027-01-01")),
        )
        // through is before the anchor.
        assertEquals(
            emptyList(),
            occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-01"), through = date("2026-12-25")),
        )
        // after equals through, and after is past through.
        assertEquals(
            emptyList(),
            occurrenceDates(RepeatRule.DAILY, date("2026-12-01"), after = date("2026-12-10"), through = date("2026-12-10")),
        )
        assertEquals(
            emptyList(),
            occurrenceDates(RepeatRule.DAILY, date("2026-12-01"), after = date("2026-12-11"), through = date("2026-12-10")),
        )
    }

    @Test
    fun aSingleDayRangeOnTheGridReturnsThatDay() {
        assertEquals(
            dates("2026-12-05"),
            occurrenceDates(RepeatRule.DAILY, date("2026-12-01"), after = date("2026-12-04"), through = date("2026-12-05")),
        )
    }

    // occurrenceDates: rules

    @Test
    fun dailyYieldsEveryDayAscendingAcrossMonthYearAndLeapDay() {
        assertEquals(
            dates("2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02"),
            occurrenceDates(RepeatRule.DAILY, date("2026-12-30"), after = date("2026-12-29"), through = date("2027-01-02")),
        )
        assertEquals(
            dates("2028-02-28", "2028-02-29", "2028-03-01"),
            occurrenceDates(RepeatRule.DAILY, date("2028-02-01"), after = date("2028-02-27"), through = date("2028-03-01")),
        )
    }

    @Test
    fun weeklyKeepsTheAnchorWeekdayAndSkipsOtherDays() {
        val result = occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-01"), through = date("2027-02-01"))

        assertEquals(dates("2026-12-26", "2027-01-02", "2027-01-09", "2027-01-16", "2027-01-23", "2027-01-30"), result)
        assertTrue(result.all { it.dayOfWeek == DayOfWeek.SATURDAY })
    }

    @Test
    fun weeklySeriesAnchoredOnSaturday26December2026GivesOne2January2027AndItLandsInTheWeekOf28December() {
        val result = occurrenceDates(RepeatRule.WEEKLY, date("2026-12-26"), after = date("2026-12-27"), through = date("2027-01-03"))

        assertEquals(dates("2027-01-02"), result)
        assertEquals(date("2026-12-28"), WeekStart.containing(result.single()).date)
    }

    @Test
    fun weeklySeriesKeepsOneOccurrencePerSaturdayAcrossTheEuropeanClockChangeOf28March2027() {
        val result = occurrenceDates(RepeatRule.WEEKLY, date("2027-03-06"), after = date("2027-03-05"), through = date("2027-04-10"))

        assertEquals(dates("2027-03-06", "2027-03-13", "2027-03-20", "2027-03-27", "2027-04-03", "2027-04-10"), result)
        assertTrue(result.all { it.dayOfWeek == DayOfWeek.SATURDAY })
        // Exactly one occurrence in each week, none missing and none doubled.
        assertEquals(result.size, result.map { WeekStart.containing(it) }.distinct().size)
    }

    @Test
    fun aSundayWeeklySeriesAnchoredOnTheClockChangeDayStaysOnSunday() {
        val result = occurrenceDates(RepeatRule.WEEKLY, date("2027-03-28"), after = date("2027-03-27"), through = date("2027-04-11"))

        assertEquals(dates("2027-03-28", "2027-04-04", "2027-04-11"), result)
    }

    @Test
    fun resultIsStableWhenCalledAgainWithTheSameArguments() {
        val first = occurrenceDates(RepeatRule.DAILY, date("2026-12-01"), after = date("2026-12-03"), through = date("2026-12-20"))
        val second = occurrenceDates(RepeatRule.DAILY, date("2026-12-01"), after = date("2026-12-03"), through = date("2026-12-20"))

        assertEquals(first, second)
        assertEquals(first.sorted(), first)
        assertEquals(first.distinct(), first)
    }

    // catch-up window (U-1)

    @Test
    fun catchUpFloorIsSevenDaysBeforeToday() {
        assertEquals(date("2026-11-28"), catchUpFloor(date("2026-12-05")))
        assertEquals(date("2026-12-27"), catchUpFloor(date("2027-01-03")))
        assertEquals(date("2028-02-26"), catchUpFloor(date("2028-03-04"))) // across a leap day
    }

    @Test
    fun usingTheCatchUpFloorAsAfterStartsSixDaysBeforeToday() {
        val today = date("2026-12-05")
        val daily = occurrenceDates(RepeatRule.DAILY, date("2026-01-01"), after = catchUpFloor(today), through = today)

        // today - 6 .. today: seven days, nothing older (U-1: the last 7 days).
        assertEquals(dates("2026-11-29", "2026-11-30", "2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05"), daily)
    }

    @Test
    fun aWeeklySeriesAbsentForAMonthCatchesUpAtMostOneOccurrence() {
        val today = date("2026-12-27") // Sunday; the series is anchored on Saturday 28 Nov
        val weekly = occurrenceDates(RepeatRule.WEEKLY, date("2026-11-28"), after = catchUpFloor(today), through = date("2027-01-10"))

        // 5, 12 and 19 December are older than the window and skipped; 26 December is the one catch-up date.
        assertEquals(dates("2026-12-26", "2027-01-02", "2027-01-09"), weekly)
    }

    // generationThrough

    private fun week(text: String) = WeekStart.containing(date(text))

    @Test
    fun generationThroughOnTheCurrentWeekReachesTheEndOfNextWeek() {
        val current = week("2026-12-05") // Mon 30 Nov - Sun 6 Dec

        assertEquals(date("2026-12-13"), generationThrough(selected = current, current = current, today = date("2026-12-05")))
    }

    @Test
    fun generationThroughFollowsAFutureSelectedWeek() {
        assertEquals(
            date("2026-12-20"),
            generationThrough(selected = week("2026-12-14"), current = week("2026-12-05"), today = date("2026-12-05")),
        )
    }

    @Test
    fun generationThroughForAPastWeekStillCoversNextWeek() {
        assertEquals(
            date("2026-12-13"),
            generationThrough(selected = week("2026-10-05"), current = week("2026-12-05"), today = date("2026-12-05")),
        )
    }

    @Test
    fun generationThroughCrossesTheYearBoundary() {
        val current = week("2026-12-28")

        assertEquals(date("2027-01-10"), generationThrough(selected = current, current = current, today = date("2026-12-28")))
    }

    @Test
    fun generationThroughIsCappedAt366DaysAfterToday() {
        val today = date("2026-12-05")

        assertEquals(
            date("2027-12-06"),
            generationThrough(selected = week("2035-06-04"), current = week("2026-12-05"), today = today),
        )
        assertEquals(
            today.plus(366, DateTimeUnit.DAY),
            generationThrough(selected = week("2100-01-01"), current = week("2026-12-05"), today = today),
        )
    }

    @Test
    fun generationThroughCapBoundaryIsInclusiveAndSelectedWeeksBelowItAreNotShortened() {
        val today = date("2026-12-04") // Friday: today + 366 days is Sunday 5 December 2027
        val current = week("2026-12-04")

        // A week that ends exactly on the cap keeps its own end date.
        assertEquals(date("2027-12-05"), generationThrough(week("2027-11-29"), current, today))
        // The week before ends earlier and is not extended to the cap.
        assertEquals(date("2027-11-28"), generationThrough(week("2027-11-22"), current, today))
        // The following week would end after the cap and is cut to it.
        assertEquals(date("2027-12-05"), generationThrough(week("2027-12-06"), current, today))
    }
}
