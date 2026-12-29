package app.dayflow.sync.engine

import app.dayflow.data.SyncOverviewRow
import app.dayflow.sync.SeenSession
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.overviewOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** Every status and which of two wins. */
class SyncStatusTest {
    private val signedIn = SeenSession("account")

    private fun row(runtime: SyncRuntime = SyncRuntime(), binding: String = "bound", pending: Int = 0) =
        SyncOverviewRow(binding, "account".takeIf { binding != "none" }, 5_000, pending, conflicts = 2, runtime = runtime.toText())

    private fun status(runtime: SyncRuntime = SyncRuntime(), running: Boolean = false, session: SeenSession? = signedIn, binding: String = "bound", pending: Int = 0) =
        overviewOf(row(runtime, binding, pending), running, session).status

    /** Each state also has the cause of every one below it. */
    @Test
    fun thePriorityIsFixed() {
        val failing = SyncRuntime(attempt = 6, serverErrors = 5)
        val expected = listOf(
            SyncStatus.NotSignedIn to status(failing.copy(blocked = "auth", reset = true), running = true, session = SeenSession(null), binding = "none", pending = 3),
            SyncStatus.AuthRequired(accountDeleted = true) to status(failing.copy(blocked = "deleted", reset = true), running = true, session = SeenSession(null), pending = 3),
            SyncStatus.AuthRequired(accountDeleted = false) to status(failing.copy(blocked = "auth", reset = true), running = true, pending = 3),
            SyncStatus.AuthRequired(accountDeleted = false) to status(failing.copy(blocked = "upgrade", reset = true), running = true, session = SeenSession(null), pending = 3),
            SyncStatus.UpgradeRequired(isNewer = false) to status(failing.copy(blocked = "upgrade", reset = true), running = true, pending = 3),
            SyncStatus.ResetRequired(isRunning = true) to status(failing.copy(blocked = "error", reset = true), running = true, pending = 3),
            SyncStatus.Syncing to status(failing.copy(blocked = "error"), running = true, pending = 3),
            SyncStatus.Error to status(failing, pending = 3),
            SyncStatus.Offline(3) to status(SyncRuntime(attempt = 1, serverErrors = 4), pending = 3),
            SyncStatus.Pending(3) to status(pending = 3),
            SyncStatus.Synced(Instant.fromEpochMilliseconds(5_000)) to status(),
        )
        expected.forEach { (status, actual) -> assertEquals(status, actual) }
    }

    @Test
    fun everyCauseOfAnErrorShows() {
        listOf(SyncRuntime(blocked = "error"), SyncRuntime(blocked = "account"), SyncRuntime(blocked = "later"), SyncRuntime(serverErrors = 5), SyncRuntime(resyncTried = true))
            .forEach { assertEquals(SyncStatus.Error, status(it), "$it") }
        assertEquals(SyncStatus.Error, status(session = SeenSession("another account")))
    }

    @Test
    fun aRequestedResynchronizationIsWaiting() {
        assertEquals(SyncStatus.ResetRequired(isRunning = false), status(SyncRuntime(resync = true, resyncTried = true)))
        assertEquals(SyncStatus.ResetRequired(isRunning = false), status(SyncRuntime(reset = true, attempt = 2)))
    }

    @Test
    fun aVersionIsTooOldUnlessTheRuntimeSaysNewer() {
        assertEquals(SyncStatus.UpgradeRequired(isNewer = true), status(SyncRuntime(blocked = "upgrade", newer = true)))
        // As stored before the reason was.
        val old = """{"v":1,"blocked":"upgrade","probeAt":5,"appVersion":1}"""
        val overview = overviewOf(SyncOverviewRow("bound", "account", 5_000, pending = 0, conflicts = 0, runtime = old), isRunning = false, session = signedIn)
        assertEquals(SyncStatus.UpgradeRequired(isNewer = false), overview.status)
    }

    @Test
    fun theCountsAreShownWithEveryStatus() {
        val overview = overviewOf(row(SyncRuntime(blocked = "auth"), pending = 4), isRunning = false, session = signedIn)
        assertEquals(SyncOverview(SyncStatus.AuthRequired(false), Instant.fromEpochMilliseconds(5_000), pending = 4, conflicts = 2), overview)
    }

    @Test
    fun beforeTheFirstRunNothingIsSaidAboutTheSession() {
        assertEquals(SyncStatus.Pending(1), status(session = null, pending = 1))
        assertEquals(SyncStatus.NotSignedIn, overviewOf(null, isRunning = false, session = null).status)
        assertEquals(SyncStatus.Synced(null), overviewOf(SyncOverviewRow("bound", "account", null, 0, 0, runtime = "not json"), false, signedIn).status)
    }
}
