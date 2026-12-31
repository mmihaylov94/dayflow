package app.dayflow.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.dayflow.account.AccountBindingStore
import app.dayflow.account.AccountSync
import app.dayflow.account.CredentialStore
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.migrationFiles
import app.dayflow.account.restoreFiles
import app.dayflow.backup.AndroidBackupFileIo
import app.dayflow.backup.AndroidPrivateDirectory
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.BackupStore
import app.dayflow.backup.PendingRestoreMarker
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.backup.UnsavedWork
import app.dayflow.sync.RoomSyncEngine
import app.dayflow.sync.SessionSource
import app.dayflow.sync.SyncConnection
import app.dayflow.sync.SyncScheduler
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncSurroundings
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.RoomAccountSync
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.bootstrap.RoomBootstrapper
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.sync.conflict.PlannerRepositories
import app.dayflow.sync.conflict.RoomConflictResolver
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.migration.MergeEntries
import app.dayflow.sync.migration.MigrationFiles
import app.dayflow.sync.migration.MigrationRunner
import app.dayflow.sync.migration.MigrationStore
import app.dayflow.sync.migration.RoomMigrations
import app.dayflow.sync.migration.RoomSyncNotices
import app.dayflow.sync.migration.SetupAccount
import app.dayflow.sync.migration.UploadSession
import app.dayflow.sync.restore.LocalPhase
import app.dayflow.sync.restore.ReplaceJournal
import app.dayflow.sync.restore.RestorePayload
import app.dayflow.sync.restore.RestoreRunner
import app.dayflow.sync.restore.RoomAccountRestores
import app.dayflow.sync.syncParts
import app.dayflow.sync.wire.KtorMigrationApi
import app.dayflow.sync.wire.KtorSyncApi
import io.ktor.client.engine.HttpClientEngine
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/** The database file name inside the app-private `databases/` directory. */
internal const val DAYFLOW_DATABASE_NAME = "dayflow.db"

/**
 * Builds the Room database in the app-private `databases/` directory (`/data/data/app.dayflow/databases/dayflow.db`
 * on a device), using the platform SQLite through [AndroidSQLiteDriver]. Room opens the file lazily on first use.
 *
 * No destructive fallback and no main-thread queries. Schema migrations, except 14 to 15, are Room auto-migrations declared on
 * [DayflowDatabase], which Room applies without builder registration; [Migration14To15] is hand-written and registered
 * here. A v1 file upgrades in place. The one
 * [DayflowDatabaseCallback] installs change capture, switched off, and seeds the default categories when Room creates a
 * new file; an existing file is never seeded at open, so a deleted default never returns. Host tests reach this builder
 * too, so their fresh databases are exactly like a fresh install.
 */
internal fun buildDayflowDatabase(context: Context, name: String = DAYFLOW_DATABASE_NAME): DayflowDatabase {
    val appContext = context.applicationContext
    return Room.databaseBuilder<DayflowDatabase>(appContext, appContext.getDatabasePath(name).absolutePath)
        .setDriver(AndroidSQLiteDriver())
        .addMigrations(Migration14To15)
        .addCallback(DayflowDatabaseCallback)
        .build()
}

/**
 * Creates a [TaskRepository] on its own database instance. The app uses [createDayflowStorage] instead, so tasks and
 * lists share one instance; each call here opens a separate one.
 */
fun createTaskRepository(context: Context, clock: Clock = Clock.System): TaskRepository =
    TaskRepository(buildDayflowDatabase(context), clock, OccurrenceIds(AndroidSha1Digest))

/**
 * The app's repositories, the task-editor draft store ([EditorDraftStore], plan revision 003 section D), the category
 * catalog ([CategoryRepository]), the planner preferences ([PlannerPreferences]), the V2 section 4 goal repository
 * ([GoalRepository]) and the backup store ([BackupStore], v2 section 5: whole-database snapshot and atomic
 * replacement), sharing one [DayflowDatabase] instance. [tasks] also implements the search ([TaskSearchOperations]).
 * The app builds its `BackupController` from [backup], `AndroidBackupFileIo`, `Sha256BackupDigest` and a
 * `ReminderBackupPlatform` on its one `ReminderReconciler`, which reads [pendingRestore] for post-restore recovery.
 * [dataEpoch] is the one [DataEpochCounter] every write helper checks and the backup store advances (D-147).
 */
class DayflowStorage internal constructor(
    val tasks: TaskRepository,
    val lists: ListRepository,
    val drafts: EditorDraftStore,
    val categories: CategoryRepository,
    val preferences: PlannerPreferences,
    val goals: GoalRepository,
    val backup: BackupStore,
    val pendingRestore: PendingRestoreMarker,
    val dataEpoch: DataEpochCounter,
    /** Used by the account client of the dev channel only. */
    val accountBinding: AccountBindingStore,
    /** For [createSyncConnection] and [createAccountSync] only. */
    internal val database: DayflowDatabase,
)

/**
 * Creates the app's [DayflowStorage]: one database instance shared by [TaskRepository], [ListRepository], the
 * [RoomEditorDraftStore], [CategoryRepository], [RoomPlannerPreferences] and [GoalRepository]. Call it once per process and hold the result: each call opens a separate database instance
 * (and a separate draft-store lock). `DayflowApplication` does that.
 */
fun createDayflowStorage(context: Context, clock: Clock = Clock.System): DayflowStorage {
    val database = buildDayflowDatabase(context)
    val epoch = DataEpochCounter()
    val backup = RoomBackupStore(database, epoch = epoch)
    return DayflowStorage(
        tasks = TaskRepository(database, clock, OccurrenceIds(AndroidSha1Digest), epoch),
        lists = ListRepository(database, clock, epoch = epoch),
        drafts = RoomEditorDraftStore(database, epoch),
        categories = CategoryRepository(database, clock, epoch),
        preferences = RoomPlannerPreferences(database, epoch),
        goals = GoalRepository(database, clock, epoch),
        backup = backup,
        pendingRestore = backup,
        dataEpoch = epoch,
        accountBinding = RoomAccountBinding(database, epoch),
        database = database,
    )
}

