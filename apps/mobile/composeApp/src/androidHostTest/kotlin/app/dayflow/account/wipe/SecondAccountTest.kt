package app.dayflow.account.wipe

import app.dayflow.account.Account
import app.dayflow.account.AccountController
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.AccountSync
import app.dayflow.account.AuthResult
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutStep
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WipeStep
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.RoomAccountBinding
import app.dayflow.data.TestDatabases
import app.dayflow.data.count
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.reminder.reconcileSafely
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncParts
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.RoomAccountSync
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.bootstrap.SnapshotServer
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.syncParts
import app.dayflow.sync.wire.PushRequest
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.task.CategoryId
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.today
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val SECOND_EMAIL = "alex@example.invalid"
private const val SECOND_TOKEN = "token-b"

/** The second account's server. Nobody answers the first account, whose changes therefore still wait. [tokens] asked for anything. */
internal class Server(private val second: SnapshotServer) : SyncApi {
    val tokens: MutableList<String> = Collections.synchronizedList(ArrayList())

    private suspend fun <T> answer(token: String, block: suspend SyncApi.() -> SyncReply<T>): SyncReply<T> {
        tokens += token
        return if (token == SECOND_TOKEN) second.block() else SyncReply.NoAnswer
    }

    override suspend fun push(token: String, request: PushRequest) = answer(token) { push(token, request) }

    override suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int) =
        answer(token) { changes(token, generation, cursor, upTo, limit) }

    override suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int) =
        answer(token) { snapshot(token, generation, after, limit) }
}

/**
 * The accounts, the engine and the wipe of one process, as dev wires them, over [device]. [adapt] can hold a part of a run back, and
 * [beforeShutDown] runs in a removal between the mark and the end of the synchronization.
 */
internal class App(
    private val device: WipeScene,
    server: SyncApi,
    reached: suspend (WipeStep) -> Unit = {},
    adapt: (SyncParts) -> SyncParts = { it },
    beforeShutDown: suspend () -> Unit = {},
) {
    private val process = device.process
    private val credentials = process.credentials
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Dispatchers.Default.limitedParallelism(1)
    val auth = FakeAuthApi().apply {
        signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT, SECOND_TOKEN)))
        account = AuthResult.Ok(Account(OTHER_ACCOUNT, FIRST_EMAIL))
    }
    private val coordinator = RoomBindingCoordinator(process.database, process.epoch, credentials::installationId)

    private suspend fun session() = (credentials.load() as? StoredCredential.Active)?.session?.let {
        SyncSession(it.token, it.accountId, credentials.installationId())
    }

    val engine = RoomSyncEngine(
        database = process.database,
        epoch = process.epoch,
        parts = adapt(syncParts(process.database, process.epoch, device.clock, server)),
        sessions = { session() },
        bind = { coordinator.ensure(it, null) },
        app = SyncSurroundings(scope, process.scheduler, 1, { process.reminders.reconcileSafely(ReconcileReason.DataChanged) }),
        clock = device.clock,
        random = { 0.0 },
    )
    private val sync = RoomAccountSync(process.database, coordinator, { session()?.let { SetupAccount(it, null) } }, engine, process.scheduler).let {
        object : AccountSync by it {
            override suspend fun remove(block: suspend () -> Boolean): Boolean {
                beforeShutDown()
                return it.remove(block)
            }
        }
    }
    private val accounts: AccountController by lazy {
        AccountController(
            auth, credentials, RoomAccountBinding(process.database, process.epoch), FakeGoogle(), CoroutineScope(scope.coroutineContext + main),
            device.clock, sync, process.wipe(reached),
        )
    }

    /** Signs in to the account of a [SnapshotServer], from the welcome page to the planner. */
    suspend fun signInAsTheSecond() {
        await("the sign-in") { gate == PlannerGate.SIGN_IN && uiState.status == AccountStatus.NotSignedIn }
        auth.account = AuthResult.Ok(Account(ACCOUNT, SECOND_EMAIL))
        ui {
            open()
            goTo(AccountPage.SIGN_IN)
            setEmail(SECOND_EMAIL)
            setPassword("twelve letters")
            submit()
        }
        await("the planner") { gate == PlannerGate.OPEN }
    }

    suspend fun <T> ui(block: AccountController.() -> T): T = withContext(main) { accounts.block() }

    /** Real time only bounds a hang. */
    suspend fun await(what: String, condition: AccountController.() -> Boolean) = try {
        withTimeout(20.seconds) { while (!ui(condition)) delay(5.milliseconds) }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("$what: ${ui { "$gate $firstSync $uiState" }}", e)
    }

    /** For another object that lives on the main thread as long as the process. */
    fun uiScope() = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + main)

    /** Lets everything that is due on the main thread run. */
    suspend fun settle() = repeat(3) { ui { } }

    fun end() = scope.cancel()
}

