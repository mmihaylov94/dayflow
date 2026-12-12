package app.dayflow.planner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/** The Planned day shortcuts (V2 B8, AC 08): derived from the editor's week and today, hidden rather than disabled. */
class PlannedShortcutsTest {

    private fun date(text: String) = LocalDate.parse(text)

    private val wednesday = date("2026-12-09")
    private val sunday = date("2026-12-13")
    private val thisWeek = week("2026-12-07")

    @Test
    fun aTaskWithoutAWeekOffersTodayAndTomorrow() {
        assertEquals(setOf(DayShortcut.TODAY, DayShortcut.TOMORROW), plannedDayShortcuts(null, wednesday))
        assertEquals(setOf(DayShortcut.TODAY, DayShortcut.TOMORROW), plannedDayShortcuts(null, sunday))
    }

    @Test
    fun theCurrentWeekOffersBothFromMondayToSaturday() {
        listOf("2026-12-07", "2026-12-09", "2026-12-12").forEach { today ->
            assertEquals(setOf(DayShortcut.TODAY, DayShortcut.TOMORROW), plannedDayShortcuts(thisWeek, date(today)), today)
        }
    }

    @Test
    fun onSundayTheCurrentWeekOffersTodayOnly() {
        assertEquals(setOf(DayShortcut.TODAY), plannedDayShortcuts(thisWeek, sunday))
    }

    @Test
    fun anyOtherWeekOffersNone() {
        assertEquals(emptySet(), plannedDayShortcuts(thisWeek.next(), wednesday))
        assertEquals(emptySet(), plannedDayShortcuts(thisWeek.previous(), wednesday))
        // On Sunday, next week holds tomorrow but is not the current week: still none.
        assertEquals(emptySet(), plannedDayShortcuts(thisWeek.next(), sunday))
    }

    @Test
    fun theShortcutDatesAreTodayAndTheNextDay() {
        assertEquals(wednesday, DayShortcut.TODAY.date(wednesday))
        assertEquals(date("2026-12-10"), DayShortcut.TOMORROW.date(wednesday))
        assertEquals(date("2026-12-14"), DayShortcut.TOMORROW.date(sunday))
    }

    @Test
    fun pickDateIsSelectedWhenADayIsSetAndNoShownShortcutNamesIt() {
        val both = plannedDayShortcuts(thisWeek, wednesday)
        assertFalse(pickDateSelected(null, both, wednesday), "no day")
        assertFalse(pickDateSelected(wednesday, both, wednesday), "Today names it")
        assertFalse(pickDateSelected(date("2026-12-10"), both, wednesday), "Tomorrow names it")
        assertTrue(pickDateSelected(date("2026-12-11"), both, wednesday))
        // Another week shows no shortcut, so any set day selects Pick date, even today's date.
        assertTrue(pickDateSelected(date("2026-12-15"), plannedDayShortcuts(thisWeek.next(), wednesday), wednesday))
        // Sunday: Tomorrow is hidden, so a Monday day selects Pick date.
        assertTrue(pickDateSelected(date("2026-12-14"), plannedDayShortcuts(thisWeek, sunday), sunday))
    }
}
