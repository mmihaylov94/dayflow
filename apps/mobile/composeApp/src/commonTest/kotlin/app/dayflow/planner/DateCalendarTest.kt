package app.dayflow.planner

import app.dayflow.testing.EnglishTaskDateFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus

/**
 * The pure helpers behind the Dayflow date calendar (AC-TF52, AC-TF61): which months a week-bounded calendar may browse,
 * how one arrow tap or swipe steps a month, the Monday-first grid and which days can be chosen. The composable is proved
 * on a device by `DateCalendarAcceptanceTest`.
 */
class DateCalendarTest {

    private val december2026 = YearMonth(2026, Month.DECEMBER)
    private val january2027 = YearMonth(2027, Month.JANUARY)
    private val november2026 = YearMonth(2026, Month.NOVEMBER)

    /** Mon 7 to Sun 13 December 2026: one month. */
    private val singleMonthWeek = week("2026-12-07")

    /** Mon 30 November to Sun 6 December 2026: two months. */
    private val monthEndWeek = week("2026-11-30")

    /** Mon 28 December 2026 to Sun 3 January 2027: two years. */
    private val yearEndWeek = week("2026-12-28")

    // browsableMonths

    @Test
    fun anUnboundedCalendarHasNoBrowsableRange() {
        assertNull(browsableMonths(null))
    }

    @Test
    fun aWeekInsideOneMonthBrowsesThatMonthOnly() {
        val months = assertNotNull(browsableMonths(singleMonthWeek))

        assertEquals(december2026, months.start)
        assertEquals(december2026, months.endInclusive)
    }

    @Test
    fun aWeekSpanningTwoMonthsBrowsesBoth() {
        val months = assertNotNull(browsableMonths(monthEndWeek))

        assertEquals(november2026, months.start)
        assertEquals(december2026, months.endInclusive)
    }

    @Test
    fun aWeekSpanningTheYearEndBrowsesDecemberAndJanuary() {
        val months = assertNotNull(browsableMonths(yearEndWeek))

        assertEquals(december2026, months.start)
        assertEquals(january2027, months.endInclusive)
    }

    @Test
    fun aLeapDayWeekBrowsesFebruaryAndMarch() {
        val months = assertNotNull(browsableMonths(week("2028-02-28"))) // Mon 28 Feb to Sun 5 Mar 2028

        assertEquals(YearMonth(2028, Month.FEBRUARY), months.start)
        assertEquals(YearMonth(2028, Month.MARCH), months.endInclusive)
    }

    // canStepMonth and stepMonth

    @Test
    fun anUnboundedCalendarStepsFreelyInBothDirections() {
        assertTrue(canStepMonth(december2026, 1, null))
        assertTrue(canStepMonth(december2026, -1, null))
        assertTrue(canStepMonth(YearMonth(1999, Month.JANUARY), -1, null))
        assertTrue(canStepMonth(YearMonth(2099, Month.DECEMBER), 1, null))
        assertEquals(january2027, stepMonth(december2026, 1, null), "one step crosses the year end")
        assertEquals(december2026, stepMonth(january2027, -1, null))
        assertEquals(YearMonth(2026, Month.FEBRUARY), stepMonth(YearMonth(2026, Month.MARCH), -1, null))
    }

    @Test
    fun aSingleMonthWeekCannotStepAtAll() {
        assertFalse(canStepMonth(december2026, 1, singleMonthWeek))
        assertFalse(canStepMonth(december2026, -1, singleMonthWeek))
        assertEquals(december2026, stepMonth(december2026, 1, singleMonthWeek), "unchanged when it cannot step")
        assertEquals(december2026, stepMonth(december2026, -1, singleMonthWeek))
    }

    @Test
    fun aTwoMonthWeekStepsBetweenItsTwoMonthsAndNoFurther() {
        assertTrue(canStepMonth(november2026, 1, monthEndWeek))
        assertFalse(canStepMonth(november2026, -1, monthEndWeek), "no month before the week's first")
        assertTrue(canStepMonth(december2026, -1, monthEndWeek))
        assertFalse(canStepMonth(december2026, 1, monthEndWeek), "no month after the week's last")

        assertEquals(december2026, stepMonth(november2026, 1, monthEndWeek))
        assertEquals(november2026, stepMonth(december2026, -1, monthEndWeek))
        assertEquals(november2026, stepMonth(november2026, -1, monthEndWeek))
        assertEquals(december2026, stepMonth(december2026, 1, monthEndWeek))
    }

