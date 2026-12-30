package app.dayflow.live

import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 7 to 10 and 25: the server cannot be reached, its answer is lost, the app ends, or the server refuses. */
@RunWith(RobolectricTestRunner::class)
class ConnectionLiveTest : LiveTest() {
    private suspend fun LiveDevice.wait(): Duration = (runtime().notBefore - clock.now().toEpochMilliseconds()).let { (it / 1000).seconds }

    /** Makes a run that must fail or wait, and expects that [device]'s changes are still there. */
    private suspend fun LiveDevice.assertHeld(expected: RunOutcome, trigger: SyncTrigger = SyncTrigger.EDIT) {
        val waiting = pending()
        assertTrue(waiting.isNotEmpty())
        assertEquals(expected, run(trigger))
        assertEquals(waiting, pending())
    }

    private suspend fun LiveDevice.assertSilent(expected: RunOutcome, trigger: SyncTrigger = SyncTrigger.EDIT) {
        val before = network.requests.size
        assertHeld(expected, trigger)
        assertEquals(before, network.requests.size, "$trigger sends nothing")
    }

    @Test
    fun anOutageLeavesThePlannerUsableAndEndsByItself() = live("user6") {
        a.network.isOnline = false
        val task = a.create(draft("Plan the trip", at = "10:00"))
        a.assertHeld(RunOutcome.OFFLINE)
        assertEquals(30.seconds, a.wait())
        a.assertSilent(RunOutcome.OFFLINE)
        // An edit takes a minute here, so the wait is over.
        a.edit(task) { copy(title = "Plan the long trip") }
        a.assertHeld(RunOutcome.OFFLINE, SyncTrigger.RETRY)
        assertEquals(1.minutes, a.wait())
        a.awaitStatus(SyncStatus.Offline(a.pending().size))

        // The connection is back, but the server is busy and names its own time.
        a.network.isOnline = true
        a.clock.advanceBy(1.minutes)
        backend.post("/sync/fail", "count" to 1, "answer" to "busy", "retryAfterSeconds" to 600)
        a.assertHeld(RunOutcome.OFFLINE, SyncTrigger.RETRY)
        assertEquals(10.minutes, a.wait())
        a.assertSilent(RunOutcome.OFFLINE, SyncTrigger.MANUAL)

        a.clock.advanceBy(10.minutes)
        a.sync(SyncTrigger.RETRY)
        converge(b, a)
        assertEquals("Plan the long trip", b.task(task).title)
        assertNoEntries()
    }

    @Test
    fun aLostAnswerIsAskedForAgainWithTheSameBytes() = live("user6") {
        val task = a.create(draft("Book", items = arrayOf("Flight", "Hotel")))
        backend.post("/sync/drop-response", "email" to persona.email, "installationId" to a.installationId)
        a.assertHeld(RunOutcome.OFFLINE)
        assertEquals(task.value, onServer(a).keys.single { it == RowKey(SyncEntity.TASK, task.value) }.id, "the server has it")
        // An edit made meanwhile is not part of what is sent again.
        a.edit(task) { copy(title = "Book soon") }

        a.clock.advanceBy(30.seconds)
        a.sync(SyncTrigger.RETRY)
        val (lost, again) = a.network.pushes
        assertEquals(lost.batchId, again.batchId)
        assertContentEquals(lost.bytes, again.bytes)

        converge(b, a)
        assertEquals("Book soon", b.task(task).title)
        assertEquals(listOf("Flight", "Hotel"), b.titles(task))
        assertNoEntries()
    }

    @Test
    fun aRestartDuringAPushSendsTheSameBatchAgain() = live("user6") {
        val task = a.create(draft("Write", items = arrayOf("Card")))
        a.dieBeforeAnswer { it.isPush }
        assertTrue(a.pending().isNotEmpty())

        a.sync(SyncTrigger.START)
        val (lost, again) = a.network.pushes
        assertEquals(lost.batchId, again.batchId)
        assertContentEquals(lost.bytes, again.bytes)
        converge(b, a)
        assertEquals(listOf("Card"), b.titles(task))
        assertNoEntries()
    }