/**
 * The channel's synchronization on [storage]'s database, for the dev channel only; everyday calls nothing of it. Call it once
 * per process and [SyncConnection.start] it once. [engine] and [baseUrl] reach the server and [credentials] holds the session,
 * which it names to nobody while the app is logging out. [scope] is the application's, because runs live in it.
 * [reconcileReminders] and [onFailure] are as in [SyncSurroundings], and [platform] and [coordinator] are those of the app's
 * backups.
 */
fun createSyncConnection(
    context: Context,
    storage: DayflowStorage,
    engine: HttpClientEngine,
    baseUrl: String,
    credentials: CredentialStore,
    scheduler: SyncScheduler,
    appVersion: Long,
    scope: CoroutineScope,
    reconcileReminders: suspend () -> Unit,
    onFailure: (type: String) -> Unit,
    platform: BackupPlatform,
    coordinator: RestoreCoordinator,
    clock: Clock = Clock.System,
): SyncConnection {
    val database = storage.database
    val epoch = storage.dataEpoch
    val api = KtorSyncApi(engine, baseUrl)
    val uploads = KtorMigrationApi(engine, baseUrl)
    val parts = syncParts(database, epoch, clock, api)
    val bindings = bindingCoordinator(storage, credentials)
    val notices = RoomSyncNotices(database, epoch)
    val bootstrapper = parts.bootstrapper as RoomBootstrapper
    val store = MigrationStore(database, epoch)
    val directory = AndroidPrivateDirectory(context, migrationFiles(context))
    val files = MigrationFiles(database, directory, Sha256BackupDigest, clock, platform.appVersion)
    val unsaved = UnsavedWork(epoch, coordinator)
    val runner = MigrationRunner(
        database, epoch, store, files, directory, uploads, bootstrapper,
        MergeEntries(database, RoomConflictStore(database), clock), notices, platform::deliveredMarks, bindings::abandonMigration, unsaved,
    )
    val documents = AndroidBackupFileIo(context)
    val copies = AndroidPrivateDirectory(context, restoreFiles(context))
    val journals = ReplaceJournal(database, epoch, notices)
    val payloads = RestorePayload(copies, documents, Sha256BackupDigest, clock, platform.appVersion)
    val restorer = RestoreRunner(
        epoch, journals, payloads, UploadSession(uploads, copies), bootstrapper,
        LocalPhase(database, epoch, journals, payloads, Sha256BackupDigest, bootstrapper, notices, platform, coordinator, unsaved),
    )
    val syncEngine = RoomSyncEngine(
        database = database,
        epoch = epoch,
        parts = parts,
        // Without a session no installation ID is asked for, because asking creates one and the account client does that.
        sessions = SessionSource { credentials.activeSession()?.let { credentials.syncSession(it) } },
        // The run's own session decides; the email is only shown.
        bind = { session ->
            bindings.ensure(session, session?.let { credentials.activeSession()?.takeIf { stored -> stored.accountId == it.accountId }?.email })
        },
        app = SyncSurroundings(scope, scheduler, appVersion, reconcileReminders, onFailure),
        clock = clock,
        migration = runner,
        restore = restorer,
    )
    val account: suspend () -> SetupAccount? = { credentials.activeSession()?.let { SetupAccount(credentials.syncSession(it), it.email) } }
    val migrations = RoomMigrations(
        database, bindings, store, files, runner, notices, syncEngine, syncEngine, account,
        syncApi = api, migrationApi = uploads, documents = documents, digest = Sha256BackupDigest, platform = platform, scope = scope,
    )
    val restores = RoomAccountRestores(
        database, epoch, journals, payloads, restorer, notices, unsaved, syncEngine, syncEngine, account,
        syncApi = api, migrationApi = uploads, digest = Sha256BackupDigest, clock = clock, scope = scope,
    )
    return SyncConnection(syncEngine, scheduler, migrations, restores, notices)
}

/** What the account client needs of synchronization, over the [sync] that was made for the same [storage] and [credentials]. */
fun createAccountSync(storage: DayflowStorage, credentials: CredentialStore, sync: SyncConnection): AccountSync {
    val coordinator = bindingCoordinator(storage, credentials)
    val ensure: suspend () -> BindingStep = {
        val session = credentials.activeSession()
        coordinator.ensure(session?.let { credentials.syncSession(it) }, session?.email)
    }
    return RoomAccountSync(storage.database, coordinator, ensure, sync.engine, sync.scheduler, sync.migrations, sync.restores)
}

/**
 * Carries out the user's choices about sync conflicts on [storage]'s repositories, for the dev channel only; everyday calls
 * nothing of it.
 */
fun createConflictResolver(
    storage: DayflowStorage,
    clock: Clock = Clock.System,
    today: () -> LocalDate = { clock.todayIn(TimeZone.currentSystemDefault()) },
): ConflictResolver = RoomConflictResolver(
    storage.database, storage.dataEpoch, PlannerRepositories(storage.tasks, storage.lists, storage.categories, storage.goals), clock, today,
)

private fun bindingCoordinator(storage: DayflowStorage, credentials: CredentialStore) =
    RoomBindingCoordinator(storage.database, storage.dataEpoch, credentials::installationId)

private suspend fun CredentialStore.activeSession(): StoredSession? = (load() as? StoredCredential.Active)?.session

private suspend fun CredentialStore.syncSession(session: StoredSession) = SyncSession(session.token, session.accountId, installationId())