/** From the logout of one account to the planner of the next, with the production engine and binding (AC-AU12, AC-AU13). */
@RunWith(RobolectricTestRunner::class)
class SecondAccountTest {
    private val databases = TestDatabases()
    private val apps = ArrayList<App>()

    @AfterTest
    fun tearDown() {
        apps.forEach { it.end() }
        databases.closeAndDeleteAll()
    }

    private val planner = PlannerServer()
    private val server = Server(SnapshotServer(planner))

    private fun WipeScene.open(reached: suspend (WipeStep) -> Unit = {}) = App(this, server, reached).also { apps += it }

    private suspend fun App.signInAsTheSecond(device: WipeScene) {
        signInAsTheSecond()
        assertOnlyTheSecond(device)
    }

    private suspend fun assertOnlyTheSecond(device: WipeScene) {
        val database = device.process.database
        assertEquals(listOf(listOf<String?>("bound", ACCOUNT)), database.rawRows("SELECT binding_state, account_id FROM sync_state"))
        for (table in database.tables() - KEPT_TABLES.keys) {
            assertTrue(database.rawRows("SELECT * FROM $table").none { row -> row.any { SENTINEL in it.orEmpty() } }, table)
        }
        val ids = planner.rows.keys.filter { it.entity.table == "tasks" }.map { it.id }.toSet()
        assertEquals(ids, database.rawRows("SELECT id FROM tasks").map { it.single() }.toSet(), "exactly the second account's")
    }

    @Test
    fun aLogoutAndASignInToAnotherAccount() = runBlocking {
        val device = WipeScene(databases).also { it.fill() }
        val before = planner.rows.toMap()
        val shown = DataEpoch(device.process.epoch.value.value)
        val app = device.open()
        app.await("signed in") { uiState.status is AccountStatus.SignedIn && gate == PlannerGate.OPEN }
        app.ui { logOut() }
        app.ui { skipLogoutSync() }
        app.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
        assertTrue(app.ui { uiState.logout?.waiting }?.pending == 1, "a change of the first account still waits")
        app.ui { confirmLogout() }
        app.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
        assertTrue("sign-out token-of-$SENTINEL" in app.auth.calls)
        assertIs<StoredCredential.None>(device.process.credentials.load())
        app.signInAsTheSecond(device)
        assertEquals(before, planner.rows.toMap(), "nothing of the first account was sent to the second")
        val tasks = device.process.database.count("tasks")
        assertFailsWith<DataSupersededException>("a write that a screen of the first account began") {
            withContext(shown) {
                device.process.tasks.createTask(TaskDraft("Late", CategoryId("work_tasks"), notes = null, weekStart = null), device.clock.today(), TaskId("late"))
            }
        }
        assertEquals(tasks, device.process.database.count("tasks"))
    }

