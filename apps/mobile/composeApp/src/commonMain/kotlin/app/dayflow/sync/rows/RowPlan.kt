package app.dayflow.sync.rows

import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.RowSnapshot
import app.dayflow.sync.conflict.parentColumn
import app.dayflow.sync.conflict.parentEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.MergeUnit
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.rules.freeCategoryName
import app.dayflow.sync.rules.mergeUnit
import app.dayflow.sync.rules.replacementOf
import app.dayflow.sync.wire.Tombstone
import app.dayflow.sync.wire.completed
import app.dayflow.task.categoryNameKey
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Refusals that say the server does not hold the row. */
internal val ABSENT_CODES = setOf(DELETED, "not_found", "already_generated", "series_ended")

internal const val FIELD_CONFLICT = "field_conflict"

/** An entry for the user, before it has an ID and a time. */
internal class EntryDraft(
    val kind: ConflictKind,
    val code: String,
    val key: RowKey,
    val unit: String? = null,
    val local: JsonElement? = null,
    val server: JsonElement? = null,
    val snapshot: RowSnapshot? = null,
    val groupId: String? = null,
    val intent: JsonObject? = null,
)

/** The change that pending [entries] of one unit make together, or null when they do not hold every column of it. */
internal fun unitChange(entity: SyncEntity, unit: MergeUnit, entries: List<SyncOutboxEntity>): UnitChange? {
    val first = entries.distinctBy { it.columnName }.associateBy { it.columnName }
    val last = entries.associateBy { it.columnName }
    if (!first.keys.containsAll(unit.columns)) return null
    fun side(value: (String) -> String?) =
        unit.valueIn(JsonObject(unit.columns.associateWith { wireOf(entity, it, value(it)) }))
    return UnitChange(side { first.getValue(it).fromValue }, side { last.getValue(it).toValue })
}

/**
 * What applying a set of server rows does to every row it reaches, worked out completely before anything is written. The
 * plan never writes; [RoomServerRowWriter] carries it out.
 *
 * [forced] are rows that must wait although their references exist, and [removed] the outbox entries (`seq`) that do not
 * stay because their change broke a rule. Both are found by looking at a finished plan, so the writer builds it again with
 * them until nothing is added.
 */
