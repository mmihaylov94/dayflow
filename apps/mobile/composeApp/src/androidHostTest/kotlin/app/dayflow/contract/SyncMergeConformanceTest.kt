package app.dayflow.contract

import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.rules.changedUnits
import app.dayflow.sync.rules.mergeDependent
import app.dayflow.sync.rules.mergeUnit
import app.dayflow.sync.rules.sameCaptured
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** AC-SY7, AC-SY29, AC-SY33: the device merges a unit as the server does (`conformance/sync-merge.json`). Every case is run. */
class SyncMergeConformanceTest {
    @Test
    fun everyMergeCaseGivesTheServersResult() = PlannerFixtures.runAll(PlannerFixtures.cases("sync-merge.json"), emptyMap()) { case ->
        val expected = case.getValue("expect")
        val actual = when (val function = case.string("fn")) {
            "mergeUnit" -> merged(case)
            "mergeDependent" -> JsonPrimitive(
                mergeDependent(
                    UnitOutcome.valueOf(case.string("scheduleOutcome").uppercase()),
                    case.getValue("stored"),
                    UnitChange(case.getValue("from"), case.getValue("to")),
                )?.name?.lowercase() ?: "skipped",
            )
            "createAsUpdate" -> updates(entity(case), case)
            "sameCaptured" -> entity(case).let {
                JsonPrimitive(sameCaptured(it, case.getValue("stored").jsonObject, PlannerFixtures.complete(it, case.getValue("base").jsonObject)))
            }
            else -> error("Unknown function $function")
        }
        if (actual == expected) emptyList() else listOf("$actual, not $expected")
    }

    /** The names, columns and create-only columns of the units are the contract's. */
    @Test
    fun theUnitsAreTheCatalogs() {
        SyncEntity.entries.forEach { entity ->
            val spec = PlannerFixtures.spec(entity)
            fun JsonElement.names() = jsonArray.map { it.jsonPrimitive.content }
            val expected = spec.getValue("units").jsonObject.mapValues { it.value.names() } +
                spec.getValue("independent").names().associateWith(::listOf)
            assertEquals(expected, MergeUnits.of(entity).associate { it.name to it.columns }, entity.wire)
            spec.getValue("createOnly").names().forEach { assertEquals(null, MergeUnits.holding(entity, it), "${entity.wire}.$it") }
        }
    }

    private fun entity(case: JsonObject) = PlannerFixtures.entity(case.string("entity"))

    private fun merged(case: JsonObject): JsonElement {
        val unit = checkNotNull(MergeUnits.find(entity(case), case.string("unit")))
        val change = UnitChange(unit.valueIn(case.getValue("from").jsonObject), unit.valueIn(case.getValue("to").jsonObject))
        val result = mergeUnit(entity(case), unit.name, case.getValue("stored").jsonObject, change)
        return JsonObject(mapOf("outcome" to JsonPrimitive(result.outcome.name.lowercase()), "value" to unit.columnsOf(result.value)))
    }

    /** In the fixtures a unit is always an object, also one of a single column. */
    private fun updates(entity: SyncEntity, case: JsonObject): JsonElement {
        val base = PlannerFixtures.complete(entity, case.getValue("base").jsonObject)
        val changes = changedUnits(entity, base, PlannerFixtures.complete(entity, case.getValue("values").jsonObject))
        return JsonObject(
            changes.mapValues { (name, change) ->
                val unit = checkNotNull(MergeUnits.find(entity, name))
                JsonObject(mapOf("from" to unit.columnsOf(change.from), "to" to unit.columnsOf(change.to)))
            },
        )
    }
}
