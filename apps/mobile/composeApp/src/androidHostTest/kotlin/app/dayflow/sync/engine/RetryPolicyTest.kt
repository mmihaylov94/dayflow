package app.dayflow.sync.engine

import app.dayflow.sync.LONGEST_WAIT
import app.dayflow.sync.PROBE_INTERVAL
import app.dayflow.sync.PlannedRetry
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncFailure
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.Verdict
import app.dayflow.sync.WorkResult
import app.dayflow.sync.afterFailure
import app.dayflow.sync.afterRun
import app.dayflow.sync.afterStop
import app.dayflow.sync.backoffMillis
import app.dayflow.sync.isProbeDue
import app.dayflow.sync.plannedRetry
import app.dayflow.sync.refusal
import app.dayflow.sync.retriesParked
import app.dayflow.sync.verdictOf
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.workResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The retry policy as pure rules, against `docs/SYNC_PROTOCOL.md` section 8. */
class RetryPolicyTest {
    private val now = 1_800_000_000_000L

    @Test
    fun everyAnswerBelongsToOneRow() {
        val rows = listOf(
            SyncReply.NoAnswer to Verdict.Retry(SyncFailure.NO_ANSWER),
            SyncReply.Unreadable to Verdict.Retry(SyncFailure.SERVER),
            problem(413, "payload_too_large") to Verdict.Smaller(null),
            problem(413, "batch_too_large", maxChanges = 400) to Verdict.Smaller(400),
            problem(413, "batch_too_complex", processed = 410) to Verdict.Smaller(410),
            problem(400, "invalid") to Verdict.Stop(SyncBlock.INVALID),
            problem(422, "idempotency_mismatch") to Verdict.Stop(SyncBlock.INVALID),
            problem(400, "unsupported_protocol") to Verdict.Stop(SyncBlock.UPGRADE, isNewer = true),
            problem(426, "client_upgrade_required") to Verdict.Stop(SyncBlock.UPGRADE, isNewer = false),
            problem(401, "session_revoked") to Verdict.Stop(SyncBlock.AUTH),
            problem(401, "account_deleted") to Verdict.Stop(SyncBlock.DELETED),
            problem(401, null) to Verdict.Stop(SyncBlock.AUTH),
            problem(409, "resetRequired") to Verdict.Reset,
            problem(429, "rate_limited", retryAfter = 90) to Verdict.Retry(SyncFailure.BUSY, 90),
            problem(503, "sync_busy", retryAfter = 5, reason = "busy") to Verdict.Retry(SyncFailure.BUSY, 5),
            problem(503, "sync_busy", retryAfter = 5, reason = "timeout") to Verdict.Retry(SyncFailure.TIMEOUT, 5),
            problem(500, "internal") to Verdict.Retry(SyncFailure.SERVER),
            problem(502, null, retryAfter = 7) to Verdict.Retry(SyncFailure.SERVER, 7),
            // Nothing says that these came from Dayflow's server, so they prove nothing about the batch.
            problem(400, null) to Verdict.Retry(SyncFailure.SERVER),
            problem(403, null) to Verdict.Retry(SyncFailure.SERVER),
            problem(404, null) to Verdict.Retry(SyncFailure.SERVER),
            problem(413, null) to Verdict.Retry(SyncFailure.SERVER),
        )
        rows.forEach { (reply, expected) -> assertEquals(expected, verdictOf(reply, isPush = true), "$reply") }
        assertEquals(Verdict.Retry(SyncFailure.BUSY, 5), verdictOf(problem(503, "sync_busy", retryAfter = 5, reason = "timeout"), isPush = false))
    }

    @Test
    fun theWaitDoublesFromThirtySecondsToAnHour() {
        assertEquals(listOf<Long>(30, 60, 120, 240, 480, 960, 1920, 3600, 3600), (1..9).map { backoffMillis(it, 0.0) / 1000 })
        assertEquals(LONGEST_WAIT, backoffMillis(100_000, 0.0))
        assertEquals(27_000, backoffMillis(1, 0.5))
        (1..20).forEach { assertTrue(backoffMillis(it, 0.999) in backoffMillis(it, 0.0) * 4 / 5..backoffMillis(it, 0.0)) }
    }

