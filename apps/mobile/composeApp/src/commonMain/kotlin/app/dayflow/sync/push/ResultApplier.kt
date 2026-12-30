package app.dayflow.sync.push

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.SyncRowStateEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.isOnlyAbout
import app.dayflow.sync.rows.EntryDraft
import app.dayflow.sync.rows.LocalPlanner
import app.dayflow.sync.rows.ServerRowReport
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.ServerRows
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rules.number
import app.dayflow.sync.wire.ChangeResult
import app.dayflow.sync.wire.PushResponse
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a committed apply changed. [newEntries] counts new conflict entries and notices. */
internal data class ApplyReport(val remindersChanged: Boolean, val newEntries: Int, val resyncRequested: Boolean)

/** Applies a push response in one transaction: results, acknowledged entries and conflict entries together. */
internal interface ResultApplier {
    /**
     * Nothing happens when [batch] is not frozen any more, so the same answer can be applied again. An answer that does
     * not fit the batch or the bound account throws an [IllegalArgumentException] and changes nothing.
     */
    suspend fun apply(batch: FrozenBatch, response: PushResponse): ApplyReport
}

/**
 * Works the whole answer out first ([AnswerPlan]) and then carries it out in the same transaction. Every row the server
 * returned goes through [rowWriter], which keeps the changes that still wait. The write has the data epoch the caller's
 * coroutine carries.
 */
