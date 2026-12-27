package app.dayflow.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.dayflow.account.AccountBindingStore
import app.dayflow.backup.BackupStore
import app.dayflow.backup.PendingRestoreMarker
import kotlin.time.Clock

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
    )
}
