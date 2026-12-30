package app.dayflow.sync.push

import app.dayflow.data.RESTORES
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.restoredItem
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rules.MergeUnit
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.isDerivedShift
import app.dayflow.sync.rules.isTrue
import app.dayflow.sync.rules.text
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Captured changes as values, and the one translation from them to what is sent. Nothing here reads a database, and no
 * class here has a text that shows a value.
 */

/** One outbox entry. [image] is the whole row of a create or delete; a frozen entry does not need it. */
internal class PendingEntry(
    val seq: Long,
    val txSeq: Long,
    val key: RowKey,
    val kind: String,
    val origin: String,
    val column: String?,
    val from: String?,
    val to: String?,
    val baseRevision: Long?,
    val groupId: String?,
    val image: Map<String, String?>,
)

internal fun SyncOutboxEntity.toPending(image: Map<String, String?>) = PendingEntry(
    seq, txSeq, checkNotNull(key) { "Unknown entity $entity" }, kind, origin, columnName, fromValue, toValue, baseRevision, groupId, image,
)

/** One local write transaction, which is never split. [groupId] and [intent] are set when it is all or nothing. */
internal class PendingTransaction(val txSeq: Long, val entries: List<PendingEntry>, val groupId: String?, val intent: String?)

/** What this device knows of a row: the newest revision it has seen, and whether nobody touched it since it was generated. */
internal class RowKnowledge(val revision: Long?, val untouched: Boolean) {
    companion object {
        val NONE = RowKnowledge(null, untouched = false)
    }
}

/** What one operation sends, without its ID. [shift] is a reminder that only follows the planned day in [units]. */
internal class Operation(
    val key: RowKey,
    val kind: String,
    val entries: List<PendingEntry>,
    val units: Map<String, UnitChange> = emptyMap(),
    val shift: UnitChange? = null,
    val values: WireValues? = null,
    val base: WireValues? = null,
    val baseRevision: Long? = null,
    val origin: String? = null,
    val untouched: Boolean? = null,
) {
    fun toJson(opId: String): JsonObject = buildJsonObject {
        put("opId", opId)
        put("entity", key.entity.wire)
        put("id", key.id)
        put("kind", kind)
        // A delete always says whether it has a revision.
        if (kind == DELETE || baseRevision != null) put("baseRevision", baseRevision)
        origin?.let { put("origin", it) }
        untouched?.let { put("untouched", it) }
        if (kind == UPDATE) {
            put("fields", JsonObject(units.mapValues { (unit, change) ->
                val dependent = shift?.takeIf { unit == SCHEDULE }?.let { mapOf("dependent" to JsonObject(mapOf(REMINDER to it.toJson()))) }
                JsonObject(change.toJson() + dependent.orEmpty())
            }))
        }
        values?.let { put("values", it) }
        base?.let { put("base", it) }
    }

    fun toFrozen(opId: String) = FrozenOp(opId, key, kind, units, values, base, baseRevision, shift)

    /** The frozen form of a create's values (`to_value`): the flag is kept with them, because a later edit clears it. */
    fun frozenValues(): String = buildJsonObject {
        untouched?.let { put(UNTOUCHED, it) }
        put(VALUES, checkNotNull(values))
    }.toString()

    private fun UnitChange.toJson() = JsonObject(mapOf("from" to from, "to" to to))
}

/**
 * The operation that [entries] of one row make together, in capture order. A frozen create or delete has its values and
 * base stored in its entry, and they win over everything else; that is what makes a rebuilt request the same.
 */
internal fun operationOf(entries: List<PendingEntry>, known: RowKnowledge, intent: String?): Operation {
    val key = entries.first().key
    val create = entries.firstOrNull { it.kind == CREATE }
    val delete = entries.lastOrNull { it.kind == DELETE }
    return when {
        delete != null -> {
            // Another device can hold a row whose create was never confirmed, so its delete is compared by value.
            val revision = if (create == null) delete.baseRevision else null
            Operation(
                key, DELETE, entries,
                values = if (key.entity == SyncEntity.CATEGORY) replacementOf(intent)?.let { JsonObject(mapOf("replaced_by" to JsonPrimitive(it))) } else null,
                base = if (revision != null) null else delete.from?.let(::storedJson) ?: create?.from?.let(::storedJson) ?: wireOf(key.entity, (create ?: delete).image),
                baseRevision = revision,
            )
        }
        create != null -> createOf(create, entries, known)
        else -> {
            val changes = unitChanges(key.entity, entries)
            val shift = changes[REMINDER]?.takeIf { key.entity == SyncEntity.TASK && SCHEDULE in changes && isShiftOnly(entries) }
            Operation(key, UPDATE, entries, if (shift == null) changes else changes - REMINDER, shift, baseRevision = known.revision)
        }
    }
}

private fun createOf(create: PendingEntry, entries: List<PendingEntry>, known: RowKnowledge): Operation {
    val entity = create.key.entity
    val frozen = create.to?.let(::storedJson)
    val untouched = when {
        create.origin != GENERATED -> null
        frozen != null -> frozen.isTrue(UNTOUCHED)
        else -> known.untouched
    }
    val base = create.from?.let(::storedJson)
        ?: if (frozen == null && (create.origin == SEED || untouched == false)) wireOf(entity, create.image) else null
    return Operation(
        create.key, CREATE, entries,
        values = frozen?.get(VALUES) as? JsonObject ?: wireOf(entity, create.image + lastValues(entries)),
        base = base,
        origin = create.origin,
        untouched = untouched,
    )
}