    @Test
    fun aYearEndWeekStepsBetweenDecemberAndJanuaryAcrossTheYear() {
        assertTrue(canStepMonth(december2026, 1, yearEndWeek))
        assertFalse(canStepMonth(december2026, -1, yearEndWeek), "November is outside the week")
        assertTrue(canStepMonth(january2027, -1, yearEndWeek))
        assertFalse(canStepMonth(january2027, 1, yearEndWeek), "February is outside the week")

        assertEquals(january2027, stepMonth(december2026, 1, yearEndWeek))
        assertEquals(december2026, stepMonth(january2027, -1, yearEndWeek))
        assertEquals(december2026, stepMonth(december2026, -1, yearEndWeek))
        assertEquals(january2027, stepMonth(january2027, 1, yearEndWeek))
    }

    @Test
    fun oneStepMovesExactlyOneMonthSoRepeatedStepsStopAtTheBound() {
        var month = november2026
        month = stepMonth(month, 1, monthEndWeek)
        assertEquals(december2026, month)
        month = stepMonth(month, 1, monthEndWeek)
        assertEquals(december2026, month, "a second step past the bound does nothing")
        month = stepMonth(month, -1, monthEndWeek)
        assertEquals(november2026, month)
    }

    @Test
    fun stepMonthAndCanStepMonthAgreeForEveryMonthAndBound() {
        val bounds = listOf(null, singleMonthWeek, monthEndWeek, yearEndWeek)
        for (bound in bounds) {
            var month = YearMonth(2026, Month.OCTOBER)
            repeat(6) {
                for (step in listOf(-1, 1)) {
                    val moved = stepMonth(month, step, bound)
                    if (canStepMonth(month, step, bound)) {
                        assertEquals(month.plus(step, DateTimeUnit.MONTH), moved, "$bound $month $step")
                    } else {
                        assertEquals(month, moved, "$bound $month $step")
                    }
                }
                month = month.plus(1, DateTimeUnit.MONTH)
            }
        }
    }

    // calendarMonthCells

    private fun cellsOf(month: YearMonth) = calendarMonthCells(month)

    /** The column of [date] in the Monday-first grid: Monday is 0 and Sunday is 6. */
    private fun mondayFirstColumn(date: LocalDate): Int = date.dayOfWeek.ordinal

    @Test
    fun december2026StartsOnATuesdayWithOneLeadingBlank() {
        val cells = cellsOf(december2026)

        assertEquals(1, cells.takeWhile { it == null }.size)
        assertEquals(LocalDate(2026, 12, 1), cells[1])
        assertEquals(LocalDate(2026, 12, 31), cells.filterNotNull().last())
        assertEquals(31, cells.filterNotNull().size)
        assertEquals(0, cells.size % 7)
    }

    @Test
    fun aMonthStartingOnAMondayHasNoLeadingBlank() {
        val cells = cellsOf(YearMonth(2027, Month.FEBRUARY)) // Mon 1 to Sun 28 February 2027

        assertEquals(LocalDate(2027, 2, 1), cells.first())
        assertEquals(28, cells.filterNotNull().size)
        assertEquals(28, cells.size, "four whole weeks need no blanks")
    }

    @Test
    fun aMonthStartingOnASundayHasSixLeadingBlanks() {
        val cells = cellsOf(YearMonth(2026, Month.FEBRUARY)) // Sun 1 February 2026

        assertEquals(6, cells.takeWhile { it == null }.size)
        assertEquals(LocalDate(2026, 2, 1), cells[6])
        assertEquals(28, cells.filterNotNull().size)
        assertEquals(0, cells.size % 7)
    }

    @Test
    fun februaryOfALeapYearHas29Days() {
        val cells = cellsOf(YearMonth(2028, Month.FEBRUARY)) // Tue 1 February 2028

        assertEquals(1, cells.takeWhile { it == null }.size)
        assertEquals(29, cells.filterNotNull().size)
        assertEquals(LocalDate(2028, 2, 29), cells.filterNotNull().last())
        assertEquals(0, cells.size % 7)
        assertEquals(28, cellsOf(YearMonth(2027, Month.FEBRUARY)).filterNotNull().size)
    }

