package app.dayflow.sync.bootstrap

import app.dayflow.account.Account
import app.dayflow.account.AccountController
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.FirstSyncStep
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.RoomAccountBinding
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.engine.RecordingScheduler
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.engine.problem
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.syncParts
import app.dayflow.sync.wire.SyncReply
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.INSTALLATION
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val EMAIL = "sam@example.invalid"

/** One installation: its files outlive [Process]es. The engine, the binding and the bootstrap are the production ones. */
private class Installation(private val databases: TestDatabases, val account: PlannerServer) {
    private val name = databases.newName()
    var database = databases.open(name)
        private set
    val credentials = FakeCredentialStore()
    val server = SnapshotServer(account)
    val auth = FakeAuthApi().apply {
        signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT, "token")))
        account = AuthResult.Ok(Account(ACCOUNT, EMAIL))
    }
    val clock = TestClock(Instant.parse("2026-12-28T09:00:00Z"))

    /** The stored session cannot be read for synchronization. */
    @Volatile
    var isSessionUnreadable = false

    fun storeSession(id: String = ACCOUNT) {
        credentials.credential = StoredCredential.Active(StoredSession("token", id, EMAIL))
    }

    suspend fun state() = database.syncDao().findBinding()?.bindingState

    fun start() = Process(this)

    /** Ends [process] with everything it held, and opens the file again. */
    fun restart(process: Process): Process {
        process.end()
        databases.close(database)
        database = databases.open(name)
        return start()
    }
}

private class Process(private val device: Installation) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Dispatchers.Default.limitedParallelism(1)
    val epoch = DataEpochCounter()
    val scheduler = RecordingScheduler()
    private val coordinator = RoomBindingCoordinator(device.database, epoch, device.credentials::installationId)
    private fun session(): SyncSession? {
        check(!device.isSessionUnreadable) { "The store cannot be read" }
        return device.credentials.session?.let { SyncSession(it.token, it.accountId, INSTALLATION) }
    }
    val engine = RoomSyncEngine(
        database = device.database,
        epoch = epoch,
        parts = syncParts(device.database, epoch, device.clock, device.server),
        sessions = { session() },
        bind = { coordinator.ensure(it, device.credentials.session?.email) },
        app = SyncSurroundings(scope, scheduler, 1, {}),
        clock = device.clock,
        random = { 0.0 },
    )

    private val accounts: AccountController by lazy {
        val sync = RoomAccountSync(device.database, coordinator, { session()?.let { SetupAccount(it, device.credentials.session?.email) } }, engine, scheduler)
        AccountController(
            device.auth, device.credentials, RoomAccountBinding(device.database, epoch), FakeGoogle(),
            CoroutineScope(scope.coroutineContext + main), device.clock, sync,
        )
    }

    /** Everything of the controller happens on its one thread. */
    suspend fun <T> ui(block: AccountController.() -> T): T = withContext(main) { accounts.block() }

    /** Real time only bounds a hang. */
    suspend fun await(what: String, condition: AccountController.() -> Boolean) {
        try {
            withContext(Dispatchers.Default) { withTimeout(20.seconds) { while (!ui(condition)) delay(5.milliseconds) } }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("$what: ${ui { "$gate $firstSync $uiState" }}", e)
        }
    }

    suspend fun await(gate: PlannerGate) = await("$gate") { this.gate == gate }

    suspend fun signIn() = ui {
        if (uiState.form == null) open()
        goTo(AccountPage.SIGN_IN)
        setEmail(EMAIL)
        setPassword("twelve letters")
        submit()
    }

    fun end() = scope.cancel()
}

/** The first run from the sign-in to the open planner, over the stored state only (AC-AU1, AC-AU3, AC-MG11). */
@RunWith(RobolectricTestRunner::class)
class FirstRunTest {
    private val databases = TestDatabases()
    private val processes = ArrayList<Process>()

    @AfterTest
    fun tearDown() {
        processes.forEach { it.end() }
        databases.closeAndDeleteAll()
    }

    private fun device(account: PlannerServer = PlannerServer(), block: suspend Installation.() -> Unit) =
        runBlocking { Installation(databases, account).block() }

    private fun Installation.begin() = start().also { processes += it }

    private fun Installation.again(process: Process) = restart(process).also { processes += it }

    private suspend fun DayflowDatabase.tasks() = rawRows("SELECT id FROM tasks").size

