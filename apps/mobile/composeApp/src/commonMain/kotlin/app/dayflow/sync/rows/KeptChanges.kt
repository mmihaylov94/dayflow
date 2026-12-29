package app.dayflow.sync.rows

import app.dayflow.data.SyncOutboxEntity
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.IntendedOp
import app.dayflow.sync.conflict.RowSnapshot
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.InvariantCatalog
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.replacementOf
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.Tombstone
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** A pending change that breaks [rule] on the server's rows: [entries] with everything built on them, about [key]. */
internal class BrokenChange(val rule: String, val key: RowKey, val keys: Set<RowKey>, val entries: List<SyncOutboxEntity>)

/**
 * The check of the changes a plan keeps against the server's rules (M34), so the device keeps none that the server would
 * refuse. It looks at the pending changes of the rows in the set and of the rows related to them, each as the server gets
 * it: a group as a whole, the ordinary changes of one row as one operation.
 */
internal class KeptChanges(private val local: LocalPlanner, private val plan: RowPlan, private val catalog: InvariantCatalog) {
    /** The planned rows by the row they belong to, are linked to, or share a chain with. */
    private val plannedUnder: Map<RowKey, List<RowKey>> by lazy {
        plan.finals.entries.flatMap { (key, row) -> owners(key, row).map { it to key } }.groupBy({ it.first }, { it.second })
    }
    private val plannedInChain: Map<String?, List<RowKey>> by lazy {
        plan.finals.keys.filter { it.entity == SyncEntity.TASK_SERIES }.groupBy { plan.finals[it]?.get("chain_id") }
    }

    private fun owners(key: RowKey, row: StoredRow?): List<RowKey> {
        fun owner(column: String, entity: SyncEntity) = row?.get(column)?.let { RowKey(entity, it) }
        return when (key.entity) {
            SyncEntity.TASK_ITEM -> listOfNotNull(owner("task_id", SyncEntity.TASK))
            SyncEntity.TASK, SyncEntity.SERIES_ITEM -> listOfNotNull(owner("series_id", SyncEntity.TASK_SERIES))
            SyncEntity.LIST_ITEM -> listOfNotNull(owner("list_id", SyncEntity.LIST), owner("linked_task_id", SyncEntity.TASK))
            else -> emptyList()
        }
    }

    /** The newest broken change, or null. Removing it can change the answer for the others, so the plan is built again. */
    suspend fun findBroken(set: Collection<RowKey>): BrokenChange? {
        if (!local.hasEntries()) return null
        val near = LinkedHashSet<RowKey>()
        set.filter { it !in plan.held }.forEach { near += it; near += related(it) }
        val pending = near.flatMap { plan.kept(it) }
        if (pending.isEmpty()) return null

        val changes = LinkedHashMap<Any, List<SyncOutboxEntity>>()
        pending.forEach { entry ->
            val group = entry.groupId
            val key = checkNotNull(entry.key)
            val change: Any = group ?: key
            if (change !in changes) {
                val all = if (group != null) local.groupEntries(group) else local.entries(key).filter { it.groupId == null }
                changes[change] = all.filter { it.seq !in plan.drops }
            }
        }
        val states = states(changes.values.flatten().mapNotNullTo(LinkedHashSet()) { it.key })
        changes.values.sortedByDescending { entries -> entries.maxOf { it.seq } }.forEach { entries ->
            val touched = entries.flatMapTo(LinkedHashSet()) { touched(it) }
            val violation = catalog.check(states.first, states.second, touched) ?: return@forEach
            val own = entries.mapNotNull { it.key }
            return BrokenChange(violation.rule, violation.keys.firstOrNull { it in own } ?: own.first(), violation.keys, withDependents(entries))
        }
        return null
    }

    private fun touched(entry: SyncOutboxEntity): Set<TouchedUnit> {
        val key = checkNotNull(entry.key)
        if (entry.kind != UPDATE) return MergeUnits.allOf(key)
        return setOfNotNull(entry.columnName?.let { MergeUnits.holding(key.entity, it) }?.let { TouchedUnit(key, it.name) })
    }

