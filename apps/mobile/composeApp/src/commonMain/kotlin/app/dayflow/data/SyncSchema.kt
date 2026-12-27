package app.dayflow.data

import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Columns that merge as one value (P-95): a change to one of them captures all of them. */
internal class SyncUnit(val columns: List<String>)

/**
 * A synchronized table. [entity] is its name on the wire and in `sync_outbox`; [units] are the columns captured by an
 * update; [createOnly] columns appear only in row images; [neverCaptured] ones nowhere, because each side derives them.
 * [untouchedOwner] is the column with the task whose untouched flag a user's change clears, if any.
 */
internal class SyncedTable(
    val table: String,
    val entity: String,
    val units: List<SyncUnit>,
    val createOnly: List<String>,
    val neverCaptured: List<String>,
    val untouchedOwner: String? = null,
) {
    /** The columns of a row image. */
    val imageColumns: List<String> get() = units.flatMap { it.columns } + createOnly
}

/**
 * Change capture (P-75, schema 16): the one list of synchronized tables and the triggers built from it. [install] runs in
 * the 15 to 16 migration and, before the default categories are seeded, when a database is created, so every file has the
 * same triggers. A later migration that rebuilds a synchronized table drops its triggers and must create them again.
 *
 * While `sync_state.capture_enabled` is 0, as in every installation without an account, no trigger body runs. While it is
 * 1, a write without a `sync_tx_context` row aborts, and `user` and `generated` changes are written to the outbox.
 *
 * SQLite 3.18 (API 26) is the floor: no JSON1, UPSERT, window functions, `RENAME COLUMN` or `DROP COLUMN`. SQLite applies
 * the conflict clause of the outer statement inside a trigger, so no statement on these tables may use OR IGNORE, OR
 * REPLACE or UPSERT.
 */
internal object SyncSchema {
    val tables: List<SyncedTable> = listOf(
        SyncedTable(
            table = "tasks",
            entity = "task",
            units = units(
                "week_start,due_date,planned_time", "series_id,occurrence_date", "content_mode,notes", "completed_at,reopened_at",
                "title", "category_id", "priority", "reminder_at", "goal_id",
            ),
            createOnly = listOf("created_at"),
            neverCaptured = listOf("updated_at", "title_key", "notes_key"),
            untouchedOwner = "id",
        ),
        SyncedTable(
            table = "task_series",
            entity = "task_series",
            units = units(
                "repeat_rule,weekdays,anchor_date,start_date,until_date,end_count,due_offset_days,planned_time",
                "reminder_offset_days,reminder_time", "content_mode,notes",
                "title", "category_id", "priority", "generated_through",
            ),
            createOnly = listOf("created_at", "chain_id"),
            neverCaptured = listOf("updated_at"),
        ),
        SyncedTable(
            table = "task_checklist_items",
            entity = "task_checklist_item",
            units = units("checked_at,checked_by_completion", "source_list_id,source_item_id", "task_id", "title", "sort_key"),
            createOnly = listOf("created_at"),
            neverCaptured = listOf("updated_at", "title_key"),
            untouchedOwner = "task_id",
        ),
        SyncedTable(
            table = "series_checklist_items",
            entity = "series_checklist_item",
            units = units("source_list_id,source_item_id", "series_id", "title", "sort_key"),
            createOnly = listOf("created_at"),
            neverCaptured = listOf("updated_at"),
        ),
        SyncedTable(
            table = "lists",
            entity = "list",
            units = units("name"),
            createOnly = listOf("created_at", "kind"),
            neverCaptured = listOf("updated_at"),
        ),
        SyncedTable(
            table = "list_items",
            entity = "list_item",
            units = units("linked_task_id,checked_at", "list_id", "title", "sort_key"),
            createOnly = listOf("created_at"),
            neverCaptured = listOf("updated_at"),
        ),
        SyncedTable(
            table = "categories",
            entity = "category",
            units = units("name", "icon", "color", "sort_key"),
            createOnly = listOf("created_at"),
            neverCaptured = listOf("updated_at", "name_key"),
        ),
        SyncedTable(
            table = "goals",
            entity = "goal",
            units = units("kind,target_hundredths,unit", "name", "current_hundredths"),
            createOnly = listOf("created_at"),
            neverCaptured = listOf("updated_at"),
        ),
    )

    /** Inserts the `sync_state` row (capture off) and creates every trigger, on [connection] inside the caller's transaction. */
    fun install(connection: SQLiteConnection) {
        connection.execSQL("INSERT INTO sync_state (id) VALUES ($SYNC_SINGLE_ROW_ID)")
        triggerSql().values.forEach(connection::execSQL)
    }

    /** The `CREATE TRIGGER` statement of every trigger by name, six per table. */
    fun triggerSql(): Map<String, String> = buildMap { tables.forEach { it.addTriggers(this) } }

    private const val CAPTURING = "(SELECT capture_enabled FROM sync_state WHERE id = 1) = 1"
    private const val ORIGIN = "(SELECT origin FROM sync_tx_context WHERE id = 1)"

