package app.dayflow.sync.wire

import app.dayflow.data.SyncSchema
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * Rows written before a column existed: a row image or a change that version 3.0.0 queued, a row it staged, a conflict it
 * kept. What is stored stays exactly as it was and is sent without the column. Whoever reads a whole row sees the column's
 * default instead ([app.dayflow.data.SyncedTable.added]), which is also what the server and the migration give it.
 */

private val STORED: Map<SyncEntity, Map<String, String?>> =
    SyncEntity.entries.associateWith { entity -> SyncSchema.tables.single { it.entity == entity.wire }.added }

private val WIRE: Map<SyncEntity, Map<String, JsonElement>> by lazy {
    STORED.mapValues { (entity, added) -> added.mapValues { (column, value) -> WireColumnCodec.toWire(entity, column, value) } }
}

/** Whether rows written before [column] of [entity] existed may lack it. */
internal fun isAdded(entity: SyncEntity, column: String): Boolean = column in STORED.getValue(entity)

/** The text of [entity]'s [column] in a row written before it existed. */
internal fun addedDefault(entity: SyncEntity, column: String): String? = STORED.getValue(entity).getValue(column)

/** The whole row that the stored [values] stand for. */
internal fun completed(entity: SyncEntity, values: Map<String, String?>): Map<String, String?> =
    STORED.getValue(entity).let { if (values.keys.containsAll(it.keys)) values else it + values }

/** The whole row that these values of an [entity] stand for. Any other missing column stays missing. */
internal fun WireValues.completed(entity: SyncEntity): WireValues =
    WIRE.getValue(entity).let { if (keys.containsAll(it.keys)) this else JsonObject(this + it.filterKeys { column -> column !in this }) }