    /** The server's rows without the pending changes, and the rows as the plan leaves them. */
    private suspend fun states(changed: Set<RowKey>): Pair<PlannerState, PlannerState> {
        val keys = LinkedHashSet(changed)
        changed.forEach { keys += related(it) }
        // A subtask's or template item's own rules read its parent, and an occurrence's its series.
        keys.toList().filter { it.entity == SyncEntity.TASK }.forEach { task ->
            for (row in listOf(plan.final(task), plan.serverView(task))) {
                row?.get("series_id")?.let { keys += RowKey(SyncEntity.TASK_SERIES, it) }
            }
        }
        val categories = plan.categoryState()
        keys += categories.rows.keys
        keys += local.categories()
        val before = LinkedHashMap<RowKey, WireValues>()
        val after = LinkedHashMap<RowKey, WireValues>()
        keys.forEach { key ->
            plan.serverView(key)?.let { before[key] = wireOf(key.entity, it.values) }
            plan.final(key)?.let { after[key] = wireOf(key.entity, it.values) }
        }
        // A local delete of a category has no tombstone yet, or only that of an account replace, which the delete overwrites.
        // The server gets the replacement with it.
        val deleted = keys.filter { key ->
            key.entity == SyncEntity.CATEGORY && key !in after && when (categories.tombstones[key]?.reason) {
                null -> true
                TombstoneReason.REPLACED -> plan.kept(key).any { it.kind == DELETE }
                TombstoneReason.DELETED -> false
            }
        }.associateWith { key ->
            Tombstone(TombstoneReason.DELETED, 0, chosenReplacement(key) ?: categories.replacementOf(key.id))
        }
        return PlannerState(before, categories.tombstones) to PlannerState(after, categories.tombstones + deleted)
    }

    private suspend fun chosenReplacement(category: RowKey): String? {
        val intent = declared(plan.kept(category).lastOrNull { it.kind == DELETE }) ?: return null
        return intent.text("replacementId") ?: intent.text("fallbackId")
    }

    /** The rows whose rules read [key], or that a rule about [key] reads. */
    private suspend fun related(key: RowKey): Set<RowKey> {
        val found = LinkedHashSet<RowKey>()
        val rows = listOfNotNull(plan.final(key), plan.serverView(key), local.row(key))
        fun named(column: String, entity: SyncEntity) = rows.mapNotNull { it[column] }.forEach { found += RowKey(entity, it) }
        found += local.children(key)
        found += plannedUnder[key].orEmpty()
        when (key.entity) {
            SyncEntity.TASK -> {
                named("series_id", SyncEntity.TASK_SERIES)
                named("goal_id", SyncEntity.GOAL)
                found += local.linkedTo(key.id)
            }
            SyncEntity.TASK_ITEM -> named("task_id", SyncEntity.TASK)
            SyncEntity.SERIES_ITEM -> named("series_id", SyncEntity.TASK_SERIES)
            SyncEntity.LIST_ITEM -> {
                named("list_id", SyncEntity.LIST)
                named("linked_task_id", SyncEntity.TASK)
                rows.mapNotNull { it["linked_task_id"] }.distinct().forEach { found += local.linkedTo(it) }
            }
            SyncEntity.TASK_SERIES -> {
                found += local.occurrences(key)
                rows.mapNotNull { it["chain_id"] }.distinct().forEach { chain ->
                    found += local.chain(chain)
                    found += plannedInChain[chain].orEmpty()
                }
            }
            SyncEntity.GOAL -> found += local.withGoal(key)
            SyncEntity.CATEGORY, SyncEntity.LIST -> Unit
        }
        return found
    }

