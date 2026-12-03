package app.dayflow.testing

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** A [Clock] that returns [now] until a test sets or advances it. Shared by commonTest and androidHostTest. */
class TestClock(var now: Instant) : Clock {
    override fun now(): Instant = now

    fun advanceBy(duration: Duration) {
        now += duration
    }
}
