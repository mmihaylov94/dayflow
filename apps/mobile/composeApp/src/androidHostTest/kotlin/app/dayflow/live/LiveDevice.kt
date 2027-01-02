package app.dayflow.live

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.dayflow.account.AccountController
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.AndroidAccountWipe
import app.dayflow.account.AndroidCredentialStore
import app.dayflow.account.AuthResult
import app.dayflow.account.GoogleIdentityProvider
import app.dayflow.account.GoogleIdentityResult
import app.dayflow.account.KtorAuthApi
import app.dayflow.account.LogoutMarker
import app.dayflow.account.LogoutStep
import app.dayflow.account.MemoryCipher
import app.dayflow.account.PlannerWipe
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WaitingChanges
import app.dayflow.account.migrationFiles
import app.dayflow.account.restoreFiles
import app.dayflow.backup.AndroidPrivateDirectory
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupController
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.InMemoryBackupFileIo
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.ReminderBackupPlatform
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.backup.SharedPreferencesPostRestoreNotice
import app.dayflow.backup.UnsavedWork
import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomAccountBinding
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.TransactionBudget
import app.dayflow.data.WriteIntent
import app.dayflow.data.WriteOrigin
import app.dayflow.data.rawRows
import app.dayflow.reminder.NotificationAccess
import app.dayflow.reminder.ReminderAlarms
import app.dayflow.reminder.ReminderNotifications
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.reminder.ScheduledReminderStore
import app.dayflow.reminder.SharedPreferencesRestoreJournal
import app.dayflow.reminder.openTaskUri
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncParts
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.WireValues
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.RoomAccountSync
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.PlannerRepositories
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RoomConflictResolver
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.engine.RecordingScheduler
import app.dayflow.sync.migration.CancelCause
import app.dayflow.sync.migration.Initializer
import app.dayflow.sync.migration.MergeEntries
import app.dayflow.sync.migration.MigrationFiles
import app.dayflow.sync.migration.MigrationRunner
import app.dayflow.sync.migration.MigrationStore
import app.dayflow.sync.migration.RoomMigrations
import app.dayflow.sync.migration.RoomSyncNotices
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.migration.SetupStore
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.UPLOAD_CHUNK_BYTES
import app.dayflow.sync.migration.UploadSession
import app.dayflow.sync.pull.RoomPullStager
import app.dayflow.sync.restore.LocalPhase
import app.dayflow.sync.restore.ReplaceJournal
import app.dayflow.sync.restore.RestorePayload
import app.dayflow.sync.restore.RestoreRunner
import app.dayflow.sync.restore.RoomAccountRestores
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.syncParts
import app.dayflow.sync.wire.KtorMigrationApi
import app.dayflow.sync.wire.KtorSyncApi
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.ReconcileReason
import app.dayflow.task.RepeatEnd
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** A persona of the live backend. */
internal class Persona(val name: String) {
    val email: String get() = "$name@example.invalid"
}

/** A smaller number of rows per request, for tests that stop between two of them. */
internal class PageSizes(val changes: Int, val snapshot: Int)

/**
 * One installation of the app, wired as `DayflowApplication` and dev's `createAccounts` do it: a database file, private
 * stores, the production repositories, engine, binding, conflict resolver and wipe, the real HTTP client, and a clock that
 * moves only when a test moves it. In place of Android are the Keystore, Google's dialog and WorkManager. [transactionLimit]
 * is what the repositories and the resolver put into one transaction, and [chunkBytes] what one request of an upload holds.
 *
 * [signIn] stores a session by itself, for the tests in which only the engine matters. [ui] is the app's account client,
 * which also starts runs of its own; it exists only in a process in which a test has used it.
 */
