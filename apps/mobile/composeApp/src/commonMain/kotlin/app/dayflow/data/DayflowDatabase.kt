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
 * - Version 7: `task_series.weekdays` (nullable ascending ISO day numbers, `1,3,5`, for the `weekdays` rule) and
 *   `task_series.due_offset_days` (nullable; null is an undated series), and the editor draft tables `editor_draft` and
 *   `editor_draft_items`. Room generates the 6 -> 7 migration ([AutoMigration]) as two `ALTER TABLE ... ADD COLUMN` and
 *   two `CREATE TABLE` statements; [Migration6To7Spec] then sets `due_offset_days = 0` on every existing series, so each
 *   keeps generating occurrences due on their own date. `tasks` is not rebuilt and the draft tables start empty.
 * - Version 8: `editor_draft.checklist_pending` (INTEGER NOT NULL DEFAULT 0): the draft was written while the edited
 *   task's checklist was unknown (F001 FU2). Room generates the 7 -> 8 migration ([AutoMigration]) as one
 *   `ALTER TABLE ... ADD COLUMN`, so a stored version 7 draft and its items stay and read as not pending. Version 7 was
 *   published (PR head 0496a0d), so its schema is never changed in place.
 * - Version 9: the table `editor_draft_removed_items`, the subtasks removed in the draft's editor and not yet saved, so
 *   Undo survives a restart (AC-TF59). Room generates the 8 -> 9 migration ([AutoMigration]) as one `CREATE TABLE`;
 *   no other table changes, a stored version 8 draft keeps its row and items, and the new table starts empty. Version 8
 *   was published, so its schema is never changed in place.
 * - Version 10 (v2 scheduling): `tasks.priority` and `task_series.priority` (TEXT NOT NULL DEFAULT 'medium', so every
 *   existing task and series is Medium), `tasks.planned_time` and `task_series.planned_time` (nullable `HH:mm`, the time
 *   on the planned day `due_date`), `task_series.end_count` (nullable; the "After N" of a piece), and the nullable
 *   `editor_draft` columns `priority`, `planned_time`, `repeat_end`, `repeat_until` and `repeat_count` (null in a
 *   version 9 draft, which the editor restores by inheriting). Room generates the 9 -> 10 migration ([AutoMigration],
 *   no spec) as `ALTER TABLE ... ADD COLUMN` statements only, so no row changes and there is no data step. Version 9 was
 *   published, so its schema is never changed in place.
 * - Version 11 (v2 task actions): the nullable `editor_draft` columns `convert_item_id` and `convert_task_id`, the
 *   subtask a "Convert to task" editor converts and the task it belonged to (AC-TA26). Room generates the 10 -> 11
 *   migration ([AutoMigration], no spec) as two `ALTER TABLE ... ADD COLUMN` statements, so no row changes and a stored
 *   version 10 draft reads as no conversion. Version 10 was published, so its schema is never changed in place.
 * - Version 12 (v2 categories, search and visibility): the tables `categories` (user-managed categories with a unique
 *   case-insensitive `name_key` and a `position`), `collapsed_categories` (a row per collapsed category id) and
 *   `app_preferences` (key-value planner preferences: `show_completed`); the search-key columns `tasks.title_key`
 *   (TEXT NOT NULL DEFAULT ''), `tasks.notes_key` (nullable) and `task_checklist_items.title_key` (TEXT NOT NULL DEFAULT
 *   ''); and the index `index_tasks_category_id`. Room generates the 11 -> 12 migration ([AutoMigration]) as
 *   `CREATE TABLE`, `ALTER TABLE ... ADD COLUMN` and `CREATE INDEX` statements, and because `tasks` gains an index
 *   as well as columns it rebuilds `tasks` in the migration's transaction, copying every version 11 column of every
 *   row (corrected at the goals integration; this KDoc used to say no table is rebuilt); [Migration11To12Spec] then
 *   seeds the six default categories in their v1 order and backfills every search key in Kotlin, in the migration's
 *   transaction. A new file is seeded by [DayflowDatabaseCallback]. `editor_draft` and
 *   `task_series` are unchanged. Version 11 was published, so its schema is never changed in place.
 * - Version 13 (v2 goals): the table `goals`, the nullable `tasks.goal_id` with its index `index_tasks_goal_id`, and the
 *   nullable `editor_draft.goal_id`. Room generates the 12 -> 13 migration ([AutoMigration], no spec): `CREATE TABLE
 *   goals` and `ALTER TABLE editor_draft ADD COLUMN goal_id`; because `tasks` gains an index as well as a column, Room
 *   rebuilds `tasks` inside the migration's transaction (as in its 11 -> 12 step), copying every version 12 column of
 *   every row, and recreates its indexes. No existing value changes, every task starts with no goal and a stored
 *   version 12 draft reads as no goal. There is no data step, so categories and preferences are not seeded again.
 *   Version 12 was published, so its schema is never changed in place.
 * - Version 14 (post-v2 smoke fixes, category colors): `categories.color` (TEXT NOT NULL DEFAULT 'plum', a
 *   `CategoryColor` key). Room generates the 13 -> 14 migration ([AutoMigration], no spec) as one
 *   `ALTER TABLE categories ADD COLUMN`, so every existing category keeps every value (its icon key included) and reads
 *   as Plum; no other table or row changes and nothing is seeded again. A new file is seeded by
 *   [DayflowDatabaseCallback] with Plum. Version 13 was published, so its schema is never changed in place.
 * - Version 15 (v3 ordering, P-78): `sort_key` (TEXT NOT NULL, a [app.dayflow.task.SortKeys] key) replaces `position` on
 *   `categories`, `list_items`, `task_checklist_items` and `series_checklist_items`, and in their order indexes. The
 *   hand-written [Migration14To15], registered in `buildDayflowDatabase`, rebuilds the four tables and derives every key
 *   from the version 14 order, which an auto-migration cannot do. Every row and every other column stays, orphans
 *   included. Version 14 was published, so its schema is never changed in place.
 * - Version 16 (v3 change capture, P-75): eleven device-local tables, the `sync_*` tables and `editor_draft_baseline`
 *   ([SyncStateEntity] and its file), and the capture triggers on the eight synchronized tables ([SyncSchema]). Room
 *   generates the 15 -> 16 migration ([AutoMigration]) as `CREATE TABLE` and `CREATE INDEX` statements only;
 *   [Migration15To16Spec] then inserts the one `sync_state` row, with capture off, and creates the triggers. No existing
 *   table or row changes. A new file gets the same triggers from [DayflowDatabaseCallback]. Room neither exports nor
 *   validates triggers, so a later migration that rebuilds a synchronized table must create its triggers again.
 *   Version 15 is never changed in place.
 * - Version 17 (3.1.0 outcome goals, D-218): `goals.status` (TEXT NOT NULL DEFAULT 'active') and the nullable
 *   `goals.description`, `goals.plan`, `goals.start_date` and `goals.target_date` (`yyyy-MM-dd`). Room generates the
 *   16 -> 17 migration ([AutoMigration]) as five `ALTER TABLE goals ADD COLUMN` statements, so no row changes and every
 *   existing goal keeps its kind and amounts; [Migration16To17Spec] then recreates the six goal triggers, which now
 *   capture the new columns too. Changes queued by version 16 stay exactly as they were stored. Version 16 was
 *   published, so its schema is never changed in place.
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
        EditorDraftEntity::class,
        EditorDraftItemEntity::class,
        EditorDraftRemovedItemEntity::class,
        CategoryEntity::class,
        CollapsedCategoryEntity::class,
        AppPreferenceEntity::class,
        GoalEntity::class,
        SyncStateEntity::class,
        SyncRowStateEntity::class,
        SyncOutboxEntity::class,
        SyncRowImageEntity::class,
        SyncTxContextEntity::class,
        SyncTombstoneEntity::class,
        SyncConflictEntity::class,
        SyncStageRowEntity::class,
        SyncStageMetaEntity::class,
        SyncReplaceJournalEntity::class,
        EditorDraftBaselineEntity::class,
    ],
    version = 17,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = Migration5To6Spec::class),
        AutoMigration(from = 6, to = 7, spec = Migration6To7Spec::class),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
        AutoMigration(from = 11, to = 12, spec = Migration11To12Spec::class),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 15, to = 16, spec = Migration15To16Spec::class),
        AutoMigration(from = 16, to = 17, spec = Migration16To17Spec::class),
    ],
)
@ConstructedBy(DayflowDatabaseConstructor::class)
abstract class DayflowDatabase : RoomDatabase() {
    internal val movedSubtasks = MovedSubtasks()

