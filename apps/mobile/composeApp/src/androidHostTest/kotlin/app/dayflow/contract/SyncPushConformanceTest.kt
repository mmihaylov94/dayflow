package app.dayflow.contract

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.PlannerState
import kotlin.test.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The push cases that concern merging and rules (`conformance/sync-push.json`), run through the device's rules: each
 * change must get the status, code, rule, conflicts, unit outcomes, adjustments and row the server gives it. Revisions
 * count only as "something was written". A case is run unless it is listed with the reason why it is not about these rules.
 */
class SyncPushConformanceTest {
    private val pushElsewhere = mapOf(
        "The format and the limits of a request: the batch builder (S4a) makes it, the result applier (S4b) handles `invalid`." to listOf(
            "A dependent anywhere but schedule, with another column, or beside a reminder unit is invalid per op",
            "An unknown kind, restore, an unknown entity or a bad column is invalid per op and the rest applies",
            "A group with one invalid member is rejected whole and the next op still applies",
            "group-too-large: a group over the member limit is rejected invalid/too_large and the unrelated operations apply",
            "intent-too-large: a group whose intent is over the size limit is rejected invalid/too_large and the unrelated operations apply",
        ),
        "Known revisions of a chain or of a deleted row, which the batch builder sends (S4a) and the result applier keeps (S4b)." to listOf(
            "A series group on a chain that moved is rejected chain_changed and returns the chain",
            "Create, then delete in a later batch with the acknowledged revision",
            "A delete after another device edited the row is rejected changed and returns the row",
            "A delete after the device own earlier update in the same batch compares with the pre-batch revision",
            "M3: a convert group whose source item was edited in place is rejected group_conflict with the source row and no new task",
        ),
        "What a delete group must cover (M5, D-178): the server decides, the result applier writes `current` (S4b)." to listOf(
            "A delete group that leaves a live child is rejected changed with the parent and its children",
            "series-delete-unseen-generated-unbumped: a live occurrence the device never saw makes the whole-series delete changed, and nothing is written",
            "series-delete-unseen-generated-bumped: an occurrence generated elsewhere, with the series revision bumped, also makes the group changed",
            "series-delete-unseen-edited: an occurrence the user edited on another device is uncovered",
            "series-delete-unseen-completed: a completed occurrence is a live row and must be covered",
            "series-delete-unseen-with-items: the checklist items of an uncovered occurrence are returned with it",
            "series-delete-known-edited-elsewhere: a covered occurrence whose base is stale is changed and returned in current",
            "series-delete-with-unrelated: a changed series delete does not stop the unrelated operations of the batch",
            "series-delete-detach-conflict: a covered occurrence detached by the group but moved to another date elsewhere makes the group " +
                "changed and is returned in current",
        ),
        "A change of a row that is gone: a Deleted entry, or nothing for a position or an unlink (SR, S4b)." to listOf(
            "A delete group of a parent and its children writes tombstones and a later sort_key edit is a noop",
            "Deleting twice is a noop, an update of a deleted row is rejected deleted with the tombstone",
            "An update or delete of an unknown row is rejected not_found",
            "A delete group skips an update of a row that is already gone and still deletes the parent",
        ),
        "The order in which the server judges a create (section 9): S4b handles the answer, S9 skips such a create in a replay." to listOf(
            "A null-base delete of an unknown ID writes a tombstone and a later create of that ID is rejected deleted",
            "A generated occurrence at or before the series cutoff is rejected already_generated",
            "A deleted generated occurrence does not reappear",
            "A new series and its generated occurrences in one batch all apply (F7)",
            "A checklist item under a rejected generated parent takes the parent rejection with its tombstone",
            "A checklist item under an already_generated parent is rejected already_generated",
        ),
        "The server keeps the first link or leaves a moved source alone (M17, D-94); S4b writes its answer." to listOf(
            "M17: a schedule group whose list item is linked to another live task saves the task and answers link_taken",
            "M3: a convert group whose source item moved to another task saves the new task and leaves the item alone",
            "M3: a convert group whose source item never existed saves the new task and writes no tombstone for the source",
        ),
        "Transport, idempotency and protocol versions: the client (S1), the frozen batch (S4a) and the engine (S6)." to listOf(
            "A lost acknowledgement: the same batch replays the original response and changes nothing",
            "A batch with nothing written takes no revision and is still recorded for replay",
            "A protocol below the supported range is 426 and nothing is written",
            "A protocol above the supported range is 400 unsupported_protocol and nothing is written",
            "A data generation other than the stored one is 409 resetRequired with the generation and account",
            "protocol 2: an outcome goal raises the account and protocol 1 then needs an upgrade",
            "protocol 2: a batch frozen by protocol 1 replays its stored answer after the raise, with header 2 only",
        ),
    )

