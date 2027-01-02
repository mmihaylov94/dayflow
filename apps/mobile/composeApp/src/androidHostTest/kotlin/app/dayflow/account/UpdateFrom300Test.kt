package app.dayflow.account

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.RoomAccountBinding
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.RoomAccountSync
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.bootstrap.SnapshotServer
import app.dayflow.sync.bootstrap.insertAny
import app.dayflow.sync.engine.RecordingScheduler
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.syncParts
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.TestClock
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val OWNER = "cccbf39a-ac3b-4db8-a87e-2bcf80a494f2"
private const val INSTALLED = "31cdcd83-af57-4029-b4ac-1dad0982bbda"
private const val MAIL = "sam@example.invalid"

/** The first start after the update of an installation that version 3.0.0 has bound. Its files are written literally. */
@RunWith(RobolectricTestRunner::class)
class UpdateFrom300Test {
    private val databases = TestDatabases()
    private val root = Files.createTempDirectory("update").toFile()
    private val directory = File(root, "account").also { it.mkdirs() }
    private val cipher = MemoryCipher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val api = FakeAuthApi().apply { beforeAnswer = { awaitCancellation() } }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        databases.closeAndDeleteAll()
        root.deleteRecursively()
    }

    private fun session() {
        File(directory, "session.bin").writeBytes(
            cipher.encrypt(
                """{"token":"${"T".repeat(43)}","accountId":"$OWNER","email":"$MAIL"}""".encodeToByteArray(), INSTALLED.encodeToByteArray(),
            ),
        )
    }

    /** Starts the app's account parts on a server that never answers anything, and returns what was shown until [until]. */
    private fun start(until: PlannerGate): Pair<AccountController, List<PlannerGate>> = runBlocking {
        File(directory, "installation-id").writeText(INSTALLED)
        val database = databases.open(databases.newName())
        database.insertAny("goals")
        database.exec("UPDATE sync_state SET binding_state = 'bound', account_id = '$OWNER', email = '$MAIL', installation_id = '$INSTALLED', capture_enabled = 1")
        val epoch = DataEpochCounter()
        val clock = TestClock(Instant.parse("2027-01-04T09:00:00Z"))
        val store = AndroidCredentialStore(directory, cipher)
        val coordinator = RoomBindingCoordinator(database, epoch, store::installationId)
        val session: suspend () -> SyncSession? = {
            (store.load() as? StoredCredential.Active)?.session?.let { SyncSession(it.token, it.accountId, store.installationId()) }
        }
        val scheduler = RecordingScheduler()
        val server = PlannerServer().apply { intercept = { awaitCancellation() } }
        val engine = RoomSyncEngine(
            database, epoch, syncParts(database, epoch, clock, SnapshotServer(server).apply { onSnapshot = { awaitCancellation() } }), { session() },
            { coordinator.ensure(it, null) }, SyncSurroundings(scope, scheduler, 1, {}), clock, { 0.0 },
        )
        val sync = RoomAccountSync(database, coordinator, { session()?.let { SetupAccount(it, null) } }, engine, scheduler)
        scope.launch { engine.run(SyncTrigger.START) }
        val accounts = withContext(main) {
            AccountController(api, store, RoomAccountBinding(database, epoch), FakeGoogle(), CoroutineScope(scope.coroutineContext + main), clock, sync)
        }
        val seen = mutableListOf<PlannerGate>()
        withTimeout(20.seconds) {
            while (seen.lastOrNull() != until) {
                withContext(main) { accounts.gate }.let { if (seen.lastOrNull() != it) seen += it }
                delay(1.milliseconds)
            }
        }
        accounts to seen
    }

    /** The owner's own device: no sign-in, no question and no request before the planner, and no answer needed for it. */
    @Test
    fun aBoundAndSignedInInstallationOpensItsPlannerAtOnce() {
        session()
        File(directory, "account.json").writeText("""{"accountId":"$OWNER","email":"$MAIL"}""")
        val before = files()
        val (accounts, seen) = start(PlannerGate.OPEN)
        assertTrue(seen - PlannerGate.LOADING == listOf(PlannerGate.OPEN), "$seen")
        assertEquals(AccountStatus.SignedIn(MAIL), accounts.uiState.status)
        assertNull(accounts.uiState.form)
        assertNull(accounts.uiState.logout)
        assertNull(accounts.uiState.message)
        assertEquals(emptyList(), api.calls)
        assertEquals(before, files(), "the files are read as they are")
    }

    /** Version 3.0.0 showed such a planner. Now it asks for the same account, and everything is still there. */
    @Test
    fun aSessionThatHadEndedBeforeTheUpdateAsksForItsAccount() {
        for (deleted in listOf(false, true)) {
            File(directory, "account.json").writeText("""{"accountId":"$OWNER","email":"$MAIL"${if (deleted) ",\"deleted\":true" else ""}}""")
            val (accounts, seen) = start(PlannerGate.SIGN_IN)
            assertTrue(PlannerGate.OPEN !in seen, "$seen")
            assertEquals(if (deleted) AccountStatus.Deleted(MAIL) else AccountStatus.Ended(MAIL), accounts.uiState.status)
            assertEquals(true to OWNER, accounts.holdsData to accounts.accountId)
        }
    }

    private fun files() = directory.listFiles().orEmpty().associate { it.name to it.readBytes().toList() } - "installation-id"
}
