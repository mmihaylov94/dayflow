package app.dayflow.planner

import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.testTask
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Task dates follow the phone's locale (F001 FU3): the platform formatter in en-US, en-GB and bg-BG for the same
 * values near New Year, Tue 29 Dec 2026, Thu 31 Dec 2026, Fri 1 Jan 2027 (another year, so the year is shown) and a
 * reminder on Sun 3 Jan 2027 at 09:00, which lies in ISO week 53. The labels built from it keep the app's English words
 * and take only dates and times from the locale, and formatting the same value in another locale changes only the text.
 *
 * Expected strings are the Robolectric (sdk 36) ICU output; the prototype's matching values are in the F001 evidence.
 * Newer ICU puts a narrow no-break space before "AM"/"am" and before Bulgarian "г.", written here as [NNBSP].
 */
@RunWith(RobolectricTestRunner::class)
class AndroidTaskDateFormatTest {

    private val us = AndroidTaskDateFormat(Locale.US)
    private val gb = AndroidTaskDateFormat(Locale.UK)
    private val bg = AndroidTaskDateFormat(Locale.forLanguageTag("bg-BG"))

    private val today = LocalDate(2026, 12, 9)
    private val tue29 = LocalDate(2026, 12, 29)
    private val thu31 = LocalDate(2026, 12, 31)
    private val fri1 = LocalDate(2027, 1, 1)
    private val reminder = LocalDateTime(2027, 1, 3, 9, 0)

    // The formatter's forms

    @Test
    fun weekdayDayAndMonthWithTheYearOnlyWhenAsked() {
        assertEquals("Tue, Dec 29", us.weekdayDayMonth(tue29, withYear = false))
        assertEquals("Thu, Dec 31", us.weekdayDayMonth(thu31, withYear = false))
        assertEquals("Fri, Jan 1, 2027", us.weekdayDayMonth(fri1, withYear = true))

        assertEquals("Tue 29 Dec", gb.weekdayDayMonth(tue29, withYear = false))
        assertEquals("Thu 31 Dec", gb.weekdayDayMonth(thu31, withYear = false))
        assertEquals("Fri, 1 Jan 2027", gb.weekdayDayMonth(fri1, withYear = true))

        assertEquals("вт, 29.12", bg.weekdayDayMonth(tue29, withYear = false))
        assertEquals("чт, 31.12", bg.weekdayDayMonth(thu31, withYear = false))
        assertEquals("пт, 1.01.2027${NNBSP}г.", bg.weekdayDayMonth(fri1, withYear = true))
    }

    @Test
    fun dayAndMonth() {
        assertEquals("Dec 29", us.dayMonth(tue29, withYear = false))
        assertEquals("Jan 1, 2027", us.dayMonth(fri1, withYear = true))
        assertEquals("29 Dec", gb.dayMonth(tue29, withYear = false))
        assertEquals("1 Jan 2027", gb.dayMonth(fri1, withYear = true))
        assertEquals("29.12", bg.dayMonth(tue29, withYear = false))
        assertEquals("1.01.2027${NNBSP}г.", bg.dayMonth(fri1, withYear = true))
    }

    @Test
    fun theEditorsFullDate() {
        assertEquals("Thursday, December 31, 2026", us.fullDate(thu31))
        assertEquals("Thursday, 31 December 2026", gb.fullDate(thu31))
        assertEquals("четвъртък, 31 декември 2026${NNBSP}г.", bg.fullDate(thu31))
        assertEquals("Friday, January 1, 2027", us.fullDate(fri1))
    }

    @Test
    fun theSpokenDateUsesLongNamesInTheSameLocale() {
        assertEquals("Thursday, December 31", us.spokenDate(thu31, withYear = false))
        assertEquals("Thursday 31 December", gb.spokenDate(thu31, withYear = false))
        assertEquals("четвъртък, 31 декември", bg.spokenDate(thu31, withYear = false))
        assertEquals("Friday, January 1, 2027", us.spokenDate(fri1, withYear = true))
        assertEquals("петък, 1 януари 2027${NNBSP}г.", bg.spokenDate(fri1, withYear = true))
    }

    @Test
    fun aReminderInIsoWeek53FollowsTheTwelveOrTwentyFourHourSetting() {
        assertEquals(53, isoWeekNumber(WeekStart.containing(reminder.date)))

        assertEquals("1/3/2027, 9:00${NNBSP}AM", us.reminder(reminder, is24Hour = false))
        assertEquals("1/3/2027, 09:00", us.reminder(reminder, is24Hour = true))
        assertEquals("03/01/2027, 09:00", gb.reminder(reminder, is24Hour = true))
        assertEquals("03/01/2027, 9:00${NNBSP}am", gb.reminder(reminder, is24Hour = false))
        assertEquals("3.01.2027${NNBSP}г., 09:00", bg.reminder(reminder, is24Hour = true))
        assertEquals("12/30/2026, 9:05${NNBSP}PM", us.reminder(LocalDateTime(2026, 12, 30, 21, 5), is24Hour = false))
        listOf(us, gb, bg).forEach { format ->
            assertFalse(":00:00" in format.reminder(reminder, is24Hour = true), "$format shows no seconds")
        }
    }