    abstract fun taskDao(): TaskDao

    abstract fun listDao(): ListDao

    abstract fun taskChecklistDao(): TaskChecklistDao

    abstract fun editorDraftDao(): EditorDraftDao

    abstract fun categoryDao(): CategoryDao

    abstract fun preferencesDao(): PreferencesDao

    abstract fun goalDao(): GoalDao

    /** Whole-table statements for backup and restore; a DAO is not part of the schema. */
    abstract fun backupDao(): BackupDao

    abstract fun syncDao(): SyncDao

    // One DAO per area of synchronization.

    abstract fun syncStateDao(): SyncStateDao

    abstract fun outboxDao(): OutboxDao

    abstract fun pushResultDao(): PushResultDao

    abstract fun serverRowDao(): ServerRowDao

    abstract fun conflictDao(): ConflictDao

    abstract fun stageDao(): StageDao

    abstract fun bootstrapDao(): BootstrapDao

    abstract fun bindingDao(): BindingDao

    abstract fun migrationDao(): MigrationDao

    abstract fun replaceJournalDao(): ReplaceJournalDao

    abstract fun wipeDao(): WipeDao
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

/**
 * The data step of the 6 -> 7 migration: every version 6 series is dated, each occurrence due on its own date, so it
 * gets `due_offset_days = 0` and keeps generating exactly what version 6 generated. Runs on the migration's connection
 * inside its transaction, like [Migration5To6Spec], so a failure leaves the file at version 6.
 */
class Migration6To7Spec : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("UPDATE task_series SET due_offset_days = 0")
    }
}

/** Implemented by Room's KSP processor for each platform. */
@Suppress("KotlinNoActualForExpect", "NO_ACTUAL_FOR_EXPECT")
expect object DayflowDatabaseConstructor : RoomDatabaseConstructor<DayflowDatabase> {
    override fun initialize(): DayflowDatabase
}
