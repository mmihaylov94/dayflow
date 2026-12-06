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
 * The Monday-first calendar locale (prompt 002 item 5, K-7; prompt 003): the picker locale gets the `fw=mon` and
 * `rg=gbzzzz` Unicode keywords, which move only the first column of the picker's calendar.
 *
 * These tests check the keywords, that language, country, script, variant and other extensions are retained, the
 * fallback for an ill-formed locale, and `WeekFields` on the host JVM.
 *
 * The host JDK applies `rg` to date patterns and Android does not (decision Q-6), so the date-entry format is not
 * asserted here. It is proven on the device by `MondayFirstDatePickerAcceptanceTest`.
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
        // fw=mon moves the first column on API 36; rg=gbzzzz does it on API 26 to 32, which read the region (plan 004).
        assertEquals("gbzzzz", result.getUnicodeLocaleType("rg"))
        assertEquals("en-US-u-fw-mon-rg-gbzzzz", result.toLanguageTag())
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
        assertEquals("gbzzzz", digits.getUnicodeLocaleType("rg"))
        assertEquals("ar-EG-u-fw-mon-nu-latn-rg-gbzzzz", digits.toLanguageTag())
    }

    @Test
    fun anExistingRegionOverrideIsReplacedByGreatBritain() {
        val german = mondayFirstLocale(Locale.forLanguageTag("en-US-u-rg-dezzzz"))

        assertEquals("gbzzzz", german.getUnicodeLocaleType("rg"))
        assertEquals("mon", german.getUnicodeLocaleType("fw"))
        assertEquals("en-US-u-fw-mon-rg-gbzzzz", german.toLanguageTag())
        assertEquals("US", german.country)
    }

    @Test
    fun aDifferentFirstDayKeywordIsReplacedAndTheFunctionIsIdempotent() {
        val sunday = Locale.forLanguageTag("en-US-u-fw-sun")

        val once = mondayFirstLocale(sunday)

        assertEquals("mon", once.getUnicodeLocaleType("fw"))
        assertEquals("gbzzzz", once.getUnicodeLocaleType("rg"))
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
    fun theLanguageAndCountryThatChooseTheDateEntryOrderAreKept() {
        // The host JDK applies the rg keyword to date patterns and Android does not, so the entry
        // format is not asserted for the rg locale here; the device test is the format proof
        // (MondayFirstDatePickerAcceptanceTest: en-US 12/11/2026, en-GB 11/12/2026).
        val us = Locale.US
        val uk = Locale.UK

        assertEquals("en" to "US", mondayFirstLocale(us).let { it.language to it.country })
        assertEquals("en" to "GB", mondayFirstLocale(uk).let { it.language to it.country })
        // Precondition of the device proof: the unmodified locales really differ in entry order.
        val usPattern = shortPattern(us)
        val ukPattern = shortPattern(uk)
        assertTrue(usPattern.indexOf('M') < usPattern.indexOf('d'), "US order is month first: $usPattern")
        assertTrue(ukPattern.indexOf('d') < ukPattern.indexOf('M'), "UK order is day first: $ukPattern")
        assertNotEquals(usPattern, ukPattern)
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
