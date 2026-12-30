package app.dayflow.contract

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.ServerInvariants
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.UNNAMED_RULE
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.rules.Violation
import app.dayflow.sync.rules.changedUnits
import app.dayflow.sync.rules.freeCategoryName
import app.dayflow.sync.rules.mergeDependent
import app.dayflow.sync.rules.mergeUnit
import app.dayflow.sync.rules.resolveReferences
import app.dayflow.sync.rules.sameCaptured
import app.dayflow.sync.wire.Adjustment
import app.dayflow.sync.wire.Tombstone
import app.dayflow.task.categoryNameKey
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The planner fixtures of `packages/contracts/conformance`, read as [PlannerState]s. The files use the table names. */
internal object PlannerFixtures {
    val catalog: JsonObject = Json.parseToJsonElement(ContractFiles.conformance("catalog.json")).jsonObject

    private val baseline = Json.parseToJsonElement(ContractFiles.conformance("baseline.json")).jsonObject

    fun cases(file: String): List<JsonObject> =
        Json.parseToJsonElement(ContractFiles.conformance(file)).jsonArray.map { it.jsonObject }

    fun entity(table: String): SyncEntity = SyncEntity.entries.single { it.table == table }

    fun spec(entity: SyncEntity): JsonObject = catalog.getValue("entities").jsonObject.getValue(entity.table).jsonObject

    /** [values] with the catalog's default for each omitted column that has one. The device always sends every column. */
    fun complete(entity: SyncEntity, values: JsonObject): WireValues =
        JsonObject(spec(entity).getValue("defaults").jsonObject + values)

    /** The baseline with the rows of [before] patched in by ID, and its tombstones instead of the baseline's. */
    fun state(before: JsonObject?): PlannerState {
        val rows = LinkedHashMap<RowKey, WireValues>()
        listOfNotNull(baseline, before).forEach { source ->
            SyncEntity.entries.forEach { entity ->
                source[entity.table]?.jsonArray?.forEach { element ->
                    val patch = element.jsonObject
                    val key = RowKey(entity, patch.string("id"))
                    // name_key is derived, never on the wire.
                    rows[key] = complete(entity, JsonObject(rows[key].orEmpty() + (patch - "id" - "name_key")))
                }
            }
        }
        val tombstones = before?.get("tombstones")?.jsonArray.orEmpty().map { it.jsonObject }.associate { tombstone ->
            RowKey(entity(tombstone.string("entity")), tombstone.string("id")) to
                Tombstone(TombstoneReason.valueOf(tombstone.string("reason").uppercase()), 1, tombstone.stringOrNull("replaced_by"))
        }
        return PlannerState(rows, tombstones)
    }

    /** What of `rows`, `absent` and `tombstones` in [expected] is not so in [state]. */
    fun differences(expected: JsonObject, state: PlannerState, exactTombstones: Boolean): List<String> = buildList {
        expected["rows"]?.jsonObject?.forEach { (table, rows) ->
            rows.jsonArray.map { it.jsonObject }.forEach { row ->
                val key = RowKey(entity(table), row.string("id"))
                val stored = state.rows[key] ?: return@forEach run { add("$key is missing") }
                (row - "id").forEach { (column, value) ->
                    val actual = if (column == "name_key") JsonPrimitive(categoryNameKey(stored.string("name"))) else stored[column]
                    if (actual != value) add("$key.$column is $actual, not $value")
                }
            }
        }
        expected["absent"]?.jsonObject?.forEach { (table, ids) ->
            ids.jsonArray.forEach { id ->
                val key = RowKey(entity(table), id.jsonPrimitive.content)
                if (key in state.rows) add("$key is still there")
            }
        }
        val tombstones = expected["tombstones"]?.jsonArray?.map { it.jsonObject } ?: return@buildList
        tombstones.forEach { tombstone ->
            val key = RowKey(entity(tombstone.string("entity")), tombstone.string("id"))
            val stored = state.tombstones[key]
            if (stored?.reason?.name?.lowercase() != tombstone.string("reason")) add("$key has tombstone ${stored?.reason}")
            if ("replaced_by" in tombstone && stored?.replacedBy != tombstone.stringOrNull("replaced_by")) {
                add("$key is replaced by ${stored?.replacedBy}")
            }
        }
        if (exactTombstones && tombstones.size != state.tombstones.size) add("${state.tombstones.size} tombstones")
    }

    /**
     * Runs [cases] and reports every failure at once. A case in [elsewhere] (reason to names) is not run. One that is not
     * listed is, so a new fixture case is never skipped silently, and a listed name without a case fails.
     */
    fun runAll(cases: List<JsonObject>, elsewhere: Map<String, List<String>>, run: (JsonObject) -> List<String>) {
        val names = cases.map { it.string("name") }
        val listed = elsewhere.values.flatten()
        assertEquals(names.distinct(), names, "case names repeat")
        assertEquals(listed.distinct(), listed, "a case is listed twice")
        assertEquals(emptyList(), listed - names.toSet(), "listed cases that no longer exist")
        val failures = cases.filter { it.string("name") !in listed }.flatMap { case ->
            val problems = try {
                run(case)
            } catch (e: Exception) {
                listOf(e.toString())
            }
            problems.map { "${case.string("name")}: $it" }
        }
        assertEquals("", failures.joinToString("\n"))
    }
}

