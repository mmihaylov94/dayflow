package app.dayflow.data

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import app.dayflow.task.SortKeys

/**
 * Schema 14 to 15 (P-78): `sort_key` replaces `position` on the four ordered tables. SQLite 3.18 (API 26) has no
 * `DROP COLUMN`, so each table is rebuilt: create the new table, copy every row and column in rowid order, drop the old
 * table, rename the new one into place and recreate its indexes. Room runs this in the migration's transaction, so a
 * failure leaves the file at version 14, and validates the result against the entities.
 *
 * Each parent's rows get [SortKeys.initial] in (`position`, `id`) order, the order version 14 showed them in, ties and
 * gaps included. A parent is only an id here: rows whose task, series or list no longer exists are kept like the others.
 * An auto-migration cannot do this, because its spec runs after `position` is gone.
 *
 * The statements are frozen: they describe version 15 as published, whatever the entities become later.
 */
internal object Migration14To15 : Migration(14, 15) {
    override fun migrate(connection: SQLiteConnection) = tables.forEach { it.rebuild(connection) }

    /**
     * One table: its version 15 [columns] with their definitions (`sort_key` where `position` was), the [parent] column
     * its order is scoped to (null: the whole table) and its version 15 [indexes].
     */
    private class OrderedTable(
        val name: String,
        val parent: String?,
        val columns: List<Pair<String, String>>,
        val indexes: List<String>,
    ) {
        fun rebuild(connection: SQLiteConnection) {
            val ids = connection.idsByParent()
            val definitions = columns.joinToString { (column, type) -> "`$column` $type" }
            connection.execSQL("CREATE TABLE `${name}_new` ($definitions, PRIMARY KEY(`id`))")
            val target = columns.joinToString { (column, _) -> "`$column`" }
            val source = columns.joinToString { (column, _) -> if (column == SORT_KEY) "''" else "`$column`" }
            connection.execSQL("INSERT INTO `${name}_new` ($target) SELECT $source FROM `$name` ORDER BY rowid")
            connection.prepare("UPDATE `${name}_new` SET `$SORT_KEY` = ? WHERE `id` = ?").use { statement ->
                ids.forEach { siblings ->
                    siblings.zip(SortKeys.initial(siblings.size)).forEach { (id, key) ->
                        statement.bindText(1, key)
                        statement.bindText(2, id)
                        statement.step()
                        statement.reset()
                    }
                }
            }
            connection.execSQL("DROP TABLE `$name`")
            connection.execSQL("ALTER TABLE `${name}_new` RENAME TO `$name`")
            indexes.forEach(connection::execSQL)
        }

        /** The row ids of each parent, in the order version 14 read them; SQLite compares, so no Kotlin sort is involved. */
        private fun SQLiteConnection.idsByParent(): List<List<String>> {
            val scope = parent?.let { "`$it`" } ?: "''"
            return prepare("SELECT $scope, `id` FROM `$name` ORDER BY $scope, `position`, `id`").use { statement ->
                val groups = LinkedHashMap<String, MutableList<String>>()
                while (statement.step()) groups.getOrPut(statement.getText(0)) { mutableListOf() } += statement.getText(1)
                groups.values.toList()
            }
        }
    }

    private const val SORT_KEY = "sort_key"

    private val tables = listOf(
        OrderedTable(
            name = "categories",
            parent = null,
            columns = listOf(
                "id" to "TEXT NOT NULL",
                "name" to "TEXT NOT NULL",
                "name_key" to "TEXT NOT NULL",
                "icon" to "TEXT NOT NULL",
                SORT_KEY to "TEXT NOT NULL",
                "created_at" to "INTEGER NOT NULL",
                "updated_at" to "INTEGER NOT NULL",
                "color" to "TEXT NOT NULL DEFAULT 'plum'",
            ),
            indexes = listOf(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name_key` ON `categories` (`name_key`)",
                "CREATE INDEX IF NOT EXISTS `index_categories_sort_key` ON `categories` (`sort_key`)",
            ),
        ),
        OrderedTable(
            name = "list_items",
            parent = "list_id",
            columns = listOf(
                "id" to "TEXT NOT NULL",
                "list_id" to "TEXT NOT NULL",
                "title" to "TEXT NOT NULL",
                SORT_KEY to "TEXT NOT NULL",
                "checked_at" to "INTEGER",
                "linked_task_id" to "TEXT",
                "created_at" to "INTEGER NOT NULL",
                "updated_at" to "INTEGER NOT NULL",
            ),
            indexes = listOf(
                "CREATE INDEX IF NOT EXISTS `index_list_items_list_id_sort_key` ON `list_items` (`list_id`, `sort_key`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_list_items_linked_task_id` ON `list_items` (`linked_task_id`)",
            ),
        ),
        OrderedTable(
            name = "task_checklist_items",
            parent = "task_id",
            columns = listOf(
                "id" to "TEXT NOT NULL",
                "task_id" to "TEXT NOT NULL",
                "title" to "TEXT NOT NULL",
                "title_key" to "TEXT NOT NULL DEFAULT ''",
                SORT_KEY to "TEXT NOT NULL",
                "checked_at" to "INTEGER",
                "checked_by_completion" to "INTEGER NOT NULL DEFAULT 0",
                "source_list_id" to "TEXT",
                "source_item_id" to "TEXT",
                "created_at" to "INTEGER NOT NULL",
                "updated_at" to "INTEGER NOT NULL",
            ),
            indexes = listOf(
                "CREATE INDEX IF NOT EXISTS `index_task_checklist_items_task_id_sort_key` " +
                    "ON `task_checklist_items` (`task_id`, `sort_key`)",
            ),
        ),
        OrderedTable(
            name = "series_checklist_items",
            parent = "series_id",
            columns = listOf(
                "id" to "TEXT NOT NULL",
                "series_id" to "TEXT NOT NULL",
                "title" to "TEXT NOT NULL",
                SORT_KEY to "TEXT NOT NULL",
                "source_list_id" to "TEXT",
                "source_item_id" to "TEXT",
                "created_at" to "INTEGER NOT NULL",
                "updated_at" to "INTEGER NOT NULL",
            ),
            indexes = listOf(
                "CREATE INDEX IF NOT EXISTS `index_series_checklist_items_series_id_sort_key` " +
                    "ON `series_checklist_items` (`series_id`, `sort_key`)",
            ),
        ),
    )
}
