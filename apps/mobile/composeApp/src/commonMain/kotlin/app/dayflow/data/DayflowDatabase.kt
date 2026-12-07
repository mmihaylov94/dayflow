package app.dayflow.data

import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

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
 * - Version 3: `tasks.week_start` becomes nullable (Inbox), `tasks.reminder_at` (nullable local `yyyy-MM-ddTHH:mm`),
 *   indexes on `tasks.completed_at` and `tasks.reminder_at`, and the nullable series reminder template
 *   `task_series.reminder_offset_days` and `task_series.reminder_time`. Existing rows keep every field and get no
 *   reminder or template. Room generates the 2 -> 3 migration ([AutoMigration]): SQLite cannot drop NOT NULL, so inside
 *   one transaction it rebuilds `tasks` (copying every v2 column of every row) and adds the two `task_series` columns.
 * - Version 4: `tasks.reopened_at` (nullable epoch milliseconds), when the task was last reopened, so a passed reminder
 *   can tell a reopen from an edit or move (F1-1). Existing rows get null. Room generates the 3 -> 4 migration
 *   ([AutoMigration]) as one `ALTER TABLE ... ADD COLUMN`; no row or other column changes.
 * - Version 5: the Lists tables `lists`, `list_items`, `checklist_trips` and `checklist_trip_items` and their indexes.
 *   Room generates the 4 -> 5 migration ([AutoMigration]) as `CREATE TABLE` and `CREATE INDEX` statements only;
 *   `tasks` and `task_series` are untouched and the new tables start empty.
 * - Version 6: `tasks.content_mode` and `task_series.content_mode` (TEXT NOT NULL DEFAULT 'notes', so existing rows are
 *   notes tasks), the tables `task_checklist_items` and `series_checklist_items` and their indexes, and the former
 *   `shopping` list kind relabelled `checklist` ([Migration5To6Spec]). Room generates the 5 -> 6 migration
 *   ([AutoMigration]) as two `ALTER TABLE ... ADD COLUMN` and the `CREATE` statements. The trip tables
 *   `checklist_trips` and `checklist_trip_items` stay in the schema with their rows unchanged (C-2); nothing reads or
 *   writes them.
 */
@Database(
    entities = [
        TaskEntity::class,
        TaskSeriesEntity::class,
        ListEntity::class,
        ListItemEntity::class,
        ChecklistTripEntity::class,
        ChecklistTripItemEntity::class,
        TaskChecklistItemEntity::class,
        SeriesChecklistItemEntity::class,
    ],
    version = 6,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = Migration5To6Spec::class),
    ],
)
@ConstructedBy(DayflowDatabaseConstructor::class)
abstract class DayflowDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao

    abstract fun listDao(): ListDao

    abstract fun taskChecklistDao(): TaskChecklistDao
}

/**
 * The data step of the 5 -> 6 migration: the Shopping list kind became Checklist, so its stored id is relabelled. Room
 * runs [onPostMigrate] at the end of the generated migration, on the same connection and inside the migration's
 * transaction, so a failure leaves the file at version 5. Every other row is unchanged.
 */
class Migration5To6Spec : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("UPDATE lists SET kind = 'checklist' WHERE kind = 'shopping'")
    }
}

/** Implemented by Room's KSP processor for each platform. */
@Suppress("KotlinNoActualForExpect", "NO_ACTUAL_FOR_EXPECT")
expect object DayflowDatabaseConstructor : RoomDatabaseConstructor<DayflowDatabase> {
    override fun initialize(): DayflowDatabase
}
