package app.dayflow.data

import androidx.room.useWriterConnection
import app.dayflow.contract.ContractFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A synchronized table as the contract (`conformance/catalog.json`) describes it, not as [SyncSchema] does. */
internal class CatalogTable(val name: String, val units: List<List<String>>, val createOnly: List<String>) {
    val captured: List<String> = units.flatten()
    val image: List<String> = captured + createOnly
}

internal val CATALOG_TABLES: List<CatalogTable> by lazy {
    Json.parseToJsonElement(ContractFiles.conformance("catalog.json")).jsonObject.getValue("entities").jsonObject.map { (name, value) ->
        val entity = value.jsonObject
        fun names(key: String) = entity.getValue(key).jsonArray.map { it.jsonPrimitive.content }
        val units = entity.getValue("units").jsonObject.values.map { unit -> unit.jsonArray.map { it.jsonPrimitive.content } }
        CatalogTable(name, units + names("independent").map(::listOf), names("createOnly"))
    }
}

/** The name of each table in `sync_outbox` (`docs/SYNC_PROTOCOL.md` section 6). */
internal val WIRE_NAMES = mapOf(
    "tasks" to "task",
    "task_series" to "task_series",
    "task_checklist_items" to "task_checklist_item",
    "series_checklist_items" to "series_checklist_item",
    "lists" to "list",
    "list_items" to "list_item",
    "categories" to "category",
    "goals" to "goal",
)

/** One `sync_outbox` row. */
internal data class Entry(
    val seq: Long,
    val tx: Long,
    val entity: String,
    val id: String,
    val kind: String,
    val origin: String,
    val column: String?,
    val from: String?,
    val to: String?,
    val base: String?,
    val group: String?,
    val intent: String?,
)

internal suspend fun DayflowDatabase.outbox(afterSeq: Long = 0): List<Entry> = rawRows(
    "SELECT seq, tx_seq, entity, entity_id, kind, origin, column_name, from_value, to_value, base_revision, group_id, intent " +
        "FROM sync_outbox WHERE seq > $afterSeq ORDER BY seq",
).map { Entry(it[0]!!.toLong(), it[1]!!.toLong(), it[2]!!, it[3]!!, it[4]!!, it[5]!!, it[6], it[7], it[8], it[9], it[10], it[11]) }

/** The image of entry [seq] by column. */
internal suspend fun DayflowDatabase.image(seq: Long): Map<String, String?> =
    rawRows("SELECT column_name, value FROM sync_row_images WHERE seq = $seq").associate { it[0]!! to it[1] }

/** The untouched flag of [taskId]; null without a `sync_row_state` row. */
internal suspend fun DayflowDatabase.untouched(taskId: String): Boolean? =
    rawRows("SELECT generated_untouched FROM sync_row_state WHERE entity = 'task' AND id = '$taskId'").singleOrNull()?.let { it[0] == "1" }

/** One statement on the writer connection, inside the caller's transaction when there is one. Nothing pauses capture. */
internal suspend fun DayflowDatabase.exec(sql: String) = useWriterConnection { connection -> connection.usePrepared(sql) { it.step() }; Unit }

/** [sql] as one write of [origin], through the production writer. */
internal suspend fun DayflowDatabase.writeAs(origin: WriteOrigin, vararg sql: String) =
    PlannerWriter(this, DataEpochCounter()).write(origin) { sql.forEach { exec(it) } }

/** Columns of the synchronized [table] in the open database: name, whether it holds integers and whether it may be null. */
internal class Column(val name: String, val integer: Boolean, val nullable: Boolean) {
    /** An SQL literal no other [variant] of this column has. */
    fun literal(variant: Int): String = if (integer) "$variant" else "'$name $variant'"

    /** [literal] as the triggers store it. */
    fun text(variant: Int): String = if (integer) "$variant" else "$name $variant"
}

internal suspend fun DayflowDatabase.columns(table: String): List<Column> =
    rawRows("PRAGMA table_info($table)").map { Column(it[1]!!, it[2] == "INTEGER", it[3] == "0" && it[5] == "0") }

/** Inserts row [id] of [table] with every other column set to its [variant]. */
internal suspend fun DayflowDatabase.insertSql(table: String, id: String, variant: Int): String {
    val columns = columns(table)
    return "INSERT INTO $table (${columns.joinToString { it.name }}) VALUES (" +
        columns.joinToString { if (it.name == "id") "'$id'" else it.literal(variant) } + ")"
}

/** The synchronized rows as stored: table to id to the columns the outbox must reproduce, as text. */
internal suspend fun DayflowDatabase.liveRows(): Map<String, Map<String, Map<String, String?>>> = CATALOG_TABLES.associate { table ->
    WIRE_NAMES.getValue(table.name) to rawRows("SELECT id, ${table.image.joinToString { "CAST($it AS TEXT)" }} FROM ${table.name}")
        .associate { row -> row[0]!! to table.image.zip(row.drop(1)).toMap() }
}

/** [before] with every outbox entry applied in order: what another device would hold. */
internal suspend fun DayflowDatabase.replayOutbox(
    before: Map<String, Map<String, Map<String, String?>>>,
): Map<String, Map<String, Map<String, String?>>> {
    val state = before.mapValues { (_, rows) -> rows.mapValues { it.value.toMutableMap() }.toMutableMap() }
    outbox().forEach { entry ->
        val rows = state.getValue(entry.entity)
        when (entry.kind) {
            "create" -> check(rows.put(entry.id, image(entry.seq).toMutableMap()) == null) { "created twice: $entry" }
            "delete" -> check(rows.remove(entry.id) == image(entry.seq)) { "the deleted row differs from its image: $entry" }
            else -> {
                val row = rows.getValue(entry.id)
                check(row[entry.column] == entry.from) { "the entry does not start from the row: $entry, ${row[entry.column]}" }
                row[entry.column!!] = entry.to
            }
        }
    }
    return state
}