    @Test
    fun retryAfterIsTheLeastTheEngineWaits() {
        fun wait(seconds: Long?, attempt: Int = 0) =
            SyncRuntime(attempt = attempt).afterFailure(Verdict.Retry(SyncFailure.BUSY, seconds), now, 0.0).let { (it.notBefore - now) / 1000 to (it.retryAfter != 0L) }
        assertEquals(30L to false, wait(null))
        assertEquals(30L to true, wait(5))
        assertEquals(7200L to true, wait(7200))
        assertEquals(480L to true, wait(90, attempt = 4))
        assertEquals(86_400L to true, wait(Long.MAX_VALUE), "a nonsense value does not stop synchronization for good")
    }

    @Test
    fun onlyConsecutiveAnswersOfAKindAreCounted() {
        fun SyncRuntime.after(vararg failures: SyncFailure) = failures.fold(this) { state, it -> state.afterFailure(Verdict.Retry(it), now, 0.0) }
        val start = SyncRuntime()
        assertEquals(2, start.after(SyncFailure.TIMEOUT, SyncFailure.NO_ANSWER, SyncFailure.TIMEOUT).timeouts, "no answer is not another answer")
        assertEquals(1, start.after(SyncFailure.TIMEOUT, SyncFailure.BUSY, SyncFailure.TIMEOUT).timeouts)
        assertEquals(0, start.after(SyncFailure.TIMEOUT, SyncFailure.SERVER).timeouts)
        assertEquals(2, start.after(SyncFailure.SERVER, SyncFailure.NO_ANSWER, SyncFailure.SERVER).serverErrors)
        assertEquals(0, start.after(SyncFailure.SERVER, SyncFailure.BUSY).serverErrors)
        assertEquals(3, start.after(SyncFailure.SERVER, SyncFailure.TIMEOUT, SyncFailure.NO_ANSWER).attempt)
    }

    private val automatic = listOf(SyncTrigger.EDIT, SyncTrigger.PERIODIC, SyncTrigger.RETRY)

    /** Of these, the one that has just got a network has no reason to wait. None of them helps against a block. */
    private val unattended = automatic + SyncTrigger.RECONNECT
    private val opened = listOf(SyncTrigger.START, SyncTrigger.FOREGROUND)

    /** The triggers that may send with [this] state. */
    private fun SyncRuntime.allowed(isSessionRefused: Boolean = false, appVersion: Long = 1, at: Long = now) =
        SyncTrigger.entries.filter { refusal(it, isSessionRefused, appVersion, at) == null }.toSet()

    @Test
    fun aBlockEndsOnlyByItsOwnTriggers() {
        val all = SyncTrigger.entries.toSet()
        assertEquals(all, SyncRuntime().allowed())

        val upgrade = SyncRuntime().afterStop(SyncBlock.UPGRADE, now, appVersion = 1)
        assertEquals(all - unattended.toSet(), upgrade.allowed())
        assertEquals(all - unattended.toSet(), upgrade.allowed(at = now + PROBE_INTERVAL - 1))
        assertEquals(all, upgrade.allowed(at = now + PROBE_INTERVAL))
        assertEquals(all, upgrade.allowed(appVersion = 2))

        val invalid = SyncRuntime().afterStop(SyncBlock.INVALID, now, appVersion = 1)
        assertEquals(setOf(SyncTrigger.MANUAL, SyncTrigger.APP_UPDATE), invalid.allowed(at = now + 10 * PROBE_INTERVAL))
        assertEquals(all, invalid.allowed(appVersion = 2))
        assertEquals(invalid.allowed(), SyncRuntime(blocked = "later-reason").allowed(), "an unknown reason stops too")

        for (block in listOf(SyncBlock.AUTH, SyncBlock.DELETED)) {
            val ended = SyncRuntime().afterStop(block, now, appVersion = 1)
            assertEquals(setOf(SyncTrigger.MANUAL), ended.allowed(isSessionRefused = true, appVersion = 2))
            assertEquals(all, ended.allowed(isSessionRefused = false), "another session of the same account")
        }
        val account = SyncRuntime().afterStop(SyncBlock.ACCOUNT, now, appVersion = 1)
        assertEquals(emptySet(), account.allowed(appVersion = 2, at = now + 10 * PROBE_INTERVAL))
        assertEquals(RunOutcome.BLOCKED, account.refusal(SyncTrigger.MANUAL, false, 1, now))
    }

