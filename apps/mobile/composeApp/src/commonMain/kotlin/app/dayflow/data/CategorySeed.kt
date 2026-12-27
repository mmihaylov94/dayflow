package app.dayflow.data

import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.SortKeys
import app.dayflow.task.categoryNameKey
import app.dayflow.task.searchKey

/**
 * The six default categories (V2 section 3): the v1 catalog's ids, names, icons and order, inserted once when the
 * database is created ([DayflowDatabaseCallback]) or upgraded to schema v12 ([Migration11To12Spec]). This is the only
 * hard-coded category list in production code; everything else reads the `categories` table. Nothing seeds at an
 * ordinary start, so a deleted default never comes back.
 */
internal object CategorySeed {
    /** The defaults in catalog order: id, name, icon. */
    val defaults: List<Triple<String, String, CategoryIcon>> = listOf(
        Triple("work_tasks", "Work Tasks", CategoryIcon.WORK),
        Triple("personal_development", "Personal Development", CategoryIcon.ECO),
        Triple("fitness", "Fitness", CategoryIcon.FITNESS),
        Triple("events", "Events", CategoryIcon.EVENT),
        Triple("shopping", "Shopping", CategoryIcon.SHOPPING),
        Triple("random", "Random", CategoryIcon.SPARKLE),
    )

    /** The color of every default category: Plum, as on an upgraded install and in a restored format 1 or 2 file. */
    val defaultColor: CategoryColor = CategoryColor.DEFAULT

    /**
     * Inserts the defaults in catalog order with [defaultColor] and the current time, on [connection] inside the
     * caller's transaction. A default whose id or name exists is skipped, so running it again changes nothing: idempotent.
     * The statement checks that itself instead of `INSERT OR IGNORE`, which no statement on a synchronized table uses
     * ([SyncSchema]). Capture is off in both callers: a new file was just created with it off, and version 12 has none.
     *
     * The 11 -> 12 migration ([Migration11To12Spec]) runs this against the version 12 table, which has no `color`
     * column yet (the 13 -> 14 step adds it with DEFAULT 'plum') and orders by `position` 0 to 5, so both are chosen by the
     * table's columns. A new file gets the sort keys the 14 -> 15 step gives a migrated default catalog.
     */
    fun insertDefaults(connection: SQLiteConnection) {
        val withColor = connection.hasColumn("categories", "color")
        val sortKeys = if (connection.hasColumn("categories", "sort_key")) SortKeys.initial(defaults.size) else null
        val order = if (sortKeys != null) "sort_key" else "position"
        val columns = if (withColor) "id, name, name_key, icon, $order, color, created_at, updated_at"
        else "id, name, name_key, icon, $order, created_at, updated_at"
        val values = if (withColor) "?1, ?2, ?3, ?4, ?5, ?6" else "?1, ?2, ?3, ?4, ?5"
        connection.prepare(
            """
            INSERT INTO categories ($columns)
            SELECT $values, strftime('%s','now') * 1000, strftime('%s','now') * 1000
            WHERE NOT EXISTS (SELECT 1 FROM categories WHERE id = ?1 OR name_key = ?3)
            """.trimIndent(),
        ).use { statement ->
            defaults.forEachIndexed { position, (id, name, icon) ->
                statement.bindText(1, id)
                statement.bindText(2, name)
                statement.bindText(3, categoryNameKey(name))
                statement.bindText(4, icon.key)
                if (sortKeys != null) statement.bindText(5, sortKeys[position]) else statement.bindLong(5, position.toLong())
                if (withColor) statement.bindText(6, defaultColor.key)
                statement.step()
                statement.reset()
            }
        }
    }

    /** `PRAGMA table_info` rows are (cid, name, type, notnull, dflt_value, pk); works on every supported SQLite. */
    private fun SQLiteConnection.hasColumn(table: String, column: String): Boolean =
        prepare("PRAGMA table_info(`$table`)").use { statement ->
            var found = false
            while (statement.step()) if (statement.getText(1) == column) found = true
            found
        }
}

/**
 * Installs change capture ([SyncSchema.install]) and then seeds the default categories when Room creates a new database
 * file (a fresh install, or a test database). Registered once, in `buildDayflowDatabase`. Room calls [onCreate] after
 * creating the tables, before the first use; it never runs for an existing file, so an ordinary start writes nothing.
 */
internal object DayflowDatabaseCallback : RoomDatabase.Callback() {
    override fun onCreate(connection: SQLiteConnection) {
        SyncSchema.install(connection)
        CategorySeed.insertDefaults(connection)
    }
}

/**
 * The data step of the 11 -> 12 migration (V2 section 3), run by Room on the migration's connection inside its
 * transaction after the generated `CREATE TABLE`, `ADD COLUMN` and `CREATE INDEX` statements, so a failure leaves the
 * file at version 11 ([Migration5To6Spec] pattern):
 * 1. seeds the six default categories in their v1 order ([CategorySeed.insertDefaults]);
 * 2. backfills the search keys `tasks.title_key`, `tasks.notes_key` and `task_checklist_items.title_key` in Kotlin
 *    ([searchKey]), because SQLite's `lower()` folds ASCII only (Cyrillic titles must match too).
 * Every other column and row is unchanged.
 */
class Migration11To12Spec : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        CategorySeed.insertDefaults(connection)
        backfillTaskKeys(connection)
        backfillChecklistKeys(connection)
    }

    private fun backfillTaskKeys(connection: SQLiteConnection) {
        val rows = connection.prepare("SELECT id, title, notes FROM tasks").use { statement ->
            buildList {
                while (statement.step()) {
                    add(Triple(statement.getText(0), statement.getText(1), statement.textOrNull(2)))
                }
            }
        }
        connection.prepare("UPDATE tasks SET title_key = ?, notes_key = ? WHERE id = ?").use { statement ->
            rows.forEach { (id, title, notes) ->
                statement.bindText(1, searchKey(title))
                if (notes == null) statement.bindNull(2) else statement.bindText(2, searchKey(notes))
                statement.bindText(3, id)
                statement.step()
                statement.reset()
            }
        }
    }

    private fun backfillChecklistKeys(connection: SQLiteConnection) {
        val rows = connection.prepare("SELECT id, title FROM task_checklist_items").use { statement ->
            buildList {
                while (statement.step()) add(statement.getText(0) to statement.getText(1))
            }
        }
        connection.prepare("UPDATE task_checklist_items SET title_key = ? WHERE id = ?").use { statement ->
            rows.forEach { (id, title) ->
                statement.bindText(1, searchKey(title))
                statement.bindText(2, id)
                statement.step()
                statement.reset()
            }
        }
    }

    private fun SQLiteStatement.textOrNull(index: Int): String? = if (isNull(index)) null else getText(index)
}
