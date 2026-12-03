package app.dayflow.planner

import app.dayflow.task.WeekStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

class WeekLabelsTest {

    private fun week(date: String) = WeekStart.containing(LocalDate.parse(date))

    @Test
    fun formatsRangeWithinOneMonth() {
        assertEquals("7 – 13 Dec 2026", formatWeekRange(week("2026-12-07")))
    }

    @Test
    fun formatsRangeAcrossMonths() {
        assertEquals("28 Sep – 4 Oct 2026", formatWeekRange(week("2026-09-28")))
    }

    @Test
    fun formatsRangeAcrossYears() {
        assertEquals("28 Dec 2026 – 3 Jan 2027", formatWeekRange(week("2026-12-28")))
        assertEquals("4 – 10 Jan 2027", formatWeekRange(week("2027-01-04")))
    }

    @Test
    fun describesRangeWithFullMonthNames() {
        assertEquals("7 to 13 December 2026", describeWeekRange(week("2026-12-07")))
        assertEquals("28 September to 4 October 2026", describeWeekRange(week("2026-09-28")))
        assertEquals("28 December 2026 to 3 January 2027", describeWeekRange(week("2026-12-28")))
    }

    @Test
    fun relativeLabelForCurrentAdjacentAndDistantWeeks() {
        val current = week("2026-12-28")

        assertEquals("Current week", relativeWeekLabel(current, current))
        assertEquals("Next week", relativeWeekLabel(current.next(), current))
        assertEquals("Last week", relativeWeekLabel(current.previous(), current))
        assertNull(relativeWeekLabel(current.next().next(), current))
        assertNull(relativeWeekLabel(current.previous().previous(), current))
    }
}