    /**
     * [entries] with every pending entry that cannot stay without them: later changes of the same units, everything about a
     * row they created or deleted, and the rows created under a row they created. A group goes as a whole.
     */
    private suspend fun withDependents(entries: List<SyncOutboxEntity>): List<SyncOutboxEntity> {
        val all = LinkedHashMap<Long, SyncOutboxEntity>()
        val queue = ArrayDeque(entries)
        suspend fun take(entry: SyncOutboxEntity) {
            if (entry.seq in all || entry.seq in plan.removed) return
            entry.groupId?.let { group -> queue += local.groupEntries(group).filter { it.seq !in all && it.seq != entry.seq } }
            all[entry.seq] = entry
            val key = checkNotNull(entry.key)
            queue += local.entries(key).filter { other ->
                other.seq > entry.seq && (entry.kind != UPDATE || other.kind == UPDATE && sameUnit(key, entry, other))
            }
            if (entry.kind != CREATE) return
            val dependents = local.children(key) + if (key.entity == SyncEntity.TASK_SERIES) local.occurrences(key) else emptySet()
            dependents.forEach { child ->
                val own = local.entries(child)
                val wasCreated = own.any { it.kind == CREATE }
                queue += own.filter { wasCreated || isMoveTo(it, key) }
            }
        }
        while (queue.isNotEmpty()) take(queue.removeFirst())
        return all.values.sortedBy { it.seq }
    }

    private fun isMoveTo(entry: SyncOutboxEntity, parent: RowKey): Boolean =
        entry.kind == UPDATE && entry.toValue == parent.id && entry.columnName in PARENT_COLUMNS

    private fun sameUnit(key: RowKey, one: SyncOutboxEntity, other: SyncOutboxEntity): Boolean {
        val unit = one.columnName?.let { MergeUnits.holding(key.entity, it) } ?: return one.columnName == other.columnName
        return other.columnName in unit.columns
    }

    /** The entry that keeps the whole intent of [broken], with the server's rows it does not fit. */
    suspend fun entryOf(broken: BrokenChange): EntryDraft {
        val rows = (broken.keys + broken.entries.mapNotNull { it.key }).mapNotNull { key ->
            plan.final(key)?.let { key to wireOf(key.entity, it.values) }
        }.toMap()
        val group = broken.entries.firstOrNull { it.groupId != null }
        return EntryDraft(
            ConflictKind.INVARIANT, broken.rule, broken.key,
            snapshot = RowSnapshot(broken.key, rows),
            groupId = group?.groupId,
            intent = IntendedChange(declared(group), operationsOf(local, broken.entries)).toJson(),
        )
    }
}

private val PARENT_COLUMNS = setOf("task_id", "series_id", "list_id")

/** What the user asked for in the group of [entry] (`WriteIntent`), or null when it has none that can be read. */
internal fun declared(entry: SyncOutboxEntity?): JsonObject? = entry?.intent?.let { text ->
    try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (e: SerializationException) {
        null
    }
}

/** What [entries] do to each row, one operation per row with every value; a row created and deleted again gives none. */
internal suspend fun operationsOf(local: LocalPlanner, entries: List<SyncOutboxEntity>): List<IntendedOp> =
    entries.sortedBy { it.seq }.groupBy { checkNotNull(it.key) }.mapNotNull { (key, own) ->
        val create = own.firstOrNull { it.kind == CREATE }
        val delete = own.lastOrNull { it.kind == DELETE }
        val updates = own.filter { it.kind == UPDATE }
        val lastValues = updates.filter { it.columnName != null }.associate { checkNotNull(it.columnName) to it.toValue }
        when {
            create != null && delete != null && delete.seq > create.seq -> null
            create != null -> IntendedOp(key, CREATE, values = wireOf(key.entity, local.image(create.seq) + lastValues))
            delete != null -> IntendedOp(key, DELETE, base = wireOf(key.entity, local.image(delete.seq)))
            else -> IntendedOp(key, UPDATE, units = unitChanges(key, updates))
        }
    }

private fun unitChanges(key: RowKey, updates: List<SyncOutboxEntity>): Map<String, UnitChange> = buildMap {
    MergeUnits.of(key.entity).forEach { unit ->
        val own = updates.filter { it.columnName in unit.columns }
        if (own.isNotEmpty()) unitChange(key.entity, unit, own)?.let { put(unit.name, it) }
    }
}
