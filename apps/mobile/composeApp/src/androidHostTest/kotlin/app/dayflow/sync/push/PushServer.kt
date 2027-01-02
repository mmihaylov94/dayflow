package app.dayflow.sync.push

import app.dayflow.contract.Evaluated
import app.dayflow.contract.PlannerFixtures
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.ServerInvariants
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.rules.changedUnits
import app.dayflow.sync.rules.freeCategoryName
import app.dayflow.sync.rules.isSet
import app.dayflow.sync.rules.isTrue
import app.dayflow.sync.rules.mergeDependent
import app.dayflow.sync.rules.mergeUnit
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.resolveReferences
import app.dayflow.sync.rules.sameCaptured
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.Adjustment
import app.dayflow.sync.wire.Tombstone
import app.dayflow.task.categoryNameKey
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Answers a push for [account] by the rules of the backend's `operations.ts`, with the device's own merge and
 * invariant rules, which the contract's fixtures check. [PushAnswerConformanceTest] checks these answers against the
 * fixtures too. [force] can make the server refuse a change with a code of its own.
 */
internal class PushServer(val account: PlannerServer) {
    var force: (JsonObject) -> JsonObject? = { null }

    private class Entry(val row: ServerRow.Live?, val gone: ServerRow.Gone?)

    private sealed interface Prep {
        class Reject(val code: String, val row: ServerRow.Live? = null, val gone: ServerRow.Gone? = null) : Prep
        class Skip(val row: ServerRow.Live? = null) : Prep
        class Change(val values: WireValues?, val merged: Boolean, val conflicts: Map<String, JsonElement> = emptyMap(), val row: ServerRow.Live? = null) : Prep
    }

    private class Op(val json: JsonObject) {
        val key = RowKey(SyncEntity.entries.single { it.wire == json.text("entity") }, checkNotNull(json.text("id")))
        val kind = json.text("kind")
        val values = (json["values"] as? JsonObject)?.let { if ("replaced_by" in it) it else PlannerFixtures.complete(key.entity, it) }
        val base = (json["base"] as? JsonObject)?.let { PlannerFixtures.complete(key.entity, it) }
        val fields = (json["fields"] as? JsonObject).orEmpty().mapValues { it.value.jsonObject }
        val isGenerated = json.text("origin") == "generated"
        fun to(unit: String): JsonElement? = fields[unit]?.get("to")
    }

    private class Outcome(val code: String?, val rule: String?, val adjustments: List<Adjustment>, val written: Set<RowKey>)

    private var initial: Map<RowKey, ServerRow> = emptyMap()
    private var revision = 0L
    private var wrote = false
    private val taskCreates = HashMap<String, Triple<String, String?, Boolean>>()

    fun push(body: JsonObject): JsonObject {
        initial = LinkedHashMap(account.rows)
        revision = account.lastRevision + 1
        wrote = false
        taskCreates.clear()
        val results = body.getValue("changes").jsonArray.map { it.jsonObject }.map { change ->
            force(change)?.let { return@map JsonObject(mapOf("status" to JsonPrimitive("rejected")) + change.filterKeys { it == "opId" || it == "groupId" } + it) }
                ?: if ("groupId" in change) group(change) else operation(change)
        }
        if (wrote) account.lastRevision = revision
        return JsonObject(
            mapOf(
                "accountId" to JsonPrimitive(ACCOUNT), "dataGeneration" to JsonPrimitive(account.generation),
                "revision" to JsonPrimitive(account.lastRevision), "results" to JsonArray(results),
            ),
        )
    }

    private fun entry(key: RowKey) = account.rows[key].let { Entry(it as? ServerRow.Live, it as? ServerRow.Gone) }

    fun state() = PlannerState(
        account.rows.values.filterIsInstance<ServerRow.Live>().associate { it.key to it.values },
        account.rows.values.filterIsInstance<ServerRow.Gone>().associate { it.key to Tombstone(it.reason, it.revision, it.replacedBy) },
    )

