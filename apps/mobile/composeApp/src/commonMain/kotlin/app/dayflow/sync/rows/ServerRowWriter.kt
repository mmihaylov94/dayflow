package app.dayflow.sync.rows

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.SyncRowStateEntity
import app.dayflow.data.SyncTombstoneEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.parentColumn
import app.dayflow.sync.conflict.parentEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.InvariantCatalog
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.ServerInvariants
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.WireColumnCodec
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * A refused change, still visible in the local tables while the writer plans. [units] is empty for a refused create.
 *
 * The writer acts on the [code] in two cases and otherwise only treats the units as the device's own:
 * - `field_conflict`: a unit without a later pending change gets a Field entry with both values;
 * - `deleted`, `not_found`, `already_generated` and `series_ended`: the server does not have the row, so it is removed here
 *   even when the answer names no tombstone, silently if it is an untouched generated one and with a Deleted entry if not.
 *
 * The caller stores the entry of every other code.
 */
internal data class Refusal(val key: RowKey, val code: String, val units: Map<String, UnitChange>) {
    /** Never the values. */
    override fun toString() = "Refusal(key=$key, code=$code, units=${units.keys})"
}

internal data class ServerRows(
    val rows: List<ServerRow>,
    val refusals: List<Refusal> = emptyList(),
    /** The run's `lastRevision > upTo`: a missing reference may still arrive. */
    val mayDefer: Boolean = false,
) {
    /** Never the values. */
    override fun toString() = "ServerRows(rows=${rows.size}, refusals=${refusals.size}, mayDefer=$mayDefer)"
}

/**
 * [held] rows were not written, because a row they refer to is missing or a unique value they need is not free yet;
 * [unresolved] are the held rows that no later page of this run can release. A held row that waits for the answer to a
 * local delete is not among them: a snapshot would not release it either.
 *
 * [newEntries] counts the entries and notices stored. Every change the writer captured as the user's own comes with one.
 * [needsResync] says that a local change was taken back whose current server value did not come with the rows.
 */
internal data class ServerRowReport(
    val held: Set<RowKey>,
    val unresolved: Set<RowKey>,
    val remindersChanged: Boolean,
    val newEntries: Int,
    val needsResync: Boolean = false,
)

/** The one way server rows reach the planner tables, for push results, pulls and group answers alike. */
internal interface ServerRowWriter {
    /**
     * Writes [input] without losing a pending local change. Only inside the caller's transaction with origin `remote` or
     * `replace`, after the caller removed the acknowledged outbox entries.
     */
    suspend fun apply(scope: WriteScope, input: ServerRows): ServerRowReport

    /** Gives the first later entry of each refused unit the refused `from`, and drops changes that became empty. */
    suspend fun rebase(scope: WriteScope, refusals: List<Refusal>)
}

