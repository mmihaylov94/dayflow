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
 * Creates the app's [TaskRepository]. Call it once per process and hold the result: each call opens a separate
 * database instance. `DayflowApplication` does that.
 */
fun createTaskRepository(context: Context, clock: Clock = Clock.System): TaskRepository =
    TaskRepository(buildDayflowDatabase(context), clock)