    private fun merge(key: RowKey, row: ServerRow.Live, units: Map<String, UnitChange>, shift: UnitChange?, merged: Boolean): Prep {
        val values = LinkedHashMap<String, JsonElement>()
        val conflicts = LinkedHashMap<String, JsonElement>()
        var schedule = UnitOutcome.CONFLICT
        units.forEach { (name, change) ->
            val result = mergeUnit(key.entity, name, row.values, change)
            if (name == SCHEDULE) schedule = result.outcome
            if (result.outcome == UnitOutcome.APPLIED) values += checkNotNull(MergeUnits.find(key.entity, name)).columnsOf(result.value)
            if (result.outcome == UnitOutcome.CONFLICT) conflicts[name] = result.value
        }
        if (shift != null) {
            val stored = row.values.getValue(REMINDER)
            when (mergeDependent(schedule, stored, shift)) {
                UnitOutcome.APPLIED -> values[REMINDER] = shift.to
                UnitOutcome.CONFLICT -> conflicts[REMINDER] = stored
                else -> Unit
            }
        }
        return Prep.Change(values.takeIf { it.isNotEmpty() }?.let(::JsonObject), merged, conflicts, row)
    }

    private fun prepare(op: Op): Prep {
        val (row, gone) = entry(op.key).let { it.row to it.gone }
        val before = initial[op.key] as? ServerRow.Live
        return when (op.kind) {
            CREATE -> when {
                row == null -> Prep.Change(op.values, merged = false)
                op.base == null -> Prep.Skip(row)
                else -> changedUnits(op.key.entity, op.base, checkNotNull(op.values)).let { if (it.isEmpty()) Prep.Skip(row) else merge(op.key, row, it, null, merged = true) }
            }
            UPDATE -> when {
                row != null -> {
                    val shift = (op.fields[SCHEDULE]?.get("dependent") as? JsonObject)?.get(REMINDER)?.change()
                    merge(op.key, row, op.fields.mapValues { it.value.change() }, shift, merged = false)
                }
                gone == null -> Prep.Reject("not_found")
                op.fields.keys == setOf("sort_key") -> Prep.Skip()
                else -> Prep.Reject("deleted", gone = gone)
            }
            else -> {
                val base = op.json.number("baseRevision")
                when {
                    row == null && gone?.reason == TombstoneReason.DELETED -> Prep.Skip()
                    row == null && gone == null && base != null -> Prep.Reject("not_found")
                    row == null -> Prep.Change(null, merged = false)
                    base != null && before != null && before.revision > base -> Prep.Reject("changed", row)
                    base == null && !sameCaptured(op.key.entity, row.values, checkNotNull(op.base)) -> Prep.Reject("changed", row)
                    else -> Prep.Change(null, merged = false)
                }
            }
        }
    }

    private fun JsonElement.change() = UnitChange(jsonObject.getValue("from"), jsonObject.getValue("to"))

