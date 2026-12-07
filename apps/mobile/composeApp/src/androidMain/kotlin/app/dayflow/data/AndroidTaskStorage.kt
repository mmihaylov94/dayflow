package app.dayflow.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlin.time.Clock

/** The database file name inside the app-private `databases/` directory. */
internal const val DAYFLOW_DATABASE_NAME = "dayflow.db"

/**
 * Builds the Room database in the app-private `databases/` directory (`/data/data/app.dayflow/databases/dayflow.db`
 * on a device), using the platform SQLite through [AndroidSQLiteDriver]. Room opens the file lazily on first use.
 *
 * No destructive fallback and no main-thread queries. Schema migrations are Room auto-migrations declared on
 * [DayflowDatabase], so Room applies them here without builder registration; a v1 file upgrades in place.
 */
internal fun buildDayflowDatabase(context: Context, name: String = DAYFLOW_DATABASE_NAME): DayflowDatabase {
    val appContext = context.applicationContext
    return Room.databaseBuilder<DayflowDatabase>(appContext, appContext.getDatabasePath(name).absolutePath)
        .setDriver(AndroidSQLiteDriver())
        .build()
}

/**
 * Creates a [TaskRepository] on its own database instance. The app uses [createDayflowStorage] instead, so tasks and
 * lists share one instance; each call here opens a separate one.
 */
fun createTaskRepository(context: Context, clock: Clock = Clock.System): TaskRepository =
    TaskRepository(buildDayflowDatabase(context), clock)

/**
 * The app's repositories and the task-editor draft store ([EditorDraftStore], plan revision 003 section D), sharing one
 * [DayflowDatabase] instance.
 */
class DayflowStorage internal constructor(
    val tasks: TaskRepository,
    val lists: ListRepository,
    val drafts: EditorDraftStore,
)

/**
 * Creates the app's [DayflowStorage]: one database instance shared by [TaskRepository], [ListRepository] and the
 * [RoomEditorDraftStore]. Call it once per process and hold the result: each call opens a separate database instance
 * (and a separate draft-store lock). `DayflowApplication` does that.
 */
fun createDayflowStorage(context: Context, clock: Clock = Clock.System): DayflowStorage {
    val database = buildDayflowDatabase(context)
    return DayflowStorage(
        tasks = TaskRepository(database, clock),
        lists = ListRepository(database, clock),
        drafts = RoomEditorDraftStore(database),
    )
}
