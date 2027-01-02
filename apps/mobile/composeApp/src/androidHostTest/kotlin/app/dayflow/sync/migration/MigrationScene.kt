package app.dayflow.sync.migration

import app.dayflow.account.Account
import app.dayflow.account.AccountController
import app.dayflow.account.AccountWipe
import app.dayflow.account.AuthResult
import app.dayflow.account.PendingWipe
import app.dayflow.account.PlannerWipe
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WRITES_LIMIT
import app.dayflow.account.WaitingChanges
import app.dayflow.backup.AndroidPrivateDirectory
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupCodec
import app.dayflow.backup.BackupDecodeResult
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileIo
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.FileSeal
import app.dayflow.backup.InMemoryBackupFileIo
import app.dayflow.backup.PrivateDirectory
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.backup.UnsavedWork
import app.dayflow.backup.seedPopulated
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomAccountBinding
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.data.readPlanner
import app.dayflow.data.synced
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.RoomSyncRuntimeStore
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.WireValues
import app.dayflow.sync.bootstrap.RoomAccountSync
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.bootstrap.SnapshotServer
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.engine.RecordingScheduler
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.restore.LocalPhase
import app.dayflow.sync.restore.ReplaceJournal
import app.dayflow.sync.restore.RestorePayload
import app.dayflow.sync.restore.RestoreRunner
import app.dayflow.sync.restore.RoomAccountRestores
import app.dayflow.sync.syncParts
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal const val EMAIL = "sam@example.invalid"

/** One installation with data of its own. Its files outlive a [MigrationProcess]; everything in one is the production code. */
internal class MigrationScene(private val databases: TestDatabases) {
    private val name = databases.newName()
    var database: DayflowDatabase = databases.open(name)
        private set
    val root = File(databases.context.cacheDir, "sync-${Uuid.random()}")

    /** The private copies of a restore. */
    val copies = File(databases.context.cacheDir, "restore-${Uuid.random()}")
    val clock = TestClock(Instant.parse("2026-12-28T09:00:00Z"))
    val credentials = FakeCredentialStore(StoredCredential.Active(StoredSession("token", ACCOUNT, EMAIL)))
    val auth = FakeAuthApi().apply { account = AuthResult.Ok(Account(ACCOUNT, EMAIL)) }

    /** An account that has never held anything, until a test fills it. */
    val account = PlannerServer(emptyMap())
    val server = SnapshotServer(account)
    val uploads = MigrationServer(account, clock)
    val documents = InMemoryBackupFileIo()
    val marks = listOf(DeliveredMark("a-planned", "2026-12-09T14:00"))
    lateinit var process: MigrationProcess
        private set