    private fun units(vararg columns: String): List<SyncUnit> = columns.map { SyncUnit(it.split(',')) }

    private fun SyncedTable.addTriggers(triggers: MutableMap<String, String>) {
        fun guard(event: String) {
            val name = "sync_${table}_guard_${event.lowercase()}"
            triggers[name] = "CREATE TRIGGER $name BEFORE $event ON $table\n" +
                "WHEN $CAPTURING AND NOT EXISTS (SELECT 1 FROM sync_tx_context)\n" +
                "BEGIN\n  SELECT RAISE(ABORT, 'sync context missing');\nEND"
        }

        fun capture(event: String, statements: List<String>) {
            val name = "sync_${table}_${event.lowercase()}"
            triggers[name] = "CREATE TRIGGER $name AFTER $event ON $table\n" +
                "WHEN $CAPTURING AND $ORIGIN IN ('user', 'generated')\n" +
                "BEGIN\n" + statements.joinToString("") { "  $it;\n" } + "END"
        }

        listOf("INSERT", "UPDATE", "DELETE").forEach(::guard)
        capture("INSERT", listOf(entry("create", "NEW")) + image("NEW") + untouchedOnInsert())
        capture("UPDATE", updates() + untouchedOnUpdate())
        capture("DELETE", listOf(entry("delete", "OLD")) + image("OLD") + untouchedOnDelete())
    }

    /** The entry of a created or deleted row; a delete is based on the revision the device had seen. */
    private fun SyncedTable.entry(kind: String, row: String): String {
        val base = if (kind == "delete") "(SELECT known_revision FROM sync_row_state WHERE entity = '$entity' AND id = $row.id)" else "NULL"
        return "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin, base_revision, group_id, intent) " +
            "SELECT c.tx_seq, '$entity', $row.id, '$kind', c.origin, $base, c.group_id, c.intent FROM sync_tx_context c WHERE c.id = 1"
    }

    /** The row image of the entry just written: its `seq` is the greatest, because the writer connection is the only writer. */
    private fun SyncedTable.image(row: String): List<String> = imageColumns.map { column ->
        "INSERT INTO sync_row_images (seq, column_name, value) " +
            "VALUES ((SELECT MAX(seq) FROM sync_outbox), '$column', CAST($row.$column AS TEXT))"
    }

    /** One entry per column of every unit that changed, the unchanged columns of that unit included. */
    private fun SyncedTable.updates(): List<String> = units.flatMap { unit ->
        val changed = changed(unit.columns)
        unit.columns.map { column ->
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin, column_name, from_value, to_value, group_id, intent) " +
                "SELECT c.tx_seq, '$entity', NEW.id, 'update', c.origin, '$column', CAST(OLD.$column AS TEXT), CAST(NEW.$column AS TEXT), " +
                "c.group_id, c.intent FROM sync_tx_context c WHERE c.id = 1 AND ($changed)"
        }
    }

    private fun changed(columns: List<String>): String = columns.joinToString(" OR ") { "OLD.$it IS NOT NEW.$it" }

    /**
     * A generated task starts untouched. A task the user inserts is touched, also when an earlier row of that id left its
     * flag behind. Two statements instead of an UPSERT, and the known revision stays.
     */
    private fun SyncedTable.untouchedOnInsert(): List<String> = when {
        untouchedOwner == null -> emptyList()
        table != "tasks" -> listOf(touch("id = NEW.$untouchedOwner"))
        else -> listOf(
            "UPDATE sync_row_state SET generated_untouched = ($ORIGIN = 'generated') WHERE entity = 'task' AND id = NEW.id",
            "INSERT INTO sync_row_state (entity, id, generated_untouched) SELECT 'task', NEW.id, 1 " +
                "WHERE $ORIGIN = 'generated' AND NOT EXISTS (SELECT 1 FROM sync_row_state WHERE entity = 'task' AND id = NEW.id)",
        )
    }

    /** Only a captured change touches the task: an update of derived columns alone is not one. */
    private fun SyncedTable.untouchedOnUpdate(): List<String> =
        if (untouchedOwner == null) emptyList()
        else listOf(touch("id IN (OLD.$untouchedOwner, NEW.$untouchedOwner) AND (${changed(units.flatMap { it.columns })})"))

    private fun SyncedTable.untouchedOnDelete(): List<String> =
        if (untouchedOwner == null) emptyList() else listOf(touch("id = OLD.$untouchedOwner"))

    /** Clears the untouched flag of the tasks [where] selects, when the user made the change. */
    private fun touch(where: String): String =
        "UPDATE sync_row_state SET generated_untouched = 0 WHERE entity = 'task' AND $where AND $ORIGIN = 'user'"
}

/**
 * The data step of the 15 -> 16 migration, run by Room inside its transaction after the eleven tables were created, so a
 * failure leaves the file at version 15. No existing row changes.
 */
class Migration15To16Spec : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) = SyncSchema.install(connection)
}