    /** All of [changes] or none. A null value deletes the row. */
    private fun apply(changes: List<Pair<Op, WireValues?>>): Outcome {
        val before = state()
        val rows = LinkedHashMap(before.rows)
        val tombstones = LinkedHashMap(before.tombstones)
        val touched = LinkedHashSet<TouchedUnit>()
        val adjustments = ArrayList<Adjustment>()
        // As the backend's `update`: what a goal's delete unlinks follows from the links that are there, and is an adjustment.
        val deletesGoal = changes.any { (op, _) -> op.kind == DELETE && op.key.entity == SyncEntity.GOAL }
        fun refuse(code: String, rule: String? = null) = Outcome(code, rule, emptyList(), emptySet())
        changes.forEach { (op, values) ->
            val key = op.key
            when {
                op.kind == DELETE -> {
                    if (rows.remove(key) != null || op.json["baseRevision"] == JsonNull || key in before.tombstones) {
                        tombstones[key] = Tombstone(TombstoneReason.DELETED, revision, op.values?.text("replaced_by"))
                        touched += MergeUnits.allOf(key)
                    }
                }
                op.kind == CREATE && key !in rows -> {
                    val row = checkNotNull(values)
                    val series = row.text("series_id")?.let { RowKey(SyncEntity.TASK_SERIES, it) }
                    val date = row.text("occurrence_date").orEmpty()
                    val reached = series?.let { (initial[it] as? ServerRow.Live)?.values?.text(GENERATED_THROUGH) }
                    if (key.entity == SyncEntity.TASK && op.isGenerated && op.json.isTrue("untouched") && reached != null && date <= reached) return refuse("already_generated")
                    if (tombstones[key]?.reason == TombstoneReason.DELETED) return refuse("deleted")
                    val end = series?.let { rows[it]?.text("until_date") }
                    if (key.entity == SyncEntity.TASK && end != null && date > end && !row.isSet("completed_at")) return refuse("series_ended")
                    rows[key] = row
                    tombstones -= key
                    touched += MergeUnits.allOf(key)
                }
                else -> {
                    if (key !in rows) return refuse("not_found")
                    if (op.kind == CREATE && (changes.size > 1)) return refuse("group_conflict")
                    rows[key] = JsonObject(rows.getValue(key) + values.orEmpty().filterNot { (column, value) -> deletesGoal && column == "goal_id" && value == JsonNull })
                    values.orEmpty().keys.mapNotNull { MergeUnits.holding(key.entity, it) }.forEach { touched += TouchedUnit(key, it.name) }
                }
            }
        }
        touched.filter { it.unit == "link" && it.key in rows }.map { it.key }.forEach { key ->
            val asked = rows.getValue(key).text(LINK) ?: return@forEach
            val stored = before.rows[key]?.text(LINK)?.takeIf { RowKey(SyncEntity.TASK, it) in rows }
            val isTaken = rows.any { (other, row) -> other != key && row.text(LINK) == asked }
            if (asked == stored || stored == null && !isTaken) return@forEach
            val link = stored?.let(::JsonPrimitive) ?: JsonNull
            rows[key] = JsonObject(rows.getValue(key) + (LINK to link) + ("checked_at" to (before.rows[key]?.get("checked_at") ?: JsonNull)))
            adjustments += Adjustment(key, "link_taken", LINK, link)
        }
        touched.filter { it.key.entity == SyncEntity.CATEGORY && it.unit == "name" && it.key in rows }.map { it.key }.forEach { key ->
            val taken = rows.filterKeys { it.entity == SyncEntity.CATEGORY && it != key }.values.map { categoryNameKey(checkNotNull(it.text("name"))) }
            val name = JsonPrimitive(freeCategoryName(checkNotNull(rows.getValue(key).text("name")), taken.toSet()))
            if (name == rows.getValue(key)["name"]) return@forEach
            rows[key] = JsonObject(rows.getValue(key) + ("name" to name))
            adjustments += Adjustment(key, "name_taken", "name", name)
        }
        val resolved = resolveReferences(PlannerState(rows, tombstones))
        val evaluated = Evaluated(before, resolved.state, adjustments + resolved.adjustments, ServerInvariants.check(before, resolved.state, touched))
        evaluated.code?.let { return refuse(it, evaluated.rule) }
        val written = LinkedHashSet<RowKey>()
        resolved.state.rows.forEach { (key, values) ->
            if (before.rows[key] == values) return@forEach
            written += key
            account.rows[key] = ServerRow.Live(key, revision, values)
        }
        tombstones.forEach { (key, tombstone) ->
            if (before.tombstones[key] == tombstone) return@forEach
            written += key
            account.rows[key] = ServerRow.Gone(key, revision, tombstone.reason, tombstone.replacedBy)
        }
        if (written.isNotEmpty()) wrote = true
        return Outcome(null, null, evaluated.adjustments, written)
    }

    private fun previous(key: RowKey): JsonElement = (initial[key] as? ServerRow.Live)?.let { JsonPrimitive(it.revision) } ?: JsonNull