    /** Where exports go. */
    var exports: BackupFileIo = documents
    val target = object : BackupFileIo {
        override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) = exports.write(handle, bytes)
        override suspend fun read(handle: BackupFileHandle, maxBytes: Long) = exports.read(handle, maxBytes)
    }

    /** The installed build. Another one is an app update from the next [restart] on. */
    var appVersion = 1L

    /** Runs before a file of the migration is written; it can throw, as a full storage does. */
    var onWrite: suspend (path: String) -> Unit = {}

    /** The logout marker is set: no session is given out. */
    @Volatile
    var isLoggingOut = false

    fun start() = MigrationProcess(this).also { process = it }

    /** Ends the process with everything it held. */
    suspend fun restart() {
        failures += process.failures
        process.end()
        databases.close(database)
        database = databases.open(name)
        start()
    }

    /**
     * The planner of a used v2 installation, with the task of an old one that has no Monday. An old one can also have a list item
     * that links to nothing. No account can hold that link, so with it the two sides never have the same rows as before; it has
     * tests of its own ([linkToNothing]).
     */
    suspend fun seed() {
        seedPopulated(database, clock)
        database.exec("DELETE FROM lists WHERE id = 'a-shopping'")
        database.exec("DELETE FROM list_items WHERE id = 'a-dangling'")
    }

    /** Adds a list item whose task is long gone, before anything of this device has been captured. */
    suspend fun linkToNothing(): RowKey {
        database.exec(
            "INSERT INTO list_items (id, list_id, title, sort_key, checked_at, linked_task_id, created_at, updated_at) " +
                "SELECT 'a-dangling', list_id, 'Gone task', 'k', NULL, 'a-gone', 1000, 2000 FROM list_items LIMIT 1",
        )
        return RowKey(SyncEntity.LIST_ITEM, "a-dangling")
    }

    /** Unexpected failures of runs in every process so far, which the test clears when it means them. */
    val failures = ArrayList<String>()

    /** What the reminders do around the replacement of a restore. */
    var replacing: suspend (restoreId: Long, marks: List<DeliveredMark>, commit: suspend () -> Unit) -> ReminderSync = { _, _, commit ->
        commit()
        ReminderSync.Done
    }

    /** Runs before a chosen document is read into the private copy. */
    var onCopy: suspend (BackupFileHandle) -> Unit = {}

    /** How long the replacement of this device's data waits for what is not stored yet: the app's limit, unless a test means it to run out. */
    @Volatile
    var writesLimit = WRITES_LIMIT

    /** Runs before the seal of a file of the migration is read, which it is once more just before the data is replaced. */
    var onSeal: suspend (path: String) -> Unit = {}

    /** The free storage that the private copies see. */
    var freeBytes: Long? = null

    suspend fun rows(): Map<RowKey, WireValues> = database.backupDao().readPlanner().synced()
        .flatMap { (entity, rows) -> rows.map { (id, row) -> RowKey(entity, id) to wireOf(entity, row.values) } }.toMap()

    /** The account as another device left it. */
    fun fill(rows: Map<RowKey, WireValues>, vararg deleted: RowKey) {
        account.rows.clear()
        account.lastRevision = 0
        account.commit(*rows.filterKeys { it !in deleted }.map { (key, values) -> ServerRow.Live(key, 0, values) }.toTypedArray(), *deleted.map(::tombstone).toTypedArray())
    }

    fun live(): Map<RowKey, WireValues> = account.rows.values.filterIsInstance<ServerRow.Live>().associate { it.key to it.values }

    /** Nothing waits, and the planner is exactly what the account holds. */
    suspend fun assertConverged() {
        assertEquals("bound", binding().first())
        assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_outbox"))
        val (here, there) = rows() to live()
        assertEquals(emptySet(), (here.keys + there.keys).filterTo(HashSet()) { here[it] != there[it] })
        val revisions = database.rawRows("SELECT entity, id, known_revision FROM sync_row_state").associate { (it[0] to it[1]) to it[2]?.toLong() }
        account.rows.values.filterIsInstance<ServerRow.Live>().forEach { assertEquals(it.revision, revisions[it.key.entity.wire to it.key.id], "${it.key}") }
    }

    suspend fun binding(): List<String?> =
        database.rawRows("SELECT binding_state, account_id, capture_enabled, upload_mode, upload_id FROM sync_state").single()

    suspend fun runtime() = SyncRuntime.of(database.rawRows("SELECT value FROM app_preferences WHERE `key` = 'sync_runtime'").singleOrNull()?.single())

    /** An answer named another account: nothing is asked any more, whatever triggers it and also after a restart. */
    suspend fun assertBlockedByAnotherAccount() {
        assertEquals(RunOutcome.BLOCKED, process.run())
        assertEquals(SyncBlock.ACCOUNT, SyncBlock.of(runtime().blocked))
        restart()
        clock.advanceBy(48.hours)
        uploads.calls.clear()
        assertEquals(RunOutcome.BLOCKED, process.run())
        assertEquals(emptyList(), uploads.calls.toList())
    }

    /** Nothing of the migration is left but the planner. */
    suspend fun assertReleased() {
        assertEquals(listOf<String?>("none", null, "0", null, null), binding())
        assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_outbox"))
        assertEquals(emptyList(), database.rawRows("SELECT 1 FROM app_preferences WHERE `key` = 'sync_migration'"))
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    /** One notice of every kind, from earlier. */
    suspend fun noteAll() = PlannerWriter(database, process.epoch).write(WriteOrigin.REMOTE) { SyncNotice.Kind.entries.forEach { process.notices.add(it) } }

    suspend fun notices(): List<SyncNotice.Kind> = process.notices.open.first().map { it.kind }

    suspend fun entries() = RoomConflictStore(database).observe().first()

    fun file(name: String): File = checkNotNull(root.walk().singleOrNull { it.isFile && it.name.startsWith(name) }) { "No single $name file" }

    fun backupIn(target: String) = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(documents.files.getValue(target), Sha256BackupDigest)).snapshot

    /** The database part of the removal, with the same mark and the same check of what was agreed to. */
    fun removal(): AccountWipe = object : AccountWipe {
        private val planner = PlannerWipe(database, process.epoch, clock)
        override suspend fun pending(): PendingWipe? = null
        override suspend fun begin(agreed: WaitingChanges) {
            isLoggingOut = true
        }
        override suspend fun cancel() {
            isLoggingOut = false
        }
        override suspend fun clear(agreed: WaitingChanges) = planner.clear(agreed)
        override suspend fun clearForeign() = planner.clear().also { copies.deleteRecursively() }
        override suspend fun wipe() {
            planner.clear()
            copies.deleteRecursively()
            root.deleteRecursively()
            credentials.credential = StoredCredential.None
            isLoggingOut = false
        }
    }

    fun close() {
        root.deleteRecursively()
        copies.deleteRecursively()
    }
}

