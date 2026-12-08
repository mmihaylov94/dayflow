package app.dayflow.testing

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/** A [Clock] that returns [now] until a test sets or advances it. Shared by commonTest and androidHostTest. */
class TestClock(var now: Instant) : Clock {
    override fun now(): Instant = now

    fun advanceBy(duration: Duration) {
        now += duration
    }
}

/**
 * The clock's local date in [zone] (UTC by default, as the tests' instants are): the `today` tests pass to
 * [app.dayflow.data.TaskOperations.createTask] and [app.dayflow.data.TaskOperations.editTask], read at the call.
 */
fun Clock.today(zone: TimeZone = TimeZone.UTC): LocalDate = todayIn(zone)