    private fun operation(change: JsonObject): JsonObject {
        val id = "opId" to change.getValue("opId")
        fun result(status: String, vararg members: Pair<String, JsonElement?>) =
            JsonObject(mapOf(id, "status" to JsonPrimitive(status)) + members.mapNotNull { (name, value) -> value?.let { name to it } })
        val op = Op(change)
        fun answer(): JsonObject {
            if (op.kind == CREATE && op.key.entity == SyncEntity.TASK_ITEM) {
                val task = checkNotNull(op.values?.text("task_id"))
                val parent = taskCreates[task]
                if (parent?.first == "rejected") {
                    val gone = entry(RowKey(SyncEntity.TASK, task)).gone?.takeIf { parent.second == "deleted" }
                    return result("rejected", "code" to JsonPrimitive(parent.second), "tombstone" to gone?.marker(), "current" to gone?.let { JsonArray(listOf(it.wire())) })
                }
                if (parent?.first == "noop" && parent.third) return result("noop", "row" to entry(op.key).row?.wire())
            }
            val prep = prepare(op)
            if (prep is Prep.Reject) return result("rejected", "code" to JsonPrimitive(prep.code), "tombstone" to prep.gone?.marker(), "row" to prep.row?.wire())
            if (prep is Prep.Skip) return result("noop", "row" to prep.row?.wire())
            prep as Prep.Change
            val isEmpty = op.kind == UPDATE && prep.values == null || prep.merged && prep.values == null
            val outcome = if (isEmpty) Outcome(null, null, emptyList(), emptySet()) else apply(listOf(op to prep.values))
            if (outcome.code != null) return refused(op, outcome, ::result)
            val hasWritten = outcome.written.isNotEmpty()
            val first = prep.conflicts.entries.firstOrNull()
            val status = when {
                first != null -> "conflict"
                outcome.adjustments.isNotEmpty() -> "adjusted"
                hasWritten -> "applied"
                else -> "noop"
            }
            return result(
                status,
                "code" to if (first != null) JsonPrimitive("field_conflict") else outcome.adjustments.firstOrNull()?.let { JsonPrimitive(it.code) },
                "field" to first?.let { JsonPrimitive(it.key) }, "server" to first?.value,
                "conflicts" to prep.conflicts.takeIf { it.isNotEmpty() }?.let { all ->
                    JsonArray(all.map { (unit, value) -> JsonObject(mapOf("field" to JsonPrimitive(unit), "server" to value)) })
                },
                "revision" to JsonPrimitive(revision).takeIf { hasWritten },
                "previousRevision" to previous(op.key).takeIf { hasWritten && (op.kind != CREATE || prep.merged) },
                "adjustments" to outcome.adjustments.wire(),
                "row" to account.rows[op.key]?.wire()?.takeIf { status != "applied" || prep.merged },
            )
        }
        return answer().also {
            if (op.kind == CREATE && op.key.entity == SyncEntity.TASK) taskCreates[op.key.id] = Triple(checkNotNull(it.text("status")), it.text("code"), op.isGenerated)
        }
    }

    private fun refused(op: Op, outcome: Outcome, result: (String, Array<out Pair<String, JsonElement?>>) -> JsonObject): JsonObject {
        val code = "code" to JsonPrimitive(outcome.code)
        val rule = "rule" to outcome.rule?.let(::JsonPrimitive)
        val (row, gone) = entry(op.key).let { it.row to it.gone }
        return when (outcome.code) {
            "natural_key_conflict" -> {
                val link = if (op.kind == CREATE) op.values else op.to("series_link") as? JsonObject
                val owner = account.rows.values.filterIsInstance<ServerRow.Live>().firstOrNull {
                    it.key != op.key && it.key.entity == SyncEntity.TASK && it.values["series_id"] == link?.get("series_id") && it.values["occurrence_date"] == link?.get("occurrence_date")
                }
                result("rejected", arrayOf(code, "existingId" to owner?.let { JsonPrimitive(it.key.id) }, "row" to owner?.wire()))
            }
            "invariant_conflict" -> result("rejected", arrayOf(code, rule, "current" to JsonArray(listOfNotNull((row ?: gone)?.wire()))))
            "deleted" -> {
                if (gone != null) return result("rejected", arrayOf(code, "tombstone" to gone.marker()))
                val parent = parents(listOf(op)).firstOrNull()
                result("rejected", arrayOf(code, rule, "tombstone" to parent?.marker(), "current" to parent?.let { JsonArray(listOf(it.wire())) }, "row" to row?.wire()))
            }
            else -> result("rejected", arrayOf(code, rule, "row" to row?.wire()))
        }
    }