/** The value each column has after the updates among [entries]. */
private fun lastValues(entries: List<PendingEntry>): Map<String, String?> {
    val last = LinkedHashMap<String, String?>()
    entries.filter { it.kind == UPDATE && it.column != null }.forEach { entry ->
        val column = checkNotNull(entry.column)
        val before = last[column]
        // Only ever advances (M31); ISO dates compare as text.
        last[column] = if (column == GENERATED_THROUGH && before != null) maxOf(before, entry.to ?: before) else entry.to
    }
    return last
}

/** The unit an update entry belongs to. A column without one keeps its name, so the server names the problem. */
internal fun unitOf(entry: PendingEntry): String =
    MergeUnits.holding(entry.key.entity, entry.column.orEmpty())?.name ?: entry.column.orEmpty()

private fun unitChanges(entity: SyncEntity, entries: List<PendingEntry>): Map<String, UnitChange> =
    entries.groupBy(::unitOf).mapValues { (name, own) -> changeOf(entity, name, own) }

/** From the first value of every column of a unit to the last. */
internal fun changeOf(entity: SyncEntity, name: String, entries: List<PendingEntry>): UnitChange {
    val unit = MergeUnits.find(entity, name) ?: MergeUnit(name, listOf(name))
    val first = LinkedHashMap<String, String?>()
    entries.forEach { entry -> entry.column.orEmpty().let { if (it !in first) first[it] = entry.from } }
    fun side(values: Map<String, String?>): JsonElement =
        if (unit.columns.size == 1) wireOf(entity, name, values[name])
        else JsonObject(unit.columns.filter { it in values }.associateWith { wireOf(entity, it, values[it]) })
    return UnitChange(side(first), side(lastValues(entries)))
}

/** Whether every reminder change only moved with the planned day of its own transaction. */
private fun isShiftOnly(entries: List<PendingEntry>): Boolean =
    entries.filter { it.column == REMINDER }.groupBy { it.txSeq }.all { (txSeq, reminders) ->
        val schedules = entries.filter { it.txSeq == txSeq && unitOf(it) == SCHEDULE }
        schedules.isNotEmpty() &&
            isDerivedShift(changeOf(SyncEntity.TASK, SCHEDULE, schedules), changeOf(SyncEntity.TASK, REMINDER, reminders))
    }

/**
 * The existing rows a change names: the server refuses it, or rewrites it, when one is missing. A category delete names the
 * category that takes over.
 */
internal fun referencesOf(entry: PendingEntry, intent: String?): List<RowKey> = when (entry.kind) {
    CREATE -> entry.image.mapNotNull { (column, value) -> reference(column, value) }
    UPDATE -> listOfNotNull(reference(entry.column, entry.to))
    else -> listOfNotNull(if (entry.key.entity == SyncEntity.CATEGORY) replacementOf(intent)?.let { RowKey(SyncEntity.CATEGORY, it) } else null)
}

private fun reference(column: String?, value: String?): RowKey? = REFERENCES[column]?.let { entity -> value?.let { RowKey(entity, it) } }

private val REFERENCES = mapOf(
    "category_id" to SyncEntity.CATEGORY,
    "goal_id" to SyncEntity.GOAL,
    "list_id" to SyncEntity.LIST,
    "series_id" to SyncEntity.TASK_SERIES,
    "task_id" to SyncEntity.TASK,
    "linked_task_id" to SyncEntity.TASK,
)

/** The category the user chose for a deleted one, or the one the app chose for an unused category (C6). */
private fun replacementOf(intent: String?): String? = intent?.let(::readJson)?.let { it.text("replacementId") ?: it.text("fallbackId") }

/** A stored [intent] as the server gets it: without what only the device reads. */
internal fun wireIntent(intent: String?): JsonObject =
    intent?.let(::readJson)?.let { JsonObject(it - CHAIN - RESTORES) }
        // Unreachable while `WriteIntent` writes it. The server refuses this group alone, and the change stays visible.
        ?: JsonObject(mapOf("kind" to JsonPrimitive("unreadable")))

/** The subtask that the one created with [intent] stands for (`WriteScope.restores`). */
internal fun restoredBy(intent: String?): RowKey? = restoredItem(intent)?.let { RowKey(SyncEntity.TASK_ITEM, it) }

/** [intent] with the revision of the chain that the group is based on. */
internal fun withChainRevision(intent: JsonObject, revision: Long?): JsonObject =
    JsonObject(intent + (CHAIN_REVISION to (revision?.let { JsonPrimitive(it) } ?: JsonNull)))

internal fun readJson(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (e: SerializationException) {
    null
}

/** Text the freeze itself wrote. */
private fun storedJson(text: String): JsonObject = checkNotNull(readJson(text)) { "The frozen form of an entry cannot be read" }

/** The values of a frozen create, without its flag. */
internal fun frozenCreateValues(text: String): String = storedJson(text).getValue(VALUES).toString()

/** The body of a push. The key order never changes, so the same operations always give the same bytes. */
internal fun requestBody(deviceId: String, batchId: String, cursor: Long, changes: List<JsonObject>): String = buildJsonObject {
    put("deviceId", deviceId)
    put("batchId", batchId)
    put("cursor", cursor)
    put("changes", JsonArray(changes))
}.toString()

internal fun groupJson(groupId: String, intent: JsonObject, operations: List<JsonObject>): JsonObject = buildJsonObject {
    put("groupId", groupId)
    put("intent", intent)
    put("changes", JsonArray(operations))
}

internal const val CHAIN = "chain"

/** Within [CHAIN]: the revision of each piece that the device had seen, by ID. */
internal const val PIECES = "pieces"
internal const val CHAIN_REVISION = "chainRevision"
internal const val SCHEDULE = "schedule"
internal const val REMINDER = "reminder_at"
internal const val GENERATED_THROUGH = "generated_through"
private const val UNTOUCHED = "untouched"
private const val VALUES = "values"
private const val GENERATED = "generated"
private const val SEED = "seed"