    @Test
    fun aWaitHoldsBackWhatTheUserDidNotAskFor() {
        val failed = SyncRuntime().afterFailure(Verdict.Retry(SyncFailure.NO_ANSWER), now, 0.0)
        assertEquals(SyncTrigger.entries.toSet() - automatic.toSet(), failed.allowed())
        automatic.forEach { assertEquals(RunOutcome.OFFLINE, failed.refusal(it, false, 1, now)) }
        assertEquals(SyncTrigger.entries.toSet(), failed.allowed(at = now + 30_000))
        assertEquals(SyncTrigger.entries.toSet(), failed.allowed(at = now - LONGEST_WAIT), "the clock was set back")

        val asked = SyncRuntime().afterFailure(Verdict.Retry(SyncFailure.BUSY, 90), now, 0.0)
        assertEquals(emptySet(), asked.allowed(at = now + 89_999), "nothing comes before Retry-After")
        assertEquals(SyncTrigger.entries.toSet(), asked.allowed(at = now + 90_000))
    }

    /** Without a network the wait for the server makes no sense; with one it stays (AS2). */
    @Test
    fun theRunAfterAFailureComesWithTheNetworkOrAfterTheWait() {
        val now = Instant.fromEpochMilliseconds(this.now)
        for (wait in listOf(30.seconds, 1.hours)) {
            assertEquals(PlannedRetry(SyncTrigger.RETRY, wait), plannedRetry(now + wait, now, hasNetwork = true))
            assertEquals(PlannedRetry(SyncTrigger.RECONNECT, 10.seconds), plannedRetry(now + wait, now, hasNetwork = false))
        }
        assertEquals(PlannedRetry(SyncTrigger.RETRY, Duration.ZERO), plannedRetry(now - 1.seconds, now, hasNetwork = true))
    }

    @Test
    fun parkedChangesAreTriedEverySixHoursAndOnRequest() {
        val asking = listOf(SyncTrigger.MANUAL, SyncTrigger.APP_UPDATE, SyncTrigger.PROBE)
        val state = SyncRuntime(appVersion = 1).afterRun(now, 1, hasParked = true, retriedParked = false)
        assertEquals(now + PROBE_INTERVAL, state.probeAt)
        SyncTrigger.entries.forEach { assertEquals(it in asking, state.retriesParked(it, 1, now), "$it") }
        (automatic + opened).forEach { assertTrue(state.retriesParked(it, 1, now + PROBE_INTERVAL)) }
        assertTrue(state.retriesParked(SyncTrigger.EDIT, appVersion = 2, now = now))

        assertEquals(state.probeAt, state.afterRun(now + 5, 1, hasParked = true, retriedParked = false).probeAt, "an ordinary run does not move it")
        assertEquals(now + 5 + PROBE_INTERVAL, state.afterRun(now + 5, 1, hasParked = true, retriedParked = true).probeAt)
        assertEquals(0, state.afterRun(now + 5, 1, hasParked = false, retriedParked = true).probeAt)
        assertFalse(SyncRuntime().isProbeDue(now))
        assertTrue(state.isProbeDue(now - PROBE_INTERVAL), "the clock was set back")
    }

    @Test
    fun aNewInstallationIsNoUpdate() {
        assertNull(SyncRuntime().refusal(SyncTrigger.EDIT, false, 7, now))
        assertFalse(SyncRuntime().retriesParked(SyncTrigger.EDIT, 7, now))
    }

    @Test
    fun theWorkerRepeatsOnlyARunThatDidNotTakePlace() {
        assertEquals(
            mapOf(
                RunOutcome.COMPLETED to WorkResult.SUCCESS,
                RunOutcome.NOT_BOUND to WorkResult.SUCCESS,
                RunOutcome.OFFLINE to WorkResult.SUCCESS,
                RunOutcome.BLOCKED to WorkResult.SUCCESS,
                RunOutcome.CANCELLED to WorkResult.RETRY,
            ),
            RunOutcome.entries.associateWith { it.workResult() },
        )
    }
}