    private fun parents(ops: List<Op>): List<ServerRow.Gone> = ops.mapNotNull { op ->
        val (entity, column) = PARENTS[op.key.entity] ?: return@mapNotNull null
        val id = op.values?.text(column) ?: op.to(column)?.text ?: entry(op.key).row?.values?.text(column) ?: return@mapNotNull null
        entry(RowKey(entity, id)).gone
    }.distinct()

    private fun live(condition: (ServerRow.Live) -> Boolean) = account.rows.values.filterIsInstance<ServerRow.Live>().filter(condition)

    private fun group(change: JsonObject): JsonObject {
        val id = "groupId" to change.getValue("groupId")
        val intent = change.getValue("intent").jsonObject
        val kind = intent.text("kind")
        val ops = change.getValue("changes").jsonArray.map { Op(it.jsonObject) }
        fun rowsOf(own: List<Op>) = own.mapNotNull { account.rows[it.key] }
        fun reject(code: String, rule: String? = null, rows: List<ServerRow> = rowsOf(ops)): JsonObject {
            val current = (rows + if (code == "deleted") parents(ops) else emptyList()).distinctBy { it.key }
            val chains = ops.filter { it.key.entity == SyncEntity.TASK_SERIES }.mapNotNull { (it.values ?: entry(it.key).row?.values)?.text("chain_id") }.toSet()
            val pieces = live { it.key.entity == SyncEntity.TASK_SERIES && it.values.text("chain_id") in chains }
            val chain = pieces + live { task -> task.key.entity == SyncEntity.TASK && pieces.any { it.key.id == task.values.text("series_id") } }
            return JsonObject(
                listOfNotNull(
                    id, "status" to JsonPrimitive("rejected"), "code" to JsonPrimitive(code), rule?.let { "rule" to JsonPrimitive(it) },
                    "current" to JsonArray(current.map { it.wire() }), ("chain" to JsonArray(chain.map { it.wire() })).takeIf { kind == "series" },
                ).toMap(),
            )
        }
        val answer = evaluate(kind, intent, ops, ::reject) ?: JsonObject(mapOf(id, "status" to JsonPrimitive("applied")))
        ops.filter { it.kind == CREATE && it.key.entity == SyncEntity.TASK }
            .forEach { taskCreates[it.key.id] = Triple(checkNotNull(answer.text("status")), answer.text("code"), it.isGenerated) }
        return JsonObject(answer + id)
    }

