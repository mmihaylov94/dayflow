package app.dayflow.sync.engine

import app.dayflow.account.BindingState
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.TestDatabases
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEngine
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncScheduler
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.BootstrapOutcome
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.bootstrap.Bootstrapper
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.ChangesRequest
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.push.PushScene
import app.dayflow.sync.push.ReleaseReason
import app.dayflow.sync.push.decode
import app.dayflow.sync.syncParts
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.PushRequest
import app.dayflow.sync.wire.PushResponse
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal const val TOKEN = "synthetic-token"

/** The rules' server behind [SyncApi]. As the real one, it answers a repeated batch with the answer it stored. */
internal class FakeApi(private val scene: PushScene) : SyncApi {
    /** Every push that was sent, answered or not. */
    val pushes = CopyOnWriteArrayList<PushRequest>()
    val pulls = CopyOnWriteArrayList<ChangesRequest>()
    val tokens = CopyOnWriteArrayList<String>()
    private val stored = HashMap<String, PushResponse>()

    /** Runs before a push reaches the server; what it returns is the answer. */
    var onPush: suspend (PushRequest) -> SyncReply<PushResponse>? = { null }

    /** Runs after the server committed; what it returns replaces its answer. */
    var onPushed: suspend (PushResponse) -> SyncReply<PushResponse>? = { null }
    var onPull: suspend (ChangesRequest) -> SyncReply<ChangesPage>? = { null }

    val requests: Int get() = pushes.size + pulls.size

    fun commit(request: PushRequest): PushResponse =
        stored.getOrPut(request.batchId) { decode(scene.server.push(Json.parseToJsonElement(request.body).jsonObject)) }

    override suspend fun push(token: String, request: PushRequest): SyncReply<PushResponse> {
        pushes += request
        tokens += token
        onPush(request)?.let { return it }
        val response = commit(request)
        return onPushed(response) ?: SyncReply.Ok(response)
    }

    override suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int): SyncReply<ChangesPage> {
        val request = ChangesRequest(generation, cursor, upTo, limit)
        pulls += request
        tokens += token
        return onPull(request) ?: scene.account.answer(request)
    }

    override suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int): SyncReply<SnapshotPage> =
        error("The bootstrap is a double here")
}

internal val PushRequest.changeCount: Int get() = Json.parseToJsonElement(body).jsonObject.getValue("changes").jsonArray.size

/** Records what the engine asks the platform for, in order. */
internal class RecordingScheduler : SyncScheduler {
    val calls = CopyOnWriteArrayList<String>()
    val retries = CopyOnWriteArrayList<Instant>()

    @Volatile
    override var hasNetwork = true

    override fun start() {
        calls += "start"
    }

    override fun afterEdit() {
        calls += "edit"
    }

    override fun retryAt(at: Instant) {
        calls += "retry"
        retries += at
    }

    override fun syncNow() {
        calls += "now"
    }

    override suspend fun cancelAll() {
        calls += "cancel"
    }
}

/** The binding as it is stored; `BindingCoordinatorTest` covers what creates one. */
private suspend fun storedBindingStep(database: DayflowDatabase, session: SyncSession?): BindingStep = when {
    session == null -> BindingStep.NOT_SIGNED_IN
    else -> when (database.syncDao().findBinding()?.bindingState) {
        BindingState.BOUND.id -> BindingStep.READY
        BindingState.MIGRATING.id -> BindingStep.BOOTSTRAP
        else -> BindingStep.QUESTION
    }
}

/** One engine of a process on a bound device, with the server's rules, a clock that stands still and no jitter. */
internal class EngineScene private constructor(val scene: PushScene) {
    val api = FakeApi(scene)
    val scheduler = RecordingScheduler()
    val planner get() = scene.planner
    val database get() = scene.device.database
    val clock get() = planner.clock

    var session: SyncSession? = SyncSession(TOKEN, ACCOUNT, "device-a")
    val bootstraps = CopyOnWriteArrayList<BootstrapReason>()

