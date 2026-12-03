package app.dayflow.task

import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

class WeekStartTest {

    private fun date(iso: String) = LocalDate.parse(iso)

    private fun weekOf(iso: String) = WeekStart.containing(date(iso))

    @Test
    fun containingNormalizesEveryWeekdayToMonday() {
        val monday = date("2026-12-07")
        (0..6).forEach { offset ->
            val day = monday.plus(offset, DateTimeUnit.DAY)
            assertEquals(monday, WeekStart.containing(day).date, "day=$day")
        }
    }

    @Test
    fun containingIsIdempotentForMonday() {
        val week = weekOf("2026-12-07")
        assertEquals(week, WeekStart.containing(week.date))
        assertEquals(date("2026-12-07"), week.date)
    }

    @Test
    fun containingCrossesMonthBoundary() {
        assertEquals(date("2026-09-28"), weekOf("2026-10-01").date)
    }

    @Test
    fun containingCrossesYearBoundary() {
        assertEquals(date("2025-12-29"), weekOf("2026-01-01").date)
        assertEquals(date("2026-12-28"), weekOf("2027-01-03").date)
    }

    @Test
    fun containingHandlesLeapDays() {
        assertEquals(date("2028-02-28"), weekOf("2028-02-29").date)
        assertEquals(date("2024-02-26"), weekOf("2024-03-01").date)
        assertEquals(date("2100-02-22"), weekOf("2100-02-28").date)
    }

    @Test
    fun nextAndPreviousCrossYearBoundary() {
        val lastWeekOf2026 = weekOf("2026-12-28")
        val next = lastWeekOf2026.next()
        assertEquals(date("2027-01-04"), next.date)
        assertEquals(lastWeekOf2026, next.previous())
    }

    @Test
    fun nextAndPreviousCrossLeapFebruary() {
        assertEquals(date("2028-03-06"), weekOf("2028-02-28").next().date)
        assertEquals(date("2024-03-04"), weekOf("2024-02-26").next().date)
        assertEquals(weekOf("2028-02-28"), weekOf("2028-03-06").previous())
    }

    @Test
    fun nextThenPreviousStayOnMondays() {
        val start = weekOf("2026-12-07")
        var forward = start
        var backward = start
        repeat(600) {
            val nextForward = forward.next()
            val nextBackward = backward.previous()
            assertEquals(DayOfWeek.MONDAY, nextForward.date.dayOfWeek)
            assertEquals(DayOfWeek.MONDAY, nextBackward.date.dayOfWeek)
            assertEquals(7, forward.date.daysUntil(nextForward.date))
            assertEquals(-7, backward.date.daysUntil(nextBackward.date))
            forward = nextForward
            backward = nextBackward
        }
        repeat(600) {
            forward = forward.previous()
            backward = backward.next()
        }
        assertEquals(start, forward)
        assertEquals(start, backward)
    }

    @Test
    fun endDateIsSunday() {
        val week = weekOf("2026-12-09")
        assertEquals(date("2026-12-13"), week.endDate)
        assertEquals(DayOfWeek.SUNDAY, week.endDate.dayOfWeek)
    }

    @Test
    fun currentUsesLocalDateOfInjectedTimeZone() {
        val clock = TestClock(Instant.parse("2026-12-06T23:30:00Z"))
        assertEquals(date("2026-11-30"), WeekStart.current(clock, TimeZone.UTC).date)
        assertEquals(date("2026-12-07"), WeekStart.current(clock, TimeZone.of("Europe/Sofia")).date)
        assertEquals(date("2026-11-30"), WeekStart.current(clock, TimeZone.of("America/New_York")).date)
    }

    @Test
    fun currentChangesAtLocalMidnightBetweenSundayAndMonday() {
        val zone = TimeZone.of("Europe/Sofia")
        val sundayLastMoment = LocalDateTime.parse("2026-12-13T23:59:59.999").toInstant(zone)
        val mondayMidnight = LocalDateTime.parse("2026-12-14T00:00").toInstant(zone)
        val clock = TestClock(sundayLastMoment)
        assertEquals(date("2026-12-07"), WeekStart.current(clock, zone).date)
        clock.now = mondayMidnight
        assertEquals(date("2026-12-14"), WeekStart.current(clock, zone).date)
    }

    @Test
    fun toStringIsIsoDate() {
        assertEquals("2026-12-07", weekOf("2026-12-10").toString())
        assertEquals("2028-02-28", weekOf("2028-02-29").toString())
    }

    @Test
    fun compareToFollowsDate() {
        val earlier = weekOf("2026-12-07")
        val later = earlier.next()
        assertTrue(earlier < later)
        assertTrue(later > earlier)
        assertEquals(0, earlier.compareTo(weekOf("2026-12-13")))
    }
}