    /** Null when every member already is as it asks. */
    private fun evaluate(kind: String?, intent: JsonObject, ops: List<Op>, reject: (String, String?, List<ServerRow>) -> JsonObject): JsonObject? {
        fun members() = ops.mapNotNull { account.rows[it.key] }
        val deleting = ops.filter { it.kind == DELETE }.map { it.key }.toSet()
        val noops = HashSet<String?>()
        val passCreates = kind == "schedule" || kind == "convert"
        val preps = ops.map { op ->
            if (op.kind == CREATE && op.key.entity == SyncEntity.TASK_ITEM && op.values?.text("task_id") in noops) return@map op to null
            val prep = prepare(op)
            if (prep is Prep.Skip && op.kind == CREATE && op.key.entity == SyncEntity.TASK && op.isGenerated && !passCreates) noops += op.key.id
            op to prep
        }
        // Gone, or moved to another task since: the item is left alone.
        fun isSource(op: Op, prep: Prep?) = kind == "convert" && op.kind == DELETE && op.key.entity == SyncEntity.TASK_ITEM && prep != null &&
            (prep is Prep.Skip || prep is Prep.Reject && prep.code == "not_found" ||
                entry(op.key).row.let { it != null && it.values.text("task_id") != intent.text("sourceTaskId") })
        fun cleansUp(op: Op): Boolean = op.fields.isNotEmpty() && op.fields.all { (unit, change) ->
            val from = change.getValue("from")
            when (unit) {
                "category_id" -> RowKey(SyncEntity.CATEGORY, from.text.orEmpty()) in deleting
                "goal_id" -> RowKey(SyncEntity.GOAL, from.text.orEmpty()) in deleting
                "series_link" -> RowKey(SyncEntity.TASK_SERIES, from.jsonObject.text("series_id").orEmpty()) in deleting
                "link" -> RowKey(SyncEntity.TASK, from.jsonObject.text(LINK).orEmpty()) in deleting
                else -> false
            }
        }
        fun isRedundant(op: Op, prep: Prep?) = prep is Prep.Reject &&
            (prep.code == "not_found" && op.kind == DELETE || kind == "delete" && op.kind == UPDATE && prep.code != "changed" && cleansUp(op))
        fun openConflicts(op: Op, prep: Prep.Change): Map<String, JsonElement> = prep.conflicts.filter { (unit, server) ->
            val from = op.fields[unit]?.get("from")
            when {
                kind == "delete" && unit == "category_id" && RowKey(SyncEntity.CATEGORY, from?.text.orEmpty()) in deleting -> false
                kind == "delete" && unit == "goal_id" && RowKey(SyncEntity.GOAL, from?.text.orEmpty()) in deleting -> false
                kind == "schedule" && unit == "link" && server.jsonObject.text(LINK)?.let { entry(RowKey(SyncEntity.TASK, it)).row } != null -> false
                else -> true
            }
        }
        val isSatisfied = preps.all { (op, prep) ->
            prep == null || prep is Prep.Skip || isSource(op, prep) || isRedundant(op, prep) ||
                prep is Prep.Change && op.kind == UPDATE && prep.values == null && openConflicts(op, prep).isEmpty() ||
                prep is Prep.Change && prep.merged && prep.values == null && prep.conflicts.isEmpty()
        }
        if (isSatisfied) return null
        if (kind == "series") {
            val chains = ops.filter { it.key.entity == SyncEntity.TASK_SERIES }
                .mapNotNull { (initial[it.key] as? ServerRow.Live)?.values?.text("chain_id") ?: it.values?.text("chain_id") }.toSet()
            val newest = initial.values.filterIsInstance<ServerRow.Live>().filter { it.key.entity == SyncEntity.TASK_SERIES && it.values.text("chain_id") in chains }.maxOfOrNull { it.revision } ?: 0
            if (newest > (intent.number(CHAIN_REVISION) ?: 0)) return reject("chain_changed", null, members())
        }
        val changes = ArrayList<Pair<Op, WireValues?>>()
        val failed = LinkedHashSet<RowKey>()
        preps.forEach { (op, prep) ->
            when {
                prep == null || isSource(op, prep) || isRedundant(op, prep) -> Unit
                prep is Prep.Reject -> failed += op.key
                prep is Prep.Skip -> if (op.kind == CREATE && passCreates && prep.row != null) changes += op to op.values
                prep is Prep.Change -> {
                    val open = openConflicts(op, prep)
                    val passed = if (kind == "schedule") prep.conflicts.keys - open.keys else emptySet()
                    val values = JsonObject(prep.values.orEmpty() + passed.flatMap { op.to(it)?.jsonObject?.entries.orEmpty().map { (name, value) -> name to value } })
                    if (open.isNotEmpty()) failed += op.key
                    else if (op.kind == DELETE) changes += op to null
                    else if (values.isNotEmpty()) changes += op to values
                }
            }
        }
        if (kind == "delete") {
            val parents = deleting.filter { it.entity == SyncEntity.TASK || it.entity == SyncEntity.LIST || it.entity == SyncEntity.TASK_SERIES }
            fun children(parent: RowKey) = live { row -> PARENTS[row.key.entity]?.let { (entity, column) -> entity == parent.entity && row.values.text(column) == parent.id } == true }
            val series = parents.filter { it.entity == SyncEntity.TASK_SERIES }.map { it.id }
            val detached = ops.filter { it.kind == UPDATE && (it.to("series_link") as? JsonObject)?.text("series_id").let { to -> to !in series } && "series_link" in it.fields }.map { it.key }
            val uncovered = live { it.key.entity == SyncEntity.TASK && it.values.text("series_id") in series && it.key !in deleting && it.key !in detached }
            val families = parents.mapNotNull { entry(it).row }.flatMap { listOf(it) + children(it.key) }
            if (failed.isNotEmpty() || families.any { it.key !in deleting } || uncovered.isNotEmpty()) {
                val shown = if (series.isEmpty()) members() else failed.mapNotNull { account.rows[it] }
                return reject("changed", null, (shown + families + uncovered + uncovered.flatMap { children(it.key) }).distinctBy { it.key })
            }
        } else if (failed.isNotEmpty()) {
            return reject("group_conflict", null, members())
        }
        if (changes.isEmpty()) return null
        val outcome = apply(changes)
        if (outcome.code != null) return reject(outcome.code, outcome.rule, members())
        val own = ops.map { it.key }.distinct().filter { it in outcome.written }
        return JsonObject(
            listOfNotNull(
                "status" to JsonPrimitive(if (outcome.adjustments.isEmpty()) "applied" else "adjusted"),
                outcome.adjustments.firstOrNull()?.let { "code" to JsonPrimitive(it.code) },
                outcome.adjustments.wire()?.let { "adjustments" to it },
                ("revision" to JsonPrimitive(revision)).takeIf { outcome.written.isNotEmpty() },
                "rows" to JsonArray(own.map { key ->
                    val deleted = account.rows[key] is ServerRow.Gone
                    JsonObject(
                        key.wire() + mapOf("revision" to JsonPrimitive(revision), "previousRevision" to previous(key)) +
                            if (deleted) mapOf("deleted" to JsonPrimitive(true)) else emptyMap(),
                    )
                }),
            ).toMap(),
        )
    }