    @Test
    fun aNewInstallationSignsInAndGetsTheAccount() = device {
        val process = begin()
        process.await(PlannerGate.SIGN_IN)
        val mayAnswer = CompletableDeferred<Unit>()
        server.onSnapshot = { mayAnswer.await(); null }
        process.signIn()
        process.await(PlannerGate.PREPARING)
        process.await("bound soon") { firstSync == FirstSyncStep.WORKING }
        withTimeout(20.seconds) { while (state() != "migrating") delay(5.milliseconds) }
        assertEquals(0, database.tasks())

        mayAnswer.complete(Unit)
        process.await(PlannerGate.OPEN)
        assertEquals("bound", state())
        assertTrue(database.tasks() > 0)
        assertEquals("start", process.scheduler.calls.first(), "the schedule starts with the binding")
        assertEquals(1, process.epoch.value.value, "ViewModels adopt the new data as after a restore")
        process.ui {
            assertNull(uiState.message, "the planner itself says it")
            assertTrue(holdsData && isBound)
        }
    }

    /** The defaults are the account's from now on, and what is written next goes to it. */
    @Test
    fun anEmptyAccountGetsTheDefaults() = device(PlannerServer(emptyMap())) {
        val process = begin()
        process.await(PlannerGate.SIGN_IN)
        process.signIn()
        process.await(PlannerGate.OPEN)
        assertEquals(RunOutcome.COMPLETED, process.engine.run(SyncTrigger.MANUAL))
        assertEquals(6, account.rows.size)
    }

    /** The process died after the session was stored, or an earlier version signed in: no sign-in happens any more. */
    @Test
    fun aStoredSessionIsEnough() = device {
        storeSession()
        val process = begin()
        process.await(PlannerGate.OPEN)
        assertEquals("bound", state())
    }

    @Test
    fun theEngineAloneBindsToo() = device {
        storeSession()
        assertEquals(RunOutcome.COMPLETED, begin().engine.run(SyncTrigger.START))
        assertEquals("bound", state())
    }

    @Test
    fun aBootstrapInterruptedByAProcessDeathGoesOn() = device {
        storeSession()
        server.onSnapshot = { SyncReply.NoAnswer }
        val first = begin()
        first.await("the failure") { gate == PlannerGate.PREPARING && firstSync == FirstSyncStep.OFFLINE }
        assertEquals("migrating", state())
        assertEquals(1, database.rawRows("SELECT 1 FROM sync_state WHERE capture_enabled = 1").size)

        server.onSnapshot = { null }
        val second = again(first)
        second.await(PlannerGate.OPEN)
        assertEquals("bound", state())
    }

    @Test
    fun aBoundInstallationOpensOfflineButNotWithoutItsSession() = device {
        storeSession()
        val first = begin()
        first.await(PlannerGate.OPEN)
        server.onSnapshot = { SyncReply.NoAnswer }
        account.intercept = { SyncReply.NoAnswer }
        auth.account = AuthResult.Offline
        val second = again(first)
        second.await(PlannerGate.OPEN)

        credentials.credential = StoredCredential.Ended(ACCOUNT, EMAIL, deleted = false)
        again(second).await(PlannerGate.SIGN_IN)
    }

    @Test
    fun aFailureSaysWhyAndCanBeTriedAgain() = device {
        storeSession()
        server.onSnapshot = { problem(500, "internal") }
        val process = begin()
        process.await("a server error") { firstSync == FirstSyncStep.FAILED }
        server.onSnapshot = { problem(426, "unsupported_protocol") }
        process.ui { retryFirstSync() }
        process.await("a version that is too old") { firstSync == FirstSyncStep.UPGRADE }
        assertEquals(PlannerGate.PREPARING, process.ui { gate })
        server.onSnapshot = { null }
        process.ui { retryFirstSync() }
        process.await(PlannerGate.OPEN)
    }

    /** Nothing is bound yet, so no failure can be stored; the page must not wait for ever (AC-AU3). */
    @Test
    fun aStartThatCannotEvenBindOffersAWayOn() = device {
        storeSession()
        isSessionUnreadable = true
        val process = begin()
        process.await("the failure") { gate == PlannerGate.PREPARING && firstSync == FirstSyncStep.FAILED }
        assertEquals("none", state())
        process.ui { retryFirstSync() }
        process.await("the failure again") { firstSync == FirstSyncStep.FAILED }
        isSessionUnreadable = false
        process.ui { retryFirstSync() }
        process.await(PlannerGate.OPEN)
    }