/**
 * One operation or all-or-nothing group on its way into [before], put together from the production rules in the server's
 * order: merge the units, find a free name for a category, rewrite dangling references, check the catalog.
 */
internal class PlannerChange(private val before: PlannerState) {
    private val rows = LinkedHashMap(before.rows)
    private val tombstones = LinkedHashMap(before.tombstones)
    private val touched = mutableSetOf<TouchedUnit>()
    val outcomes = LinkedHashMap<String, UnitOutcome>()

    /** The server's value of each conflicting unit. */
    val conflicts = LinkedHashMap<String, JsonElement>()

    /** An incomplete image or an unknown column is refused with an [IllegalArgumentException]. */
    fun create(key: RowKey, values: JsonObject, base: JsonObject? = null) {
        val image = PlannerFixtures.complete(key.entity, values)
        val createOnly = PlannerFixtures.spec(key.entity).getValue("createOnly").jsonArray.map { it.jsonPrimitive.content }
        val columns = MergeUnits.of(key.entity).flatMap { it.columns } + createOnly
        require(image.keys == columns.toSet()) { "Not the columns of ${key.entity}" }
        if (key in rows) {
            if (base != null) changedUnits(key.entity, PlannerFixtures.complete(key.entity, base), image).forEach { (unit, change) -> update(key, unit, change) }
            return
        }
        rows[key] = image
        tombstones -= key
        touched += MergeUnits.allOf(key)
    }

    fun update(key: RowKey, unit: String, change: UnitChange, shift: UnitChange? = null) {
        val stored = checkNotNull(before.rows[key]) { "$key is gone" }
        val merged = mergeUnit(key.entity, unit, stored, change)
        record(key, unit, merged.outcome, merged.value)
        if (shift == null) return
        val reminder = stored.getValue("reminder_at")
        val outcome = mergeDependent(merged.outcome, reminder, shift) ?: return
        record(key, "reminder_at", outcome, if (outcome == UnitOutcome.APPLIED) shift.to else reminder)
    }

    private fun record(key: RowKey, unit: String, outcome: UnitOutcome, value: JsonElement) {
        outcomes[unit] = outcome
        if (outcome == UnitOutcome.CONFLICT) conflicts[unit] = value
        if (outcome != UnitOutcome.APPLIED) return
        val columns = checkNotNull(MergeUnits.find(key.entity, unit)).columnsOf(value)
        rows[key] = JsonObject(rows.getValue(key) + columns)
        touched += TouchedUnit(key, unit)
    }

    /** False when the row is no longer what [base] says. */
    fun delete(key: RowKey, replacedBy: String?, base: JsonObject? = null): Boolean {
        val stored = rows[key]
        if (stored == null && tombstones[key]?.reason == TombstoneReason.DELETED) return true
        if (stored != null && base != null && !sameCaptured(key.entity, stored, PlannerFixtures.complete(key.entity, base))) return false
        rows -= key
        tombstones[key] = Tombstone(TombstoneReason.DELETED, 2, replacedBy)
        touched += MergeUnits.allOf(key)
        return true
    }

    fun evaluate(): Evaluated {
        val adjustments = mutableListOf<Adjustment>()
        val renamed = touched.filter { it.key.entity == SyncEntity.CATEGORY && it.unit == "name" && it.key in rows }.map { it.key }
        renamed.forEach { key ->
            val taken = rows.filterKeys { it.entity == SyncEntity.CATEGORY && it != key }.values.map { categoryNameKey(it.string("name")) }
            val name = JsonPrimitive(freeCategoryName(rows.getValue(key).string("name"), taken.toSet()))
            if (name == rows.getValue(key)["name"]) return@forEach
            rows[key] = JsonObject(rows.getValue(key) + ("name" to name))
            adjustments += Adjustment(key, "name_taken", "name", name)
        }
        val resolved = resolveReferences(PlannerState(rows, tombstones))
        return Evaluated(before, resolved.state, adjustments + resolved.adjustments, ServerInvariants.check(before, resolved.state, touched))
    }
}

internal class Evaluated(private val before: PlannerState, val after: PlannerState, val adjustments: List<Adjustment>, val violation: Violation?) {
    /** The server's code for [violation]. */
    val code: String? get() = when (violation?.rule) {
        null -> null
        UNNAMED_RULE -> "invalid"
        "T6" -> "natural_key_conflict"
        // Only a parent that was deleted before this change; one that the change itself deletes breaks the rule.
        "C2" -> if (violation.keys.any { it !in after.rows && it in before.tombstones }) "deleted" else "invariant_conflict"
        else -> "invariant_conflict"
    }

    val rule: String? get() = violation?.rule?.takeIf { it != UNNAMED_RULE }
}

internal fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content
internal fun JsonObject.stringOrNull(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

/** Whether [actual] has everything [expected] asks for: `$contains` asks for some elements of a list. */
internal fun contains(expected: JsonElement, actual: JsonElement?): Boolean = when (expected) {
    is JsonObject -> {
        val wanted = expected["\$contains"]?.jsonArray
        if (wanted != null) actual is JsonArray && wanted.all { item -> actual.any { contains(item, it) } }
        else actual is JsonObject && expected.all { (name, value) -> name == "revision" || contains(value, actual[name]) }
    }
    is JsonArray -> actual is JsonArray && expected.size == actual.size && expected.indices.all { contains(expected[it], actual[it]) }
    else -> (actual ?: JsonNull) == expected
}