    @Test
    fun noDateIsShiftedByTheDefaultTimeZone() {
        val saved = java.util.TimeZone.getDefault()
        try {
            listOf("Pacific/Kiritimati", "Pacific/Pago_Pago").forEach { zone ->
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone))
                val format = AndroidTaskDateFormat(Locale.UK)
                assertEquals("Thu 31 Dec", format.weekdayDayMonth(thu31, withYear = false), zone)
                assertEquals("03/01/2027, 09:00", format.reminder(reminder, is24Hour = true), zone)
            }
        } finally {
            java.util.TimeZone.setDefault(saved)
        }
    }

    // The labels built from it (English words, locale dates)

    @Test
    fun theDueLabelMatchesThePrototypeInEachLocale() {
        assertEquals("Planned Thu, Dec 31", formatDueLabel(thu31, today, completed = false, us))
        assertEquals("Planned Thu 31 Dec", formatDueLabel(thu31, today, completed = false, gb))
        assertEquals("Planned чт, 31.12", formatDueLabel(thu31, today, completed = false, bg))
        assertEquals("Planned Fri, Jan 1, 2027", formatDueLabel(fri1, today, completed = false, us), "another year")
        assertEquals("Past planned day · Dec 29, 2026", formatDueLabel(tue29, fri1, completed = false, us))
        assertEquals("Past planned day · 29.12.2026${NNBSP}г.", formatDueLabel(tue29, fri1, completed = false, bg))
        assertEquals("Planned today", formatDueLabel(thu31, thu31, completed = false, bg), "the app's words stay English")
    }

    @Test
    fun aCompactRowSpeaksOneLocaleNotAMixture() {
        val task = testTask("t", weekStart = WeekStart.containing(thu31), dueDate = thu31)
        val bgNames = weekdayNames(Locale.forLanguageTag("bg-BG"))

        val label = compactDueLabel(task, RowDateStyle.WEEKDAY, today, bgNames, bg)!!

        assertEquals("чт", label.text)
        assertEquals("Planned четвъртък, 31 декември", label.spoken)
        assertEquals(
            CompactDueLabel("Thu, Dec 31", "Planned Thursday, December 31"),
            compactDueLabel(task, RowDateStyle.DATE, today, weekdayNames(Locale.US), us),
        )
        assertEquals(
            CompactDueLabel("пт, 1.01.2027${NNBSP}г.", "Planned петък, 1 януари 2027${NNBSP}г."),
            compactDueLabel(task.copy(weekStart = null, dueDate = fri1), RowDateStyle.DATE, today, bgNames, bg),
        )
    }

    @Test
    fun theHistoryHeadingAndEditorValuesFollowTheLocale() {
        assertEquals("Tue, Dec 29", formatHistoryDate(tue29, thu31, us))
        assertEquals("Thu, Dec 31, 2026", formatHistoryDate(thu31, LocalDate(2027, 1, 2), us), "another year")
        assertEquals("чт, 31.12.2026${NNBSP}г.", formatHistoryDate(thu31, LocalDate(2027, 1, 5), bg), "another year")
        assertEquals("Today", formatHistoryDate(thu31, thu31, bg))
        assertEquals("четвъртък, 31 декември 2026${NNBSP}г.", formatEditorDate(thu31, bg))
        assertEquals("30.12.2026${NNBSP}г., 09:00", formatReminder(LocalDateTime(2026, 12, 30, 9, 0), bg, is24Hour = true))
        assertEquals(
            "Planned day Thu, Dec 31 is outside Dec 7–13, 2026.",
            PlannerText.deadlineOutsideWeek(thu31, WeekStart.containing(today), AndroidWeekRangeFormat(Locale.US), us),
        )
    }

    @Test
    fun anotherLocaleChangesOnlyTheText() {
        val task = testTask("t", weekStart = WeekStart.containing(thu31), dueDate = thu31, reminderAt = reminder)
        val before = task.copy()

        val texts = listOf(us, gb, bg).map { format ->
            listOf(
                formatDueLabel(task.dueDate!!, today, completed = false, format),
                formatEditorDate(task.dueDate!!, format),
                formatReminder(task.reminderAt!!, format, is24Hour = true),
            )
        }

        assertEquals(before, task, "formatting changes no stored value")
        assertEquals(3, texts.distinct().size, "each locale has its own text")
        texts.forEach { assertTrue(it.first().startsWith("Planned "), "the app's word stays English: $it") }
    }

    @Test
    fun dayOfMonthIsTheDaysNumberInTheLocalesDigitsWithoutGrouping() {
        assertEquals("9", us.dayOfMonth(today))
        assertEquals("31", us.dayOfMonth(thu31))
        assertEquals("1", gb.dayOfMonth(fri1))
        assertEquals("29", bg.dayOfMonth(tue29))
        val arabic = AndroidTaskDateFormat(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        assertEquals("٩", arabic.dayOfMonth(today))
        assertEquals("٣١", arabic.dayOfMonth(thu31))
        assertEquals("١", arabic.dayOfMonth(fri1))
    }

    private companion object {
        val NNBSP = Char(0x202F)
    }
}
