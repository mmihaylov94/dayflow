package app.dayflow.account

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomAccountBinding
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.lists.ListId
import app.dayflow.lists.ListKind
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.RoomAccountSync
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.bootstrap.SnapshotServer
import app.dayflow.sync.engine.RecordingScheduler
import app.dayflow.sync.engine.problem
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.syncParts
import app.dayflow.sync.wire.PushRequest
import app.dayflow.sync.wire.PushResponse
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.INSTALLATION
import app.dayflow.testing.TestClock
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val OWNER = "sam@example.invalid"

/**
 * Leaving a bound installation over the production engine and binding, with a server that stops answering (C9). The limits
 * pass in the test's time, the engine and Room run in real time. The wipe is a double that only removes the lists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LogoutEngineTest {
    private val databases = TestDatabases()
    private val database = databases.open(databases.newName())
    private val epoch = DataEpochCounter()
    private val clock = TestClock(Instant.parse("2026-12-28T09:00:00Z"))
    private val scheduler = RecordingScheduler()
    private val credentials = FakeCredentialStore(StoredCredential.Active(StoredSession("token", ACCOUNT, OWNER)))
    private val auth = FakeAuthApi().apply { account = AuthResult.Ok(Account(ACCOUNT, OWNER)) }
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val planner = PlannerServer(emptyMap())
    private val pushes = AtomicInteger()

    /** What a push meets before it reaches the server. */
    @Volatile
    private var onPush: suspend () -> SyncReply<PushResponse>? = { null }
    private val snapshots = SnapshotServer(planner)
    private val server = object : SyncApi by snapshots {
        override suspend fun push(token: String, request: PushRequest): SyncReply<PushResponse> {
            pushes.incrementAndGet()
            return onPush() ?: snapshots.push(token, request)
        }
    }
    private val coordinator = RoomBindingCoordinator(database, epoch, credentials::installationId)
    private fun session() = credentials.session?.let { SyncSession(it.token, it.accountId, INSTALLATION) }
    private val engine = RoomSyncEngine(
        database = database,
        epoch = epoch,
        parts = syncParts(database, epoch, clock, server),
        sessions = { session() },
        bind = { coordinator.ensure(it, OWNER) },
        app = SyncSurroundings(engineScope, scheduler, 1, {}),
        clock = clock,
        random = { 0.0 },
    )
    private val wipe = object : AccountWipe {
        var wipes = 0
        override suspend fun pending() = null
        override suspend fun begin(agreed: WaitingChanges) = Unit
        override suspend fun cancel() = Unit
        override suspend fun clear(agreed: WaitingChanges) = PlannerWipe(database, epoch, clock).clear(agreed)
        override suspend fun clearForeign() = throw AssertionError("This device's data is the account's own")
        override suspend fun wipe() {
            assertEquals(RunOutcome.CANCELLED, engine.run(SyncTrigger.MANUAL), "nothing syncs during the removal")
            assertEquals("cancel", scheduler.calls.last())
            database.exec("UPDATE sync_state SET binding_state = 'none', account_id = NULL, email = NULL, installation_id = NULL, capture_enabled = 0")
            database.exec("DELETE FROM lists")
            database.exec("DELETE FROM sync_outbox")
            credentials.clear()
            wipes++
        }
    }

    @AfterTest
    fun tearDown() {
        engineScope.cancel()
        databases.closeAndDeleteAll()
    }

    /** Lets both kinds of time go on until [condition] holds. Real time only bounds a hang. */
    private fun TestScope.until(what: String, condition: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (true) {
            runCurrent()
            if (condition()) return
            if (start.elapsedNow() > 20.seconds) throw AssertionError("Not reached: $what")
            Thread.sleep(5)
        }
    }

    /** A bound installation with one list that is not synced yet. */
    private fun signedIn(block: suspend TestScope.(AccountController) -> Unit) {
        runBlocking {
            withTimeout(20.seconds) { assertEquals(RunOutcome.COMPLETED, engine.run(SyncTrigger.START)) }
            // The first synchronization may push too; only what comes after it counts.
            pushes.set(0)
            ListRepository(database, clock, epoch = epoch).createList("Groceries", ListKind.LIST)
        }
        runTest {
            val sync = RoomAccountSync(database, coordinator, { session()?.let { SetupAccount(it, OWNER) } }, engine, scheduler)
            val accounts = AccountController(
                auth, credentials, RoomAccountBinding(database, epoch), FakeGoogle(), backgroundScope, clock, sync, wipe,
            )
            until("signed in") { accounts.uiState.status is AccountStatus.SignedIn }
            block(accounts)
        }
    }

    private fun TestScope.untilAsked(accounts: AccountController) =
        until("the question") { accounts.uiState.logout?.step == LogoutStep.ASKING }

    private fun TestScope.untilRemoved(accounts: AccountController) {
        until("removed") { accounts.uiState.status == AccountStatus.NotSignedIn && !accounts.uiState.isSigningOut }
        assertEquals(1, wipe.wipes)
        assertIs<StoredCredential.None>(credentials.credential)
    }

    private fun assertWaiting(accounts: AccountController, pending: Int = 0, conflicts: Int = 0) =
        assertEquals(pending to conflicts, accounts.uiState.logout?.waiting?.let { it.pending to it.conflicts })

    /** One change waits before and after, but not the same one. */
    @Test
    fun aChangeThatTookThePlaceOfAnotherIsAskedAbout() = signedIn { accounts ->
        onPush = { SyncReply.NoAnswer }
        accounts.logOut()
        untilAsked(accounts)
        assertWaiting(accounts, pending = 1)
        val list = ListId(database.rawRows("SELECT id FROM lists").single().single()!!)
        withContext(Dispatchers.Default) { ListRepository(database, clock, epoch = epoch).renameList(list, "Weekend", null) }
        accounts.confirmLogout()
        until("the new question") { accounts.uiState.logout?.problem == LogoutProblem.MORE_WAITING }
        assertWaiting(accounts, pending = 1)
        assertEquals(0, wipe.wipes)
        accounts.confirmLogout()
        untilRemoved(accounts)
    }

    @Test
    fun theLastSyncSendsWhatWaits() = signedIn { accounts ->
        accounts.logOut()
        untilAsked(accounts)
        assertEquals(LogoutState(LogoutStep.ASKING, removesData = true, WaitingChanges()), accounts.uiState.logout)
        assertEquals(1, pushes.get())
        accounts.confirmLogout()
        untilRemoved(accounts)
        assertEquals("sign-out token", auth.calls.last())
    }

    @Test
    fun aServerThatNeverAnswersDelaysNothingForLong() = signedIn { accounts ->
        onPush = { awaitCancellation() }
        auth.beforeAnswer = { awaitCancellation() }
        accounts.logOut()
        until("the push is on its way") { pushes.get() == 1 }
        assertEquals(LogoutStep.SYNCING, accounts.uiState.logout?.step)
        advanceTimeBy(10_001)
        untilAsked(accounts)
        assertWaiting(accounts, pending = 1)

        // The run itself still waits for its answer, in the background.
        accounts.confirmLogout()
        until("the revocation is on its way") { "sign-out token" in auth.calls }
        assertEquals(0, wipe.wipes)
        assertEquals(0, database.rawRows("SELECT 1 FROM lists").size, "the data went with the last look at it")
        advanceTimeBy(5_001)
        untilRemoved(accounts)
        assertEquals(1, pushes.get())
    }

    @Test
    fun aBackgroundRunThatNeverEndsIsStopped() = signedIn { accounts ->
        onPush = { awaitCancellation() }
        val background = engineScope.async { engine.run(SyncTrigger.EDIT) }
        until("the push is on its way") { pushes.get() == 1 }
        accounts.logOut()
        accounts.skipLogoutSync()
        untilAsked(accounts)
        accounts.confirmLogout()
        untilRemoved(accounts)
        assertEquals(RunOutcome.CANCELLED, runBlocking { withTimeout(20.seconds) { background.await() } })
    }

    /** A notice only informs, so it is nothing to lose; everything else that is open is. */
    @Test
    fun onlyConflictsToDecideCount() = signedIn { accounts ->
        for ((id, kind) in listOf("a" to "notice", "b" to "copy", "c" to "of a later version")) {
            database.exec("INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at) VALUES ('$id', '$kind', 'list', '$id', 0)")
        }
        accounts.logOut()
        untilAsked(accounts)
        assertWaiting(accounts, conflicts = 2)
        accounts.cancelLogout()
        assertEquals(0, wipe.wipes)
        assertEquals(1, database.rawRows("SELECT 1 FROM lists").size)
    }

    /** The engine meets it first; a sign-in to the same account then sends what waited. */
    @Test
    fun aSessionRefusedDuringTheLastSyncKeepsWhatWaits() {
        for ((code, status) in listOf("session_revoked" to AccountStatus.Ended(OWNER), "account_deleted" to AccountStatus.Deleted(OWNER))) {
            // One installation per test, so the second signal follows the first one on the same.
            if (code == "account_deleted") credentials.credential = StoredCredential.Active(StoredSession("token", ACCOUNT, OWNER))
            onPush = { null }
            pushes.set(0)
            auth.account = AuthResult.Ok(Account(ACCOUNT, OWNER))
            signedIn { accounts ->
                onPush = { problem(401, code) }
                auth.account = AuthResult.Problem(AuthProblem.entries.first { it.code == code })
                accounts.logOut()
                until("the session is over") { accounts.uiState.status == status }
                untilAsked(accounts)
                assertWaiting(accounts, pending = 1)
                until("the engine says so too") {
                    engine.overview.value.status == SyncStatus.AuthRequired(accountDeleted = status is AccountStatus.Deleted)
                }
                assertEquals(0, wipe.wipes)

                onPush = { null }
                auth.account = AuthResult.Ok(Account(ACCOUNT, OWNER))
                auth.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT, "token-2")))
                accounts.open()
                accounts.goTo(AccountPage.SIGN_IN)
                accounts.setEmail(OWNER)
                accounts.setPassword("twelve letters")
                accounts.submit()
                until("synced") { engine.overview.value.let { it.pending == 0 && it.status is SyncStatus.Synced } }
                assertIs<AccountStatus.SignedIn>(accounts.uiState.status)
                assertTrue(planner.rows.keys.any { it.entity.table == "lists" })
            }
        }
    }
}
