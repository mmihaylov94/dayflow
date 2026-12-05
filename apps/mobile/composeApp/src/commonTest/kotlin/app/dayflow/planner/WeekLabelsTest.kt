package app.dayflow.planner

import app.dayflow.task.WeekStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    // Display variant (plan 002 criterion 5.2)

    @Test
    fun displayRangeKeepsEachDateTogetherWithNoBreakSpaces() {
        assertEquals("7\u00A0– 13\u00A0Dec\u00A02026", formatWeekRangeForDisplay(week("2026-12-07")))
        assertEquals("28\u00A0Sep\u00A0– 4\u00A0Oct\u00A02026", formatWeekRangeForDisplay(week("2026-09-28")))
        assertEquals("28\u00A0Dec\u00A02026\u00A0– 3\u00A0Jan\u00A02027", formatWeekRangeForDisplay(week("2026-12-28")))
        assertEquals("4\u00A0– 10\u00A0Jan\u00A02027", formatWeekRangeForDisplay(week("2027-01-04")))
    }

    @Test
    fun displayRangeAllowsOneBreakOnlyAfterTheDashAndOtherwiseMatchesTheRange() {
        var current = week("2025-12-01")
        repeat(120) { // more than two years: every month boundary and two year boundaries
            val display = formatWeekRangeForDisplay(current)

            assertEquals(formatWeekRange(current), display.replace('\u00A0', ' '), "same visible text for $current")
            assertEquals(1, display.count { it == ' ' }, "one ordinary space in \"$display\"")
            assertEquals(display.indexOf("– ") + 1, display.indexOf(' '), "the ordinary space follows the dash in \"$display\"")
            assertEquals(setOf(' ', '\u00A0'), display.filter { it.isWhitespace() }.toSet(), "no other whitespace in \"$display\"")
            current = current.next()
        }
    }

    @Test
    fun plainRangeKeepsOrdinarySpaces() {
        listOf("2026-12-07", "2026-09-28", "2026-12-28").forEach {
            val plain = formatWeekRange(week(it))
            assertFalse('\u00A0' in plain, "\"$plain\" is used in message text and must keep ordinary spaces")
        }
    }
}