    @Test
    fun aMonthThatNeedsSixRowsKeepsEveryDayAndWholeWeeks() {
        val cells = cellsOf(YearMonth(2026, Month.AUGUST)) // Sat 1 August: 5 blanks + 31 days spills into a sixth row

        assertEquals(5, cells.takeWhile { it == null }.size)
        assertEquals(31, cells.filterNotNull().size)
        assertEquals(0, cells.size % 7)
        assertTrue(cells.size >= 42)
    }

    @Test
    fun everyMonthFrom2024To2030IsMondayFirstWithEveryDayOnceAndInOrder() {
        var month = YearMonth(2024, Month.JANUARY)
        while (month <= YearMonth(2030, Month.DECEMBER)) {
            val cells = cellsOf(month)
            val days = cells.filterNotNull()

            assertEquals(0, cells.size % 7, "$month has whole weeks")
            assertEquals(month.lastDay.day, days.size, "$month has every day")
            assertEquals(month.firstDay, days.first(), "$month")
            assertEquals(month.lastDay, days.last(), "$month")
            assertEquals(
                days.indices.map { month.firstDay.plus(it, DateTimeUnit.DAY) },
                days,
                "$month days are consecutive",
            )
            val leading = cells.takeWhile { it == null }.size
            assertEquals(mondayFirstColumn(month.firstDay), leading, "$month starts under its weekday's heading")
            assertTrue(cells.drop(leading + days.size).all { it == null }, "$month blanks only lead and trail")
            // Every date sits in the column of its weekday: Monday is column 0.
            cells.forEachIndexed { index, date ->
                if (date != null) assertEquals(mondayFirstColumn(date), index % 7, "$date column")
            }
            month = month.plus(1, DateTimeUnit.MONTH)
        }
    }

    // isSelectableDay

    @Test
    fun anUnboundedCalendarOffersEveryDay() {
        assertTrue(isSelectableDay(LocalDate(2026, 12, 9), null))
        assertTrue(isSelectableDay(LocalDate(1999, 1, 1), null))
        assertTrue(isSelectableDay(LocalDate(2099, 12, 31), null))
    }

    @Test
    fun aWeekBoundedCalendarOffersOnlyTheSevenDaysOfTheWeek() {
        assertTrue(isSelectableDay(LocalDate(2026, 12, 7), singleMonthWeek))
        assertTrue(isSelectableDay(LocalDate(2026, 12, 13), singleMonthWeek))
        assertFalse(isSelectableDay(LocalDate(2026, 12, 6), singleMonthWeek))
        assertFalse(isSelectableDay(LocalDate(2026, 12, 14), singleMonthWeek))
        assertFalse(isSelectableDay(LocalDate(2026, 11, 7), singleMonthWeek), "the same day of another month")
    }

    @Test
    fun aYearEndWeekOffersDaysInBothYearsAndNothingBeyond() {
        assertFalse(isSelectableDay(LocalDate(2026, 12, 27), yearEndWeek))
        assertTrue(isSelectableDay(LocalDate(2026, 12, 28), yearEndWeek))
        assertTrue(isSelectableDay(LocalDate(2026, 12, 31), yearEndWeek))
        assertTrue(isSelectableDay(LocalDate(2027, 1, 1), yearEndWeek))
        assertTrue(isSelectableDay(LocalDate(2027, 1, 3), yearEndWeek))
        assertFalse(isSelectableDay(LocalDate(2027, 1, 4), yearEndWeek))
    }

    @Test
    fun theDaysABoundedGridDisablesAreExactlyTheOnesOutsideTheWeek() {
        val enabled = cellsOf(december2026).filterNotNull().filter { isSelectableDay(it, singleMonthWeek) }

        assertEquals((7..13).map { LocalDate(2026, 12, it) }, enabled)
    }

    // The date digits hook

    @Test
    fun theDefaultDayNumberIsTheDayOfTheMonthInLatinDigits() {
        assertEquals("9", EnglishTaskDateFormat.dayOfMonth(LocalDate(2026, 12, 9)))
        assertEquals("31", EnglishTaskDateFormat.dayOfMonth(LocalDate(2026, 12, 31)))
        assertEquals("1", EnglishTaskDateFormat.dayOfMonth(LocalDate(2027, 1, 1)))
    }
}
