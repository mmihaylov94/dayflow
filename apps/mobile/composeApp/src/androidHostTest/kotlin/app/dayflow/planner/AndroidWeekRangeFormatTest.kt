package app.dayflow.planner

import app.dayflow.task.WeekStart
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The platform week range formatter (plan revision 001 section 5, revision 003 section F) in en-US and en-GB: the
 * same-month range has no spaces around the dash (Q3), cross-month and cross-year ranges keep the platform spacing,
 * the spoken form uses long months and " to ", and the month title is the localised month and year.
 *
 * Newer ICU puts thin or narrow no-break spaces around a cross-month dash, so those comparisons normalise them to a
 * regular space; the same-month form is compared exactly.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidWeekRangeFormatTest {

    private val us = AndroidWeekRangeFormat(Locale.US)
    private val gb = AndroidWeekRangeFormat(Locale.UK)

    private val sameMonth = WeekStart.containing(LocalDate(2026, 12, 9))
    private val crossMonth = WeekStart.containing(LocalDate(2026, 9, 30))
    private val crossYear = WeekStart.containing(LocalDate(2026, 12, 30))

    private fun String.spaces(): String = map { if (it in PLATFORM_SPACES) ' ' else it }.joinToString("")

    @Test
    fun aWeekInsideOneMonthHasNoSpacesAroundTheDash() {
        assertEquals("Dec 7${EN_DASH}13, 2026", us.format(sameMonth))
        assertEquals("7${EN_DASH}13 Dec 2026", gb.format(sameMonth))
    }

    @Test
    fun aWeekAcrossTwoMonthsKeepsThePlatformSpacing() {
        assertEquals("Sep 28 $EN_DASH Oct 4, 2026", us.format(crossMonth).spaces())
        assertEquals("28 Sept $EN_DASH 4 Oct 2026", gb.format(crossMonth).spaces(), "CLDR en-GB abbreviates September as Sept")
    }

    @Test
    fun aWeekAcrossTheYearShowsBothYears() {
        assertEquals("Dec 28, 2026 $EN_DASH Jan 3, 2027", us.format(crossYear).spaces())
        assertEquals("28 Dec 2026 $EN_DASH 3 Jan 2027", gb.format(crossYear).spaces())
    }

    @Test
    fun theSpokenRangeUsesLongMonthsAndTo() {
        assertEquals("December 7 to 13, 2026", us.describe(sameMonth).spaces())
        assertEquals("7 to 13 December 2026", gb.describe(sameMonth).spaces())
        assertEquals("September 28 to October 4, 2026", us.describe(crossMonth).spaces())
        assertEquals("28 December 2026 to 3 January 2027", gb.describe(crossYear).spaces())
        listOf(us, gb).forEach { format ->
            listOf(sameMonth, crossMonth, crossYear).forEach { week ->
                assertFalse(EN_DASH in format.describe(week), "$format speaks no dash for $week")
            }
        }
    }

    @Test
    fun theMonthTitleIsTheLocalisedMonthAndYear() {
        assertEquals("December 2026", us.monthTitle(2026, Month.DECEMBER))
        assertEquals("January 2027", gb.monthTitle(2027, Month.JANUARY))
    }

    @Test
    fun theDisplayFormWrapsOnlyAroundTheDash() {
        val display = gb.formatForDisplay(crossYear)
        val dash = display.indexOf(EN_DASH)

        assertTrue(dash > 0, display)
        assertFalse(' ' in display.substring(0, dash), "no breakable space before the dash: $display")
        assertFalse(' ' in display.substring(dash + 1).trimStart(), "no breakable space inside the second date: $display")
        assertEquals("28 Dec 2026 $EN_DASH 3 Jan 2027", display.spaces())
        assertEquals("7${EN_DASH}13${NBSP}Dec${NBSP}2026", gb.formatForDisplay(sameMonth))
    }

    @Test
    fun noDateIsShiftedByTheDefaultTimeZone() {
        val saved = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Kiritimati"))
            assertEquals("7${EN_DASH}13 Dec 2026", AndroidWeekRangeFormat(Locale.UK).format(sameMonth))
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Pago_Pago"))
            assertEquals("7${EN_DASH}13 Dec 2026", AndroidWeekRangeFormat(Locale.UK).format(sameMonth))
        } finally {
            java.util.TimeZone.setDefault(saved)
        }
    }

    private companion object {
        val EN_DASH = Char(0x2013)
        val NBSP = Char(0x00A0)
        val PLATFORM_SPACES = setOf(Char(0x2009), Char(0x202F), NBSP)
    }
}
