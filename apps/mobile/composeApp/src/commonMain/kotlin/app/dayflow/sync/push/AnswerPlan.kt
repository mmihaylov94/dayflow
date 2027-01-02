package app.dayflow.sync.push

import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.IntendedOp
import app.dayflow.sync.conflict.RowSnapshot
import app.dayflow.sync.conflict.parentColumn
import app.dayflow.sync.conflict.parentEntity
import app.dayflow.sync.rows.ABSENT_CODES
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.DELETED
import app.dayflow.sync.rows.EntryDraft
import app.dayflow.sync.rows.FIELD_CONFLICT
import app.dayflow.sync.rows.LocalPlanner
import app.dayflow.sync.rows.Refusal
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.asked
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.operationsOf
import app.dayflow.sync.rows.unitChange
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.rules.changedUnits
import app.dayflow.sync.rules.mergeUnit
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.Adjustment
import app.dayflow.sync.wire.ChangeResult
import app.dayflow.sync.wire.ResultStatus
import app.dayflow.sync.wire.WireColumnCodec
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** The code of a notice that another device changed a row whose delete was refused (M5). */
internal const val CHANGED = "changed"

/** The code of a notice that another device completed or reopened a task the other way round (M18). */
internal const val COMPLETION_CHANGED = "completion_changed"

/** The [revision] the server gave this device's own change of a row that was at [previous], or null if it created it. */
internal class OwnRevision(val key: RowKey, val revision: Long, val previous: Long?) {
    /** Whether someone who had seen the row at [seen] has seen it at [revision] too, because nothing foreign lies between. */
    fun follows(seen: Long?): Boolean = previous == null || seen != null && previous <= seen
}

/** Refused changes that stay visible and wait in the outbox as entry [key] until they are retried or discarded. */
internal class Parking(val key: RowKey, val code: String, private val declared: JsonObject?, private val groupId: String?) {
    val txSeqs = LinkedHashSet<Long>()
    var ops: List<IntendedOp> = emptyList()

    fun draft() = EntryDraft(ConflictKind.INVALID, code, key, groupId = groupId, intent = IntendedChange(declared, ops, txSeqs).toJson())
}

/**
 * A task that was refused because another one has its place in the series. The row writer makes one of them give way; if it
 * could not, the change is parked, or for a change of an existing task kept as [draft].
 */
internal class TakenSlot(val key: RowKey, val seriesId: String, val date: String, val parking: Parking?, val draft: EntryDraft?)

/**
 * What the answer to a batch does, worked out before anything is written and in the order of the batch: a later operation
 * can depend on an earlier one that was refused. [local] is the device before the answer, [frozen] the batch's entries.
 *
 * Three things can become of a refused change. It leaves the outbox and an entry keeps it; it is released, to be sent
 * again after what it needs (a detach, the user's answer, a retry); or it is dropped without a word, when the user never
 * touched the row. A change of a row that the user has deleted since is one of the first two until that delete is applied,
 * because the row comes back when it is refused. Only a completion of a deleted task says nothing more: the task is back
 * as the other device has it, with the notice of its delete.
 */