internal class RowPlan(
    private val local: LocalPlanner,
    private val set: Map<RowKey, ServerRow>,
    private val refusals: List<Refusal>,
    private val mayDefer: Boolean,
    /** Units whose later change became the refused one's undoing, so nothing is left to ask about. */
    private val undone: Set<TouchedUnit>,
    private val forced: Set<RowKey>,
    val removed: Set<Long>,
    /** Rows of which a child is in an open Deleted entry. The child could not come back without them. */
    private val lostParents: Set<RowKey> = emptySet(),
) {
    /** What happens to a server row. [SKIP]: a local delete is waiting for its answer. [KEEP]: the local create stays. */
    private enum class Status { WRITE, KEEP, SKIP, HOLD }

    private enum class Availability { PRESENT, GONE, DELETING, HELD, MISSING }

    private enum class Need { PARENT, VALUE, LINK }

    private class Reference(val column: String, val entity: SyncEntity, val need: Need)

    /** The rows whose state changes, with their state after it; null is a row that is removed. */
    val finals = LinkedHashMap<RowKey, StoredRow?>()

    /** Outbox entries to delete, with their images. */
    val drops = LinkedHashSet<Long>(removed)

    /** The rows whose complete server content the device shows after the apply. */
    val known = LinkedHashMap<RowKey, Long>()
    val tombstones = LinkedHashMap<RowKey, Tombstone>()

    /** Rows that were deleted on both sides, so the delete that waited here has nothing left to do. */
    val deletedTwice = LinkedHashSet<RowKey>()
    val held = LinkedHashSet<RowKey>()

    /** The server's rows that a local delete keeps from being shown, with their revisions. */
    val hidden = LinkedHashMap<RowKey, Long>()

    /** [held] rows that wait only for the answer to a local delete, which no other page and no snapshot can replace. */
    private val waiting = HashSet<RowKey>()
    val unresolved: Set<RowKey> get() = if (mayDefer) emptySet() else held - waiting

    /** Rows that turned out to need a wait; the plan has to be built again with them in `forced`. */
    val newHolds = LinkedHashSet<RowKey>()

    /** Local columns that change as the user's own, captured, change. */
    val captured = LinkedHashMap<RowKey, Map<String, String?>>()
    val drafts = ArrayList<EntryDraft>()

    /** A local change was taken back whose server value this set does not hold, so only a snapshot shows it. */
    var needsResync = false
        private set

    private val status = HashMap<RowKey, Status>()
    private val serverRows = HashMap<RowKey, StoredRow?>()
    private val refusedUnits: Map<RowKey, Set<String>> =
        refusals.groupBy({ it.key }, { it.units.keys }).mapValues { (_, units) -> units.flatten().toSet() }

    suspend fun build() {
        set.values.sortedBy { it.key.entity.ordinal }.forEach { row ->
            if (row is ServerRow.Live) {
                val current = local.row(row.key)
                serverRows[row.key] = storedOf(row.key.entity, row.values)?.let { StoredRow(it, current?.updatedAt ?: 0) }
            }
            status[row.key] = statusOf(row).also { if (it == Status.HOLD) held += row.key }
        }
        newHolds += set.keys.filter { status[it] == Status.WRITE && it.entity == SyncEntity.TASK_SERIES && set[it] is ServerRow.Gone && keepsHeldOccurrence(it) }
        if (newHolds.isNotEmpty()) return
        revertRemovedChanges()
        fieldConflicts()
        set.values.filter { status[it.key] == Status.WRITE }.sortedBy { it.key.entity.ordinal }
            .forEach { row -> if (row is ServerRow.Live) merge(row) }
        removals()
        if (newHolds.isNotEmpty()) return
        categoryNames()
        occurrenceSlots()
        listLinks()
        if (newHolds.isNotEmpty()) return
        danglingReferences()
    }

    // The rows as this plan sees them.

    /** The local row without the changes that do not stay. */
    suspend fun view(key: RowKey): StoredRow? = rowWithout(key, removed)

    /** The entries of [key] that this plan still keeps. */
    suspend fun kept(key: RowKey): List<SyncOutboxEntity> = local.entries(key).filter { it.seq !in drops }

    suspend fun final(key: RowKey): StoredRow? = if (key in finals) finals[key] else view(key)

    /** What the server holds as far as this device knows: its row in the set, or the local row without any pending change. */
    suspend fun serverView(key: RowKey): StoredRow? {
        val row = set[key]
        if (row != null && status[key] != Status.HOLD) return if (row is ServerRow.Live) serverRows[key] else null
        return rowWithout(key, local.entries(key).mapTo(HashSet()) { it.seq })
    }

    private suspend fun rowWithout(key: RowKey, without: Set<Long>): StoredRow? {
        val row = local.row(key)
        val all = local.entries(key)
        val (gone, rest) = all.partition { it.seq in without }
        if (gone.isEmpty()) return row
        if (gone.any { it.kind == CREATE } && rest.none { it.kind == CREATE }) return null
        if (row == null && rest.any { it.kind == DELETE }) return null
        val base = row ?: gone.lastOrNull { it.kind == DELETE }?.let { StoredRow(completed(key.entity, local.image(it.seq)), 0) } ?: return null
        val changes = gone.filter { it.kind == UPDATE }.mapNotNull { it.columnName }.distinct().associateWith { column ->
            val stays = rest.lastOrNull { it.columnName == column }
            if (stays != null) stays.toValue else all.first { it.columnName == column }.fromValue
        }
        return base.with(changes)
    }

    private suspend fun isBeingDeleted(key: RowKey): Boolean = view(key) == null && kept(key).any { it.kind == DELETE }

    private suspend fun hasPendingCreate(key: RowKey): Boolean = view(key) != null && kept(key).any { it.kind == CREATE }

    private suspend fun pendingUnit(key: RowKey, unit: MergeUnit): List<SyncOutboxEntity> =
        kept(key).filter { it.kind == UPDATE && it.columnName in unit.columns }

    /** Whether the value of [unit] is this device's own and not yet the server's. */
    private suspend fun isOwn(key: RowKey, unit: String): Boolean = hasPendingCreate(key) ||
        status[key] != Status.WRITE && unit in refusedUnits[key].orEmpty() || pendingUnit(key, MergeUnits.of(key.entity).single { it.name == unit }).isNotEmpty()

    /** Whether the server row gives [key] its [unit]. */
    private suspend fun isFromServer(key: RowKey, unit: String): Boolean = status[key] == Status.WRITE &&
        set[key] is ServerRow.Live && pendingUnit(key, MergeUnits.of(key.entity).single { it.name == unit }).isEmpty()

    /** The task's flag; a subtask is as untouched as its task. Rows without a flag count as touched. */
    private suspend fun isUntouched(key: RowKey): Boolean = when (key.entity) {
        SyncEntity.TASK -> local.state(key)?.generatedUntouched == true
        SyncEntity.TASK_ITEM -> (view(key) ?: local.row(key))?.get("task_id")?.let { isUntouched(RowKey(SyncEntity.TASK, it)) } == true
        else -> false
    }

    private suspend fun isUntouchedCreate(key: RowKey): Boolean =
        hasPendingCreate(key) && isUntouched(key) && kept(key).all { it.origin == WriteOrigin.GENERATED.id }

    /**
     * Whether removing [key] would lose something the user did that the server does not have. The place of a row that is
     * gone is no such thing (M10), nor is a delete (M6).
     */
    private suspend fun hasOwnContent(key: RowKey): Boolean {
        if (isUntouched(key)) return false
        val refused = refusals.any { it.key == key && (it.units.isEmpty() || it.units.keys.any { unit -> unit != "sort_key" }) }
        return refused || view(key) != null && kept(key).any {
            it.kind == CREATE || it.kind == UPDATE && it.columnName != "sort_key" && it.origin != WriteOrigin.GENERATED.id
        }
    }

    // 1. Which rows can be written.

    private suspend fun statusOf(row: ServerRow): Status {
        val key = row.key
        if (key in forced) return Status.HOLD
        if (row !is ServerRow.Live) return if (mustWait(row as ServerRow.Gone)) Status.HOLD else Status.WRITE
        if (isBeingDeleted(key)) {
            hidden[key] = row.revision
            return Status.SKIP
        }
        if (hasPendingCreate(key) && !isUntouchedCreate(key)) return Status.KEEP
        val values = serverRows[key] ?: return Status.HOLD
        var missing = false
        var deleting = false
        for (reference in REFERENCES[key.entity].orEmpty()) {
            val target = RowKey(reference.entity, values[reference.column] ?: continue)
            when (availability(target)) {
                Availability.PRESENT -> Unit
                // A replaced category or a deleted goal is rewritten; a row cannot stand without its parent.
                Availability.GONE -> if (reference.need == Need.PARENT) missing = true
                // The refused delete of a parent brings its children back with it. A row moved into a category or goal that
                // is being deleted waits: whichever way the server decides, its next answer settles the reference.
                Availability.DELETING -> when (reference.need) {
                    Need.PARENT -> return Status.SKIP
                    Need.VALUE -> deleting = true
                    Need.LINK -> Unit
                }
                Availability.HELD -> when {
                    reference.need == Need.LINK && !mayDefer -> Unit
                    target in waiting -> deleting = true
                    else -> missing = true
                }
                // A link to a task that never comes reads as unlinked.
                Availability.MISSING -> if (reference.need != Need.LINK || mayDefer) missing = true
            }
        }
        if (deleting && !missing) waiting += key
        return if (missing || deleting) Status.HOLD else Status.WRITE
    }

    private suspend fun availability(target: RowKey): Availability {
        val row = set[target]
        if (row != null) {
            return when (status[target]) {
                Status.HOLD -> Availability.HELD
                Status.SKIP -> Availability.DELETING
                else -> if (row is ServerRow.Live || survives(row as ServerRow.Gone)) Availability.PRESENT else Availability.GONE
            }
        }
        return when {
            isBeingDeleted(target) -> Availability.DELETING
            view(target) != null -> Availability.PRESENT
            local.tombstone(target) != null -> Availability.GONE
            else -> Availability.MISSING
        }
    }

    /** An account replace removed the row, but its ID may be used again, so a create that waits still applies (M22). */
    private suspend fun survives(row: ServerRow.Gone): Boolean = row.reason == TombstoneReason.REPLACED && hasPendingCreate(row.key)

    /** Whether the row must stay for now, because rows that this set does not change would lose what they refer to. */
    private suspend fun mustWait(row: ServerRow.Gone): Boolean {
        if (view(row.key) == null || survives(row)) return false
        return when (row.key.entity) {
            SyncEntity.CATEGORY -> mayDefer && replacementIsUnknown(row)
            // The server detaches or deletes the occurrences with their series, so these come at a newer revision.
            SyncEntity.TASK_SERIES -> local.occurrences(row.key).any { task ->
                view(task)?.get("series_id") == row.key.id && !hasPendingCreate(task) && task !in set
            }
            else -> false
        }
    }

    /** As [mustWait], for occurrences whose own row in the set has to wait. */
    private suspend fun keepsHeldOccurrence(series: RowKey): Boolean =
        view(series) != null && local.occurrences(series).any { it in held && view(it)?.get("series_id") == series.id }

    private suspend fun replacementIsUnknown(row: ServerRow.Gone): Boolean {
        val seen = mutableSetOf(row.key)
        var next = row.replacedBy
        while (next != null) {
            val key = RowKey(SyncEntity.CATEGORY, next)
            if (!seen.add(key)) return false
            next = when (val step = set[key]) {
                is ServerRow.Live -> return false
                is ServerRow.Gone -> step.replacedBy
                null -> {
                    if (view(key) != null) return false
                    (local.tombstone(key) ?: return true).replacedBy
                }
            }
        }
        return false
    }

    // 2. The rows one by one.

    /** Every row a removed change wrote goes back to what it was, also where this set says nothing about it. */
    private suspend fun revertRemovedChanges() {
        if (removed.isEmpty()) return
        val keys = local.entriesBySeq(removed)
        keys.forEach { (key, entries) ->
            finals[key] = view(key)
            if (entries.any { it.kind != CREATE } && entries.none { it.kind == CREATE } && (key !in set || key in held)) needsResync = true
        }
    }

    /** M3: a refused unit without a later change has two values to choose from. One with a later change is asked with that. */
    private suspend fun fieldConflicts() {
        refusals.filter { it.code == FIELD_CONFLICT && view(it.key) != null && set[it.key] !is ServerRow.Gone }.forEach { refusal ->
            val key = refusal.key
            val row = (set[key] as? ServerRow.Live)?.values
            refusal.units.forEach { (name, change) ->
                val unit = MergeUnits.find(key.entity, name)
                val later = local.entries(key).any { it.kind == UPDATE && it.columnName in unit?.columns.orEmpty() }
                if (later || TouchedUnit(key, name) in undone) return@forEach
                val complete = unit != null && row != null && row.keys.containsAll(unit.columns)
                if (complete && mergeUnit(key.entity, name, row, change).outcome == UnitOutcome.NOOP) return@forEach
                drafts += EntryDraft(
                    ConflictKind.FIELD, FIELD_CONFLICT, key, name, change.to, if (complete) unit.valueIn(row) else null,
                )
            }
        }
    }

    private suspend fun merge(row: ServerRow.Live) {
        val key = row.key
        val server = checkNotNull(serverRows[key])
        val current = view(key)
        if (current == null) {
            finals[key] = server
            known[key] = row.revision
            return
        }
        if (isUntouchedCreate(key)) {
            // The same generated row from another device. Its own subtasks come with it; this device's copies go.
            kept(key).forEach { drops += it.seq }
            finals[key] = server
            known[key] = row.revision
            ownItems(key).filter { hasPendingCreate(it) }.forEach { item ->
                if (status[item] != Status.WRITE) {
                    kept(item).forEach { drops += it.seq }
                    finals[item] = null
                }
            }
            return
        }
        var values = server.values
        var unseen = false
        MergeUnits.of(key.entity).forEach { unit ->
            val pending = pendingUnit(key, unit)
            if (key.entity == SyncEntity.TASK_SERIES && unit.name == GENERATED_THROUGH) {
                // It only advances (M31). ISO dates compare as text.
                values = values + (GENERATED_THROUGH to maxOf(server[GENERATED_THROUGH].orEmpty(), current[GENERATED_THROUGH].orEmpty()))
                return@forEach
            }
            if (pending.isEmpty()) return@forEach
            val change = unitChange(key.entity, unit, pending)
            if (change != null && change.from == change.to && pending.all { it.groupId == null }) {
                // Changed and changed back: it would never be sent, and the server's value would never be seen.
                pending.forEach { drops += it.seq }
                return@forEach
            }
            val outcome = change?.let { mergeUnit(key.entity, unit.name, row.values, it).outcome }
            // Both devices made the change, perhaps at other times. The server keeps its own value, and its answer to a
            // group does not say so, so the value is taken here. The change still waits, because its group needs it.
            if (outcome == UnitOutcome.NOOP) return@forEach
            values = values + unit.columns.associateWith { current[it] }
            if (outcome != UnitOutcome.APPLIED) unseen = true
        }
        finals[key] = server.with(values)
        // The pending change hides another device's value, so a later delete must not count as having seen it (M5).
        if (!unseen) known[key] = row.revision
    }

    private suspend fun ownItems(key: RowKey): List<RowKey> {
        val column = if (key.entity == SyncEntity.TASK_SERIES) "series_id" else parentColumnOfChildren(key.entity) ?: return emptyList()
        return local.children(key).filter { view(it)?.get(column) == key.id }
    }

    private fun parentColumnOfChildren(entity: SyncEntity): String? = when (entity) {
        SyncEntity.TASK -> "task_id"
        SyncEntity.LIST -> "list_id"
        else -> null
    }

    // 3. Removed rows, with their children.

    private suspend fun removals() {
        val going = LinkedHashMap<RowKey, String>()
        set.values.filterIsInstance<ServerRow.Gone>().filter { status[it.key] == Status.WRITE }.forEach { row ->
            val key = row.key
            tombstones[key] = Tombstone(row.reason, row.revision, row.replacedBy)
            when {
                survives(row) -> Unit
                view(key) != null -> going[key] = row.reason.name.lowercase()
                // Both sides removed it (M6). A generated ID still has to become `deleted` on the server.
                row.reason != TombstoneReason.REPLACED || !isDeterministic(key) -> {
                    if (isBeingDeleted(key)) deletedTwice += key
                    kept(key).forEach { drops += it.seq }
                }
            }
        }
        refusals.filter { it.code in ABSENT_CODES && it.key !in set && it.key !in going && view(it.key) != null }
            .forEach { going[it.key] = it.code }

        going.keys.sortedBy { it.entity.ordinal }.groupBy { root(it, going.keys) }.forEach { (root, keys) ->
            remove(root, going.getValue(root), keys, going.keys)
        }
        if (local.categories().none { final(it) != null } && finals.none { (key, row) -> key.entity == SyncEntity.CATEGORY && row != null }) {
            newHolds += going.keys.filter { it.entity == SyncEntity.CATEGORY && it in set }
        }
    }

    /** The topmost row that goes with [key]: its parent, or for an occurrence and its subtasks the series. */
    private suspend fun root(key: RowKey, going: Set<RowKey>): RowKey = parent(key)?.takeIf { it in going }?.let { root(it, going) } ?: key

    private suspend fun parent(key: RowKey): RowKey? {
        val column = parentColumn(key.entity) ?: return null
        return view(key)?.get(column)?.let { RowKey(checkNotNull(parentEntity(key.entity)), it) }
    }

    private suspend fun remove(root: RowKey, code: String, keys: List<RowKey>, going: Set<RowKey>) {
        val members = LinkedHashSet<RowKey>()
        suspend fun add(key: RowKey) {
            // A row the server moved elsewhere has its own state in the set.
            if (key != root && set[key] is ServerRow.Live && status[key] == Status.WRITE) return
            members += key
            ownItems(key).forEach { if (set[it] !is ServerRow.Live || status[it] != Status.WRITE) members += it }
        }
        add(root)
        if (root.entity == SyncEntity.TASK_SERIES) local.occurrences(root).filter { view(it)?.get("series_id") == root.id }.forEach { add(it) }
        keys.forEach { add(it) }

        // Occurrences nobody touched are derived data; they are not worth an entry of their series.
        val shown = members.filter { key ->
            val occurrence = if (key.entity == SyncEntity.TASK_ITEM) parent(key) else key.takeIf { it.entity == SyncEntity.TASK }
            root.entity != SyncEntity.TASK_SERIES || occurrence == null || hasOwnContent(occurrence) || ownItems(occurrence).any { hasOwnContent(it) }
        }
        if (root in lostParents || shown.any { hasOwnContent(it) }) drafts += removedEntry(root, code, shown)

        members.forEach { key ->
            finals[key] = if (key == root) null else elsewhere(key, going)
            kept(key).forEach { drops += it.seq }
        }
    }

    private suspend fun removedEntry(root: RowKey, code: String, shown: List<RowKey>): EntryDraft {
        val snapshot = RowSnapshot(root, shown.associateWith { wireOf(it.entity, checkNotNull(view(it)).values) })
        // A renamed category loses to its delete, and its tasks have moved on: the notice offers to create it again (M15).
        if (root.entity == SyncEntity.CATEGORY && !hasPendingCreate(root) && refusals.none { it.key == root && it.units.isEmpty() }) {
            return EntryDraft(ConflictKind.NOTICE, "category_deleted", root, snapshot = snapshot)
        }
        val oneOff = root.entity == SyncEntity.TASK_SERIES || root.entity == SyncEntity.TASK && view(root)?.get("series_id") != null
        val intent = JsonObject(mapOf("reason" to JsonPrimitive(code), "oneOff" to JsonPrimitive(oneOff)))
        return EntryDraft(ConflictKind.DELETED, code, root, snapshot = snapshot, intent = intent)
    }

    /**
     * Where the server has child [key] if only a pending local move brought it here: its own parent still exists, so it goes
     * back there. Null for a child that goes with its parent.
     */
    private suspend fun elsewhere(key: RowKey, going: Set<RowKey>): StoredRow? {
        if (key in going || hasPendingCreate(key)) return null
        val row = serverView(key) ?: return null
        val column = parentColumn(key.entity) ?: return null
        // Without a series a task stands on its own.
        val home = row[column]?.let { RowKey(checkNotNull(parentEntity(key.entity)), it) }
        if (home != null && (home in going || home == parent(key) || final(home) == null)) return null
        needsResync = true
        return row
    }

    // 4. Values only one row can have.

    /** M29: a pending name gives way to the server's. */
    private suspend fun categoryNames() {
        val incoming = finals.keys.filter { it.entity == SyncEntity.CATEGORY && finals[it] != null }
        if (incoming.isEmpty()) return
        val names = LinkedHashMap<RowKey, String>()
        (local.categories() + incoming).forEach { key -> final(key)?.get("name")?.let { names[key] = it } }
        incoming.forEach { key ->
            val same = names.keys.filter { it != key && categoryNameKey(names.getValue(it)) == categoryNameKey(names.getValue(key)) }
            same.forEach { other ->
                when {
                    isOwn(other, "name") -> rename(other, names)
                    isOwn(key, "name") -> rename(key, names)
                    // The other one's new name is not here yet.
                    isFromServer(key, "name") -> newHolds += key
                    isFromServer(other, "name") -> newHolds += other
                    else -> rename(key, names)
                }
            }
        }
    }

    private suspend fun rename(key: RowKey, names: MutableMap<RowKey, String>) {
        val row = checkNotNull(final(key))
        val name = checkNotNull(row["name"])
        // Also not a name that a row still has while the rows are written one after the other.
        val taken = names.filterKeys { it != key }.values + local.categories().filter { it != key }.mapNotNull { local.row(it)?.get("name") }
        val free = freeCategoryName(name, taken.mapTo(HashSet(), ::categoryNameKey))
        if (free == name) return
        names[key] = free
        finals[key] = row.with("name" to free)
        captured[key] = mapOf("name" to free)
        drafts += EntryDraft(ConflictKind.NOTICE, "name_taken", key, "name", JsonPrimitive(name), JsonPrimitive(free))
    }

    /** M28: another row has the (series, date) of a local one. */
    private suspend fun occurrenceSlots() {
        fun slot(row: StoredRow?): Pair<String, String>? {
            return (row?.get("series_id") ?: return null) to (row["occurrence_date"] ?: return null)
        }
        val taken = finals.keys.filter { it.entity == SyncEntity.TASK }.mapNotNull { key -> slot(finals[key])?.let { key to it } }
        val bySlot = taken.groupBy({ it.second }, { it.first })
        taken.filter { (key, _) -> isFromServer(key, SERIES_LINK) }.forEach { (key, slot) ->
            val others = bySlot.getValue(slot).toSet() + listOfNotNull(local.occurrenceOn(slot.first, slot.second))
            others.filter { it != key && slot(final(it)) == slot }.forEach { other ->
                when {
                    isUntouchedCreate(other) -> (ownItems(other) + other).forEach { row ->
                        kept(row).forEach { drops += it.seq }
                        finals[row] = null
                    }
                    isOwn(other, SERIES_LINK) -> detach(other)
                    // The other one's new place is not here yet.
                    else -> newHolds += key
                }
            }
        }
    }

    private suspend fun detach(key: RowKey) {
        val link = mapOf("series_id" to null, "occurrence_date" to null)
        finals[key] = checkNotNull(final(key)).with(link)
        captured[key] = link
        drafts += EntryDraft(ConflictKind.COPY, "natural_key_conflict", key)
        // The refused change of an existing row: its server state did not come with the answer.
        if (!hasPendingCreate(key) && SERIES_LINK in refusedUnits[key].orEmpty() && key !in set) needsResync = true
    }

    /** One item links a task. Another local holder gives the link up; its pending change is answered `link_taken` (M17). */
    private suspend fun listLinks() {
        val linked = finals.keys.filter { it.entity == SyncEntity.LIST_ITEM && finals[it]?.get(LINKED_TASK) != null }
        val byTask = linked.groupBy { finals[it]?.get(LINKED_TASK) }
        linked.forEach { key ->
            val task = finals[key]?.get(LINKED_TASK) ?: return@forEach
            if (!isFromServer(key, "link")) return@forEach
            val others = local.linkedTo(task) + byTask[task].orEmpty()
            others.filter { it != key && final(it)?.get(LINKED_TASK) == task }.forEach { other ->
                finals[other] = checkNotNull(final(other)).with(LINKED_TASK to null)
            }
        }
    }

    // 5. References to rows that are gone.

    /** M15 and M16. Only the local row changes: the pending entries keep their values, and the server answers the same. */
    private suspend fun danglingReferences() {
        val goneCategories = finals.keys.filter { it.entity == SyncEntity.CATEGORY && finals[it] == null && local.row(it) != null }
        val goneGoals = finals.keys.filter { it.entity == SyncEntity.GOAL && finals[it] == null && local.row(it) != null }
        val affected = finals.keys.filterTo(LinkedHashSet()) { it.entity == SyncEntity.TASK || it.entity == SyncEntity.TASK_SERIES }
        goneCategories.forEach { affected += local.inCategory(it) }
        goneGoals.forEach { affected += local.withGoal(it) }
        if (affected.isEmpty()) return
        val categories = categoryState()
        affected.forEach { key ->
            val before = final(key) ?: return@forEach
            var row = before
            val category = row["category_id"]
            if (category != null && RowKey(SyncEntity.CATEGORY, category) !in categories.rows) {
                categories.replacementOf(category)?.let { row = row.with("category_id" to it) }
            }
            val goal = row["goal_id"]
            if (goal != null && final(RowKey(SyncEntity.GOAL, goal)) == null) row = row.with("goal_id" to null)
            if (row !== before) finals[key] = row
        }
        goneCategories.forEach { movedNotice(it, categories) }
    }

    /** One notice per deleted category for the rows this apply moved out of it, unless this device had asked for the same. */
    private suspend fun movedNotice(category: RowKey, categories: PlannerState) {
        val gone = set[category] as? ServerRow.Gone ?: return
        val stored = local.tombstone(category)
        if (stored != null && stored.replacedBy == gone.replacedBy) return
        val moved = local.inCategory(category).count { key ->
            // The server answers a pending choice of this category itself.
            view(key)?.get("category_id") == category.id && final(key).let { it != null && it["category_id"] != category.id } &&
                kept(key).none { it.kind == CREATE || it.columnName == "category_id" }
        }
        if (moved == 0) return
        val name = wireOf(SyncEntity.CATEGORY, checkNotNull(view(category)).values)
        drafts += EntryDraft(
            ConflictKind.NOTICE, "category_replaced", category, "category_id",
            server = categories.replacementOf(category.id)?.let(::JsonPrimitive) ?: JsonNull,
            snapshot = RowSnapshot(category, mapOf(category to name)),
            intent = JsonObject(mapOf("count" to JsonPrimitive(moved))),
        )
    }

    /** Every category after the apply, and every category tombstone. */
    suspend fun categoryState(): PlannerState {
        val keys = local.categories() + finals.keys.filter { it.entity == SyncEntity.CATEGORY }
        val rows = keys.mapNotNull { key -> final(key)?.let { key to wireOf(key.entity, it.values) } }.toMap()
        return PlannerState(rows, local.categoryTombstones() + tombstones.filterKeys { it.entity == SyncEntity.CATEGORY })
    }

    private companion object {
        const val GENERATED_THROUGH = "generated_through"
        const val SERIES_LINK = "series_link"
        const val LINKED_TASK = "linked_task_id"

        /** Every reference of a row, to entities before its own in the wire order, so one pass settles them. */
        val REFERENCES: Map<SyncEntity, List<Reference>> = mapOf(
            SyncEntity.TASK_SERIES to listOf(Reference("category_id", SyncEntity.CATEGORY, Need.VALUE)),
            SyncEntity.SERIES_ITEM to listOf(Reference("series_id", SyncEntity.TASK_SERIES, Need.PARENT)),
            SyncEntity.TASK to listOf(
                Reference("category_id", SyncEntity.CATEGORY, Need.VALUE),
                Reference("goal_id", SyncEntity.GOAL, Need.VALUE),
                Reference("series_id", SyncEntity.TASK_SERIES, Need.PARENT),
            ),
            SyncEntity.TASK_ITEM to listOf(Reference("task_id", SyncEntity.TASK, Need.PARENT)),
            SyncEntity.LIST_ITEM to listOf(
                Reference("list_id", SyncEntity.LIST, Need.PARENT),
                Reference(LINKED_TASK, SyncEntity.TASK, Need.LINK),
            ),
        )
    }
}