internal class RoomResultApplier(
    private val database: DayflowDatabase,
    private val writer: PlannerWriter,
    private val rowWriter: ServerRowWriter,
    private val conflicts: ConflictStore,
    private val runtime: SyncRuntimeStore,
    private val clock: Clock,
    private val newId: () -> String = { Uuid.random().toString() },
) : ResultApplier {
    private val results = database.pushResultDao()
    private val outbox = database.outboxDao()
    private val rows = database.serverRowDao()
    private val restored = RestoredSubtasks(database, conflicts, clock)

    override suspend fun apply(batch: FrozenBatch, response: PushResponse): ApplyReport = writer.write(WriteOrigin.REMOTE) {
        val frozen = outbox.findFrozenEntries().filter { it.batchId == batch.request.batchId }
        if (frozen.isEmpty()) return@write ApplyReport(remindersChanged = false, newEntries = 0, resyncRequested = false)
        requireAnswerTo(batch, response)
        val plan = AnswerPlan(LocalPlanner(rows), frozen, response.revision, restored.find(), conflicts.parkedTxSeqs().values.flatten().toSet())
        plan.load()
        batch.changes.zip(response.results).forEach { (change, result) -> plan.take(change, result) }
        plan.finish()
        carryOut(this, plan, frozen)
    }

    private suspend fun requireAnswerTo(batch: FrozenBatch, response: PushResponse) {
        val account = database.syncDao().findBinding()?.accountId
        require(account == null || account == response.accountId) { "The answer is for another account" }
        require(response.dataGeneration == batch.request.generation) { "The answer is for another data generation" }
        val fits = batch.changes.size == response.results.size && batch.changes.zip(response.results).all { (change, result) ->
            when (result) {
                is ChangeResult.Op -> !change.isGroup && change.id == result.opId
                is ChangeResult.Group -> change.isGroup && change.id == result.groupId
            }
        }
        require(fits) { "The results are not those of the batch" }
    }

    private suspend fun carryOut(scope: WriteScope, plan: AnswerPlan, frozen: List<SyncOutboxEntity>): ApplyReport {
        val now = clock.now()
        fun entryOf(draft: EntryDraft, id: String) =
            ConflictEntry(id, draft.kind, draft.code, draft.key, draft.unit, draft.local, draft.server, draft.snapshot, draft.groupId, draft.intent, now)
        suspend fun put(draft: EntryDraft, id: String = newId()) = conflicts.put(scope, entryOf(draft, id))
        val drafts = plan.drafts.map { entryOf(it, newId()) }.filterNot { it.isOnlyAbout(plan.gone) }
        drafts.forEach { conflicts.put(scope, it) }
        conflicts.closeDeleted(scope, plan.gone)

        plan.released.chunked(MAX_BOUND_IDS).forEach { results.releaseEntries(it) }
        overtake(plan, frozen)
        plan.putBack.forEach { restored.settle(scope, it) }
        plan.bringBack.forEach { restored.bringBack(it) }
        (frozen.map { it.seq } + plan.dropped).filter { it !in plan.released }.distinct().chunked(MAX_BOUND_IDS).forEach {
            rows.deleteRowImages(it)
            rows.deletePendingEntries(it)
        }
        plan.ownRevisions.forEach { results.advanceDeleteBase(it.key.entity.wire, it.key.id, it.revision, it.previous) }
        advanceChains(plan.ownRevisions)
        plan.known.forEach { (key, revision) -> storeRevision(key, revision) }

        val report = if (plan.rows.isEmpty() && plan.refusals.isEmpty()) ServerRowReport(emptySet(), emptySet(), remindersChanged = false, newEntries = 0)
        else rowWriter.apply(scope, ServerRows(plan.rows, plan.refusals))
        // The server has no tombstone of these; they only had to leave the planner.
        plan.vanished.forEach { rows.deleteTombstone(it.entity.wire, it.id) }
        plan.shifts.forEach { (key, change) -> addShift(scope, key, change) }

        var entries = drafts.size + report.newEntries
        var resync = plan.needsResync || report.needsResync || report.held.isNotEmpty()
        val parkings = ArrayList(plan.parkings)
        plan.slots.filter { isStillTaken(it) }.forEach { slot ->
            slot.parking?.let { parkings += it }
            slot.draft?.let {
                put(it)
                entries++
                resync = true
            }
        }
        parkings.forEach { if (park(scope, it, ::put)) entries++ }
        closeSettled(scope, frozen.mapTo(HashSet()) { it.txSeq })
        if (resync) runtime.update { it.copy(resync = true) }
        return ApplyReport(report.remindersChanged, entries, resync)
    }

    /** Writes [AnswerPlan.overtaken]. A create gives the value as its base too, so it does not change it. */
    private suspend fun overtake(plan: AnswerPlan, frozen: List<SyncOutboxEntity>) = plan.overtaken.forEach { (seq, columns) ->
        val entry = frozen.single { it.seq == seq }
        if (entry.kind == UPDATE) return@forEach columns.values.forEach { results.storeUpdateValue(seq, it) }
        columns.forEach { (column, value) -> results.storeImageValue(seq, column, value) }
        val base = entry.fromValue?.let(::readJson) ?: return@forEach
        val entity = checkNotNull(entry.key).entity
        outbox.storeBase(seq, JsonObject(base + columns.mapValues { (column, value) -> wireOf(entity, column, value) }).toString())
    }

    private suspend fun storeRevision(key: RowKey, revision: Long) {
        if (rows.updateKnownRevision(key.entity.wire, key.id, revision) == 0) {
            rows.insertRowState(SyncRowStateEntity(key.entity.wire, key.id, revision, generatedUntouched = false))
        }
    }

    /** What a waiting series group has seen of its chain moves with this device's own changes, by the rule of a delete's base. */
    private suspend fun advanceChains(revisions: List<OwnRevision>) {
        val series = revisions.filter { it.key.entity == SyncEntity.TASK_SERIES }
        if (series.isEmpty()) return
        results.findWaitingIntents().forEach { waiting ->
            val intent = readJson(waiting.intent) ?: return@forEach
            val chain = intent[CHAIN] as? JsonObject ?: return@forEach
            val before = chain[PIECES] as? JsonObject ?: return@forEach
            val after = series.fold(before) { pieces, own ->
                if (own.key.id in pieces && own.follows(pieces.number(own.key.id))) JsonObject(pieces + (own.key.id to JsonPrimitive(own.revision))) else pieces
            }
            if (after != before) outbox.storeIntent(waiting.groupId, JsonObject(intent + (CHAIN to JsonObject(chain + (PIECES to after)))).toString())
        }
    }

    /** A reminder that moved with a refused planned day is part of the question about that day (M20). */
    private suspend fun addShift(scope: WriteScope, key: RowKey, change: IntendedChange) {
        database.conflictDao().findFieldEntryIds(key.entity.wire, key.id).mapNotNull { conflicts.find(it) }
            .filter { it.unit == SCHEDULE && it.local == change.ops.single().units.getValue(SCHEDULE).to }
            .forEach { conflicts.put(scope, it.copy(intent = change.toJson())) }
    }

    /** Whether the refused task still stands where another one is: nobody could make it give way. */
    private suspend fun isStillTaken(slot: TakenSlot): Boolean {
        val row = rows.findRows(slot.key.entity, listOf(slot.key.id))[slot.key.id] ?: return false
        return row["series_id"] == slot.seriesId && row["occurrence_date"] == slot.date
    }

    /** Stores the entry that keeps the transactions of [parking] from being sent. A repeated refusal keeps the entry it had. */
    private suspend fun park(scope: WriteScope, parking: Parking, put: suspend (EntryDraft, String) -> String): Boolean {
        val transactions = parking.txSeqs.toList()
        if (transactions.chunked(MAX_BOUND_IDS).all { rows.findPendingTransactions(it).isEmpty() }) return false
        val open = conflicts.parkedTxSeqs().filterValues { parked -> parked.any { it in parking.txSeqs } }.keys.mapNotNull { conflicts.find(it) }
        val same = open.firstOrNull { it.key == parking.key } ?: open.firstOrNull { it.code == UNSYNCABLE }
        if (same != null && same.code == parking.code && IntendedChange.txSeqsOf(same.intent).containsAll(parking.txSeqs)) return false
        put(parking.draft(), same?.id ?: newId())
        return same == null
    }

    /** A parked transaction that is in the outbox no more has its answer. */
    private suspend fun closeSettled(scope: WriteScope, transactions: Set<Long>) {
        conflicts.parkedTxSeqs().filterValues { parked -> parked.any { it in transactions } }.forEach { (id, parked) ->
            if (parked.chunked(MAX_BOUND_IDS).all { rows.findPendingTransactions(it).isEmpty() }) conflicts.close(scope, id)
        }
    }
}
