package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate

class IsoWeekNumberTest {

    private fun weekOf(iso: String) = WeekStart.containing(LocalDate.parse(iso))

    @Test
    fun weekOf28December2026IsWeek53() {
        assertEquals(53, isoWeekNumber(weekOf("2026-12-28")))
        // Its last days fall in January 2027 but still belong to week 53 of 2026.
        assertEquals(53, isoWeekNumber(weekOf("2027-01-03")))
    }

    @Test
    fun weekOf4January2027IsWeek1() {
        assertEquals(1, isoWeekNumber(weekOf("2027-01-04")))
        assertEquals(1, isoWeekNumber(weekOf("2027-01-10")))
    }

    @Test
    fun year2020HasWeek53() {
        assertEquals(53, isoWeekNumber(weekOf("2020-12-28")))
        assertEquals(53, isoWeekNumber(weekOf("2021-01-01")), "1 Jan 2021 is in week 53 of 2020")
        assertEquals(1, isoWeekNumber(weekOf("2021-01-04")))
    }

    @Test
    fun year2021EndsWithWeek52() {
        assertEquals(52, isoWeekNumber(weekOf("2021-12-27")))
        assertEquals(52, isoWeekNumber(weekOf("2022-01-02")), "2 Jan 2022 is in week 52 of 2021")
        assertEquals(1, isoWeekNumber(weekOf("2022-01-03")))
    }

    @Test
    fun december2026RowsAreWeeks49To53() {
        val mondays = listOf("2026-11-30", "2026-12-07", "2026-12-14", "2026-12-21", "2026-12-28")
        assertEquals(listOf(49, 50, 51, 52, 53), mondays.map { isoWeekNumber(weekOf(it)) })
    }

    @Test
    fun firstWeekOf2026StartsInDecember2025() {
        // 1 Jan 2026 is a Thursday, so its week (from Mon 29 Dec 2025) is week 1 of 2026.
        assertEquals(1, isoWeekNumber(weekOf("2025-12-29")))
        assertEquals(1, isoWeekNumber(weekOf("2026-01-01")))
        assertEquals(2, isoWeekNumber(weekOf("2026-01-05")))
    }
}