internal class MigrationProcess(private val device: MigrationScene) {
    private val job: Job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val database = device.database
    val epoch = DataEpochCounter()
    val scheduler = RecordingScheduler()
    var reconciled = 0
        private set

    /** Where a screen of this process lives, as its ViewModel's own scope does. */
    fun screenScope() = CoroutineScope(SupervisorJob(job) + main)

    /** On what stands in for the main thread. */
    suspend fun <T> onMain(block: () -> T): T = withContext(main) { block() }

    private val platform = object : BackupPlatform {
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks() = device.marks
        override suspend fun replaceData(restoreId: Long, restoredDelivered: List<DeliveredMark>, commit: suspend () -> Unit): ReminderSync =
            device.replacing(restoreId, restoredDelivered, commit)
        override suspend fun remindersExpected() = false
        override fun log(message: String, error: Throwable?) = println("$message: ${error?.stackTraceToString()}")
    }

    private suspend fun session(): SyncSession? =
        device.credentials.session?.takeUnless { device.isLoggingOut }?.let { SyncSession(it.token, it.accountId, device.credentials.installationId()) }

    val coordinator = RoomBindingCoordinator(database, epoch, device.credentials::installationId)
    val store = MigrationStore(database, epoch)
    val setups = SetupStore(database, epoch)
    val notices = RoomSyncNotices(database, epoch)
    val directory = AndroidPrivateDirectory(device.root) { null }.let { files ->
        object : PrivateDirectory by files {
            override suspend fun seal(path: String): FileSeal? {
                device.onSeal(path)
                return files.seal(path)
            }
            override suspend fun write(path: String, bytes: ByteArray): FileSeal {
                device.onWrite(path)
                return files.write(path, bytes)
            }
        }
    }
    private val files = MigrationFiles(database, directory, Sha256BackupDigest, device.clock, platform.appVersion)
    private val conflicts = RoomConflictStore(database)
    val bootstrapper = RoomBootstrapper(
        database, epoch, device.server, RoomServerRowWriter(database, conflicts, device.clock), conflicts, RoomSyncRuntimeStore(database, epoch),
        device.clock, pageRows = 5,
    )
    val restores = RestoreCoordinator(epoch.value, device.clock)
    private val unsaved = UnsavedWork(epoch, restores) { device.writesLimit }
    private val runner = MigrationRunner(
        database, epoch, store, setups, files, directory, device.uploads,
        bootstrapper,
        MergeEntries(database, conflicts, device.clock), notices, platform::deliveredMarks, coordinator::abandonMigration, unsaved,
        appVersion = device.appVersion, chunkBytes = 2_048,
    )
    val initializer = Initializer(database, coordinator, store, setups, files, device.server, platform, device.appVersion)
    private val copies = AndroidPrivateDirectory(device.copies) { device.documents.files[it.value]?.inputStream() }.let { files ->
        object : PrivateDirectory by files {
            override suspend fun usableBytes() = device.freeBytes ?: files.usableBytes()
            override suspend fun copyIn(source: BackupFileHandle, path: String, maxBytes: Long): FileSeal {
                device.onCopy(source)
                return files.copyIn(source, path, maxBytes)
            }
        }
    }
    private val payloads = RestorePayload(copies, device.documents, Sha256BackupDigest, device.clock, platform.appVersion)
    val journals = ReplaceJournal(database, epoch, notices)
    private val restorer = RestoreRunner(
        epoch, journals, payloads, UploadSession(device.uploads, copies, chunkBytes = 2_048), bootstrapper,
        LocalPhase(database, epoch, journals, payloads, Sha256BackupDigest, bootstrapper, notices, platform, restores, unsaved),
    )
    val failures = ArrayList<String>()
    val engine = RoomSyncEngine(
        database = database,
        epoch = epoch,
        parts = syncParts(database, epoch, device.clock, device.server, unsaved = unsaved),
        sessions = { session() },
        bind = { coordinator.ensure(it, EMAIL) },
        app = SyncSurroundings(scope, scheduler, device.appVersion, { reconciled++ }, { failures += it }),
        clock = device.clock,
        random = { 0.0 },
        migration = runner,
        initialize = { initializer.begin(it, EMAIL) },
        restore = restorer,
    )
    val migrations = RoomMigrations(
        coordinator, store, setups, files, runner, notices, engine, engine,
        account = { session()?.let { SetupAccount(it, EMAIL) } },
        syncApi = device.server, documents = device.target, digest = Sha256BackupDigest, platform = platform,
        // A run that is asked for has begun when the call returns, so [run] joins it.
        scope = CoroutineScope(job + Dispatchers.Unconfined),
    )
    val restore = RoomAccountRestores(
        database, epoch, journals, payloads, restorer, notices, unsaved, engine, engine,
        account = { session()?.let { SetupAccount(it, EMAIL) } },
        syncApi = device.server, migrationApi = device.uploads, digest = Sha256BackupDigest, clock = device.clock,
        scope = CoroutineScope(job + Dispatchers.Unconfined),
    )
    val sync = RoomAccountSync(database, coordinator, { session()?.let { SetupAccount(it, EMAIL) } }, engine, scheduler, migrations, restore)

