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
 * No destructive fallback, no main-thread queries and no migrations: schema v1 is the first version.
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