    @Test
    fun aRestartDuringAPullGoesOnWithTheNextPage() = live("user6") {
        val small = join(device("C", pages = PageSizes(changes = 2, snapshot = 500)))
        val tasks = (1..4).map { a.create(draft("Page $it")).also { a.sync() } }
        val mine = small.create(draft("Mine"))
        small.sync()
        small.network.requests.clear()
        (1..4).forEach { number -> a.edit(tasks[number - 1]) { copy(title = "Page $number again") }.also { a.sync() } }

        var pages = 0
        small.dieBeforeAnswer { !it.isPush && ++pages == 2 }
        val before = small.network.requests.map { it.query("cursor") }
        assertEquals("Page 1", small.task(tasks[0]).title, "nothing is applied before all of it is there")

        small.sync(SyncTrigger.START)
        val resumed = small.network.requests[before.size]
        assertEquals(before.last(), resumed.query("cursor"), "the first page is not asked for again")
        converge(small, a)
        b.sync()
        assertConverged(a, b, small)
        assertEquals("Page 4 again", small.task(tasks[3]).title)
        assertEquals("Mine", b.task(mine).title)
        assertNoEntries(a, b, small)
    }

    @Test
    fun aRestartDuringTheFirstDownloadGoesOnWithTheNextPage() = live("user6") {
        repeat(3) { a.create(draft("Download $it")) }
        a.sync()
        val fresh = device("C", pages = PageSizes(changes = 500, snapshot = 4))
        fresh.signIn(persona)
        var pages = 0
        fresh.dieBeforeAnswer { it.path.startsWith("/v1/sync/snapshot") && ++pages == 2 }
        val asked = fresh.network.requests.last().query("after")
        assertNotNull(asked)

        fresh.sync(SyncTrigger.START)
        assertEquals(asked, fresh.network.requests[2].query("after"))
        converge(fresh, a)
        assertNoEntries(a, fresh)
    }

    @Test
    fun workWaitsThroughAnExpiredAndARevokedSession() = live("user6") {
        for ((path, title) in listOf("/sessions/expire" to "Expired", "/sessions/revoke" to "Revoked")) {
            backend.post(path, "email" to persona.email, "installationId" to a.installationId)
            val task = a.create(draft(title))
            a.assertHeld(RunOutcome.BLOCKED)
            a.awaitStatus(SyncStatus.AuthRequired(accountDeleted = false))
            // The refused session is not tried again by itself, and the planner goes on.
            a.edit(task) { copy(title = "$title twice") }
            a.assertSilent(RunOutcome.BLOCKED)

            a.signIn(persona)
            a.sync()
            converge(b, a)
            assertEquals("$title twice", b.task(task).title)
        }
        assertNoEntries()
    }

    @Test
    fun anOldProtocolKeepsTheQueueAndAsksAgainAfterSixHours() = live("user6") {
        val task = a.create(draft("Update"))
        for ((isNewer, refuse) in listOf(
            false to suspend { backend.post("/sync/fail", "count" to 1, "answer" to "upgrade_required") },
            true to suspend { a.network.onRequest = { a.network.onRequest = { null }; Refusal(400, "unsupported_protocol") } },
        )) {
            refuse()
            a.edit(task) { copy(title = "$title!") }
            a.assertHeld(RunOutcome.BLOCKED)
            a.awaitStatus(SyncStatus.UpgradeRequired(isNewer))
            a.assertSilent(RunOutcome.BLOCKED)
            a.clock.advanceBy(6.hours - 1.minutes)
            a.assertSilent(RunOutcome.BLOCKED, SyncTrigger.PERIODIC)
            a.clock.advanceBy(1.minutes)
            a.sync(SyncTrigger.PERIODIC)
            converge(b, a)
        }
        assertEquals("Update!!", b.task(task).title)
        assertNull(a.runtime().blocked)
        assertNoEntries()
    }
}
