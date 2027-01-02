package app.dayflow.sync.engine

import app.dayflow.data.TestDatabases
import app.dayflow.sync.PROBE_INTERVAL
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every row of the retry table and the push recovery, with a clock that only the test moves. */
@RunWith(RobolectricTestRunner::class)
class SyncRetryTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun EngineScene.fourEdits() {
        planner.edit(NOTES_TASK, "title" to "One")
        planner.edit(CHECKLIST_TASK, "title" to "Two")
        planner.edit(GOAL, "name" to "Three")
        planner.edit(ERRANDS, "name" to "Four")
    }

    private fun EngineScene.batches() = api.pushes.map { it.batchId }

    /** Every push had the same bytes. */
    private fun EngineScene.assertOneBatch(sent: Int) {
        assertEquals(sent, api.pushes.size)
        assertEquals(1, api.pushes.map { it.batchId to it.body }.toSet().size)
    }

    private val automatic = arrayOf(SyncTrigger.EDIT, SyncTrigger.PERIODIC, SyncTrigger.RETRY)

    @Test
    fun withoutAnAnswerTheSameBatchWaitsLongerEachTime() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { SyncReply.NoAnswer }
        listOf(30, 60, 120, 240, 480, 960, 1920, 3600, 3600).forEach { seconds ->
            assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.RETRY))
            assertEquals(seconds.toLong(), waitSeconds())
            assertEquals(clock.now() + seconds.seconds, scheduler.retries.last())
            awaitStatus(SyncStatus.Offline(1))
            advance(seconds.seconds - 1.milliseconds)
            assertSilent(RunOutcome.OFFLINE, SyncTrigger.EDIT, SyncTrigger.PERIODIC)
            advance(1.milliseconds)
        }
        assertOneBatch(sent = 9)
        api.onPush = { null }
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
        assertOneBatch(sent = 10)
        assertEquals(0, runtime().attempt)
        awaitStatus(SyncStatus.Synced(clock.now()))
    }

    @Test
    fun aRetryThatComesTooEarlyIsPlannedAgain() = databases.engine {
        api.onPull = { SyncReply.NoAnswer }
        run()
        scheduler.retries.clear()
        advance(29.seconds)
        assertSilent(RunOutcome.OFFLINE, SyncTrigger.EDIT)
        assertEquals(emptyList(), scheduler.retries.toList())
        assertSilent(RunOutcome.OFFLINE, SyncTrigger.RETRY)
        assertEquals(listOf(clock.now() + 1.seconds), scheduler.retries.toList())
    }

    @Test
    fun openingTheAppAndSyncNowDoNotWaitForTheBackoff() = databases.engine {
        api.onPull = { SyncReply.NoAnswer }
        listOf(SyncTrigger.EDIT, SyncTrigger.START, SyncTrigger.FOREGROUND, SyncTrigger.MANUAL).forEach { assertEquals(RunOutcome.OFFLINE, run(it)) }
        assertEquals(4, api.pulls.size)
        assertEquals(240, waitSeconds())
    }

    /** The wait has grown to minutes, and then the network went too (AS2). */
    @Test
    fun theNetworkThatIsBackDoesNotWaitForTheBackoff() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { SyncReply.NoAnswer }
        repeat(4) { assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.FOREGROUND)) }
        scheduler.hasNetwork = false
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.FOREGROUND))
        assertEquals(480, waitSeconds())
        assertEquals(5, scheduler.retries.size, "each failure plans the next run")
        api.onPush = { null }
        assertSilent(RunOutcome.OFFLINE, *automatic)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RECONNECT))
        assertOneBatch(sent = 6)
        assertEquals(0, runtime().attempt)
    }

    /** The app was opened a few times without a network, and the first run after that fails too, also in a new process (AS2). */
    @Test
    fun failuresWithoutANetworkDoNotLengthenTheWait() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { SyncReply.NoAnswer }
        scheduler.hasNetwork = false
        repeat(6) {
            assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.FOREGROUND))
            assertEquals(30, waitSeconds())
            awaitStatus(SyncStatus.Offline(1))
        }
        restart()
        scheduler.hasNetwork = true
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.RECONNECT))
        assertEquals(30, waitSeconds(), "as after a first failure")
        assertSilent(RunOutcome.OFFLINE, *automatic)
        advance(30.seconds)
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.RETRY))
        assertEquals(60, waitSeconds(), "with a network each failure counts")

        // Losing the network in between neither adds to the backoff nor ends it.
        scheduler.hasNetwork = false
        repeat(3) { assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.FOREGROUND)) }
        scheduler.hasNetwork = true
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.RECONNECT))
        assertEquals(120, waitSeconds())

        api.onPush = { problem(429, "rate_limited", retryAfter = 600) }
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.MANUAL))
        assertEquals(600, waitSeconds())
        api.onPush = { null }
        assertSilent(RunOutcome.OFFLINE, SyncTrigger.RECONNECT)
        advance(600.seconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
        assertEquals(0, runtime().attempt)
    }

    /** An answer came over a network, whatever the device says a moment later, and a fault of the device has nothing to do with one. */
    @Test
    fun onlyAMissingAnswerIsPutDownToTheNetwork() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        scheduler.hasNetwork = false
        api.onPush = { problem(500, "internal") }
        for (seconds in listOf(30L, 60L)) {
            assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.FOREGROUND))
            assertEquals(seconds, waitSeconds())
        }
    }

    /** The run that came with the network is used up then, so the retry is planned again. */
    @Test
    fun theNetworkThatIsBackStillWaitsForRetryAfter() = databases.engine {
        api.onPull = { problem(429, "rate_limited", retryAfter = 90) }
        assertEquals(RunOutcome.OFFLINE, run())
        scheduler.retries.clear()
        api.onPull = { null }
        advance(89.seconds)
        assertSilent(RunOutcome.OFFLINE, SyncTrigger.RECONNECT)
        assertEquals(listOf(clock.now() + 1.seconds), scheduler.retries.toList())
        advance(1.seconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
    }

    @Test
    fun retryAfterHoldsBackEverything() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { problem(429, "rate_limited", retryAfter = 90) }
        assertEquals(RunOutcome.OFFLINE, run())
        assertEquals(90, waitSeconds())
        api.onPush = { null }
        advance(89.seconds)
        assertSilent(RunOutcome.OFFLINE, *SyncTrigger.entries.toTypedArray())
        awaitStatus(SyncStatus.Offline(1))
        advance(1.seconds)
        assertEquals(RunOutcome.COMPLETED, run())
        assertOneBatch(sent = 2)
    }

    @Test
    fun threeTimeoutsHalveTheBatchUnderANewId() = databases.engine {
        fourEdits()
        api.onPush = { if (it.changeCount > 1) problem(503, "sync_busy", retryAfter = 5, reason = "timeout") else null }
        repeat(3) {
            assertEquals(RunOutcome.OFFLINE, run())
            advance(1.hours)
        }
        assertOneBatch(sent = 3)
        assertEquals(2 to 0, runtime().let { it.maxChanges to it.timeouts })
        // The next one is counted for itself, also in a new process.
        restart()
        repeat(3) {
            assertEquals(RunOutcome.OFFLINE, run())
            advance(1.hours)
        }
        assertEquals(listOf(4, 4, 4, 2, 2, 2), api.pushes.map { it.changeCount })
        assertEquals(2, batches().toSet().size)
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf(1, 1, 1, 1), api.pushes.drop(6).map { it.changeCount })
        assertEquals(400, runtime().maxChanges, "the next change may be large again")
        assertEquals(emptyList(), scene.entries())
        scene.assertConverged()
    }

    @Test
    fun anotherAnswerEndsTheCountOfTimeouts() = databases.engine {
        fourEdits()
        val answers = ArrayDeque(listOf("timeout", "timeout", "busy", "timeout", "timeout"))
        api.onPush = { answers.removeFirstOrNull()?.let { reason -> problem(503, "sync_busy", retryAfter = 5, reason = reason) } }
        repeat(5) {
            assertEquals(RunOutcome.OFFLINE, run())
            advance(1.hours)
        }
        assertEquals(RunOutcome.COMPLETED, run())
        assertOneBatch(sent = 6)
    }

    @Test
    fun aSingleTransactionThatTimesOutIsSetAside() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { problem(503, "sync_busy", retryAfter = 5, reason = "timeout") }
        repeat(3) {
            assertEquals(RunOutcome.OFFLINE, run())
            advance(1.hours)
        }
        assertEquals(ConflictKind.INVALID to NOTES_TASK, scene.entry().let { it.kind to it.key })
        api.onPush = { null }
        planner.edit(GOAL, "name" to "Another")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(4, api.pushes.size)
        assertEquals("Mine", planner.value(NOTES_TASK, "title"))
        assertEquals(1, awaitStatus(SyncStatus.Pending(1)).conflicts)

        // Six hours after the complete run it is tried once more, by whatever run comes.
        advance(PROBE_INTERVAL.milliseconds - 1.milliseconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.PERIODIC))
        assertEquals(4, api.pushes.size)
        advance(1.milliseconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.PERIODIC))
        assertEquals(5, api.pushes.size)
        assertEquals(emptyList(), scene.entries())
        scene.assertConverged()
    }

    /** A refusal keeps the entry it has, and each round asks once. */
    @Test
    fun parkedChangesAreTriedOnRequestAndAfterAnUpdate() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        scene.device.freeze()
        val id = parts.batches.parkFrozen("unsyncable")
        planner.edit(NOTES_TASK, "priority" to "high")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(0, api.pushes.size, "what depends on it waits too")

        api.onPush = { problem(413, "payload_too_large") }
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.MANUAL))
        assertEquals(1, api.pushes.size)
        assertEquals(listOf(id), scene.entries().map { it.id })

        api.onPush = { null }
        restart(appVersion = 2)
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(3, api.pushes.size, "the change and then the one that waited for it")
        assertEquals(emptyList(), scene.entries())
        assertEquals(2, runtime().appVersion)
        assertEquals(0, runtime().probeAt)
        scene.assertConverged()
    }

    @Test
    fun aBatchThatIsTooLargeIsCutAtOnce() = databases.engine {
        for ((answer, sizes) in listOf(
            problem(413, "batch_too_large", maxChanges = 3) to listOf(4, 3, 1),
            problem(413, "batch_too_complex", processed = 1) to listOf(4, 1, 1, 1, 1),
            problem(413, "payload_too_large") to listOf(4, 2, 2),
        )) {
            api.pushes.clear()
            var isRefused = false
            api.onPush = { if (isRefused) null else answer.also { isRefused = true } }
            fourEdits()
            planner.edit(NOTES_TASK, "title" to "Again $sizes")
            planner.edit(CHECKLIST_TASK, "title" to "Again $sizes")
            planner.edit(GOAL, "name" to "Again $sizes")
            planner.edit(ERRANDS, "name" to "Again $sizes")
            assertEquals(RunOutcome.COMPLETED, run())
            assertEquals(sizes.first(), api.pushes.first().changeCount)
            assertNotEquals(batches()[0], batches()[1])
            assertEquals(0, pendingRows())
            assertEquals(400, runtime().maxChanges)
            scene.assertConverged()
        }
    }

    @Test
    fun fiveServerErrorsShowAsAnErrorWhileTheRetriesGoOn() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { problem(500, "internal") }
        repeat(5) { count ->
            assertEquals(RunOutcome.OFFLINE, run())
            assertEquals(count + 1, scheduler.retries.size)
            awaitStatus(if (count < 4) SyncStatus.Offline(1) else SyncStatus.Error)
            advance(1.hours)
        }
        api.onPush = { null }
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
        assertOneBatch(sent = 6)
        awaitStatus(SyncStatus.Synced(clock.now()))
    }

    @Test
    fun anUnsupportedProtocolIsCheckedAgainOnEveryChance() {
        for ((answer, isNewer) in listOf(problem(426, "client_upgrade_required") to false, problem(400, "unsupported_protocol") to true)) {
            databases.engine {
                planner.edit(NOTES_TASK, "title" to "Mine")
                api.onPush = { answer }
                assertEquals(RunOutcome.BLOCKED, run())
                awaitStatus(SyncStatus.UpgradeRequired(isNewer))
                assertEquals(emptyList(), scheduler.retries.toList())
                listOf(SyncTrigger.START, SyncTrigger.FOREGROUND, SyncTrigger.MANUAL).forEach {
                    assertSilent(RunOutcome.BLOCKED, *automatic)
                    assertEquals(RunOutcome.BLOCKED, run(it))
                }
                assertOneBatch(sent = 4)

                // The hourly run becomes the probe when six hours are over.
                advance(6.hours - 1.milliseconds)
                assertSilent(RunOutcome.BLOCKED, SyncTrigger.PERIODIC)
                advance(1.milliseconds)
                assertEquals(RunOutcome.BLOCKED, run(SyncTrigger.PERIODIC))
                assertOneBatch(sent = 5)
                assertSilent(RunOutcome.BLOCKED, SyncTrigger.PERIODIC)

                restart(appVersion = 2)
                awaitStatus(SyncStatus.UpgradeRequired(isNewer))
                assertEquals(RunOutcome.BLOCKED, run(SyncTrigger.EDIT), "an update is a reason to ask")
                assertOneBatch(sent = 6)
                assertSilent(RunOutcome.BLOCKED, *automatic)

                api.onPush = { null }
                assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.FOREGROUND))
                assertOneBatch(sent = 7)
                awaitStatus(SyncStatus.Synced(clock.now()))
                scene.assertConverged()
            }
        }
    }

    /** Offline is no answer to the probe, so the next hourly run asks again instead of waiting six more hours. */
    @Test
    fun aProbeWithoutAnAnswerIsStillDue() = databases.engine {
        api.onPull = { problem(426, "client_upgrade_required") }
        assertEquals(RunOutcome.BLOCKED, run())
        advance(6.hours)
        api.onPull = { SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.PERIODIC))
        awaitStatus(SyncStatus.UpgradeRequired(isNewer = false))
        advance(1.hours)
        api.onPull = { null }
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.PERIODIC))
    }

    @Test
    fun theLastAnswerSaysWhichVersionIsBehind() = databases.engine {
        api.onPull = { problem(400, "unsupported_protocol") }
        assertEquals(RunOutcome.BLOCKED, run())
        awaitStatus(SyncStatus.UpgradeRequired(isNewer = true))
        api.onPull = { SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.FOREGROUND))
        assertEquals(true, runtime().newer, "no answer changes nothing")
        api.onPull = { problem(426, "client_upgrade_required") }
        assertEquals(RunOutcome.BLOCKED, run(SyncTrigger.FOREGROUND))
        awaitStatus(SyncStatus.UpgradeRequired(isNewer = false))
        api.onPull = { problem(400, "unsupported_protocol") }
        assertEquals(RunOutcome.BLOCKED, run(SyncTrigger.FOREGROUND))
        awaitStatus(SyncStatus.UpgradeRequired(isNewer = true))
        api.onPull = { null }
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.FOREGROUND))
        assertEquals(false, runtime().newer)
    }

    @Test
    fun aRefusedRequestStopsUntilSyncNowOrAnUpdate() {
        for (answer in listOf(problem(400, "invalid"), problem(422, "idempotency_mismatch"))) {
            databases.engine {
                planner.edit(NOTES_TASK, "title" to "Mine")
                api.onPush = { answer }
                assertEquals(RunOutcome.BLOCKED, run())
                awaitStatus(SyncStatus.Error)
                advance(100.hours)
                assertSilent(RunOutcome.BLOCKED, *automatic, SyncTrigger.START, SyncTrigger.FOREGROUND, SyncTrigger.PROBE)
                restart()
                assertSilent(RunOutcome.BLOCKED, SyncTrigger.START)
                assertEquals(RunOutcome.BLOCKED, run(SyncTrigger.MANUAL))
                assertOneBatch(sent = 2)
                assertEquals(1, pendingRows())

                restart(appVersion = 2)
                api.onPush = { null }
                assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.PERIODIC))
                assertOneBatch(sent = 3)
                scene.assertConverged()
            }
        }
    }

    @Test
    fun anEndedSessionStopsAndKeepsEverything() {
        for ((code, status) in listOf("session_revoked" to SyncStatus.AuthRequired(false), "account_deleted" to SyncStatus.AuthRequired(true))) {
            databases.engine {
                planner.edit(NOTES_TASK, "title" to "Mine")
                scene.device.freeze()
                val before = planner.everything()
                api.onPush = { problem(401, code) }
                assertEquals(RunOutcome.BLOCKED, run())
                assertEquals(before, planner.everything())
                assertEquals(1, awaitStatus(status).pending)
                advance(100.hours)
                assertSilent(RunOutcome.BLOCKED, *(SyncTrigger.entries - SyncTrigger.MANUAL).toTypedArray())

                // A sign-in to the same account goes on with the same batch.
                api.onPush = { null }
                session = SyncSession("new-token", ACCOUNT, "device-a")
                assertEquals(RunOutcome.COMPLETED, run())
                assertEquals("new-token", api.tokens.last())
                assertOneBatch(sent = 2)
                awaitStatus(SyncStatus.Synced(clock.now()))
                scene.assertConverged()
            }
        }
    }

    /** What the server refused in an earlier process is not known any more, so the session is tried once. */
    @Test
    fun aRestartAsksForARefusedSessionOnce() = databases.engine {
        api.onPull = { problem(401, "session_revoked") }
        assertEquals(RunOutcome.BLOCKED, run())
        restart()
        assertEquals(RunOutcome.BLOCKED, run(SyncTrigger.START))
        assertEquals(2, api.pulls.size)
        assertSilent(RunOutcome.BLOCKED, SyncTrigger.EDIT, SyncTrigger.FOREGROUND)
        assertNotNull(runtime().blocked)
    }
}