    /** No pull case merges or judges anything: the server's rows arrive already merged and are staged as they are. */
    private val pullElsewhere = mapOf(
        "Paging, the run's end and rows that arrive before their parent: the stager and the pull apply (S5)." to listOf(
            "pull-empty-account",
            "pull-first-sync-all-entities-ordered",
            "pull-revision-larger-than-page",
            "pull-multi-page",
            "pull-resume-same-params",
            "pull-repeated-edits-once",
            "pull-edit-then-delete",
            "pull-multi-entity-revision",
            "pull-new-parent-deferred-past-upto",
            "pull-row-beyond-upto-deferred",
            "pull-group-member-changed-after-upto",
        ),
        "Refused cursors and generations: the client (S1), the engine (S6) and the reset (S9)." to listOf(
            "pull-cursor-invalid",
            "pull-cursor-future",
            "pull-upto-future",
            "pull-generation-mismatch",
            "retention-cursor-below-horizon-resets",
        ),
        "The snapshot and the pull after it: the bootstrap (S9)." to listOf(
            "snapshot-empty",
            "snapshot-populated",
            "snapshot-deterministic-pages",
            "snapshot-page-ends-at-entity-end",
            "snapshot-empty-entity-in-middle",
            "snapshot-retained-tombstones",
            "snapshot-first-page-generation",
            "snapshot-concurrent-changes-catch-up-complete",
            "retention-reset-then-snapshot-catch-up",
        ),
    )

    @Test
    fun everyMergeAndRuleCaseGivesTheServersResult() =
        PlannerFixtures.runAll(PlannerFixtures.cases("sync-push.json"), pushElsewhere, ::problems)

    @Test
    fun everyPullCaseIsListed() =
        PlannerFixtures.runAll(PlannerFixtures.cases("sync-pull.json"), pullElsewhere) { listOf("is not run or listed") }

