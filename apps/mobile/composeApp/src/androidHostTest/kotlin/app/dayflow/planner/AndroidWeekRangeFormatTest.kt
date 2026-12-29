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

    /** The week picker's row that holds today (V3 run 2): the locale's range, then its full date. */
    @Test
    fun theWeekThatHoldsTodayIsNamedWithTheLocalesFullDate() {
        val today = LocalDate(2026, 12, 9)
        fun name(ranges: WeekRangeFormat, locale: Locale) =
            weekPickerRowLabel(sameMonth, today, ranges, AndroidTaskDateFormat(locale)).spaces()

        assertEquals("Week 50, December 7 to 13, 2026, today is Wednesday, December 9, 2026", name(us, Locale.US))
        assertEquals("Week 50, 7 to 13 December 2026, today is Wednesday, 9 December 2026", name(gb, Locale.UK))
        val bg = Locale.forLanguageTag("bg-BG")
        assertTrue(name(AndroidWeekRangeFormat(bg), bg).endsWith(", today is сряда, 9 декември 2026 г."), name(AndroidWeekRangeFormat(bg), bg))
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
        assertEquals("7${EN_DASH}${ZWSP}13${NBSP}Dec${NBSP}2026", gb.formatForDisplay(sameMonth))
        assertEquals("Dec${NBSP}7${EN_DASH}${ZWSP}13,${NBSP}2026", us.formatForDisplay(sameMonth))
    }

    /**
     * F1: at 360 dp with 200% text the same-month range broke inside the year. The platform line breaker (ICU, as used
     * by text layout) must find exactly one break opportunity in the display form, directly after the dash and any
     * space that follows it, in en-US and en-GB, for a same-month, cross-month and cross-year week.
     */
    @Test
    fun theDisplayFormsOnlyLineBreakOpportunityIsAfterTheDash() {
        listOf(us to Locale.US, gb to Locale.UK).forEach { (format, locale) ->
            listOf(sameMonth, crossMonth, crossYear).forEach { week ->
                val display = format.formatForDisplay(week)
                val dash = display.indexOf(EN_DASH)
                var afterDash = dash + 1
                while (afterDash < display.length && (display[afterDash] == ZWSP || display[afterDash].isWhitespace())) afterDash++

                assertEquals(listOf(afterDash), lineBreaks(display, locale), "breaks in \"$display\" ($locale)")
            }
        }
    }

    @Test
    fun onlyTheDisplayFormCarriesTheZeroWidthBreak() {
        listOf(us, gb).forEach { format ->
            listOf(sameMonth, crossMonth, crossYear).forEach { week ->
                assertFalse(ZWSP in format.format(week), "plain text of $week")
                assertFalse(ZWSP in format.describe(week), "spoken text of $week")
            }
        }
    }

    /** The internal line break opportunities ICU finds in [text], as indices of the first character after each. */
    private fun lineBreaks(text: String, locale: Locale): List<Int> {
        val breaker = android.icu.text.BreakIterator.getLineInstance(locale)
        breaker.setText(text)
        val breaks = mutableListOf<Int>()
        var position = breaker.next()
        while (position != android.icu.text.BreakIterator.DONE && position < text.length) {
            breaks += position
            position = breaker.next()
        }
        return breaks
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

    @Test
    fun aWeekThatStartsOnTheFirstOrEndsOnTheLastDayOfAMonthStaysInOneMonth() {
        val startsOnTheFirst = WeekStart.containing(LocalDate(2026, 6, 1))
        val endsOnTheLast = WeekStart.containing(LocalDate(2027, 1, 31)) // Mon 25 Jan to Sun 31 Jan

        assertEquals("Jun 1${EN_DASH}7, 2026", us.format(startsOnTheFirst))
        assertEquals("1${EN_DASH}7 Jun 2026", gb.format(startsOnTheFirst))
        assertEquals("Jan 25${EN_DASH}31, 2027", us.format(endsOnTheLast))
        assertEquals("25${EN_DASH}31 Jan 2027", gb.format(endsOnTheLast))
    }

    @Test
    fun aWeekCrossingTheMonthAtItsLastMondayOrSundayHasTwoMonths() {
        val mondayIsTheLastDay = WeekStart.containing(LocalDate(2026, 8, 31)) // Mon 31 Aug to Sun 6 Sep
        val sundayIsTheFirst = WeekStart.containing(LocalDate(2026, 11, 1)) // Mon 26 Oct to Sun 1 Nov

        assertEquals("Aug 31 $EN_DASH Sep 6, 2026", us.format(mondayIsTheLastDay).spaces())
        assertEquals("31 Aug $EN_DASH 6 Sept 2026", gb.format(mondayIsTheLastDay).spaces())
        assertEquals("Oct 26 $EN_DASH Nov 1, 2026", us.format(sundayIsTheFirst).spaces())
        assertEquals("26 Oct $EN_DASH 1 Nov 2026", gb.format(sundayIsTheFirst).spaces())
    }

    @Test
    fun aLeapDayWeekIsRangedByCalendarDates() {
        val leapWeek = WeekStart.containing(LocalDate(2028, 2, 29)) // Mon 28 Feb to Sun 5 Mar 2028

        assertEquals("Feb 28 $EN_DASH Mar 5, 2028", us.format(leapWeek).spaces())
        assertEquals("28 Feb $EN_DASH 5 Mar 2028", gb.format(leapWeek).spaces())
        assertEquals("February 28 to March 5, 2028", us.describe(leapWeek).spaces())
    }

    @Test
    fun theSpokenRangeAcrossTheYearNamesBothYearsInEveryLocaleOrder() {
        assertEquals("December 28, 2026 to January 3, 2027", us.describe(crossYear).spaces())
        assertEquals("28 December 2026 to 3 January 2027", gb.describe(crossYear).spaces())
        val december2025 = WeekStart.containing(LocalDate(2025, 12, 29)) // to Sun 4 Jan 2026
        assertEquals("Dec 29, 2025 $EN_DASH Jan 4, 2026", us.format(december2025).spaces())
        assertEquals("29 December 2025 to 4 January 2026", gb.describe(december2025).spaces())
    }

    @Test
    fun theMonthTitleIsTheMonthAndYearForEveryMonthInBothEnglishLocales() {
        val us = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December",
        )
        Month.entries.forEach { month ->
            assertEquals("${us[month.ordinal]} 2027", this.us.monthTitle(2027, month))
            assertEquals("${us[month.ordinal]} 2027", gb.monthTitle(2027, month))
        }
        assertEquals("January 2027", this.us.monthTitle(2027, Month.JANUARY))
        assertEquals("December 2026", this.us.monthTitle(2026, Month.DECEMBER))
    }

    @Test
    fun theMonthTitleFollowsTheLocalesOrderOfMonthAndYear() {
        assertEquals("2026. december", AndroidWeekRangeFormat(Locale.forLanguageTag("hu")).monthTitle(2026, Month.DECEMBER))
        assertEquals("Dezember 2026", AndroidWeekRangeFormat(Locale.GERMANY).monthTitle(2026, Month.DECEMBER))
        assertEquals("2026年12月", AndroidWeekRangeFormat(Locale.JAPAN).monthTitle(2026, Month.DECEMBER))
    }

    @Test
    fun twoFormattersInDifferentLocalesDoNotShareState() {
        repeat(3) {
            assertEquals("Dec 7${EN_DASH}13, 2026", us.format(sameMonth))
            assertEquals("7${EN_DASH}13 Dec 2026", gb.format(sameMonth))
            assertEquals("December 2026", us.monthTitle(2026, Month.DECEMBER))
            assertEquals("December 2026", gb.monthTitle(2026, Month.DECEMBER))
        }
    }

    @Test
    fun theMonthTitleDoesNotDependOnTheDefaultTimeZone() {
        val saved = java.util.TimeZone.getDefault()
        try {
            listOf("Pacific/Kiritimati", "Pacific/Pago_Pago").forEach { zone ->
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))
                val format = AndroidWeekRangeFormat(Locale.US)
                assertEquals("January 2027", format.monthTitle(2027, Month.JANUARY), zone)
                assertEquals("December 2026", format.monthTitle(2026, Month.DECEMBER), zone)
            }
        } finally {
            java.util.TimeZone.setDefault(saved)
        }
    }

    private companion object {
        val EN_DASH = Char(0x2013)
        val NBSP = Char(0x00A0)
        val ZWSP = Char(0x200B)
        val PLATFORM_SPACES = setOf(Char(0x2009), Char(0x202F), NBSP)
    }
}