internal class AnswerPlan(
    private val local: LocalPlanner,
    private val frozen: List<SyncOutboxEntity>,
    private val revision: Long,
    /** The deleted subtasks that Undo put back under another ID. */
    private val restored: Set<RowKey> = emptySet(),
    /** The transactions that an entry keeps from being sent. */
    private val parked: Set<Long> = emptySet(),
) {
    private val frozenSeqs = frozen.mapTo(HashSet()) { it.seq }
    private val byChange = frozen.groupBy { it.groupId ?: it.opId }

    // What the applier carries out.

    /** Entries that go back to the outbox. Every other frozen entry leaves it. */
    val released = LinkedHashSet<Long>()

    /** Waiting entries that have nothing left to change. */
    val dropped = LinkedHashSet<Long>()

    /**
     * Values that the server took from a later change of this batch, for the earlier changes of the same row that are sent
     * again: by entry, the stored values by column. Such a change starts and ends there, or it would undo the later one.
     */
    val overtaken = LinkedHashMap<Long, Map<String, String?>>()
    val ownRevisions = ArrayList<OwnRevision>()
    val drafts = ArrayList<EntryDraft>()

    /** Refused deletes of subtasks that Undo put back ([RestoredSubtasks.settle]). */
    val putBack = ArrayList<SyncOutboxEntity>()

    /** Refused deletes of subtasks that the user had changed before: each is here again, and its [released] changes with it. */
    val bringBack = ArrayList<SyncOutboxEntity>()
    val parkings = ArrayList<Parking>()
    val slots = ArrayList<TakenSlot>()

    /** Reminder shifts of refused planned days, by task. */
    val shifts = LinkedHashMap<RowKey, IntendedChange>()

    /** Rows to remove here that the server does not have and has no tombstone of. */
    val vanished = LinkedHashSet<RowKey>()

    /**
     * Rows that the user deleted and that the server does not have any more. Nothing refused of them needs a question, except
     * of a subtask that Undo brought back: what was asked about it stays readable.
     */
    val gone = LinkedHashSet<RowKey>()
    var needsResync = false
        private set

    /** The newest revision seen of rows that no returned row shows. */
    val known = LinkedHashMap<RowKey, Long>()
    lateinit var rows: List<ServerRow>
        private set
    lateinit var refusals: List<Refusal>
        private set

    // What the results so far say.

    /** The server's rows after the batch, as far as the answer shows them. */
    private val server = LinkedHashMap<RowKey, ServerRow>()

    /** Values the server rewrote in rows it did not return. */
    private val rewritten = LinkedHashMap<RowKey, MutableMap<String, JsonElement>>()

    private class RefusedUnit(val from: JsonElement) {
        val to = LinkedHashMap<String, JsonElement>()
    }

    /** Refused units. A second refusal of a unit keeps the first `from`: the value between them never reached the server. */
    private val refused = LinkedHashMap<RowKey, LinkedHashMap<String, RefusedUnit>>()

    /** Entries of refused units of rows that are deleted here, by row and unit. The writer sees no row to ask about. */
    private val asked = LinkedHashMap<RowKey, LinkedHashMap<String, EntryDraft>>()

    /** Refused creates that go with their row, with the code. */
    private val absent = LinkedHashMap<RowKey, String>()

    /** Rows whose create waits again, and rows a waiting change of this batch touches. */
    private val waitingCreates = HashSet<RowKey>()
    private val waitingRows = HashSet<RowKey>()
    private val parkingOf = HashMap<RowKey, Parking>()

    /** Rows that went with a refused create, and groups of this batch that one of them belongs to. */
    private val removed = HashSet<RowKey>()
    private val absorbed = HashSet<String>()

    /** Tasks whose generated create the server skipped, because another device had generated them first. */
    private val sharedOccurrences = HashSet<String>()

    /** The entries of the changes looked at so far. */
    private val answered = HashSet<Long>()

    suspend fun load() = local.load(frozen.mapNotNull { it.key }.toSet())

    suspend fun take(change: FrozenChange, result: ChangeResult) {
        answered += change.seqs
        when (result) {
            is ChangeResult.Op -> operation(change, change.ops.single(), result)
            is ChangeResult.Group -> group(change, result)
        }
    }

    suspend fun finish() {
        val seen = LinkedHashMap<RowKey, Long?>()
        ownRevisions.forEach { own ->
            val before = if (own.key in seen) seen[own.key] else local.state(own.key)?.knownRevision
            seen[own.key] = if (own.follows(before)) own.revision else before
        }
        rewritten.forEach { (key, values) -> showRewritten(key, values, seen[key] ?: local.state(key)?.knownRevision ?: 0) }
        seen.forEach { (key, revision) ->
            if (revision != null && revision != local.state(key)?.knownRevision && key !in server && local.row(key) != null) known[key] = revision
        }
        asked.forEach { (key, units) -> units.forEach { (unit, draft) -> if (!isChangedAgain(key, unit)) drafts += draft } }
        gone -= gone.filter { local.row(it) != null }.toSet() + restored
        vanished -= server.keys
        rows = server.values + vanished.map { ServerRow.Gone(it, revision, TombstoneReason.DELETED, null) }
        refusals = absent.map { (key, code) -> Refusal(key, code, emptyMap()) } + refused.flatMap { (key, units) ->
            units.values.flatMap { it.to.keys }.distinct().map { code ->
                Refusal(key, code, units.filterValues { code in it.to }.mapValues { (_, unit) -> UnitChange(unit.from, unit.to.getValue(code)) })
            }
        }
    }

    // The device's rows.

    private suspend fun waiting(key: RowKey): List<SyncOutboxEntity> = local.entries(key).filter { it.seq !in frozenSeqs && it.seq !in dropped }

    /** The user deleted the row after the batch was frozen, and the delete is still to be sent. */
    private suspend fun isBeingDeleted(key: RowKey): Boolean = local.row(key) == null && waiting(key).any { it.kind == DELETE }

    /** As [isBeingDeleted], or its delete is in this batch. */
    private suspend fun isAway(key: RowKey): Boolean = local.row(key) == null && local.entries(key).any { it.kind == DELETE }

    /**
     * Whether the refused [change] of subtask [key] can be sent again with its waiting delete, as one operation. The delete's
     * answer decides about both: when it is refused too, the change is merged with what the server has. A group that waits or a
     * delete in one keeps them apart, and so does an entry that keeps one of them from being sent. Then the change would only
     * be refused again, so it is asked about instead.
     */
    private suspend fun goesWithDelete(change: FrozenChange, key: RowKey): Boolean {
        if (key.entity != SyncEntity.TASK_ITEM || local.row(key) != null) return false
        val waiting = waiting(key)
        return waiting.lastOrNull()?.kind == DELETE && waiting.all { it.groupId == null } && (waiting + entriesOf(change)).none { it.txSeq in parked }
    }

    private fun columnsOfUnit(key: RowKey, unit: String): List<String> = MergeUnits.find(key.entity, unit)?.columns ?: listOf(unit)

    private suspend fun isUntouched(key: RowKey): Boolean = when (key.entity) {
        SyncEntity.TASK -> local.state(key)?.generatedUntouched == true
        SyncEntity.TASK_ITEM -> local.row(key)?.get("task_id")?.let { isUntouched(RowKey(SyncEntity.TASK, it)) } == true
        else -> false
    }

    /** A later change of the unit decides about it, and gets its own answer. */
    private suspend fun hasLaterChange(key: RowKey, unit: String): Boolean {
        val columns = columnsOfUnit(key, unit)
        return waiting(key).any { it.kind == UPDATE && it.columnName in columns }
    }

    /** As [hasLaterChange], with those of this batch that wait again. */
    private suspend fun isChangedAgain(key: RowKey, unit: String): Boolean {
        val columns = columnsOfUnit(key, unit)
        return hasLaterChange(key, unit) || local.entries(key).any { it.seq in released && it.kind == UPDATE && it.columnName in columns }
    }

    private fun entriesOf(change: FrozenChange): List<SyncOutboxEntity> = byChange.getValue(change.id)

    private fun List<SyncOutboxEntity>.areGenerated() = all { it.origin == WriteOrigin.GENERATED.id }

    // What the server has.

    private fun holds(row: ServerRow) {
        server[row.key] = row
    }

    /** An own change the server took is part of a row it returned earlier in the answer. */
    private fun applied(op: FrozenOp, revision: Long, previous: Long?) {
        ownRevisions += OwnRevision(op.key, revision, previous)
        when (op.kind) {
            CREATE -> if (op.key in server) op.values?.let { holds(ServerRow.Live(op.key, revision, it)) }
            else -> (server[op.key] as? ServerRow.Live)?.let { row ->
                val columns = op.sentUnits().flatMap { (unit, change) -> columnsOf(op.key, unit, change.to).entries.map { it.key to it.value } }
                holds(row.copy(revision = revision, values = JsonObject(row.values + columns)))
            }
        }
    }

    private fun columnsOf(key: RowKey, unit: String, value: JsonElement): WireValues =
        MergeUnits.find(key.entity, unit)?.columnsOf(value) ?: JsonObject(mapOf(unit to value))

    private fun FrozenOp.sentUnits(): Map<String, UnitChange> = units + shift?.let { mapOf(REMINDER to it) }.orEmpty()

    /** The server has the values that [op] gave [units], whether it took them or had them. */
    private suspend fun accepted(op: FrozenOp, units: Collection<String>) {
        refused[op.key]?.let { own -> units.forEach(own::remove) }
        asked[op.key]?.let { own -> units.forEach(own::remove) }
        if (op.kind != UPDATE) return
        val columns = op.sentUnits().filterKeys { it in units }.flatMap { (unit, change) -> columnsOf(op.key, unit, change.to).entries }
            .associate { (column, value) -> column to WireColumnCodec.toStored(op.key.entity, column, value) }
        local.entries(op.key).filter { it.seq in released && it.kind != DELETE }.forEach { entry ->
            val own = if (entry.kind == CREATE) columns else columns.filterKeys { it == entry.columnName }
            if (own.isNotEmpty()) overtaken[entry.seq] = overtaken[entry.seq].orEmpty() + own
        }
    }

    /** A unit without a change is not the user's: there is nothing to keep of it. */
    private fun refuse(key: RowKey, unit: String, change: UnitChange, code: String) {
        if (change.from == change.to) return
        val own = refused.getOrPut(key) { LinkedHashMap() }.getOrPut(unit) { RefusedUnit(change.from) }
        own.to[code] = change.to
    }

    /**
     * Keeps a refused [change] of a row that is away as a question (M3). The row can come back when the server refuses its
     * delete; when it takes the delete, the question goes ([gone]).
     */
    private fun ask(key: RowKey, unit: String, change: UnitChange, server: JsonElement?) {
        if (change.from == change.to || key.entity == SyncEntity.TASK && unit == COMPLETION) return
        asked.getOrPut(key) { LinkedHashMap() }[unit] = EntryDraft(ConflictKind.FIELD, FIELD_CONFLICT, key, unit, change.to, server)
    }

    /** As [ask], for [changes] that were not compared with the server's [row] one by one. What it has already is no question. */
    private fun askAbout(key: RowKey, changes: Map<String, UnitChange>, row: ServerRow.Live?) = changes.forEach { (unit, sent) ->
        val stored = row?.let { MergeUnits.find(key.entity, unit)?.valueIn(it.values) }
        if (row != null && mergeUnit(key.entity, unit, row.values, sent).outcome == UnitOutcome.NOOP) asked[key]?.remove(unit)
        else ask(key, unit, sent, stored)
    }

    private suspend fun showRewritten(key: RowKey, values: Map<String, JsonElement>, seen: Long) {
        val row = local.row(key) ?: return
        val pending = local.entries(key).filter { it.seq !in frozenSeqs || it.seq in released }
        if (key in server || pending.any { it.kind == CREATE }) return
        val before = pending.filter { it.kind == UPDATE }.distinctBy { it.columnName }.associate { it.columnName.orEmpty() to it.fromValue }
        val taken = refused[key].orEmpty().flatMap { (unit, change) -> columnsOf(key, unit, change.from).entries.map { it.key to it.value } }
        holds(ServerRow.Live(key, seen, JsonObject(wireOf(key.entity, row.values + before) + taken + values)))
    }

    // Changes that wait again.

    private suspend fun release(change: FrozenChange, entries: List<SyncOutboxEntity> = entriesOf(change)) {
        entries.forEach { entry ->
            released += entry.seq
            val key = checkNotNull(entry.key)
            waitingRows += key
            if (entry.kind == CREATE) waitingCreates += key
        }
    }

    /** Whether the server refused [change] only because it does not have what an earlier, waiting change makes. */
    private suspend fun needsWaitingChange(change: FrozenChange): Boolean = parentThatWaits(change) != null ||
        entriesOf(change).any { it.key in waitingRows }

    private suspend fun parentThatWaits(change: FrozenChange): RowKey? {
        if (waitingCreates.isEmpty()) return null
        return entriesOf(change).firstNotNullOfOrNull { entry ->
            referencesOf(entry.toPending(if (entry.kind == CREATE) local.image(entry.seq) else emptyMap()), entry.intent).firstOrNull { it in waitingCreates }
        }
    }

    private suspend fun waitAgain(change: FrozenChange, code: String) {
        val parking = parentThatWaits(change)?.let { parkingOf[it] }
        // A row takes the answer of the row it belongs to, and shares its entry.
        if (parking != null && parking.code == code && change.ops.single().kind == CREATE) park(change, parking) else release(change)
    }

    private suspend fun park(change: FrozenChange, parking: Parking) {
        val entries = entriesOf(change)
        release(change)
        parking.txSeqs += entries.map { it.txSeq }
        parking.ops += operationsOf(local, entries)
        entries.filter { it.kind == CREATE }.forEach { parkingOf[checkNotNull(it.key)] = parking }
    }

    private suspend fun parkingFor(change: FrozenChange, code: String): Parking {
        val first = entriesOf(change).first()
        val declared = first.asked?.let { JsonObject(wireIntent(it) - CHAIN_REVISION) }
        return Parking(change.ops.first().key, code, declared, first.groupId).also { park(change, it) }
    }

    // Single operations.

    private suspend fun operation(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op) {
        // The server's row can hold another device's values where it did not take this change whole.
        if (result.revision != null && (result.status == ResultStatus.APPLIED || result.status == ResultStatus.ADJUSTED) && op.kind != DELETE) {
            applied(op, result.revision, result.previousRevision)
        }
        if (op.kind == CREATE && op.key.entity == SyncEntity.TASK && result.status == ResultStatus.NOOP && isGenerated(change)) sharedOccurrences += op.key.id
        when {
            result.status == ResultStatus.REJECTED -> refusedOperation(change, op, result, result.code ?: UNKNOWN)
            op.kind == DELETE -> deleted(op, result.revision)
            // Also when the row is deleted by now: the delete then goes with the create and its base, not with the unsent change.
            isUnseen(change, op, result) -> return release(change)
            op.kind == CREATE && isBeingDeleted(op.key) -> {
                val changes = changesOf(op)
                return result.conflicts.forEach { (unit, server) -> changes[unit]?.let { ask(op.key, unit, it, server) } }
            }
            else -> {
                result.row?.let(::holds)
                if (result.status == ResultStatus.CONFLICT) conflict(change, op, result) else accepted(op, op.sentUnits().keys)
                // The server has the generated parent, but not this copied subtask.
                if (op.kind == CREATE && result.status == ResultStatus.NOOP && result.row == null) vanished += op.key
            }
        }
        adjustments(change, result.adjustments)
    }

    private fun isGenerated(change: FrozenChange) = entriesOf(change).any { it.kind == CREATE && it.origin == WriteOrigin.GENERATED.id }

    /**
     * Whether the server answered a subtask's create without a look at what the user made of it: it skips every one in the
     * batch of a generated task that it has. That answer fits a copy as it was generated. What the user made or changed is
     * sent again, and the server decides about it then, because the task's create has its answer and is in no later batch.
     */
    private fun isUnseen(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op): Boolean {
        if (op.kind != CREATE || op.key.entity != SyncEntity.TASK_ITEM || result.status != ResultStatus.NOOP) return false
        val values = op.values ?: return false
        if (values.text("task_id") !in sharedOccurrences) return false
        val base = op.base
        return when {
            isGenerated(change) && base != null -> changedUnits(op.key.entity, base, values).isNotEmpty()
            else -> !isGenerated(change) || !entriesOf(change).areGenerated()
        }
    }

    private suspend fun deleted(op: FrozenOp, revision: Long?) {
        gone += op.key
        // What waits of the row's changes has nothing left to change, and would only fail the rest of its group.
        released -= local.entries(op.key).filter { it.kind == UPDATE }.map { it.seq }.toSet()
        holds(ServerRow.Gone(op.key, revision ?: this.revision, TombstoneReason.DELETED, op.values?.text("replaced_by")))
    }

    /** A create of a row that exists is merged as an update from its base (M7). */
    private fun changesOf(op: FrozenOp): Map<String, UnitChange> {
        val base = op.base
        val values = op.values
        return if (op.kind == CREATE && base != null && values != null) changedUnits(op.key.entity, base, values) else op.sentUnits()
    }

    private suspend fun conflict(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op) {
        val key = op.key
        val changes = changesOf(op)
        val conflicts = result.conflicts.associate { it.unit to it.server }
        accepted(op, changes.keys - conflicts.keys)
        if (key in waitingRows) {
            // The change before it has not been sent. It started from that one's value, so it waits for it again.
            val columns = conflicts.keys.flatMap { columnsOfUnit(key, it) }
            return release(change, entriesOf(change).filter { it.kind == UPDATE && it.columnName in columns })
        }
        if (op.kind == UPDATE && !change.isGroup && goesWithDelete(change, key)) {
            // Not a change that waits for another one: a group of this batch gets its answer as always.
            released += entriesOf(change).filter { entry -> conflicts.keys.any { entry.columnName in columnsOfUnit(key, it) } }.map { it.seq }
            return
        }
        val isAway = isAway(key)
        conflicts.forEach { (unit, server) ->
            val sent = changes[unit] ?: return@forEach
            if (key.entity == SyncEntity.TASK && unit == COMPLETION) {
                refuse(key, unit, sent, REFUSED)
                completionNotice(key, sent, server, change)
            } else {
                refuse(key, unit, sent, FIELD_CONFLICT)
                if (isAway) ask(key, unit, sent, server)
            }
        }
        val shift = op.shift
        if (shift != null && SCHEDULE in conflicts) {
            refuse(key, REMINDER, shift, REFUSED)
            shifts[key] = IntendedChange(null, listOf(IntendedOp(key, UPDATE, mapOf(SCHEDULE to op.units.getValue(SCHEDULE), REMINDER to shift))))
        }
    }

    /** M18: one tap does it again. */
    private suspend fun completionNotice(key: RowKey, sent: UnitChange, server: JsonElement, change: FrozenChange, declared: JsonObject? = null) {
        if (sent.from == sent.to || isBeingDeleted(key) || hasLaterChange(key, COMPLETION)) return
        drafts += EntryDraft(
            ConflictKind.NOTICE, COMPLETION_CHANGED, key, COMPLETION, sent.to, server,
            groupId = change.id.takeIf { change.isGroup }, intent = declared?.let { IntendedChange(it, emptyList()).toJson() },
        )
    }

    private suspend fun refusedOperation(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op, code: String) {
        val key = op.key
        when {
            op.kind == CREATE && isBeingDeleted(key) -> {
                val row = (result.current + listOfNotNull(result.row)).firstOrNull { it.key == key } as? ServerRow.Live
                if (row == null) {
                    // M6: both sides removed it. Only the delete is left to send.
                    val delete = waiting(key).last { it.kind == DELETE }
                    dropped += waiting(key).filter { it.kind != DELETE && it.seq < delete.seq }.map { it.seq }
                } else {
                    // Only the merge with the server's row was refused (M7), and that row can come back.
                    askAbout(key, changesOf(op), row)
                }
            }
            key in removed -> Unit
            needsWaitingChange(change) -> waitAgain(change, code)
            op.kind == CREATE -> refusedCreate(change, op, result, code)
            op.kind == DELETE -> refusedDelete(change, op, result, code)
            else -> refusedUpdate(change, op, result, code)
        }
    }

    /** The tombstone in the answer is the row's own, or, when `current` names other rows, that of its parent. */
    private fun tombstones(op: FrozenOp, result: ChangeResult.Op) {
        val parents = result.current.filter { it.key != op.key }
        parents.forEach(::holds)
        if (parents.isEmpty()) result.tombstone?.let { holds(ServerRow.Gone(op.key, it.revision, it.reason, it.replacedBy)) }
    }

    private suspend fun refusedCreate(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op, code: String) {
        val key = op.key
        when {
            code == DELETED -> {
                tombstones(op, result)
                if (!isUnchangedSeed(change, op)) absent[key] = code
            }
            code == "already_generated" || code == SERIES_ENDED && isUntouched(key) -> absent[key] = code
            code == SERIES_ENDED -> {
                release(change)
                drafts += EntryDraft(ConflictKind.ENDED, code, key)
            }
            code == NATURAL_KEY && result.row != null && result.row.key != key -> {
                holds(result.row)
                release(change)
                val parking = Parking(key, code, null, null).apply {
                    txSeqs += entriesOf(change).map { it.txSeq }
                    ops += operationsOf(local, entriesOf(change))
                }
                slots += TakenSlot(key, op.values?.text("series_id").orEmpty(), op.values?.text("occurrence_date").orEmpty(), parking, null)
            }
            code == INVARIANT -> {
                result.current.forEach(::holds)
                val later = remove(change, listOf(key))
                drafts += invariantEntry(change, key, result.rule, entriesOf(change) + later, result.current, listOf(key))
            }
            // The row stays visible, and so does every code this version does not know.
            else -> parkings += parkingFor(change, code)
        }
    }

    private fun isUnchangedSeed(change: FrozenChange, op: FrozenOp): Boolean {
        val base = op.base ?: return false
        return entriesOf(change).any { it.kind == CREATE && it.origin == WriteOrigin.SEED.id } &&
            changedUnits(op.key.entity, base, op.values ?: return false).isEmpty()
    }

    private suspend fun refusedDelete(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op, code: String) {
        val key = op.key
        when (code) {
            "not_found" -> {
                gone += key
                return
            }
            DELETED -> return deleted(op, result.tombstone?.revision)
        }
        (result.current + listOfNotNull(result.row)).forEach(::holds)
        if (server[key] !is ServerRow.Live) needsResync = true
        // What was sent with the delete did not arrive either.
        val changes = entriesOf(change).filter { it.kind == UPDATE }
        val delete = entriesOf(change).last { it.kind == DELETE }
        if (key in restored) {
            release(change, changes)
            putBack += delete
            return
        }
        if (code == CHANGED && changes.isNotEmpty() && hasTask(delete)) {
            release(change, changes)
            bringBack += delete
        } else {
            askAbout(key, unitChanges(key, changes.filter { it.origin != WriteOrigin.GENERATED.id }), server[key] as? ServerRow.Live)
        }
        drafts += when (code) {
            CHANGED -> EntryDraft(ConflictKind.NOTICE, CHANGED, key)
            INVARIANT -> invariantEntry(change, key, result.rule, entriesOf(change), result.current, emptyList())
            else -> EntryDraft(ConflictKind.INVALID, code, key, intent = intentOf(key, null, entriesOf(change)))
        }
    }

    private fun unitChanges(key: RowKey, updates: List<SyncOutboxEntity>): Map<String, UnitChange> = MergeUnits.of(key.entity)
        .mapNotNull { unit -> unitChange(key.entity, unit, updates.filter { it.columnName in unit.columns })?.let { unit.name to it } }.toMap()

    /** Whether [delete] is one of a subtask whose task is still here. */
    private suspend fun hasTask(delete: SyncOutboxEntity): Boolean = delete.key?.entity == SyncEntity.TASK_ITEM &&
        local.image(delete.seq)["task_id"]?.let { local.row(RowKey(SyncEntity.TASK, it)) } != null

    private suspend fun refusedUpdate(change: FrozenChange, op: FrozenOp, result: ChangeResult.Op, code: String) {
        val key = op.key
        val entries = entriesOf(change)
        when {
            code == DELETED || code == "not_found" -> {
                if (code == DELETED) tombstones(op, result)
                // It lives on under another parent, which only a snapshot shows.
                if (result.row is ServerRow.Live) {
                    needsResync = true
                    // Not the parent it was to have: that one is gone.
                    if (isAway(key)) askAbout(key, op.sentUnits() - parentColumn(key.entity).orEmpty(), result.row)
                }
                lost(change, op, code)
            }
            goesWithDelete(change, key) -> {
                result.current.filter { it.key == key }.forEach(::holds)
                released += entries.map { it.seq }
            }
            code == NATURAL_KEY && !isAway(key) && result.row != null && result.row.key != key && SERIES_LINK in op.units -> {
                holds(result.row)
                refuse(key, SERIES_LINK, op.units.getValue(SERIES_LINK), code)
                // Only the place was refused. The rest of the change is sent again on its own.
                val place = entries.filter { it.columnName in LINK_COLUMNS }
                release(change, entries - place.toSet())
                val to = columnsOf(key, SERIES_LINK, op.units.getValue(SERIES_LINK).to)
                val draft = EntryDraft(ConflictKind.INVALID, code, key, intent = intentOf(key, null, place))
                slots += TakenSlot(key, to.text("series_id").orEmpty(), to.text("occurrence_date").orEmpty(), null, draft)
            }
            else -> {
                (result.current + listOfNotNull(result.row)).filter { it.key == key || code == INVARIANT }.forEach(::holds)
                op.sentUnits().forEach { (unit, sent) -> refuse(key, unit, sent, REFUSED) }
                drafts += if (code == INVARIANT) invariantEntry(change, key, result.rule, entries, result.current, emptyList())
                else EntryDraft(ConflictKind.INVALID, code, key, intent = intentOf(key, null, entries))
                // The answer to its delete brings a row that is away.
                if (key !in server && !isAway(key)) needsResync = true
            }
        }
    }

    /** The delete of a subtask forgets the value, because an Undo would show it as the server's. */
    private fun refusedBeforeDelete(op: FrozenOp) {
        if (op.kind == UPDATE && op.key.entity == SyncEntity.TASK_ITEM) op.sentUnits().forEach { (unit, sent) -> refuse(op.key, unit, sent, REFUSED) }
    }

    /** The server does not have the row of an update. The writer keeps what the user changed in a Deleted entry. */
    private suspend fun lost(change: FrozenChange, op: FrozenOp, code: String) {
        val isOwn = !entriesOf(change).filter { it.key == op.key }.areGenerated() && op.sentUnits().values.any { it.from != it.to }
        if (isOwn) op.sentUnits().forEach { (unit, sent) -> refuse(op.key, unit, sent, code) } else vanished += op.key
    }

    private suspend fun invariantEntry(
        change: FrozenChange, key: RowKey, rule: String?, entries: List<SyncOutboxEntity>, current: List<ServerRow>, created: List<RowKey>,
    ): EntryDraft {
        val declared = entriesOf(change).first().asked
        val shown = current.filterIsInstance<ServerRow.Live>().associate { it.key to it.values } + snapshotOf(created)
        return EntryDraft(
            ConflictKind.INVARIANT, rule ?: INVARIANT, key, snapshot = RowSnapshot(key, shown), groupId = change.id.takeIf { change.isGroup },
            intent = intentOf(key, declared, entries),
        )
    }

    private suspend fun snapshotOf(keys: Collection<RowKey>): Map<RowKey, WireValues> =
        keys.mapNotNull { key -> local.row(key)?.let { key to wireOf(key.entity, it.values) } }.toMap()

    private suspend fun intentOf(key: RowKey, declared: String?, entries: List<SyncOutboxEntity>): JsonObject {
        val asked = declared?.let { JsonObject(wireIntent(it) - CHAIN_REVISION) }
        return IntendedChange(asked, operationsOf(local, entries.distinctBy { it.seq })).toJson()
    }

    /**
     * Takes the refused creates of [change] out of the planner with everything that cannot stay without them: later changes
     * of the rows, rows created under them, and whole groups that one of them belongs to, except deletes, which only lose a
     * member that is done. Returns the entries behind [change] that the user should not lose.
     */
    private suspend fun remove(change: FrozenChange, created: Collection<RowKey>): List<SyncOutboxEntity> {
        val queue = ArrayDeque(created)
        val taken = LinkedHashMap<Long, SyncOutboxEntity>()
        val outside = LinkedHashSet<RowKey>()
        fun takeEntry(entry: SyncOutboxEntity) {
            taken[entry.seq] = entry
            if (entry.seq !in frozenSeqs) dropped += entry.seq
            if (entry.kind == CREATE) queue += checkNotNull(entry.key)
        }
        while (queue.isNotEmpty()) {
            val key = queue.removeFirst()
            if (!removed.add(key)) continue
            if (local.row(key) != null) vanished += key
            val isBeingDeleted = isBeingDeleted(key)
            local.entries(key).filter { it.seq !in answered && it.seq !in taken && it.seq !in dropped }.forEach { entry ->
                val group = entry.groupId
                if (group == null || readJson(entry.intent.orEmpty())?.text("kind") == "delete") {
                    // The delete is sent in every case (M6).
                    if (entry.kind != DELETE || !isBeingDeleted) takeEntry(entry)
                    return@forEach
                }
                if (group in byChange) absorbed += group
                local.groupEntries(group).forEach { member ->
                    takeEntry(member)
                    // Nothing in this answer shows the server's value of what a waiting group changed elsewhere.
                    if (group !in byChange && member.kind != CREATE) outside += checkNotNull(member.key)
                }
            }
            val under = local.children(key) + if (key.entity == SyncEntity.TASK_SERIES) local.occurrences(key) else emptySet()
            queue += under.filter { child -> local.entries(child).any { it.kind == CREATE && it.seq !in answered } }
        }
        if (outside.any { it !in removed }) needsResync = true
        return taken.values.filter { !isDerived(it) }.sortedBy { it.seq }
    }

    /** Generated and never touched: it can be made again, so it is not worth an entry. */
    private suspend fun isDerived(entry: SyncOutboxEntity): Boolean {
        val key = checkNotNull(entry.key)
        return entry.origin == WriteOrigin.GENERATED.id && (key.entity != SyncEntity.TASK && key.entity != SyncEntity.TASK_ITEM || isUntouched(key))
    }

    // Groups.

    private suspend fun group(change: FrozenChange, result: ChangeResult.Group) {
        val entries = entriesOf(change)
        val declared = entries.first().intent?.let(::readJson)
        if (result.status != ResultStatus.REJECTED && result.status != ResultStatus.CONFLICT) {
            acceptedGroup(change, result, declared)
            adjustments(change, result.adjustments, declared)
            return
        }
        val code = result.code ?: UNKNOWN
        if (result.errors.any { it.code == TOO_LARGE }) {
            parkings += parkingFor(change, UNSYNCABLE)
        } else if (needsWaitingChange(change)) {
            release(change)
        } else {
            refusedGroup(change, result, declared, code)
        }
    }

    private suspend fun acceptedGroup(change: FrozenChange, result: ChangeResult.Group, declared: JsonObject?) {
        val written = result.rows.associateBy { it.key }
        val isConversion = declared?.text("kind") == "convert"
        change.ops.forEach { op ->
            val row = written[op.key]
            when {
                // The source moved elsewhere or is gone (D-94); the answer does not say which.
                op.kind == DELETE && row == null && isConversion -> needsResync = true
                op.kind == DELETE -> deleted(op, row?.revision)
                else -> {
                    if (row != null) applied(op, row.revision, row.previousRevision)
                    accepted(op, op.sentUnits().keys)
                    // Another device generated the same row first, perhaps with other values.
                    if (op.kind == CREATE && row == null && entriesOf(change).areGenerated()) needsResync = true
                }
            }
        }
    }

    private suspend fun refusedGroup(change: FrozenChange, result: ChangeResult.Group, declared: JsonObject?, code: String) {
        val entries = entriesOf(change)
        val kind = declared?.text("kind")
        val returned = (result.current + result.chain).onEach(::holds).associateBy { it.key }
        val isKnown = code in KNOWN_CODES
        // Of a series whose delete was refused, only the rows that stood in the way are returned.
        val isComplete = isKnown && change.ops.none { it.kind == DELETE && it.key.entity == SyncEntity.TASK_SERIES }
        fun isLive(key: RowKey) = returned[key] is ServerRow.Live
        fun isGone(key: RowKey) = returned[key] is ServerRow.Gone || isComplete && key !in returned

        if (returned.isEmpty() && !isKnown) needsResync = true
        if (change.ops.any { it.kind != CREATE && it.key !in returned && !isComplete }) needsResync = true

        val (deleting, present) = change.ops.partition { isBeingDeleted(it.key) }
        deleting.filter { it.kind == CREATE && !isLive(it.key) }.forEach { op ->
            dropped += waiting(op.key).filter { it.kind != DELETE }.map { it.seq }
        }
        deleting.filter { !isGone(it.key) }.forEach { op ->
            refusedBeforeDelete(op)
            // Its other changes have the entry of the group.
            if (kind in PLAIN_GROUPS && op.kind == UPDATE) askAbout(op.key, op.sentUnits(), returned[op.key] as? ServerRow.Live)
        }
        if (kind == "delete") change.ops.filter { it.kind == DELETE && isGone(it.key) }.forEach { gone += it.key }
        val created = present.filter { it.kind == CREATE && !isLive(it.key) }.map { it.key }
        if (isKnown && entries.areGenerated()) {
            // M25: derived rows, unless the user changed one since. The writer looks at that.
            created.forEach { absent[it] = "already_generated" }
            return
        }
        val updates = present.filter { it.kind == UPDATE && it.key !in removed }
        val members = change.ops.mapTo(HashSet()) { it.key }
        suspend fun belongsToGoneRow(key: RowKey): Boolean {
            val column = parentColumn(key.entity)?.takeIf { key.entity in CHILDREN } ?: return false
            val parent = RowKey(parentEntity(key.entity) ?: return false, local.row(key)?.get(column) ?: return false)
            return returned[parent] is ServerRow.Gone || parent in members && parent !in created && isGone(parent)
        }
        if (kind != "delete" && change.id !in absorbed && updates.size + created.size > 0 && updates.all { isGone(it.key) } && created.all { belongsToGoneRow(it) }) {
            // M4: nothing is left to apply it to. The entry has the whole row with what the user made of it.
            updates.forEach { lost(change, it, if (it.key in returned) DELETED else "not_found") }
            created.forEach { absent[it] = DELETED }
            return
        }
        updates.forEach { op ->
            if (isGone(op.key)) vanished += op.key else op.sentUnits().forEach { (unit, sent) -> refuse(op.key, unit, sent, REFUSED) }
        }
        val isAbsorbed = change.id in absorbed
        val later = remove(change, created)
        if (isAbsorbed || present.isEmpty()) return

        val own = entries.filter { entry -> present.any { it.key == entry.key } } + later
        val key = updates.firstOrNull()?.key ?: created.firstOrNull() ?: present.first().key
        val snapshot = snapshotOf(created + later.mapNotNull { it.key }.filter { it in removed }).takeIf { it.isNotEmpty() }?.let { RowSnapshot(key, it) }
        fun entry(entryKind: ConflictKind, intent: JsonObject) =
            EntryDraft(entryKind, code, key, snapshot = snapshot, groupId = change.id, intent = intent)
        val asked = entries.first().intent
        when {
            !isKnown -> drafts += entry(ConflictKind.INVALID, intentOf(key, asked, own))
            code == INVARIANT -> drafts += invariantEntry(change, key, result.rule, own, result.current, snapshot?.rows?.keys.orEmpty().toList())
            kind == "delete" -> {
                val root = change.ops.filter { it.kind == DELETE }.minByOrNull { if (it.key.entity in CHILDREN) CHILD_RANK else it.key.entity.ordinal } ?: return
                // Gone elsewhere too: what the user wanted is done.
                if (isGone(root.key)) return
                drafts += EntryDraft(
                    ConflictKind.NOTICE, CHANGED, root.key, groupId = change.id,
                    intent = IntendedChange(asked?.let { JsonObject(wireIntent(it) - CHAIN_REVISION) }, emptyList()).toJson(),
                )
            }
            else -> {
                val completed = updates.firstOrNull { kind == COMPLETION && it.key.entity == SyncEntity.TASK && COMPLETION in it.units }
                val current = completed?.let { returned[it.key] as? ServerRow.Live }
                val sent = completed?.units?.get(COMPLETION)
                val merged = if (current != null && sent != null) mergeUnit(SyncEntity.TASK, COMPLETION, current.values, sent) else null
                if (completed != null && sent != null && merged?.outcome == UnitOutcome.CONFLICT) {
                    completionNotice(completed.key, sent, merged.value, change, declared)
                } else {
                    drafts += entry(ConflictKind.SERIES, intentOf(key, asked, own))
                }
            }
        }
    }

    // Values the server rewrote.

    private suspend fun adjustments(change: FrozenChange, adjustments: List<Adjustment>, declared: JsonObject? = null) {
        if (adjustments.isEmpty()) return
        // Only a category the user chose is what they asked for; the app picks one for an unused category itself.
        val chosen = declared?.text("replacementId")?.takeIf { change.ops.any { it.kind == DELETE && it.key.entity == SyncEntity.CATEGORY } }
        adjustments.forEach { adjustment ->
            val key = adjustment.key
            if (isBeingDeleted(key)) return@forEach
            val unit = MergeUnits.holding(key.entity, adjustment.field)?.name ?: adjustment.field
            val asWished = adjustment.code == "category_replaced" && chosen != null && adjustment.value.text == chosen ||
                adjustment.code == "goal_deleted" && unlinksFromDeletedGoal(change, key)
            if (!asWished && !hasLaterChange(key, unit)) {
                drafts += EntryDraft(
                    ConflictKind.NOTICE, adjustment.code, key, adjustment.field, asked(change, key, unit, adjustment.field), adjustment.value,
                    groupId = change.id.takeIf { change.isGroup },
                )
            }
            val values = mutableMapOf(adjustment.field to adjustment.value)
            // A linked item has no check of its own (C3).
            if (adjustment.field == "linked_task_id" && adjustment.value != JsonNull) values["checked_at"] = JsonNull
            val row = server[key]
            if (row is ServerRow.Live) holds(row.copy(values = JsonObject(row.values + values)))
            else if (row == null) rewritten.getOrPut(key) { LinkedHashMap() } += values
        }
    }

    /** Whether [change] deletes a goal and takes task [key] off it. The server names every such link, also this device's own. */
    private fun unlinksFromDeletedGoal(change: FrozenChange, key: RowKey): Boolean = change.ops.any { op ->
        val link = op.units["goal_id"]?.takeIf { op.key == key && it.to == JsonNull }
        link != null && change.ops.any { it.kind == DELETE && it.key == RowKey(SyncEntity.GOAL, link.from.text.orEmpty()) }
    }

    private fun asked(change: FrozenChange, key: RowKey, unit: String, field: String): JsonElement? {
        val op = change.ops.firstOrNull { it.key == key } ?: return null
        return op.values?.get(field) ?: op.units[unit]?.let { columnsOf(key, unit, it.to)[field] }
    }

    private companion object {
        const val COMPLETION = "completion"
        const val SERIES_LINK = "series_link"
        val LINK_COLUMNS = setOf("series_id", "occurrence_date")
        const val NATURAL_KEY = "natural_key_conflict"
        const val SERIES_ENDED = "series_ended"
        const val INVARIANT = "invariant_conflict"
        const val TOO_LARGE = "too_large"
        const val UNKNOWN = "unknown"

        /** A refusal whose entry is stored here; the writer only moves later changes on. */
        const val REFUSED = "refused"

        /** Refusals of a well-formed group. Every other code, `invalid` included, says the change itself is wrong. */
        val KNOWN_CODES = ABSENT_CODES + setOf(CHANGED, NATURAL_KEY, INVARIANT, "chain_changed", "group_conflict", FIELD_CONFLICT)
        val CHILDREN = setOf(SyncEntity.TASK_ITEM, SyncEntity.SERIES_ITEM, SyncEntity.LIST_ITEM)
        const val CHILD_RANK = 100

        /** Groups that hold ordinary changes of single values. In every other kind they mean nothing without the rest. */
        val PLAIN_GROUPS = setOf("edit", "content")
    }
}