    @Test
    fun aStartThatCannotEvenBindCanBeLoggedOut() = device {
        val process = begin()
        process.await(PlannerGate.SIGN_IN)
        isSessionUnreadable = true
        process.signIn()
        process.await("the failure") { gate == PlannerGate.PREPARING && firstSync == FirstSyncStep.FAILED }
        process.ui { signOut() }
        process.await("signed out") { gate == PlannerGate.SIGN_IN && uiState.status == AccountStatus.NotSignedIn && !uiState.isSigningOut }
        assertEquals("none", state())
    }

    @Test
    fun aVersionAheadOfTheServiceIsNotCalledOld() = device {
        storeSession()
        server.onSnapshot = { problem(400, "unsupported_protocol") }
        val process = begin()
        process.await("a version that is too new") { firstSync == FirstSyncStep.NEWER }
        assertEquals(PlannerGate.PREPARING, process.ui { gate })
    }

    @Test
    fun loggingOutOfAFailedStartFreesTheDeviceForAnyAccount() = device {
        storeSession(OTHER_ACCOUNT)
        auth.account = AuthResult.Ok(Account(OTHER_ACCOUNT, EMAIL))
        server.onSnapshot = { SyncReply.NoAnswer }
        val process = begin()
        process.await("the failure") { firstSync == FirstSyncStep.OFFLINE }
        process.ui { signOut() }
        process.await(PlannerGate.SIGN_IN)
        process.await("signed out") { uiState.status == AccountStatus.NotSignedIn && !uiState.isSigningOut }
        assertNull(process.ui { uiState.message }, "there are no tasks to speak of")
        assertEquals("none", state())
        assertTrue("cancel" in process.scheduler.calls)

        server.onSnapshot = { null }
        auth.account = AuthResult.Ok(Account(ACCOUNT, EMAIL))
        process.signIn()
        process.await(PlannerGate.OPEN)
        assertEquals(ACCOUNT, database.syncDao().findBinding()?.accountId)
    }

    @Test
    fun aSessionRefusedDuringTheStartAsksForTheSameAccount() = device {
        storeSession()
        server.onSnapshot = { problem(401, "session_revoked") }
        auth.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        val process = begin()
        process.await(PlannerGate.SIGN_IN)
        process.await("ended") { uiState.status == AccountStatus.Ended(EMAIL) }
        assertEquals("migrating", state())

        server.onSnapshot = { null }
        auth.account = AuthResult.Ok(Account(ACCOUNT, EMAIL))
        process.signIn()
        process.await(PlannerGate.OPEN)
    }

    /** The engine meets it first, and nobody opened Profile. */
    @Test
    fun aSessionTheEngineFindsRefusedEndsInTheAccountToo() = device {
        storeSession()
        val process = begin()
        process.await(PlannerGate.OPEN)
        // The planner opens before the first run ends, and a run from the foreground would only join that one.
        assertEquals(RunOutcome.COMPLETED, process.engine.run(SyncTrigger.MANUAL))
        account.intercept = { problem(401, "account_deleted") }
        auth.account = AuthResult.Problem(AuthProblem.ACCOUNT_DELETED)
        assertEquals(RunOutcome.BLOCKED, process.engine.run(SyncTrigger.FOREGROUND))
        process.await("deleted") { uiState.status == AccountStatus.Deleted(EMAIL) }
        assertEquals(PlannerGate.SIGN_IN, process.ui { gate })
        assertIs<StoredCredential.Ended>(credentials.credential)
    }

    @Test
    fun signingOutOfABoundInstallationKeepsItsAccountAndItsData() = device {
        storeSession()
        val process = begin()
        process.await(PlannerGate.OPEN)
        val tasks = database.tasks()
        process.ui { signOut() }
        process.await("signed out") { uiState.status == AccountStatus.Ended(EMAIL) && !uiState.isSigningOut }
        assertEquals("bound" to tasks, state() to database.tasks())
        assertEquals(PlannerGate.SIGN_IN, process.ui { gate })
        assertNull(process.ui { uiState.message })
    }

