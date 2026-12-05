package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class DayBoundaryTest {

    private val utc = TimeZone.UTC

    @Test
    fun countsDownToTheNextMidnightInTheGivenZone() {
        assertEquals(30.seconds, durationUntilNextLocalMidnight(Instant.parse("2026-12-05T23:59:30Z"), utc))
        assertEquals(12.hours, durationUntilNextLocalMidnight(Instant.parse("2026-12-05T12:00:00Z"), utc))
    }

    @Test
    fun keepsSubSecondPrecision() {
        assertEquals(500.milliseconds, durationUntilNextLocalMidnight(Instant.parse("2026-12-05T23:59:59.500Z"), utc))
    }

    @Test
    fun exactlyAtMidnightWaitsAFullDayNotZero() {
        val duration = durationUntilNextLocalMidnight(Instant.parse("2026-12-06T00:00:00Z"), utc)

        assertTrue(duration > 0.seconds, "a zero wait would re-trigger the date check in a tight loop")
        assertEquals(24.hours, duration)
    }

    @Test
    fun theZoneDecidesWhereMidnightIs() {
        val now = Instant.parse("2026-12-05T12:00:00Z")

        assertEquals(12.hours, durationUntilNextLocalMidnight(now, utc))
        // Kolkata is UTC+05:30, so it is 17:30 there.
        assertEquals(6.hours + 30.minutes, durationUntilNextLocalMidnight(now, TimeZone.of("Asia/Kolkata")))
        // Honolulu is UTC-10, so it is 02:00 there.
        assertEquals(22.hours, durationUntilNextLocalMidnight(now, TimeZone.of("Pacific/Honolulu")))
    }

    @Test
    fun londonSpringForwardDayIsTwentyThreeHoursLong() {
        // 28 Mar 2027: clocks go forward at 01:00 GMT. From 00:30 GMT the next local midnight is 23:00Z the same day.
        val london = TimeZone.of("Europe/London")

        assertEquals(22.hours + 30.minutes, durationUntilNextLocalMidnight(Instant.parse("2027-03-28T00:30:00Z"), london))
    }

    @Test
    fun londonAutumnBackDayIsTwentyFiveHoursLong() {
        // 25 Oct 2026: clocks go back at 02:00 BST. From 00:30 BST (23:30Z the day before) midnight is at 00:00Z on the 26th.
        val london = TimeZone.of("Europe/London")

        assertEquals(24.hours + 30.minutes, durationUntilNextLocalMidnight(Instant.parse("2026-10-24T23:30:00Z"), london))
    }

    @Test
    fun aZoneWhoseMidnightIsSkippedResolvesToTheFirstValidInstantOfThatDay() {
        // America/Santiago, 6 Sep 2026: 00:00 does not exist (clocks jump from 23:59 on the 5th to 01:00 on the 6th),
        // so the new day starts at 01:00 local, which is 04:00Z. From 12:00 on the 5th (UTC-4 = 16:00Z) that is 12 hours.
        val santiago = TimeZone.of("America/Santiago")

        assertEquals(12.hours, durationUntilNextLocalMidnight(Instant.parse("2026-09-05T16:00:00Z"), santiago))
    }

    @Test
    fun theWaitAlwaysEndsExactlyWhereTheNextLocalDayStarts() {
        // Walk across London's spring change in half-hour steps: the end of every wait must be the same instant
        // for all callers inside one local day, and it must never be in the past.
        val london = TimeZone.of("Europe/London")
        var now = Instant.parse("2027-03-27T12:00:00Z")
        val ends = mutableListOf<Instant>()
        repeat(48) {
            val wait = durationUntilNextLocalMidnight(now, london)
            assertTrue(wait > 0.seconds, "wait at $now")
            assertTrue(wait <= 25.hours, "wait at $now")
            ends += now + wait
            now += 30.minutes
        }

        // 27 Mar 12:00Z .. 28 Mar 11:30Z: the first midnight is 28 Mar 00:00Z, the second is 29 Mar 00:00 BST = 28 Mar 23:00Z.
        assertEquals(setOf(Instant.parse("2027-03-28T00:00:00Z"), Instant.parse("2027-03-28T23:00:00Z")), ends.toSet())
    }
}
