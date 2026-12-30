package app.dayflow.sync.conflict

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.isTrue
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The JSON text in `sync_conflicts`. A snapshot is `{"v":1,"root":{"entity","id"},"rows":[{"entity","id","values":{…}}]}`
 * and an intent `{"v":1,…}` with the keys of [ConflictEntry.intent]; a unit's value is its bare wire value. Every reader
 * returns null for text it does not understand, a later version included, and never throws or names the content.
 */
internal object ConflictPayloads {
    private const val VERSION = 1L
    private const val VERSION_KEY = "v"

    fun snapshotText(snapshot: RowSnapshot): String = versioned(
        JsonObject(
            mapOf(
                "root" to keyJson(snapshot.root),
                "rows" to JsonArray(snapshot.rows.map { (key, values) -> JsonObject(keyJson(key) + ("values" to values)) }),
            ),
        ),
    )

    fun snapshot(text: String): RowSnapshot? {
        val json = unversioned(text) ?: return null
        val root = (json["root"] as? JsonObject)?.let(::rowKey) ?: return null
        val rows = LinkedHashMap<RowKey, WireValues>()
        (json["rows"] as? JsonArray ?: return null).forEach { element ->
            val row = element as? JsonObject ?: return null
            rows[rowKey(row) ?: return null] = row["values"] as? JsonObject ?: return null
        }
        return RowSnapshot(root, rows)
    }

    fun intentText(intent: JsonObject): String = versioned(intent)

    fun intent(text: String): JsonObject? = unversioned(text)

    fun value(text: String): JsonElement? = parse(text)

    private fun versioned(content: JsonObject): String {
        require(VERSION_KEY !in content) { "The version is added when a payload is stored" }
        return JsonObject(mapOf<String, JsonElement>(VERSION_KEY to JsonPrimitive(VERSION)) + content).toString()
    }

    private fun unversioned(text: String): JsonObject? =
        (parse(text) as? JsonObject)?.takeIf { it.number(VERSION_KEY) == VERSION }?.let { JsonObject(it - VERSION_KEY) }

    private fun parse(text: String): JsonElement? = try {
        Json.parseToJsonElement(text).takeIf(::isSound)
    } catch (e: SerializationException) {
        null
    }

    /** The parser accepts a bare word as a value; only null, a boolean and a number are written without quotes. */
    private fun isSound(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.values.all(::isSound)
        is JsonArray -> element.all(::isSound)
        is JsonPrimitive -> element.isString || element is JsonNull || element.booleanOrNull != null || element.doubleOrNull != null
    }

    internal fun keyJson(key: RowKey): JsonObject = buildJsonObject {
        put("entity", key.entity.wire)
        put("id", key.id)
    }

    internal fun rowKey(json: JsonObject): RowKey? {
        val entity = entityOf(json.text("entity")) ?: return null
        return RowKey(entity, json.text("id") ?: return null)
    }
}

/** Marks an intent whose entry was too large to be kept whole: for a Deleted entry, Restore brings back less than was removed. */
internal const val REDUCED = "reduced"

internal fun entityOf(wire: String?): SyncEntity? = SyncEntity.entries.firstOrNull { it.wire == wire }

/**
 * One operation the device intended. [units] is filled for an `update`; [values] is the new row of a `create`; [base] is
 * the row a `delete` removed.
 */
internal data class IntendedOp(
    val key: RowKey,
    val kind: String,
    val units: Map<String, UnitChange> = emptyMap(),
    val values: WireValues? = null,
    val base: WireValues? = null,
) {
    /** Never the values. */
    override fun toString() = "IntendedOp(key=$key, kind=$kind, units=${units.keys})"
}

/**
 * A whole change that did not stay, as an entry's [ConflictEntry.intent]: `{"intent":{…},"ops":[…],"txSeqs":[…],"reduced":true}`.
 * [declared] is what the user asked for when the change was a group (`WriteIntent`), [ops] every operation with its values,
 * and [txSeqs], only for a parked transaction, the transactions that wait in the outbox. [isReduced]: the change was too large
 * to keep, and what is left can only be shown ([fitted]).
 */
internal data class IntendedChange(
    val declared: JsonObject?,
    val ops: List<IntendedOp>,
    val txSeqs: Set<Long> = emptySet(),
    val isReduced: Boolean = false,
) {
    fun toJson(): JsonObject = buildJsonObject {
        declared?.let { put("intent", it) }
        put("ops", JsonArray(ops.map(::opJson)))
        if (txSeqs.isNotEmpty()) put(TX_SEQS, JsonArray(txSeqs.sorted().map { JsonPrimitive(it) }))
        if (isReduced) put(REDUCED, true)
    }

    /** Never the values. */
    override fun toString() = "IntendedChange(ops=${ops.size}, txSeqs=$txSeqs)"

    companion object {
        private const val TX_SEQS = "txSeqs"

        /** Null when [intent] is not such a change, or not entirely readable. */
        fun from(intent: JsonObject?): IntendedChange? {
            val ops = (intent?.get("ops") as? JsonArray ?: return null).map { opOf(it) ?: return null }
            return IntendedChange(intent["intent"] as? JsonObject, ops, txSeqsOf(intent), intent.isTrue(REDUCED))
        }

        /** The parked transactions of [intent]; empty for every other entry. */
        fun txSeqsOf(intent: JsonObject?): Set<Long> =
            (intent?.get(TX_SEQS) as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.longOrNull }

        private fun opJson(op: IntendedOp): JsonObject = buildJsonObject {
            put("entity", op.key.entity.wire)
            put("id", op.key.id)
            put("kind", op.kind)
            if (op.units.isNotEmpty()) {
                put("fields", JsonObject(op.units.mapValues { (_, change) -> JsonObject(mapOf("from" to change.from, "to" to change.to)) }))
            }
            op.values?.let { put("values", it) }
            op.base?.let { put("base", it) }
        }

        private fun opOf(element: JsonElement): IntendedOp? {
            val json = element as? JsonObject ?: return null
            val fields = json["fields"] ?: JsonObject(emptyMap())
            val units = (fields as? JsonObject ?: return null).mapValues { (_, change) ->
                val sides = change as? JsonObject ?: return null
                UnitChange(sides["from"] ?: return null, sides["to"] ?: return null)
            }
            return IntendedOp(
                key = ConflictPayloads.rowKey(json) ?: return null,
                kind = json.text("kind") ?: return null,
                units = units,
                values = json["values"]?.let { it as? JsonObject ?: return null },
                base = json["base"]?.let { it as? JsonObject ?: return null },
            )
        }
    }
}
