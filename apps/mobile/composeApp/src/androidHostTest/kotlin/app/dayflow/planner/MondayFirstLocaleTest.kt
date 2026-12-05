package app.dayflow.planner

import java.time.DayOfWeek
import java.time.Month
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Monday-first calendar locale (prompt 002 item 5, K-7): the `fw=mon` Unicode keyword changes only the first
 * column of the picker's calendar; language, region and every date format stay the phone's.
 *
 * The `WeekFields` and pattern checks run on the host JVM, so they show the keyword is honoured by `java.time` there.
 * They are not proof for Android's own `java.time`; that is checked on the emulator (K-6).
 */
@RunWith(RobolectricTestRunner::class)
class MondayFirstLocaleTest {

    private fun shortPattern(locale: Locale): String =
        DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null, IsoChronology.INSTANCE, locale)

    @Test
    fun theKeywordIsAddedAndLanguageAndCountryAreKept() {
        val result = mondayFirstLocale(Locale.forLanguageTag("en-US"))

        assertEquals("en", result.language)
        assertEquals("US", result.country)
        assertEquals("mon", result.getUnicodeLocaleType("fw"))
        assertEquals("en-US-u-fw-mon", result.toLanguageTag())
    }

    @Test
    fun scriptVariantAndOtherExtensionsAreKept() {
        val serbian = mondayFirstLocale(Locale.forLanguageTag("sr-Latn-RS"))
        assertEquals("sr", serbian.language)
        assertEquals("Latn", serbian.script)
        assertEquals("RS", serbian.country)
        assertEquals("mon", serbian.getUnicodeLocaleType("fw"))

        val valencian = mondayFirstLocale(Locale.forLanguageTag("ca-ES-valencia"))
        assertEquals("ca", valencian.language)
        assertEquals("ES", valencian.country)
        assertEquals("valencia", valencian.variant.lowercase())
        assertEquals("mon", valencian.getUnicodeLocaleType("fw"))

        val digits = mondayFirstLocale(Locale.forLanguageTag("ar-EG-u-nu-latn"))
        assertEquals("latn", digits.getUnicodeLocaleType("nu"))
        assertEquals("mon", digits.getUnicodeLocaleType("fw"))
    }

    @Test
    fun aDifferentFirstDayKeywordIsReplacedAndTheFunctionIsIdempotent() {
        val sunday = Locale.forLanguageTag("en-US-u-fw-sun")

        val once = mondayFirstLocale(sunday)

        assertEquals("mon", once.getUnicodeLocaleType("fw"))
        assertEquals(once, mondayFirstLocale(once))
    }

    @Test
    fun anIllFormedLegacyLocaleFallsBackToTheBaseLocale() {
        // A one-letter variant is not well-formed BCP 47, so Locale.Builder.setLocale rejects it.
        val legacy = Locale("en", "GB", "a")

        val result = mondayFirstLocale(legacy)

        assertSame(legacy, result)
        assertNull(result.getUnicodeLocaleType("fw"))
    }

    @Test
    fun enUsAndEnGbCalendarsStartOnMondayOnTheHostJvm() {
        // Without the keyword the US week starts on Sunday, so the keyword is what moves the column.
        assertEquals(DayOfWeek.SUNDAY, WeekFields.of(Locale.US).firstDayOfWeek)

        assertEquals(DayOfWeek.MONDAY, WeekFields.of(mondayFirstLocale(Locale.US)).firstDayOfWeek)
        assertEquals(DayOfWeek.MONDAY, WeekFields.of(mondayFirstLocale(Locale.UK)).firstDayOfWeek)
    }

    @Test
    fun dateEntryPatternsKeepTheirLocaleOrder() {
        val us = shortPattern(mondayFirstLocale(Locale.US))
        val uk = shortPattern(mondayFirstLocale(Locale.UK))

        assertEquals(shortPattern(Locale.US), us)
        assertEquals(shortPattern(Locale.UK), uk)
        assertTrue(us.indexOf('M') < us.indexOf('d'), "US order is month first: $us")
        assertTrue(uk.indexOf('d') < uk.indexOf('M'), "UK order is day first: $uk")
        assertNotEquals(us, uk)
    }

    @Test
    fun monthAndWeekdayNamesStayInThePhonesLanguage() {
        val base = Locale.FRANCE
        val french = mondayFirstLocale(base)

        assertEquals(
            DayOfWeek.entries.map { it.getDisplayName(TextStyle.FULL, base) },
            DayOfWeek.entries.map { it.getDisplayName(TextStyle.FULL, french) },
        )
        assertEquals(
            Month.entries.map { it.getDisplayName(TextStyle.FULL, base) },
            Month.entries.map { it.getDisplayName(TextStyle.FULL, french) },
        )
        assertEquals("lundi", DayOfWeek.MONDAY.getDisplayName(TextStyle.FULL, french))
    }
}
