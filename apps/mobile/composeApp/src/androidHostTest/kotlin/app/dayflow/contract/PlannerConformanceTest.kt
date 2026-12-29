package app.dayflow.contract

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalAmount
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalSummary
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.ServerInvariants
import app.dayflow.sync.rules.isSet
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * AC-BE10 on the device: the shared planner cases, which the backend runs too, against [ServerInvariants] and the
 * reference rules. A case is run unless [elsewhere] names it with the reason why the device does not decide it.
 */
class PlannerConformanceTest {
    private val files = listOf("tasks.json", "series.json", "groups.json", "references.json")
    private val cases = files.flatMap(PlannerFixtures::cases)

    private val elsewhere = mapOf(
        "One malformed value, which no merge can produce. The codec refuses it in a pull (S1), and the server's `invalid` is " +
            "handled by the result applier (S4b)." to listOf(
            "Not a clock time",
            "Unknown priority",
            "Blank title",
            "Unknown mode",
            "Time on undated series",
            "Invalid generation progress",
            "Reject half of provenance",
            "Reject blank subtask",
            "Reject noncanonical series sort key",
            "Reject standalone list item with invalid key",
            "Invalid list kind on create",
            "Reject invalid icon",
            "Reject invalid color",
        ),
        "The shape of a pushed group: the batch builder makes it (S4a), and only the server checks it." to listOf(
            "Reject conversion without its new task",
            "Reject scheduling missing the link",
            "Scheduling cannot claim a different existing task",
        ),
        "What a conversion does to a source that is gone or moved is the server's decision (D-94); the device writes its " +
            "answer (S4b)." to listOf(
            "Conversion keeps the new task without marking a missing source",
            "Conversion preserves a source now belonging to another task",
        ),
        "The order in which the server judges a create (section 9): its answer is handled by the result applier (S4b), and the " +
            "replay skips such a create itself (S9)." to listOf(
            "Deleted tombstone blocks recreation",
            "Watermark precedes tombstone for untouched generated rows",
            "An ended series rejects open occurrences after its end",
        ),
        "An edit of a row that is gone (M4, M27) becomes a Deleted entry in the row writer (SR) before any rule is asked." to listOf(
            "Rename loses to deleting the category",
        ),
        "The server's own link changes: the device sends its unlinks in the delete group (S4a) and takes the winning link from " +
            "the answer (S4b)." to listOf(
            "Concurrent scheduling keeps the original link and both tasks",
            "Deleting a task unlinks its item",
        ),
    )

    @Test
    fun everyCaseGivesTheServersAnswer() = PlannerFixtures.runAll(cases, elsewhere, ::problems)

    @Test
    fun everyRuleHasACaseThatRuns() {
        val listed = elsewhere.values.flatten()
        val run = cases.filter { it.string("name") !in listed }.map { it.getValue("expected").jsonObject to it.string("area") }
        PlannerFixtures.catalog.getValue("rules").jsonArray.map { it.jsonPrimitive.content }.forEach { rule ->
            assertTrue(run.any { (expected, area) -> expected.stringOrNull("rule") == rule || (area == rule && "adjustment" in expected) }, rule)
        }
    }

    /** The baseline is valid as a whole: created at once, it breaks no rule. */
    @Test
    fun theBaselineBreaksNoRule() {
        val baseline = PlannerFixtures.state(null)
        val touched: Set<TouchedUnit> = baseline.rows.keys.flatMapTo(mutableSetOf(), MergeUnits::allOf)
        assertEquals(SyncEntity.entries.toSet(), baseline.rows.keys.map { it.entity }.toSet())
        assertNull(ServerInvariants.check(PlannerState(emptyMap(), emptyMap()), baseline, touched))
    }

    /** A new fixture file must be run or named here. */
    @Test
    fun everyFixtureFileIsKnown() {
        val run = files + listOf("baseline.json", "catalog.json", "sync-merge.json", "sync-push.json", "ordering.json", "identifiers.json")
        // The cases of sync-pull.json are listed in SyncPushConformanceTest. The upload is the account migration's (V3-17).
        val notRun = listOf("sync-pull.json", "migration-upload.json", "README.md")
        assertEquals((run + notRun).toSet(), ContractFiles.conformanceNames())
    }

    private fun problems(case: JsonObject): List<String> {
        val before = PlannerFixtures.state(case["before"]?.jsonObject)
        val change = PlannerChange(before)
        val expected = case.getValue("expected").jsonObject
        try {
            case.getValue("group").jsonObject.getValue("changes").jsonArray.forEach { change.add(before, it.jsonObject) }
        } catch (e: IllegalArgumentException) {
            return if (expected.stringOrNull("code") == "invalid") emptyList() else listOf(e.toString())
        }
        val result = change.evaluate()
        if ("code" in expected) {
            val answer = result.code to result.rule
            val wanted = expected.stringOrNull("code") to expected.stringOrNull("rule")
            return if (answer == wanted) emptyList() else listOf("$answer, not $wanted")
        }
        if (expected.stringOrNull("adjustment") == "link_taken") {
            // The server keeps the first link. The device never picks one: it must see that both cannot stay.
            return if (result.rule == "C3") emptyList() else listOf("${result.rule}, not C3")
        }
        return buildList {
            if (result.violation != null) add("breaks ${result.violation}")
            addAll(PlannerFixtures.differences(expected, result.after, exactTombstones = true))
            expected.stringOrNull("adjustment")?.let { code -> if (result.adjustments.none { it.code == code }) add("no $code") }
            result.adjustments.forEach { if (result.after.rows.getValue(it.key)[it.field] != it.value) add("${it.code} has another value than the row") }
            expected["progress"]?.jsonObject?.let { progress ->
                val reached = result.after.progress(progress.string("id"))
                if (reached != progress.getValue("hundredths").jsonPrimitive.long) add("progress is $reached")
            }
        }
    }

    /** The fixtures give the merged values, so every unit is an update from the stored one. */
    private fun PlannerChange.add(before: PlannerState, change: JsonObject) {
        val key = RowKey(PlannerFixtures.entity(change.string("entity")), change.string("id"))
        when (change.string("action")) {
            "create" -> create(key, change.getValue("values").jsonObject)
            "delete" -> delete(key, change.stringOrNull("replaced_by"))
            else -> {
                val values = change.getValue("values").jsonObject
                val units = values.keys.map { requireNotNull(MergeUnits.holding(key.entity, it)) { "$it cannot be updated" } }
                units.distinct().forEach { unit ->
                    update(key, unit.name, UnitChange(unit.valueIn(before.rows.getValue(key)), unit.valueIn(values)))
                }
            }
        }
    }

    /** The goal's progress as the Goals screen shows it. */
    private fun PlannerState.progress(id: String): Long {
        val goal = rows.getValue(RowKey(SyncEntity.GOAL, id))
        val linked = rows.filter { (key, task) -> key.entity == SyncEntity.TASK && task.text("goal_id") == id }.values
        val summary = GoalSummary(
            goal = Goal(
                id = GoalId(id),
                name = goal.string("name"),
                kind = checkNotNull(GoalKind.fromId(goal.string("kind"))),
                target = GoalAmount(checkNotNull(goal.number("target_hundredths"))),
                current = GoalAmount(checkNotNull(goal.number("current_hundredths"))),
                unit = goal.text("unit"),
                createdAt = Instant.DISTANT_PAST,
                updatedAt = Instant.DISTANT_PAST,
            ),
            linkedCount = linked.size,
            completedCount = linked.count { it.isSet("completed_at") },
        )
        return summary.progress.current.hundredths
    }
}