    /** The double of the bootstrap. The default one changes no rows; it releases the batch and clears the request, as the real one must. */
    var onBootstrap: suspend (BootstrapReason) -> BootstrapOutcome = {
        if (it == BootstrapReason.RESET) parts.batches.release(ReleaseReason.RESET)
        parts.runtime.update { runtime -> runtime.copy(resync = false) }
        BootstrapOutcome.Done(ApplyReport(remindersChanged = false, newEntries = 0, resyncRequested = false))
    }
    var onReminders: suspend () -> Unit = {}
    val failures = CopyOnWriteArrayList<String>()

    private val bootstrapper = object : Bootstrapper {
        override suspend fun run(session: SyncSession, reason: BootstrapReason): BootstrapOutcome {
            bootstraps += reason
            return onBootstrap(reason)
        }
    }
    val epoch get() = scene.epoch
    var parts = syncParts(database, epoch, clock, api, bootstrapper)
        private set
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var engine: SyncEngine = newEngine(appVersion = 1)
        private set

    private fun newEngine(appVersion: Long): SyncEngine = RoomSyncEngine(
        database = database,
        epoch = epoch,
        parts = parts,
        sessions = { session },
        bind = { storedBindingStep(database, it) },
        app = SyncSurroundings(scope, scheduler, appVersion, { onReminders() }, { failures += it }),
        clock = clock,
        random = { 0.0 },
    )

    /** Ends the process: only what is stored is left. */
    fun restart(appVersion: Long = 1) {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        parts = syncParts(database, epoch, clock, api, bootstrapper)
        engine = newEngine(appVersion)
    }

    /** Real time only bounds a hang. */
    suspend fun run(trigger: SyncTrigger = SyncTrigger.EDIT): RunOutcome =
        withContext(Dispatchers.Default) { withTimeout(30.seconds) { engine.run(trigger) } }

    suspend fun runtime(): SyncRuntime = parts.runtime.read()

    /** Seconds from now until the engine tries again by itself. */
    suspend fun waitSeconds(): Long = (runtime().notBefore - clock.now().toEpochMilliseconds()) / 1000

    fun advance(duration: Duration) = clock.advanceBy(duration)

    suspend fun awaitOverview(matching: (SyncOverview) -> Boolean): SyncOverview =
        withContext(Dispatchers.Default) { withTimeout(10.seconds) { engine.overview.first(matching) } }

    suspend fun awaitStatus(status: SyncStatus) = awaitOverview { it.status == status }

    suspend fun pendingRows(): Int = database.rawRows("SELECT DISTINCT entity, entity_id FROM sync_outbox").size

    /** Makes [trigger] and expects that nothing is sent. */
    suspend fun assertSilent(expected: RunOutcome, vararg triggers: SyncTrigger) = triggers.forEach { trigger ->
        val before = api.requests
        assertEquals(expected, run(trigger), "$trigger")
        assertEquals(before, api.requests, "$trigger sends nothing")
    }

    fun close() = scope.cancel()

    companion object {
        suspend fun open(databases: TestDatabases) = EngineScene(PushScene.open(databases))
    }
}

/** Runs [block] on a bound device and checks at the end that the outbox still fits together. */
internal fun TestDatabases.engine(block: suspend EngineScene.() -> Unit) = runBlocking {
    val scene = EngineScene.open(this@engine)
    try {
        scene.block()
        scene.database.assertCaptureConsistent()
    } finally {
        scene.close()
    }
}

internal fun problem(status: Int, code: String?, retryAfter: Long? = null, reason: String? = null, maxChanges: Int? = null, processed: Int? = null) =
    SyncReply.Problem(status, code, retryAfter, accountId = null, maxChanges = maxChanges, processedChanges = processed, reason = reason)

internal suspend fun EngineScene.unbind() = database.exec("UPDATE sync_state SET binding_state = 'none', account_id = NULL WHERE id = 1")