    /** The removal of the account's data; only its database part. */
    var wipe: AccountWipe? = null
    private val accounts by lazy {
        AccountController(
            device.auth, device.credentials, RoomAccountBinding(database, epoch), FakeGoogle(), CoroutineScope(job + main), device.clock, sync, wipe = wipe,
        )
    }

    suspend fun run(): RunOutcome = withContext(Dispatchers.Default) { withTimeout(60.seconds) { engine.run(SyncTrigger.MANUAL) } }

    /** A change of the planner as a repository makes it. */
    suspend fun edit(vararg sql: String) = PlannerWriter(database, epoch).write { sql.forEach { database.exec(it) } }

    /** What a run begins with, without the run: the files, the owner and the binding, with the migration at its first step. */
    suspend fun prepare(mode: MigrationMode = MigrationMode.INITIAL) = assertEquals(Preparation.STARTED, tryToPrepare(mode))

    suspend fun tryToPrepare(mode: MigrationMode = MigrationMode.INITIAL): Preparation =
        engine.exclusively { initializer.prepare(checkNotNull(session()), EMAIL, mode, device.marks) }

    /** What version 3.0.0 stored when its user cancelled while a commit had no answer. The next run asks the server. */
    suspend fun cancelAs300() = engine.exclusively {
        val stored = checkNotNull(store.active())
        store.save(checkNotNull(stored.record).copy(cancel = CancelCause.USER), stored.uploadId)
    }

    suspend fun <T> background(block: suspend () -> T): T = withContext(Dispatchers.Default) { withTimeout(60.seconds) { block() } }

    suspend fun export(target: String = "exported") = assertIs<ExportOutcome.Exported>(migrations.exportSavedCopy(BackupFileHandle(target)))

    suspend fun step(): MigrationStep? = store.find()?.record?.step

    suspend fun <T> ui(block: AccountController.() -> T): T = withContext(main) { accounts.block() }

    /** Real time only bounds a hang. */
    suspend fun await(what: String, condition: AccountController.() -> Boolean) = try {
        withContext(Dispatchers.Default) { withTimeout(20.seconds) { while (!ui(condition)) delay(5.milliseconds) } }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("$what: ${ui { "$gate $uiState" }}", e)
    }

    suspend fun end() = job.cancelAndJoin()
}

/** Runs [block] on a signed-in installation with data that belongs to no account. */
internal fun TestDatabases.migration(block: suspend MigrationScene.() -> Unit) = runBlocking {
    val scene = MigrationScene(this@migration)
    try {
        scene.seed()
        scene.start()
        scene.block()
        assertEquals(emptyList(), scene.failures + scene.process.failures)
    } finally {
        scene.process.end()
        scene.close()
    }
}

internal fun task(id: String) = RowKey(SyncEntity.TASK, id)