internal class LiveDevice(
    private val databases: TestDatabases,
    private val backend: LiveBackend,
    val name: String,
    private val transactionLimit: Int = 400,
    private val pages: PageSizes? = null,
    private val chunkBytes: Int = UPLOAD_CHUNK_BYTES,
    val zone: TimeZone = TimeZone.UTC,
) {
    /** Its files and preferences, which outlive a [restart]. */
    val context: Context = DeviceContext(ApplicationProvider.getApplicationContext(), name)
    private val cipher = MemoryCipher()
    val marker = LogoutMarker(context)
    val installationId: String by lazy { runBlocking { credentials.installationId() } }
    val clock = TestClock(Instant.parse("2027-01-04T08:00:00Z"))
    val network = Network(backend.url)
    private val file = databases.newName()

    /** Who Google's button signs in. */
    lateinit var google: Persona
    val failures = CopyOnWriteArrayList<String>()
    private val reminderChecks = AtomicInteger()

    /** The documents the user can choose or save to, by name. */
    val documents = InMemoryBackupFileIo()

    /** How often the engine asked for a check of the reminders. */
    val remindersChecked: Int get() = reminderChecks.get()

    /** The running app. [restart] replaces all of it. */
    private inner class Process {
        val database = databases.open(file)
        val epoch = DataEpochCounter()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scheduler = RecordingScheduler()
        val api = KtorSyncApi(network.engine, APP_ENDPOINT)
        private val budget = TransactionBudget(transactionLimit)
        val tasks = TaskRepository(database, clock, OccurrenceIds(AndroidSha1Digest), epoch, budget)
        val lists = ListRepository(database, clock, epoch, budget)
        val categories = CategoryRepository(database, clock, epoch, budget)
        val goals = GoalRepository(database, clock, epoch)
        val backup = RoomBackupStore(database, epoch)
        val credentials = AndroidCredentialStore(File(context.noBackupFilesDir, AndroidCredentialStore.DIRECTORY), cipher, isRemoving = { marker.isSet })
        val store = ScheduledReminderStore(context)
        private val notifications = ReminderNotifications(
            context, android.R.drawable.ic_dialog_info, "Reminders", "Reminders",
            openTaskIntent = { id ->
                Intent(Intent.ACTION_VIEW, Uri.parse(openTaskUri(id)))
            },
            signInTitle = "Sign in to get reminders",
            openAppIntent = { Intent(Intent.ACTION_MAIN) },
        )
        val reminders = ReminderReconciler(
            tasks, { categories.getCategory(it)?.name }, store, ReminderAlarms(context), notifications, clock, { zone },
            pending = backup, journal = SharedPreferencesRestoreJournal(context), notice = SharedPreferencesPostRestoreNotice(context),
            isPaused = { marker.isSet },
        )
        val coordinator = RoomBindingCoordinator(database, epoch, credentials::installationId)
        val resolver = RoomConflictResolver(
            database, epoch, PlannerRepositories(tasks, lists, categories, goals), clock, { today }, limit = transactionLimit,
        )
        val parts = parts()
        val restoring = RestoreCoordinator(epoch.value, clock)
        private val platform = ReminderBackupPlatform(reminders, BackupAppVersion("test", 1))
        private val uploads = KtorMigrationApi(network.engine, APP_ENDPOINT)
        val notices = RoomSyncNotices(database, epoch)
        private val bootstrapper = parts.bootstrapper as RoomBootstrapper
        private val migrationStore = MigrationStore(database, epoch)
        private val setups = SetupStore(database, epoch)
        private val directory = AndroidPrivateDirectory(migrationFiles(context)) { null }
        private val setupFiles = MigrationFiles(database, directory, Sha256BackupDigest, clock, platform.appVersion)
        private val unsaved = UnsavedWork(epoch, restoring)
        private val migrationRunner = MigrationRunner(
            database, epoch, migrationStore, setups, setupFiles, directory, uploads, bootstrapper,
            MergeEntries(database, RoomConflictStore(database), clock), notices, platform::deliveredMarks, coordinator::abandonMigration, unsaved,
            appVersion = 1, chunkBytes = chunkBytes,
        )
        private val initializer = Initializer(database, coordinator, migrationStore, setups, setupFiles, api, platform, appVersion = 1)
        private val copies = AndroidPrivateDirectory(restoreFiles(context)) { documents.files[it.value]?.inputStream() }
        val journals = ReplaceJournal(database, epoch, notices)
        private val payloads = RestorePayload(copies, documents, Sha256BackupDigest, clock, platform.appVersion)
        private val restorer = RestoreRunner(
            epoch, journals, payloads, UploadSession(uploads, copies, chunkBytes), bootstrapper,
            LocalPhase(database, epoch, journals, payloads, Sha256BackupDigest, bootstrapper, notices, platform, restoring, unsaved),
        )
        val engine = RoomSyncEngine(
            database = database,
            epoch = epoch,
            parts = parts,
            sessions = { stored()?.let { syncSession(it) } },
            bind = { session -> coordinator.ensure(session, stored()?.takeIf { it.accountId == session?.accountId }?.email) },
            app = SyncSurroundings(
                scope, scheduler, 1,
                {
                    reminders.reconcile(ReconcileReason.DataChanged)
                    reminderChecks.incrementAndGet()
                },
                { failures += it },
            ),
            clock = clock,
            random = { 0.0 },
            migration = migrationRunner,
            initialize = { session -> initializer.begin(session, stored()?.takeIf { it.accountId == session.accountId }?.email) },
            restore = restorer,
        )
        private val account: suspend () -> SetupAccount? = { stored()?.let { SetupAccount(syncSession(it), it.email) } }

        /** What the two actions start has begun when they return, so [run] joins it. */
        private val started = CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined)
        val migrations = RoomMigrations(
            coordinator, migrationStore, setups, setupFiles, migrationRunner, notices, engine, engine, account,
            syncApi = api, documents = documents, digest = Sha256BackupDigest, platform = platform, scope = started,
        )

        /** See [LiveDevice.cancelAs300]. */
        suspend fun cancelAs300() = engine.exclusively {
            val stored = checkNotNull(migrationStore.active())
            migrationStore.save(checkNotNull(stored.record).copy(cancel = CancelCause.USER), stored.uploadId)
        }

        val restores = RoomAccountRestores(
            database, epoch, journals, payloads, restorer, notices, unsaved, engine, engine, account,
            syncApi = api, migrationApi = uploads, digest = Sha256BackupDigest, clock = clock, scope = started,
        )
        val main = Dispatchers.Default.limitedParallelism(1)
        val accounts: AccountController by lazy {
            AccountController(
                KtorAuthApi(network.engine, APP_ENDPOINT), credentials, RoomAccountBinding(database, epoch), GoogleButton(),
                CoroutineScope(scope.coroutineContext + main), clock,
                RoomAccountSync(database, coordinator, account, engine, scheduler, migrations, restores),
                AndroidAccountWipe(context, PlannerWipe(database, epoch, clock), reminders, credentials, scheduler),
            )
        }

        suspend fun stored(): StoredSession? = (credentials.load() as? StoredCredential.Active)?.session

        private suspend fun syncSession(of: StoredSession) = SyncSession(of.token, of.accountId, credentials.installationId())

        private fun parts(): SyncParts {
            val usual = syncParts(database, epoch, clock, api)
            if (pages == null) return usual
            val rows = RoomServerRowWriter(database, usual.conflicts, clock)
            return SyncParts(
                api = api,
                batches = usual.batches,
                results = usual.results,
                stager = RoomPullStager(database, epoch, api, pages.changes),
                applier = usual.applier,
                bootstrapper = RoomBootstrapper(database, epoch, api, rows, usual.conflicts, usual.runtime, clock, pages.snapshot),
                conflicts = usual.conflicts,
                runtime = usual.runtime,
                state = usual.state,
            )
        }
    }

    /** Google's dialog, in which the user chooses [google] at once. */
    private inner class GoogleButton : GoogleIdentityProvider {
        override val isConfigured = true
        override suspend fun idToken(nonce: String) = GoogleIdentityResult.Token(proof(google, nonce))
    }

    private var process = Process()

    val database: DayflowDatabase get() = process.database
    val tasks: TaskRepository get() = process.tasks
    val lists: ListRepository get() = process.lists
    val categories: CategoryRepository get() = process.categories
    val goals: GoalRepository get() = process.goals
    val scheduler: RecordingScheduler get() = process.scheduler
    val api: KtorSyncApi get() = process.api
    val credentials: AndroidCredentialStore get() = process.credentials
    val reminders: ScheduledReminderStore get() = process.store

    val migrations: RoomMigrations get() = process.migrations
    val restores: RoomAccountRestores get() = process.restores

    /** The restore that this device has begun and not ended. */
    suspend fun journal() = process.journals.find()

    /** The result of a restore, until the user has read it. */
    val restoring: RestoreCoordinator get() = process.restoring

    fun close() = process.scope.cancel()

    /** Ends the process: only what is stored is left. */
    fun restart() {
        close()
        databases.close(database)
        network.onRequest = { null }
        network.onAnswer = {}
        process = Process()
    }

    /** What the start of the app does by itself. */
    suspend fun start() {
        withContext(Dispatchers.Default) {
            migrations.sweep()
            restores.sweep()
        }
        run(SyncTrigger.START)
    }

    /** What version 3.0.0 stored when its user cancelled while a commit had no answer. */
    suspend fun cancelAs300() = process.cancelAs300()

    /** Runs the engine, or [begin], until an answer that [isIt] has left the server, and ends the process before the device sees it. */
    suspend fun dieBeforeAnswer(begin: (suspend () -> Unit)? = null, isIt: (Sent) -> Boolean) {
        val reached = CompletableDeferred<Unit>()
        network.onAnswer = {
            if (isIt(it)) {
                reached.complete(Unit)
                awaitCancellation()
            }
        }
        val engine = process.engine
        process.scope.launch { if (begin != null) begin() else engine.run(SyncTrigger.MANUAL) }
        withContext(Dispatchers.Default) { withTimeout(60.seconds) { reached.await() } }
        restart()
    }

    /** The stored session, which the engine uses. */
    suspend fun session(): StoredSession = assertNotNull(process.stored(), "$name is not signed in")

    private suspend fun proof(persona: Persona, nonce: String) =
        backend.post("/google/token", "persona" to persona.name, "nonce" to nonce).string("idToken")

    /** Signs in to [persona]'s account through the real endpoints, as Google's button does, and stores the session. */
    suspend fun signIn(persona: Persona) {
        google = persona
        val auth = KtorAuthApi(network.engine, APP_ENDPOINT)
        val nonce = auth.googleNonce().value()
        val signedIn = when (val outcome = auth.googleSignIn(proof(persona, nonce), nonce, installationId).value()) {
            is SignInOutcome.Verified -> outcome.session
            is SignInOutcome.MailboxChallenge -> auth.verifyGoogle(outcome.challengeToken, installationId, backend.code(persona)).value()
            is SignInOutcome.DeletionPending -> error("The account is being deleted")
        }
        network.requests.clear()
        credentials.save(StoredSession(signedIn.token, signedIn.accountId, persona.email))
    }

    // The app's account pages. Everything of the controller happens on its one thread.

    suspend fun <T> ui(block: AccountController.() -> T): T = withContext(process.main) { process.accounts.block() }

    /** Real time only bounds a hang. */
    suspend fun await(what: String, condition: AccountController.() -> Boolean) = try {
        withContext(Dispatchers.Default) { withTimeout(30.seconds) { while (!ui(condition)) delay(5.milliseconds) } }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("$name, $what: ${ui { "$gate $firstSync $uiState" }}, failures $failures", e)
    }

    /** Continue with Google as [persona], up to the answer: a session, a refusal, or the offer to cancel a deletion. */
    suspend fun continueWithGoogle(persona: Persona) {
        google = persona
        await("a page to sign in on") { uiState.status != AccountStatus.Loading && !uiState.isSigningOut }
        ui {
            if (uiState.form?.page != AccountPage.WELCOME) open()
            continueWithGoogle()
        }
        await("Google's answer") { uiState.form?.progress == null }
        if (ui { uiState.form?.page } == AccountPage.CODE) {
            val code = backend.code(persona)
            ui {
                setCode(code)
                submit()
            }
            await("the code's answer") { uiState.form?.progress == null }
        }
    }

    /** [continueWithGoogle] into the account, until its data is here. */
    suspend fun enter(persona: Persona) {
        continueWithGoogle(persona)
        await("signed in") { uiState.status is AccountStatus.SignedIn && gate == PlannerGate.OPEN }
        // Joins the run that the sign-in started, or finds nothing left to do.
        sync()
    }

    /** Log out up to the question, and what it says would be lost. */
    suspend fun askToLogOut(): WaitingChanges {
        ui { logOut() }
        await("the question") { uiState.logout?.step == LogoutStep.ASKING }
        return ui { checkNotNull(uiState.logout) }.also { assertTrue(it.removesData) }.waiting
    }

    suspend fun confirmLogout() {
        ui { confirmLogout() }
        await("logged out") { uiState.form?.info == AccountInfo.LOGGED_OUT }
    }

    private fun <T> AuthResult<T>.value(): T = assertIs<AuthResult.Ok<T>>(this, "sign-in").value

    /** Real time only bounds a hang. */
    suspend fun run(trigger: SyncTrigger = SyncTrigger.EDIT): RunOutcome =
        withContext(Dispatchers.Default) { withTimeout(120.seconds) { process.engine.run(trigger) } }

    /** A run that must succeed. */
    suspend fun sync(trigger: SyncTrigger = SyncTrigger.EDIT) {
        assertEquals(RunOutcome.COMPLETED, run(trigger), "$name after ${network.requests.takeLast(3)}, failures $failures")
    }

    suspend fun runtime(): SyncRuntime = process.parts.runtime.read()

    suspend fun awaitStatus(status: SyncStatus) =
        withContext(Dispatchers.Default) { withTimeout(10.seconds) { process.engine.overview.first { it.status == status } } }

    /** The rows with changes that were not answered yet. */
    suspend fun pending(): Set<String> = database.rawRows("SELECT DISTINCT entity, entity_id FROM sync_outbox").map { it.joinToString(":") }.toSet()

    /** The declared types of the groups that wait, such as `task_save`. */
    suspend fun waitingGroups(kind: String): Set<String> =
        database.rawRows("SELECT DISTINCT intent FROM sync_outbox WHERE group_id IS NOT NULL").mapNotNull { it.single() }
            .map { Json.parseToJsonElement(it).jsonObject }
            .filter { it.string("kind") == kind }.map { it.string("type") }.toSet()

    /** What the user is told about a migration or a restore. Reading it dismisses it. */
    suspend fun news(): List<SyncNotice.Kind> = process.notices.open.first().onEach { process.notices.dismiss(it.id) }.map { it.kind }

    /** What a server that takes no more than [count] changes at once has taught the engine. */
    suspend fun sendAtMost(count: Int) = process.parts.runtime.update { it.copy(maxChanges = count) }

    suspend fun entries(): List<ConflictEntry> = RoomConflictStore(database).observe().first()

    /** The open entries as their pages show them. */
    suspend fun conflicts(): List<ConflictDetails> = process.resolver.observe().first()

    /** Chooses [action] on the page of the one open entry, or of the one of [kind], which offers it. */
    suspend fun choose(action: ConflictAction, choice: OpenSubtaskChoice? = null, kind: ConflictKind? = null) {
        val entry = conflicts().single { kind == null || it.kind == kind }
        assertTrue(action in entry.actions, "$name offers ${entry.actions}")
        tick()
        assertEquals(ResolveOutcome.Done, process.resolver.resolve(entry.id, action, entry.version, choice))
    }

    /** Puts [entry] there as the engine does, for a kind that no two devices can bring about in a test. */
    suspend fun put(entry: ConflictEntry) = PlannerWriter(database, process.epoch).write(WriteOrigin.REMOTE) {
        process.parts.conflicts.put(this, entry)
    }

    /** One transaction of the user's that no repository offers. */
    suspend fun write(intent: WriteIntent? = null, block: suspend () -> Unit) = PlannerWriter(database, process.epoch).write {
        intent?.let { group(it) }
        block()
    }

    // The planner, as the app's screens use it. Every change is one minute after the last.

    val today get() = clock.today(zone)

    fun tick() = clock.advanceBy(1.minutes)

    suspend fun create(draft: TaskDraft, id: TaskId = TaskId(Uuid.random().toString())): TaskId {
        tick()
        assertIs<TaskCreated>(tasks.createTask(draft, today, id))
        return id
    }

    suspend fun task(id: TaskId): Task = assertNotNull(tasks.getTask(id), "$name has no such task")

    suspend fun items(id: TaskId): List<ChecklistItem> = tasks.observeTaskChecklist(id).first()?.items.orEmpty().sortedBy { it.position }

    suspend fun titles(id: TaskId): List<String> = items(id).map { it.title }

    suspend fun item(id: TaskId, title: String): ChecklistItem = items(id).single { it.title == title }

    /** Saves the editor of [id] after [change]. */
    suspend fun edit(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE, change: TaskDraft.() -> TaskDraft): Task {
        tick()
        return assertIs<TaskUpdated>(tasks.editTask(id, draft(id).change(), scope, today)).task
    }

    suspend fun draft(id: TaskId): TaskDraft = task(id).let { task ->
        TaskDraft(
            title = task.title,
            categoryId = task.categoryId,
            notes = task.notes,
            weekStart = task.weekStart,
            dueDate = task.dueDate,
            repeat = task.occurrence?.schedule,
            reminderAt = task.reminderAt,
            contentMode = task.contentMode,
            checklist = items(id).map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) },
            priority = task.priority,
            plannedTime = task.plannedTime,
            repeatEnd = task.occurrence?.end ?: RepeatEnd.Never,
            goalId = task.goalId,
        )
    }

    /** Every row of the synchronized tables as it is on the wire. */
    suspend fun rows(): Map<RowKey, WireValues> = buildMap {
        SyncEntity.entries.forEach { entity ->
            val ids = database.rawRows("SELECT id FROM ${entity.table}").map { assertNotNull(it.single()) }
            database.serverRowDao().findRows(entity, ids).forEach { (id, row) -> put(RowKey(entity, id), wireOf(entity, row.values)) }
        }
    }

    suspend fun tombstones(): Map<RowKey, String> =
        database.rawRows("SELECT entity, id, reason FROM sync_tombstones").associate { (entity, id, reason) ->
            RowKey(SyncEntity.entries.single { it.wire == entity }, assertNotNull(id)) to assertNotNull(reason)
        }

    suspend fun knownRevisions(): Map<RowKey, Long> =
        database.rawRows("SELECT entity, id, known_revision FROM sync_row_state WHERE known_revision IS NOT NULL")
            .associate { (entity, id, revision) ->
                RowKey(SyncEntity.entries.single { it.wire == entity }, assertNotNull(id)) to assertNotNull(revision).toLong()
            }

    /** The export with its self-check, which refuses a file that would not restore. */
    suspend fun assertExports() {
        export()
    }

    /** The exported file. */
    suspend fun export(): ByteArray {
        val files = InMemoryBackupFileIo()
        assertIs<ExportOutcome.Exported>(backup(files).export(FILE), "the export of $name")
        return files.files.getValue(FILE.value)
    }

    /** Restores [file] on a device without an account, as Settings does. */
    suspend fun restore(file: ByteArray) {
        val backup = backup(InMemoryBackupFileIo().also { it.files[FILE.value] = file })
        val loaded = assertIs<LoadOutcome.Loaded>(backup.load(FILE), "the file on $name")
        assertIs<RestoreOutcome.Restored>(backup.restore(loaded, { NotificationAccess.Allowed }, { true }))
    }

    private fun backup(files: InMemoryBackupFileIo) = BackupController(
        process.backup, files, Sha256BackupDigest, NoReminders, RestoreCoordinator(process.epoch.value, clock), clock, Dispatchers.Default,
    )

    private object NoReminders : BackupPlatform {
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks(): List<DeliveredMark> = emptyList()
        override suspend fun replaceData(restoreId: Long, restoredDelivered: List<DeliveredMark>, commit: suspend () -> Unit): ReminderSync {
            commit()
            return ReminderSync.Done
        }
        override suspend fun remindersExpected(): Boolean = false
        override fun log(message: String, error: Throwable?) = println("$message ${error?.let { it::class.simpleName }.orEmpty()}")
    }
}

private val FILE = BackupFileHandle("content://test/backup.json")

/** The directories and preferences of one device, below those of the test's application. */
private class DeviceContext(base: Context, private val name: String) : ContextWrapper(base) {
    private val root = File(base.cacheDir, "device-$name-${Uuid.random()}")

    override fun getApplicationContext(): Context = this

    override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }

    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("${root.name}.$name", mode)
}

internal fun subtask(title: String) = ChecklistDraftItem(ChecklistItemId.random(), title)