    private fun RowKey.wire(): Map<String, JsonElement> = mapOf("entity" to JsonPrimitive(entity.wire), "id" to JsonPrimitive(id))

    private fun ServerRow.wire(): JsonObject = JsonObject(
        key.wire() + ("revision" to JsonPrimitive(revision)) + when (this) {
            is ServerRow.Live -> mapOf("values" to values)
            is ServerRow.Gone -> mapOf("deleted" to JsonPrimitive(true)) + marker().filterKeys { it != "revision" }
        },
    )

    private fun ServerRow.Gone.marker() = JsonObject(
        mapOf("reason" to JsonPrimitive(reason.name.lowercase()), "revision" to JsonPrimitive(revision)) + listOfNotNull(replacedBy?.let { "replacedBy" to JsonPrimitive(it) }),
    )

    private fun List<Adjustment>.wire(): JsonArray? = takeIf { it.isNotEmpty() }?.let { all ->
        JsonArray(all.map { JsonObject(it.key.wire() + mapOf("code" to JsonPrimitive(it.code), "field" to JsonPrimitive(it.field), "value" to it.value)) })
    }

    private companion object {
        const val LINK = "linked_task_id"
        val PARENTS = mapOf(
            SyncEntity.TASK_ITEM to (SyncEntity.TASK to "task_id"),
            SyncEntity.SERIES_ITEM to (SyncEntity.TASK_SERIES to "series_id"),
            SyncEntity.LIST_ITEM to (SyncEntity.LIST to "list_id"),
        )
    }
}