    @Test
    fun anInstallationWithDataStaysAsItIsAndOpensForWhoeverSignsIn() = device {
        database.insertAny("goals")
        val before = database.everything()
        val process = begin()
        process.await(PlannerGate.SIGN_IN)
        assertTrue(process.ui { joinsDeviceData }, "the first page says it")
        process.signIn()
        process.await("signed in") { uiState.status == AccountStatus.SignedIn(EMAIL) }
        process.await(PlannerGate.OPEN)
        assertEquals(RunOutcome.NOT_BOUND, process.engine.run(SyncTrigger.MANUAL), "nothing here can bring the data into the account")
        assertTrue(process.ui { holdsData && !isBound && gate == PlannerGate.OPEN })
        val own = setOf("sync_state", "app_preferences")
        assertEquals(before - own, database.everything() - own)
        assertEquals(listOf(listOf<String?>("account.data_owner", ACCOUNT)), database.rawRows("SELECT `key`, value FROM app_preferences"))
        assertEquals(listOf(listOf<String?>("none", null, "0")), database.rawRows("SELECT binding_state, account_id, capture_enabled FROM sync_state"))
        assertEquals(0, server.snapshots.size + account.requests.size)
        assertEquals(emptyList(), process.scheduler.calls.filter { it != "cancel" })
    }

    /** Deleting the last task must not close the planner under the user. */
    @Test
    fun thePlannerStaysOpenWhenItBecomesEmpty() = device {
        database.insertAny("goals")
        database.exec("INSERT INTO app_preferences (`key`, value) VALUES ('account.data_owner', '$ACCOUNT')")
        storeSession()
        val process = begin()
        process.await(PlannerGate.OPEN)
        server.onSnapshot = { SyncReply.NoAnswer }
        database.exec("DELETE FROM goals")
        delay(300.milliseconds)
        assertEquals(PlannerGate.OPEN, process.ui { gate })

        // Nothing is left to bring into the account, so the run begins its download, without a connection.
        assertEquals(RunOutcome.OFFLINE, process.engine.run(SyncTrigger.MANUAL))
        assertEquals("migrating", state())
        delay(300.milliseconds)
        assertEquals(PlannerGate.OPEN, process.ui { gate })
        val next = again(process)
        next.await(PlannerGate.OPEN)
        assertEquals(RunOutcome.OFFLINE, next.engine.run(SyncTrigger.MANUAL))
        delay(300.milliseconds)
        assertEquals(PlannerGate.OPEN, next.ui { gate })

        server.onSnapshot = { null }
        assertEquals(RunOutcome.COMPLETED, next.engine.run(SyncTrigger.MANUAL))
        next.await("bound") { isBound && gate == PlannerGate.OPEN }
        assertTrue(database.tasks() > 0)
    }

    /** The set-up waits for a connection, and the stored sign-in cannot be read for the moment (AC12). */
    @Test
    fun aFailedReadKeepsThePlannerOfAWaitingOwnerOpen() = device {
        database.insertAny("goals")
        database.exec("INSERT INTO app_preferences (`key`, value) VALUES ('account.data_owner', '$ACCOUNT')")
        storeSession()
        isSessionUnreadable = true
        credentials.unreadable = StoredCredential.Unreadable(ACCOUNT, EMAIL)
        val process = begin()
        process.await(PlannerGate.OPEN)
        assertEquals(AccountStatus.Unreadable(EMAIL), process.ui { uiState.status })

        credentials.unreadable = StoredCredential.Unreadable(OTHER_ACCOUNT, EMAIL)
        val other = again(process)
        other.await("unreadable") { uiState.status is AccountStatus.Unreadable }
        delay(300.milliseconds)
        assertEquals(PlannerGate.LOADING, other.ui { gate })

        isSessionUnreadable = false
        credentials.unreadable = null
        other.ui { retryReading() }
        other.await(PlannerGate.OPEN)
        assertEquals(AccountStatus.SignedIn(EMAIL), other.ui { uiState.status })
    }

    /** Otherwise the account of the other installation would refuse every sign-in here. */
    @Test
    fun aRestoredDatabaseLetsAnyAccountSignInButNotSeeItsTasks() = device {
        database.insertAny("goals")
        database.exec("UPDATE sync_state SET binding_state = 'bound', account_id = '$OTHER_ACCOUNT', installation_id = 'another', capture_enabled = 1")
        val process = begin()
        process.await("known") { uiState.status == AccountStatus.NotSignedIn }
        process.await(PlannerGate.SIGN_IN)
        assertTrue(!process.ui { joinsDeviceData }, "they have an owner")
        process.signIn()
        process.await("signed in") { uiState.status == AccountStatus.SignedIn(EMAIL) }
        process.await(PlannerGate.FOREIGN)
        assertEquals("none", state())
    }
}