    private fun problems(case: JsonObject): List<String> = buildList {
        var state = PlannerFixtures.state(case["before"]?.jsonObject)
        case.getValue("steps").jsonArray.map { it.jsonObject }.forEachIndexed { step, content ->
            val changes = content.getValue("body").jsonObject.getValue("changes").jsonArray
            val expected = content.getValue("expect").jsonObject["results"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            check(expected.size == changes.size) { "step $step has no result for each change" }
            changes.forEachIndexed { index, change ->
                val answer = answer(state, change.jsonObject)
                addAll(expected[index].differences(answer, written = answer.after != state).map { "step $step, change $index: $it" })
                state = answer.after
            }
        }
        case["after"]?.jsonObject?.let { addAll(PlannerFixtures.differences(it, state, exactTombstones = false)) }
    }

    /** What the device's rules answer to one change, in the form of a push result. */
    private class Answer(val after: PlannerState, val result: JsonObject)

    private fun JsonObject.differences(answer: Answer, written: Boolean): List<String> = buildList {
        val expected = this@differences
        // What the server adds about revisions, other rows and the request; those are other slices' cases.
        val notCompared = setOf("opId", "groupId", "revision", "previousRevision", "rows", "current", "chain", "tombstone", "errors", "\$absent")
        (expected - notCompared).forEach { (name, value) ->
            if (!contains(value, answer.result[name])) add("$name is ${answer.result[name]}, not $value")
        }
        val absent = expected["\$absent"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        if ("revision" in expected && !written) add("nothing was written")
        if ("revision" in absent && written) add("something was written")
    }

    private fun answer(state: PlannerState, change: JsonObject): Answer {
        val isGroup = "groupId" in change
        val operations = if (isGroup) change.getValue("changes").jsonArray.map { it.jsonObject } else listOf(change)
        val pending = PlannerChange(state)
        try {
            if (!operations.all { pending.add(it) }) return refused(state, "changed", operations.first())
        } catch (e: IllegalArgumentException) {
            return refused(state, "invalid", operations.first())
        }
        if (isGroup && pending.conflicts.isNotEmpty()) return refused(state, "group_conflict", operations.first())
        val evaluated = pending.evaluate()
        if (evaluated.violation != null) {
            val own = operations.map { it.key }
            val other = evaluated.violation.keys.firstOrNull { it !in own && it.entity == SyncEntity.TASK }
            return refused(state, checkNotNull(evaluated.code), operations.first(), evaluated.rule, other)
        }
        val adjustments = evaluated.adjustments
        val conflict = pending.conflicts.entries.firstOrNull()
        val (status, code) = when {
            conflict != null -> "conflict" to "field_conflict"
            adjustments.isNotEmpty() -> "adjusted" to adjustments.first().code
            isGroup || evaluated.after != state -> "applied" to null
            else -> "noop" to null
        }
        val result = buildJsonObject {
            put("status", status)
            if (code != null) put("code", code)
            if (conflict != null) {
                put("field", conflict.key)
                put("server", conflict.value)
                put("conflicts", JsonArray(pending.conflicts.map { (unit, value) -> JsonObject(mapOf("field" to JsonPrimitive(unit), "server" to value)) }))
            }
            put("units", JsonObject(pending.outcomes.mapValues { JsonPrimitive(it.value.name.lowercase()) }))
            put("adjustments", JsonArray(adjustments.map { adjustment ->
                buildJsonObject {
                    put("entity", adjustment.key.entity.wire)
                    put("id", adjustment.key.id)
                    put("code", adjustment.code)
                    put("field", adjustment.field)
                    put("value", adjustment.value)
                }
            }))
            if (!isGroup) evaluated.after.row(change.key)?.let { put("row", it) }
        }
        return Answer(evaluated.after, result)
    }

    private fun refused(state: PlannerState, code: String, operation: JsonObject, rule: String? = null, other: RowKey? = null): Answer {
        val naturalKey = code == "natural_key_conflict"
        return Answer(state, buildJsonObject {
            put("status", "rejected")
            put("code", code)
            // The server names T6 by its code only.
            if (rule != null && !naturalKey) put("rule", rule)
            if (naturalKey) put("existingId", checkNotNull(other).id)
            state.row(if (naturalKey) checkNotNull(other) else operation.key)?.let { put("row", it) }
        })
    }

    private fun PlannerState.row(key: RowKey): JsonObject? = rows[key]?.let { values ->
        buildJsonObject {
            put("entity", key.entity.wire)
            put("id", key.id)
            put("values", values)
        }
    }

    private val JsonObject.key: RowKey
        get() = RowKey(SyncEntity.entries.single { it.wire == string("entity") }, string("id"))

    /** False when a delete finds another row than its base. */
    private fun PlannerChange.add(operation: JsonObject): Boolean {
        val key = operation.key
        when (val kind = operation.string("kind")) {
            "create" -> create(key, operation.getValue("values").jsonObject, operation["base"]?.jsonObject)
            "delete" -> return delete(key, operation["values"]?.jsonObject?.stringOrNull("replaced_by"), operation["base"]?.jsonObject)
            "update" -> operation.getValue("fields").jsonObject.forEach { (unit, change) ->
                val shift = change.jsonObject["dependent"]?.jsonObject?.getValue("reminder_at")
                update(key, unit, change.toUnitChange(), shift?.toUnitChange())
            }
            else -> error("Unknown kind $kind")
        }
        return true
    }

    private fun JsonElement.toUnitChange() = UnitChange(jsonObject.getValue("from"), jsonObject.getValue("to"))
}
