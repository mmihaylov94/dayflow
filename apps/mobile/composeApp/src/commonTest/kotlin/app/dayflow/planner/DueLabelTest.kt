package app.dayflow.planner

import app.dayflow.testing.EnglishTaskDateFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.datetime.LocalDate

/**
 * Text of the due label on a task row (D3, AC-21). The separator in the overdue label is a middle dot, U+00B7, with
 * ordinary spaces around it. Colour is never the only signal, so every state has its own wording. Dates come from a
 * [TaskDateFormat] (F001 FU3); the cases use the en-GB-shaped test instance, and the platform's locales are checked in
 * `AndroidTaskDateFormatTest`.
 */
class DueLabelTest {

    private val today = LocalDate.parse("2026-12-05") // Saturday

    private fun label(due: String, completed: Boolean = false, today: LocalDate = this.today) =
        formatDueLabel(LocalDate.parse(due), today, completed, EnglishTaskDateFormat)

    private val overdue = "Past planned day · "

    @Test
    fun everyDateComesFromTheFormatterWithTheYearOnlyWhenItDiffers() {
        val dates = app.dayflow.testing.TaggingTaskDateFormat
        assertEquals("Planned wdm(2026-12-11)", formatDueLabel(LocalDate.parse("2026-12-11"), today, false, dates))
        assertEquals("Past planned day · dm(2026-12-04)", formatDueLabel(LocalDate.parse("2026-12-04"), today, false, dates))
        assertEquals("Planned wdm+y(2027-01-01)", formatDueLabel(LocalDate.parse("2027-01-01"), today, false, dates))
        assertEquals("Past planned day · dm+y(2025-12-30)", formatDueLabel(LocalDate.parse("2025-12-30"), today, false, dates))
        assertEquals("Planned wdm(2026-12-04)", formatDueLabel(LocalDate.parse("2026-12-04"), today, true, dates))
        assertEquals("Planned today", formatDueLabel(today, today, false, dates), "the app's own words stay English")
    }

    @Test
    fun todayIsDueToday() {
        assertEquals("Planned today", label("2026-12-05"))
    }

    @Test
    fun aFutureDateShowsWeekdayDayAndMonth() {
        assertEquals("Planned Fri 11 Dec", label("2026-12-11"))
    }

    @Test
    fun tomorrowHasNoSpecialWordingAndDaysAreNotPadded() {
        assertEquals("Planned Sun 6 Dec", label("2026-12-06"))
    }

    @Test
    fun everyWeekdayHasItsThreeLetterName() {
        val expected = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val labels = (7..13).map { day -> label("2026-12-" + day.toString().padStart(2, '0')) }

        assertEquals(expected.zip(7..13).map { (name, day) -> "Planned $name $day Dec" }, labels)
    }

    @Test
    fun aPastDateIsOverdueWithDayAndMonthOnly() {
        assertEquals("${overdue}4 Dec", label("2026-12-04"))
        assertEquals("${overdue}2 Jan", label("2026-01-02"))
    }

    @Test
    fun theYearIsAddedOnlyWhenItDiffersFromTodaysYear() {
        assertEquals("Planned Fri 8 Jan 2027", label("2027-01-08"))
        assertEquals("${overdue}30 Dec 2025", label("2025-12-30"))
        assertEquals("Planned Thu 31 Dec", label("2026-12-31", today = LocalDate.parse("2026-12-30")))
    }

    @Test
    fun theYearFollowsTodayAcrossNewYear() {
        val newYearsDay = LocalDate.parse("2027-01-01")

        assertEquals("${overdue}31 Dec 2026", label("2026-12-31", today = newYearsDay))
        assertEquals("Planned today", label("2027-01-01", today = newYearsDay))
        assertEquals("Planned Sat 2 Jan", label("2027-01-02", today = newYearsDay))
    }

    @Test
    fun aCompletedTaskIsNeverOverdue() {
        assertFalse(label("2026-12-04", completed = true).contains("Past planned day"))
        assertFalse(label("2025-12-30", completed = true).contains("Past planned day"))
        assertFalse(label("2026-11-01", completed = true).startsWith(overdue))
    }

    @Test
    fun aCompletedTaskStillShowsItsDeadlineAsDueText() {
        // The past deadline stays visible as plain "Planned ...", just without the overdue warning.
        assertEquals("Planned Fri 4 Dec", label("2026-12-04", completed = true))
    }

    @Test
    fun completionDoesNotChangeTheLabelOfCurrentAndFutureDeadlines() {
        assertEquals(label("2026-12-05"), label("2026-12-05", completed = true))
        assertEquals(label("2026-12-11"), label("2026-12-11", completed = true))
        assertEquals(label("2027-01-08"), label("2027-01-08", completed = true))
    }
}