/** Plans completely ([RowPlan], [KeptChanges]) before its first write. Its writes roll back with the caller's transaction. */
internal class RoomServerRowWriter(
    database: DayflowDatabase,
    private val conflicts: ConflictStore,
    private val clock: Clock,
    private val catalog: InvariantCatalog = ServerInvariants,
) : ServerRowWriter {
    private val dao = database.serverRowDao()
    private val conflictDao = database.conflictDao()
    private val results = database.pushResultDao()

    override suspend fun rebase(scope: WriteScope, refusals: List<Refusal>) {
        rebasePending(refusals)
    }

    override suspend fun apply(scope: WriteScope, input: ServerRows): ServerRowReport {
        val undone = rebasePending(input.refusals)
        // The newest state counts when an answer names a row twice, as a chain and as a member.
        val set = input.rows.sortedBy { it.revision }.associateBy { it.key }
        val local = LocalPlanner(dao)
        local.load(set.keys + input.refusals.map { it.key })

        val broken = ArrayList<BrokenChange>()
        val plan = finishedPlan(local, set, input, undone, lostParents(set), broken)
        val kept = KeptChanges(local, plan, catalog)
        val drafts = plan.drafts + broken.map { kept.entryOf(it) }
        return carryOut(scope, local, set, plan, drafts)
    }

    /**
     * The tasks and lists that [set] removes and of which a subtask or item is in an open Deleted entry. A push answers for
     * the changed child alone, and the pull after it is the first to say that the parent went too (M4).
     */
    private suspend fun lostParents(set: Map<RowKey, ServerRow>): Set<RowKey> {
        val gone = set.values.filter { it is ServerRow.Gone && (it.key.entity == SyncEntity.TASK || it.key.entity == SyncEntity.LIST) }
            .mapTo(HashSet()) { it.key }
        if (gone.isEmpty()) return emptySet()
        val children = setOf(SyncEntity.TASK_ITEM.wire, SyncEntity.LIST_ITEM.wire)
        return conflictDao.findEntryRows(DELETED).filter { it.entity in children }.mapNotNullTo(HashSet()) { row ->
            val entry = conflicts.find(row.id) ?: return@mapNotNullTo null
            val values = entry.snapshot?.rows?.get(entry.key) ?: return@mapNotNullTo null
            val parent = parentColumn(entry.key.entity)?.let(values::text) ?: return@mapNotNullTo null
            RowKey(checkNotNull(parentEntity(entry.key.entity)), parent).takeIf { it in gone }
        }
    }

    /** Each round holds back one more row or takes back one more change, so it ends. */
    private suspend fun finishedPlan(
        local: LocalPlanner,
        set: Map<RowKey, ServerRow>,
        input: ServerRows,
        undone: Set<TouchedUnit>,
        lostParents: Set<RowKey>,
        broken: MutableList<BrokenChange>,
    ): RowPlan {
        val forced = LinkedHashSet<RowKey>()
        val removed = LinkedHashSet<Long>()
        while (true) {
            val plan = RowPlan(local, set, input.refusals, input.mayDefer, undone, forced.toSet(), removed.toSet(), lostParents)
            plan.build()
            if (plan.newHolds.isNotEmpty()) {
                check(forced.addAll(plan.newHolds)) { "A row cannot be held twice" }
                continue
            }
            val next = KeptChanges(local, plan, catalog).findBroken(set.keys) ?: return plan
            check(removed.addAll(next.entries.map { it.seq })) { "A change cannot be taken back twice" }
            broken += next
        }
    }

    private suspend fun carryOut(
        scope: WriteScope,
        local: LocalPlanner,
        set: Map<RowKey, ServerRow>,
        plan: RowPlan,
        drafts: List<EntryDraft>,
    ): ServerRowReport {
        val now = clock.now()
        // Before anything is overwritten.
        drafts.forEach { conflicts.put(scope, it.entry(now)) }
        conflicts.closeDeleted(scope, plan.deletedTwice)
        updateServerValues(scope, set, plan)

        val written = LinkedHashMap<RowKey, StoredRow>()
        val gone = ArrayList<RowKey>()
        plan.finals.entries.sortedBy { it.key.entity.ordinal }.forEach { (key, row) ->
            val before = local.row(key)
            if (row == null) {
                if (before != null) gone += key
            } else if (before == null || before.values != row.values) {
                written[key] = StoredRow(row.values, now.toEpochMilliseconds())
            }
        }

        // The user's own changes first, each on the row as the user knows it.
        if (plan.captured.isNotEmpty()) {
            scope.asOrigin(WriteOrigin.USER) {
                plan.captured.forEach { (key, columns) ->
                    val before = checkNotNull(local.row(key)) { "Only a local row changes as the user's own" }
                    dao.writeRow(key, StoredRow(before.values + columns, now.toEpochMilliseconds()), exists = true)
                }
            }
        }
        dropEntries(scope, local, plan.drops)
        gone.asReversed().forEach { key ->
            dao.deleteRow(key)
            dao.deleteRowState(key.entity.wire, key.id)
            if (key.entity == SyncEntity.CATEGORY) dao.deleteCollapsedCategory(key.id)
        }
        releaseUniqueValues(local, written)
        written.forEach { (key, row) -> dao.writeRow(key, row, exists = local.row(key) != null) }
        noteHidden(local, plan)
        plan.known.forEach { (key, revision) ->
            storeRevision(key, revision)
            // What another device wrote is no longer this device's untouched copy.
            if (key.entity == SyncEntity.TASK && (key in written || local.entries(key).any { it.seq in plan.drops })) dao.markTouched(key.entity.wire, key.id)
        }
        plan.finals.forEach { (key, row) -> if (row != null && local.tombstone(key) != null) dao.deleteTombstone(key.entity.wire, key.id) }
        plan.tombstones.forEach { (key, tombstone) ->
            if (plan.final(key) == null) dao.deleteRowState(key.entity.wire, key.id)
            dao.deleteTombstone(key.entity.wire, key.id)
            dao.insertTombstone(
                SyncTombstoneEntity(
                    key.entity.wire, key.id, tombstone.revision, tombstone.reason.name.lowercase(), tombstone.replacedBy, now.toEpochMilliseconds(),
                ),
            )
        }
        val reminders = (written.keys + gone).any { key ->
            listOf(local.row(key), plan.finals[key]).any { it?.get("reminder_at") != null || it?.get("reminder_time") != null }
        }
        return ServerRowReport(plan.held.toSet(), plan.unresolved, reminders, drafts.size, plan.needsResync)
    }

    private fun EntryDraft.entry(now: kotlin.time.Instant) =
        ConflictEntry(Uuid.random().toString(), kind, code, key, unit, local, server, snapshot, groupId, intent, now)

    /** An open question about a unit shows the server's newest value. */
    private suspend fun updateServerValues(scope: WriteScope, set: Map<RowKey, ServerRow>, plan: RowPlan) {
        set.values.filterIsInstance<ServerRow.Live>().filter { it.key !in plan.held }.forEach { row ->
            conflictDao.findFieldEntryIds(row.key.entity.wire, row.key.id).forEach { id ->
                val entry = conflicts.find(id) ?: return@forEach
                val unit = entry.unit?.let { MergeUnits.find(row.key.entity, it) } ?: return@forEach
                val server = if (row.values.keys.containsAll(unit.columns)) unit.valueIn(row.values) else return@forEach
                if (server != entry.server) conflicts.put(scope, entry.copy(server = server))
            }
        }
    }

    /** Gives up a unique value that another written row takes, so the order of the writes does not matter. */
    private suspend fun releaseUniqueValues(local: LocalPlanner, written: Map<RowKey, StoredRow>) {
        written.forEach { (key, row) ->
            val before = local.row(key) ?: return@forEach
            when (key.entity) {
                SyncEntity.CATEGORY -> if (before["name"] != row["name"]) dao.parkCategoryName(key.id, "\u0000${key.id}")
                SyncEntity.TASK -> if (before["series_id"] != null &&
                    (before["series_id"] != row["series_id"] || before["occurrence_date"] != row["occurrence_date"])
                ) dao.clearOccurrence(key.id)
                SyncEntity.LIST_ITEM -> if (before["linked_task_id"] != null && before["linked_task_id"] != row["linked_task_id"]) dao.clearItemLink(key.id)
                else -> Unit
            }
        }
    }

    /**
     * A delete of a subtask that the server will refuse says so, because an Undo cannot take it back without losing the change.
     * Without its task there is no Undo.
     */
    private suspend fun noteHidden(local: LocalPlanner, plan: RowPlan) = plan.hidden.filterKeys { it.entity == SyncEntity.TASK_ITEM }.forEach { (key, revision) ->
        local.entries(key).filter { it.kind == DELETE && it.groupId == null && (it.baseRevision ?: 0) < revision }
            .filter { delete -> local.image(delete.seq)["task_id"]?.let { local.row(RowKey(SyncEntity.TASK, it)) } != null }
            .forEach { results.storeNote(it.seq, HIDES_CHANGE) }
    }

    private suspend fun storeRevision(key: RowKey, revision: Long) {
        if (dao.updateKnownRevision(key.entity.wire, key.id, revision) == 0) {
            dao.insertRowState(SyncRowStateEntity(key.entity.wire, key.id, revision, generatedUntouched = false))
        }
    }

    /** Deletes entries with their images, and closes a parked entry whose last transaction went with them. */
    private suspend fun dropEntries(scope: WriteScope, local: LocalPlanner, seqs: Set<Long>) {
        if (seqs.isEmpty()) return
        deleteEntries(seqs)
        val transactions = local.entriesBySeq(seqs).values.flatten().mapTo(HashSet()) { it.txSeq }
        conflicts.parkedTxSeqs().filterValues { parked -> parked.any { it in transactions } }.forEach { (id, parked) ->
            if (parked.chunked(MAX_BOUND_IDS).all { dao.findPendingTransactions(it).isEmpty() }) conflicts.close(scope, id)
        }
    }

    private suspend fun deleteEntries(seqs: Collection<Long>) = seqs.chunked(MAX_BOUND_IDS).forEach {
        dao.deleteRowImages(it)
        dao.deletePendingEntries(it)
    }

    /** As [rebase]. Returns the units whose later change only undid the refused one, so nothing is pending on them. */
    private suspend fun rebasePending(refusals: List<Refusal>): Set<TouchedUnit> {
        val undone = LinkedHashSet<TouchedUnit>()
        refusals.forEach { refusal ->
            val key = refusal.key
            refusal.units.forEach units@{ (name, change) ->
                val unit = MergeUnits.find(key.entity, name) ?: return@units
                val pending = dao.findPendingEntries(key.entity.wire, listOf(key.id))
                val later = pending.filter { it.kind == UPDATE && it.columnName in unit.columns }
                val delete = pending.lastOrNull { it.kind == DELETE && it.batchId == null && key.entity == SyncEntity.TASK_ITEM }
                if (later.isEmpty() && delete == null) return@units
                val from = try {
                    val columns = unit.columnsOf(change.from)
                    unit.columns.associateWith { WireColumnCodec.toStored(key.entity, it, columns.getValue(it)) }
                } catch (e: IllegalArgumentException) {
                    // Unreadable here: the later change keeps its own `from` and meets the conflict on the server.
                    return@units
                }
                if (later.isEmpty()) {
                    // The row that the delete removed, as the server has it.
                    if (delete != null) from.forEach { (column, value) -> results.storeImageValue(delete.seq, column, value) }
                    return@units
                }
                later.distinctBy { it.columnName }.forEach { first ->
                    val value = from[first.columnName]
                    if (first.fromValue != value) dao.updateFromValue(first.seq, value)
                }
                val last = later.associate { it.columnName to it.toValue }
                // A member of a group stays, or the group would no longer be what the user did.
                if (last.keys.containsAll(unit.columns) && last.all { (column, value) -> from[column] == value } && later.all { it.groupId == null }) {
                    deleteEntries(later.map { it.seq })
                    undone += TouchedUnit(key, name)
                }
            }
        }
        return undone
    }
}
