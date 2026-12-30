package app.dayflow.sync.conflict

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.MAX_TRANSACTION_CHANGES
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.push.RestoredSubtasks
import app.dayflow.sync.push.changeOf
import app.dayflow.sync.push.toPending
import app.dayflow.sync.push.unitOf
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.LocalPlanner
import app.dayflow.sync.rows.Refusal
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.deleteRow
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.writeRow
import kotlin.time.Clock

/**
 * Takes back changes that wait in the outbox, for good: the entries go, and so does every row they created. Values of rows
 * that existed before are never set back from the outbox; the resynchronization this asks for brings the account's.
 */
internal class WaitingChanges(
    database: DayflowDatabase,
    private val writer: PlannerWriter,
    private val conflicts: ConflictStore,
    private val rowWriter: ServerRowWriter,
    private val runtime: SyncRuntimeStore,
    private val clock: Clock,
) {
    private val dao = database.serverRowDao()
    private val conflictDao = database.conflictDao()
    private val restored = RestoredSubtasks(database, conflicts, clock)

    /** [dropped] in capture order; [created] are the rows that go with them. */
    class Plan(val dropped: List<SyncOutboxEntity>, val created: Set<RowKey>, private val asked: Set<Long>) {
        /** The rows of changes that go only because they depend on the ones asked for. */
        val dependents: Int get() = dropped.filter { it.seq !in asked }.mapNotNullTo(HashSet()) { it.key }
            .apply { removeAll(dropped.filter { it.seq in asked }.mapNotNullTo(HashSet()) { it.key }) }.size
    }

    suspend fun ofTransactions(txSeqs: Set<Long>): Plan = plan(txSeqs.chunked(MAX_BOUND_IDS).flatMap { conflictDao.findTransactionEntries(it) })

    suspend fun ofRow(key: RowKey): Plan = plan(dao.findPendingEntries(key.entity.wire, listOf(key.id)))

    /** [asked] with everything about a row they created, everything created under one, and the whole group of each. */
    private suspend fun plan(asked: List<SyncOutboxEntity>): Plan {
        val dropped = LinkedHashMap<Long, SyncOutboxEntity>()
        val created = LinkedHashSet<RowKey>()
        val groups = HashSet<String>()
        var next = asked
        while (next.isNotEmpty()) {
            val entries = next.filter { it.seq !in dropped }.onEach { dropped[it.seq] = it }
            val new = entries.filter { it.kind == CREATE }.mapNotNull { it.key }.filter(created::add)
            next = entries.mapNotNull { it.groupId }.filter(groups::add).flatMap { dao.findGroupEntries(it) } +
                new.groupBy({ it.entity }, { it.id }).flatMap { (entity, ids) ->
                    ids.chunked(MAX_BOUND_IDS).flatMap { dao.findPendingEntries(entity.wire, it) }
                } +
                new.filter { it.entity in PARENTS }.map { it.id }.chunked(MAX_BOUND_IDS).flatMap { ids ->
                    conflictDao.findCreatesUnder(ids) + conflictDao.findMovesUnder(ids).flatMap { move -> sameUnit(move) }
                }
        }
        return Plan(dropped.values.sortedBy { it.seq }, created, asked.mapTo(HashSet()) { it.seq })
    }

    /** The changes of the unit of [entry] made with it and since. */
    private suspend fun sameUnit(entry: SyncOutboxEntity): List<SyncOutboxEntity> {
        val unit = unitOf(entry.toPending(emptyMap()))
        return dao.findPendingEntries(entry.entity, listOf(entry.entityId))
            .filter { it.txSeq >= entry.txSeq && it.kind == UPDATE && unitOf(it.toPending(emptyMap())) == unit }
    }

    /**
     * Carries out [plan] and removes [rows] too. False, with nothing written, when a part of it is being sent: the server may
     * take it. Changes that stay and were built on a dropped value get the value before it. A dropped delete of a subtask that
     * Undo put back under another ID makes the two one again, or both would stay.
     */
    suspend fun discard(plan: Plan, rows: Set<RowKey> = emptySet(), resync: Boolean): Boolean {
        val seqs = plan.dropped.mapTo(HashSet()) { it.seq }
        val removed = LinkedHashSet(plan.created + rows)
        val local = LocalPlanner(dao)
        rows.forEach { removed += local.children(it) }

        val rebased = ArrayList<Refusal>()
        val stay = ArrayList<SyncOutboxEntity>()
        plan.dropped.filter { it.kind == UPDATE && it.key !in removed }.groupBy { checkNotNull(it.key) }.forEach { (key, own) ->
            val left = local.entries(key).filter { it.seq !in seqs && it.kind == UPDATE }
            val units = own.map { it.toPending(emptyMap()) }.groupBy(::unitOf).filter { (unit, entries) ->
                val same = left.filter { unitOf(it.toPending(emptyMap())) == unit }
                stay += same
                // An earlier change that stays already starts from the right value.
                same.isNotEmpty() && same.none { it.seq < entries.first().seq }
            }
            if (units.isNotEmpty()) rebased += Refusal(key, DISCARDED, units.mapValues { (unit, entries) -> changeOf(key.entity, unit, entries) })
        }
        if ((plan.dropped + stay).any { it.batchId != null }) return false

        unlink(removed)
        writer.write(WriteOrigin.REMOTE) {
            plan.dropped.filter { it.kind == DELETE && it.groupId == null && it.key?.entity == SyncEntity.TASK_ITEM }.forEach { restored.settle(this, it) }
            seqs.chunked(MAX_BOUND_IDS).forEach {
                dao.deleteRowImages(it)
                dao.deletePendingEntries(it)
            }
            removed.filter { it.entity == SyncEntity.TASK_SERIES }.forEach { series ->
                // Tasks the dropped change had put into the series. A link to a missing one cannot be read.
                dao.findTasksOfSeries(series.id).filter { RowKey(SyncEntity.TASK, it.id) !in removed }.forEach { dao.clearOccurrence(it.id) }
            }
            removed.sortedByDescending { it.entity.ordinal }.forEach { key ->
                dao.deleteRow(key)
                dao.deleteRowState(key.entity.wire, key.id)
                if (key.entity == SyncEntity.CATEGORY) dao.deleteCollapsedCategory(key.id)
            }
            rowWriter.rebase(this, rebased)
            closeEmptied(this, plan)
            if (resync || plan.dropped.any { it.key !in removed }) runtime.update { it.copy(resync = true) }
        }
        return true
    }

    /** What stays and only refers to a removed row keeps everything else, as when the server had removed that row. */
    private suspend fun unlink(removed: Set<RowKey>) {
        val changes = LinkedHashMap<RowKey, Map<String, String?>>()
        fun change(key: RowKey, vararg columns: Pair<String, String?>) {
            if (key !in removed) changes[key] = changes[key].orEmpty() + columns
        }
        val left = dao.findAllCategories().filter { RowKey(SyncEntity.CATEGORY, it.id) !in removed }
        val category = left.minWithOrNull(compareBy({ it.sortKey }, { it.id }))?.id
        removed.forEach { key ->
            when (key.entity) {
                SyncEntity.GOAL -> dao.findTasksOfGoal(key.id).forEach { change(RowKey(SyncEntity.TASK, it.id), "goal_id" to null) }
                SyncEntity.TASK -> dao.findItemsLinkedTo(key.id).forEach { change(RowKey(SyncEntity.LIST_ITEM, it.id), "linked_task_id" to null) }
                SyncEntity.CATEGORY -> if (category != null) {
                    dao.findTasksInCategory(key.id).forEach { change(RowKey(SyncEntity.TASK, it.id), "category_id" to category) }
                    dao.findSeriesInCategory(key.id).forEach { change(RowKey(SyncEntity.TASK_SERIES, it.id), "category_id" to category) }
                }
                else -> Unit
            }
        }
        val local = LocalPlanner(dao)
        local.load(changes.keys)
        val now = clock.now().toEpochMilliseconds()
        changes.entries.chunked(MAX_TRANSACTION_CHANGES).forEach { part ->
            writer.write {
                part.forEach { (key, columns) -> dao.writeRow(key, StoredRow(checkNotNull(local.row(key)).values + columns, now), exists = true) }
            }
        }
    }

    /** Another parked entry whose last transaction went with this one has nothing left to decide. */
    private suspend fun closeEmptied(scope: WriteScope, plan: Plan) {
        val transactions = plan.dropped.mapTo(HashSet()) { it.txSeq }
        conflicts.parkedTxSeqs().filterValues { parked -> parked.any { it in transactions } }.forEach { (id, parked) ->
            if (parked.chunked(MAX_BOUND_IDS).all { dao.findPendingTransactions(it).isEmpty() }) conflicts.close(scope, id)
        }
    }

    private companion object {
        const val DISCARDED = "discarded"
        val PARENTS = setOf(SyncEntity.TASK, SyncEntity.TASK_SERIES, SyncEntity.LIST)
    }
}
