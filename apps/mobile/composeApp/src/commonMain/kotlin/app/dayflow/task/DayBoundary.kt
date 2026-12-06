package app.dayflow.task

import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/**
 * Time until the start of the next local day in [timeZone]; uses atStartOfDayIn, so a skipped midnight resolves to the
 * first valid instant. Always positive.
 */
fun durationUntilNextLocalMidnight(now: Instant, timeZone: TimeZone): Duration {
    val tomorrow = now.toLocalDateTime(timeZone).date.plus(1, DateTimeUnit.DAY)
    return tomorrow.atStartOfDayIn(timeZone) - now
}
