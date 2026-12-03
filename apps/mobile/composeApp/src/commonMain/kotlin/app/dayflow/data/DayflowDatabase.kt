package app.dayflow.data

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor

/**
 * Dayflow's local Room database.
 *
 * Version 1 is the first schema; its exported JSON is committed under `composeApp/schemas/`. Every future schema
 * change bumps [Database.version] and adds a `Migration` together with a migration test. Destructive fallback
 * (`fallbackToDestructiveMigration*`) must never be enabled: user data has to survive upgrades.
 */
@Database(entities = [TaskEntity::class], version = 1, exportSchema = true)
@ConstructedBy(DayflowDatabaseConstructor::class)
abstract class DayflowDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
}

/** Implemented by Room's KSP processor for each platform. */
@Suppress("KotlinNoActualForExpect", "NO_ACTUAL_FOR_EXPECT")
expect object DayflowDatabaseConstructor : RoomDatabaseConstructor<DayflowDatabase> {
    override fun initialize(): DayflowDatabase
}
