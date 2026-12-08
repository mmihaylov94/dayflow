package app.dayflow.planner

import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishWeekRangeFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month

/**
 * The shared text rules the platform week range formatter applies to its output (plan revision 001 section 5, owner
 * decision Q3), on platform-shaped strings with regular, thin and narrow no-break spaces, and the shape of the English
 * test double the other host tests use. The Android formatter itself is checked in `AndroidWeekRangeFormatTest`.
 */
class WeekLabelsTest {

    private val nbsp = Char(0x00A0)
    private val thin = Char(0x2009)
    private val narrow = Char(0x202F)
    private val zwsp = Char(0x200B)

    /** Test shorthand: "_" stands for a no-break space and "^" for a zero-width space (a break opportunity). */
    private fun String.nb(): String = replace('_', nbsp).replace('^', zwsp)

    private fun week(date: String) = WeekStart.containing(LocalDate.parse(date))

    // Same-month dash spacing (Q3)

    @Test
    fun aSameMonthDashLosesTheSpacesAroundItWhateverTheirKind() {
        assertEquals("Dec 7–13, 2026", joinRangeDash("Dec 7 – 13, 2026"))
        assertEquals("Dec 7–13, 2026", joinRangeDash("Dec 7$thin–${thin}13, 2026"))
        assertEquals("7–13 Dec 2026", joinRangeDash("7$narrow–${narrow}13 Dec 2026"))
        assertEquals("7–13 Dec 2026", joinRangeDash("7–13 Dec 2026"), "already joined")
    }

    // Spoken form

    @Test
    fun theSpokenSeparatorIsTo() {
        assertEquals("December 7 to 13, 2026", speakRangeDash("December 7 – 13, 2026"))
        assertEquals("December 7 to 13, 2026", speakRangeDash("December 7$thin–${thin}13, 2026"))
        assertEquals("7 to 13 December 2026", speakRangeDash("7–13 December 2026"))
        assertEquals("28 December 2026 to 3 January 2027", speakRangeDash("28 December 2026 – 3 January 2027"))
    }

    // Display form

    @Test
    fun theDisplayFormBreaksOnlyAfterTheDash() {
        assertEquals("Sep_28_– Oct_4,_2026".nb(), rangeForDisplay("Sep 28 – Oct 4, 2026"))
        assertEquals("28_Dec_2026_– 3_Jan_2027".nb(), rangeForDisplay("28 Dec 2026 – 3 Jan 2027"))
        assertEquals("Dec_7–^13,_2026".nb(), rangeForDisplay("Dec 7–13, 2026"))
        assertEquals("7–^13_Dec_2026".nb(), rangeForDisplay("7–13 Dec 2026"))
    }

    @Test
    fun aJoinedDashGetsAZeroWidthBreakOnlyInTheDisplayForm() {
        val joined = joinRangeDash("7 – 13 Dec 2026")
        assertTrue(zwsp !in joined, "the plain same-month form has no zero-width space")
        assertTrue(zwsp !in speakRangeDash("7–13 December 2026"))
        assertEquals("7–^13_Dec_2026".nb(), rangeForDisplay(joined))
        assertEquals(1, rangeForDisplay(joined).count { it == zwsp })
        assertEquals("28_Sep_– 4_Oct_2026".nb(), rangeForDisplay("28 Sep – 4 Oct 2026"), "a space after the dash already breaks")
    }

    @Test
    fun aThinSpaceBeforeTheDashBecomesNarrowNoBreakAndTheOneAfterStaysBreakable() {
        assertEquals("Sep_28$narrow–${thin}Oct_4,_2026".nb(), rangeForDisplay("Sep 28$thin–${thin}Oct 4, 2026"))
    }

    // Separator detection

    @Test
    fun textWithoutADashIsLeftAlone() {
        assertNull(findRangeSeparator("December 2026"))
        assertEquals("December 2026", joinRangeDash("December 2026"))
        assertEquals("December 2026", speakRangeDash("December 2026"))
        assertEquals("December 2026", rangeForDisplay("December 2026"))
    }

    @Test
    fun aHyphenCountsOnlyWithSpacesAroundIt() {
        assertNull(findRangeSeparator("2026-12-07"))
        assertEquals(10..12, findRangeSeparator("2026-12-07 - 2026-12-13"))
    }

    @Test
    fun theSeparatorIncludesTheSpacesOnBothSides() {
        assertEquals(5..7, findRangeSeparator("Dec 7 – 13, 2026"))
        assertEquals(5..5, findRangeSeparator("Dec 7–13, 2026"))
    }

    // The English test double (en-GB shapes)

    @Test
    fun theTestDoubleHasTheEnGbShapes() {
        val ranges = EnglishWeekRangeFormat
        assertEquals("7–13 Dec 2026", ranges.format(week("2026-12-07")))
        assertEquals("28 Sep – 4 Oct 2026", ranges.format(week("2026-09-28")))
        assertEquals("28 Dec 2026 – 3 Jan 2027", ranges.format(week("2026-12-28")))
        assertEquals("4–10 Jan 2027", ranges.format(week("2027-01-04")))
        assertEquals("7 to 13 December 2026", ranges.describe(week("2026-12-07")))
        assertEquals("28 September to 4 October 2026", ranges.describe(week("2026-09-28")))
        assertEquals("28 December 2026 to 3 January 2027", ranges.describe(week("2026-12-28")))
        assertEquals("December 2026", ranges.monthTitle(2026, Month.DECEMBER))
    }

    @Test
    fun theDisplayFormMatchesThePlainRangeWithAtMostOneBreakableSpaceAfterTheDash() {
        var current = week("2025-12-01")
        repeat(120) { // more than two years: every month boundary and two year boundaries
            val plain = EnglishWeekRangeFormat.format(current)
            val display = EnglishWeekRangeFormat.formatForDisplay(current)
            val sameMonth = current.date.month == current.endDate.month

            assertEquals(plain, display.replace(nbsp, ' ').replace(zwsp.toString(), ""), "same visible text for $current")
            assertTrue(zwsp !in plain, "\"$plain\" has no zero-width space")
            assertEquals(if (sameMonth) 1 else 0, display.count { it == zwsp }, "zero-width spaces in \"$display\"")
            if (sameMonth) assertEquals(display.indexOf('–') + 1, display.indexOf(zwsp), "the break follows the dash")
            assertTrue(nbsp !in plain, "\"$plain\" is used in message text and keeps ordinary spaces")
            assertEquals(if (sameMonth) 0 else 1, display.count { it == ' ' }, "ordinary spaces in \"$display\"")
            if (!sameMonth) assertEquals(display.indexOf("– ") + 1, display.indexOf(' '), "the space follows the dash")
            val expectedWhitespace = if (sameMonth) setOf(nbsp) else setOf(' ', nbsp)
            assertEquals(expectedWhitespace, display.filter { it.isWhitespace() }.toSet(), "whitespace in \"$display\"")
            current = current.next()
        }
    }
}
