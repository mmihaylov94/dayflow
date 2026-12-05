package app.dayflow.data

import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor

/**
 * Dayflow's local Room database.
 *
 * Every schema version's exported JSON is committed under `composeApp/schemas/`. Every schema change bumps
 * [Database.version] and adds a migration together with a migration test. Destructive fallback
 * (`fallbackToDestructiveMigration*`) must never be enabled: user data has to survive upgrades.
 *
 * - Version 1: `tasks`.
 * - Version 2: `tasks.due_date`, `tasks.series_id`, `tasks.occurrence_date` (all nullable, so existing rows keep every
 *   field and get no deadline or series), their indexes and the `task_series` table. Room generates the 1 -> 2
 *   migration from the two committed schemas ([AutoMigration]): inside one transaction it creates `task_series`,
 *   rebuilds `tasks` (creates the new table, copies every v1 column of every row, drops the old table and renames the
 *   new one) and recreates the indexes.
 */
@Database(
    entities = [TaskEntity::class, TaskSeriesEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
@ConstructedBy(DayflowDatabaseConstructor::class)
abstract class DayflowDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
}

/** Implemented by Room's KSP processor for each platform. */
@Suppress("KotlinNoActualForExpect", "NO_ACTUAL_FOR_EXPECT")
expect object DayflowDatabaseConstructor : RoomDatabaseConstructor<DayflowDatabase> {
    override fun initialize(): DayflowDatabase
}