    /** Row 10: the second account is signed in over the tasks of the first. Only these go, and the session stays (AC13). */
    @Test
    fun theTasksOfAnotherAccountAreRemovedAndTheSessionStays() = runBlocking {
        val device = WipeScene(databases).also { it.fill() }
        with(device.process.credentials) {
            clear()
            save(StoredSession(SECOND_TOKEN, ACCOUNT, SECOND_EMAIL))
        }
        val onTheServer = planner.rows.toMap()
        val before = device.process.database.everything()
        val app = device.open()
        app.auth.account = AuthResult.Ok(Account(ACCOUNT, SECOND_EMAIL))
        app.await("another account's tasks") { gate == PlannerGate.FOREIGN }
        assertEquals(false to SECOND_EMAIL, app.ui { holdsData to (uiState.status as AccountStatus.SignedIn).email })
        assertEquals(RunOutcome.BLOCKED, app.engine.run(SyncTrigger.MANUAL))
        assertEquals(before["tasks"], device.process.database.everything()["tasks"])
        assertEquals(emptyList(), server.tokens, "nothing is asked and nothing sent for either")

        app.ui { removeForeignData() }
        app.await("its own planner") { gate == PlannerGate.OPEN }
        assertOnlyTheSecond(device)
        assertEquals(onTheServer, planner.rows.toMap(), "nothing of the first account was sent")
        assertEquals(setOf(SECOND_TOKEN), server.tokens.toSet())
        assertEquals(SECOND_TOKEN, assertIs<StoredCredential.Active>(device.process.credentials.load()).session.token)
        assertEquals(emptyList(), app.auth.calls, "the session was never in question")
        assertEquals(emptyList(), device.alarms().map { it.dataString.orEmpty() }.filter { it.endsWith("/shown") || it.endsWith("/t2") })
        assertEquals(0, device.notificationManager.activeNotifications.size)
        assertFalse(java.io.File(device.context.noBackupFilesDir, "restore").walk().any { it.isFile }, "private copies go too")
    }

    /** The process died between the mark and the last look at what waits, and the user had changed something since the question. */
    @Test
    fun aStartWithAConfirmationForOtherChangesAsksAgain() = runBlocking {
        for (hasChanged in listOf(true, false)) {
            val device = WipeScene(databases).also { it.fill() }
            val first = device.open()
            first.await("signed in") { uiState.status is AccountStatus.SignedIn }
            first.ui { logOut() }
            first.ui { skipLogoutSync() }
            first.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
            device.process.wipe().begin(first.ui { uiState.logout!!.waiting })
            if (hasChanged) {
                // As many changes wait as before, but one of them is new.
                device.process.database.exec("DELETE FROM sync_outbox")
                device.process.database.exec(
                    "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin) VALUES (8, 'task', 'later', 'create', 'user')",
                )
            }
            first.end()
            device.restart()

            val data = device.process.database.rawRows("SELECT id FROM tasks")
            val app = device.open()
            if (hasChanged) {
                app.await("the question again") { uiState.logout?.problem == LogoutProblem.UNFINISHED }
                assertEquals(PlannerGate.OPEN, app.ui { gate })
                assertEquals(1, app.ui { uiState.logout?.waiting?.pending })
                assertEquals(data, device.process.database.rawRows("SELECT id FROM tasks"))
                assertIs<StoredCredential.Active>(device.process.credentials.load())
                assertNull(device.process.wipe().pending())
            } else {
                app.await("finished") { uiState.form?.info == AccountInfo.LOGGED_OUT }
                assertIs<StoredCredential.None>(device.process.credentials.load())
            }
            app.end()
            device.process.wipe().wipe()
        }
    }

    /** The app starts as after any crash: the engine runs at once, in parallel to the accounts. */
    @Test
    fun aStartWithAMarkRemovesBeforeAnythingIsReadOrSent() = runBlocking {
        for (step in WipeStep.entries) {
            val device = WipeScene(databases).also { it.fill() }
            val hasDied = AtomicBoolean()
            val dying = device.open { if (it == step) { hasDied.set(true); awaitCancellation() } }
            dying.await("signed in") { uiState.status is AccountStatus.SignedIn }
            dying.ui { logOut() }
            dying.ui { skipLogoutSync() }
            dying.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
            dying.ui { confirmLogout() }
            dying.await("$step") { hasDied.get() }
            dying.end()
            device.restart()

            server.tokens.clear()
            val app = device.open()
            assertEquals(RunOutcome.NOT_BOUND, app.engine.run(SyncTrigger.START), "$step")
            assertEquals(emptyList(), server.tokens, "$step")
            app.await("$step: finished") { uiState.form?.info == AccountInfo.LOGGED_OUT }
            assertEquals(emptyList(), app.auth.calls, "$step: without the network")
            app.signInAsTheSecond(device)
            assertEquals(setOf(SECOND_TOKEN), server.tokens.toSet(), "$step")
            app.end()
            // The next round begins on a device without an account.
            device.process.wipe().wipe()
        }
    }
}
