package app.dayflow.sync.push

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.PlannerWriter
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.SyncSenderRow
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.IntendedOp
import app.dayflow.sync.conflict.entityOf
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.asked
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.PushRequest
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonObject

/** The code of an entry whose transaction is over a limit that the server never raises for this protocol. */
internal const val UNSYNCABLE = "unsyncable"

/**
 * The [BatchBuilder] on the outbox. Everything that is sent comes from outbox entries and their images. The freeze writes
 * the batch into the entries in one transaction, and the request is always built from there, so it is the same after later
 * edits and after a restart. The cursor and the known revisions it also names do not move while a batch is frozen.
 *
 * Not safe for concurrent calls: the engine's mutex guards it. Local writes may run at any time.
 */
internal class RoomBatchBuilder(
    database: DayflowDatabase,
    private val writer: PlannerWriter,
    private val conflicts: ConflictStore,
    private val clock: Clock,
    private val newId: () -> String = { Uuid.random().toString() },
) : BatchBuilder {
    private val dao = database.outboxDao()
    private val restored = RestoredSubtasks(database, conflicts, clock)

    /** The parked transactions already sent in this round of retries. */
    private val retried = HashSet<Long>()

    override suspend fun frozen(): FrozenBatch? {
        val rows = dao.findFrozenEntries().ifEmpty { return null }
        val known = RowsKnown()
        val operations = rows.groupBy { checkNotNull(it.opId) }.entries.sortedBy { it.key.toInt() }
        known.load(operations.filter { (_, own) -> own.all { it.kind == UPDATE } }.map { (_, own) -> own.first().toPending(emptyMap()).key })
        val changes = operations.groupBy { (opId, own) -> own.first().groupId ?: opId }.map { (id, members) ->
            val first = members.first().value.first()
            val ops = members.map { (opId, own) ->
                val entries = own.map { it.toPending(emptyMap()) }
                opId to operationOf(entries, known.of(entries.first().key), first.intent)
            }
            val json = ops.map { (opId, operation) -> operation.toJson(opId) }
            FrozenChange(id, first.groupId != null, members.flatMap { (_, own) -> own.map { it.seq } }.sorted(), ops.map { (opId, op) -> op.toFrozen(opId) }) to
                if (first.groupId != null) groupJson(id, wireIntent(first.intent), json) else json.single()
        }
        val sender = sender()
        val batchId = checkNotNull(rows.first().batchId)
        return FrozenBatch(
            PushRequest(batchId, sender.generation, requestBody(sender.deviceId, batchId, sender.cursor, changes.map { it.second })),
            changes.map { it.first },
            changeCount = operations.size,
            isSingleTransaction = rows.distinctBy { it.txSeq }.size == 1,
        )
    }

    override suspend fun freezeNext(limits: BatchLimits, mode: FreezeMode): FreezeOutcome {
        if (!dao.hasEntries()) return FreezeOutcome.Nothing.also { retried.clear() }
        val sent = HashSet(retried)
        val outcome = writer.write(WriteOrigin.REMOTE) {
            val frozen = frozen()
            if (frozen == null) restored.takeBackDeletes(this)
            when {
                frozen != null -> FreezeOutcome.Frozen(frozen)
                mode == FreezeMode.RETRY_PARKED -> Freeze(this, limits).nextParked(sent)
                else -> Freeze(this, limits).next()
            }
        }
        // Only after the commit: a transaction that rolled back sent nothing.
        if (mode == FreezeMode.RETRY_PARKED) {
            retried.clear()
            if (outcome != FreezeOutcome.Nothing) retried += sent
        }
        return outcome
    }

    override suspend fun release(reason: ReleaseReason) = writer.write(WriteOrigin.REMOTE) { release(reason == ReleaseReason.RESET) }

    /** After a reset the server may or may not hold a create, so it is compared with what it was sent with. */
    private suspend fun release(mayBeCommitted: Boolean) {
        if (mayBeCommitted) {
            dao.findFrozenEntries().filter { it.kind == CREATE && it.toValue != null && it.fromValue == null }
                .forEach { dao.storeBase(it.seq, frozenCreateValues(checkNotNull(it.toValue))) }
        }
        dao.releaseBatch()
    }

    override suspend fun parkFrozen(code: String): String = writer.write(WriteOrigin.REMOTE) {
        val batch = checkNotNull(frozen()) { "No batch is frozen" }
        check(batch.isSingleTransaction) { "Only a single transaction is set aside; a larger batch is cut" }
        val row = dao.findFrozenEntries().first()
        release(mayBeCommitted = false)
        val open = conflicts.parkedTxSeqs().entries.firstOrNull { row.txSeq in it.value }
        open?.key ?: park(this, code, row.txSeq, row.groupId, row.asked, batch.changes.flatMap { it.ops })
    }

    /** [intent] is that of a group. */
    private suspend fun park(scope: WriteScope, code: String, txSeq: Long, groupId: String?, intent: String?, ops: List<FrozenOp>): String {
        val declared = intent?.let { JsonObject(wireIntent(it) - CHAIN_REVISION) }
        val change = IntendedChange(declared, ops.map { op -> IntendedOp(op.key, op.kind, op.units + shiftOf(op), op.values, op.base) }, setOf(txSeq))
        return conflicts.put(
            scope,
            ConflictEntry(newId(), ConflictKind.INVALID, code, ops.first().key, null, null, null, null, groupId, change.toJson(), clock.now()),
        )
    }

    private fun shiftOf(op: FrozenOp): Map<String, UnitChange> = op.shift?.let { mapOf(REMINDER to it) }.orEmpty()

    /** One freeze, inside its transaction. */
    private inner class Freeze(private val scope: WriteScope, private val limits: BatchLimits) {
        private val known = RowsKnown()

        /** The chain revision each series group is sent with. */
        private val chainRevisions = HashMap<String, Long?>()

        /** The longest run of transactions, without the waiting ones, that the limits and the cuts allow. */
        suspend fun next(): FreezeOutcome {
            val cursor = sender().cursor
            val parked = conflicts.parkedTxSeqs().values.flatten().toSet()
            val ended = endedRows()
            // A run whose changes all cancel out leaves nothing to send, and the next one starts behind it.
            while (true) {
                val held = HeldChanges(parked, ended)
                val outbox = WaitingTransactions()
                val taken = ArrayList<PendingTransaction>()
                var batch = BatchCoalescer(cursor, known::of)
                while (true) {
                    val transaction = outbox.next() ?: break
                    if (held.holds(transaction)) continue
                    if (!batch.accepts(transaction)) break
                    if (!isChainSeen(transaction, cursor)) {
                        if (taken.isEmpty()) return FreezeOutcome.NeedsPull
                        break
                    }
                    known.loadFor(transaction)
                    batch.add(transaction)
                    if (taken.isEmpty()) {
                        if (isUnsyncable(batch)) return FreezeOutcome.Parked(parkWaiting(transaction, batch))
                    } else if (batch.changeCount > limits.maxChanges || sizeOf(batch) > limits.maxBodyBytes) {
                        batch = BatchCoalescer(cursor, known::of)
                        taken.forEach(batch::add)
                        break
                    }
                    taken += transaction
                }
                if (taken.isEmpty()) return FreezeOutcome.Nothing
                if (write(batch)) return FreezeOutcome.Frozen(checkNotNull(frozen()))
            }
        }

        /** The next parked transaction that is not in [sent], which takes it in. */
        suspend fun nextParked(sent: MutableSet<Long>): FreezeOutcome {
            val cursor = sender().cursor
            val entries = conflicts.parkedTxSeqs()
            val candidates = entries.values.flatten().toSet() - sent
            val last = candidates.maxOrNull() ?: return FreezeOutcome.Nothing
            val before = HeldChanges(emptySet(), endedRows())
            val outbox = WaitingTransactions()
            while (true) {
                val transaction = outbox.next()?.takeIf { it.txSeq <= last } ?: return FreezeOutcome.Nothing
                if (transaction.txSeq !in candidates) {
                    before.hold(transaction)
                    continue
                }
                if (before.holds(transaction)) continue
                if (!isChainSeen(transaction, cursor)) return FreezeOutcome.NeedsPull
                known.loadFor(transaction)
                val batch = BatchCoalescer(cursor, known::of).apply { add(transaction) }
                sent += transaction.txSeq
                // The request's schema refuses more, which would stop synchronization instead of this change.
                if (batch.changeCount > MAX_REQUEST_CHANGES) {
                    before.hold(transaction)
                    continue
                }
                if (write(batch)) return FreezeOutcome.Frozen(checkNotNull(frozen()))
                closeEmpty(entries.filterValues { transaction.txSeq in it })
            }
        }

        /** A parked transaction without an effect is done, and its entry with its last transaction. */
        private suspend fun closeEmpty(entries: Map<String, Set<Long>>) {
            val waiting = WaitingTransactions()
            val left = HashSet<Long>()
            while (true) left += (waiting.next() ?: break).txSeq
            entries.filterValues { parked -> parked.none { it in left } }.keys.forEach { conflicts.close(scope, it) }
        }

        private fun isUnsyncable(batch: BatchCoalescer): Boolean {
            val changes = batch.changes
            return sizeOf(batch) > limits.maxBodyBytes ||
                changes.size > 1 && batch.changeCount > limits.maxTransactionChanges ||
                batch.changeCount > MAX_REQUEST_CHANGES ||
                changes.any { it.groupId != null && intentOf(it).toString().encodeToByteArray().size > MAX_INTENT_BYTES }
        }

        /** At least the size of the body. The IDs in it have a fixed form. */
        private fun sizeOf(batch: BatchCoalescer): Long = batch.bytes + ENVELOPE_BYTES

        private suspend fun parkWaiting(transaction: PendingTransaction, batch: BatchCoalescer): String =
            park(scope, UNSYNCABLE, transaction.txSeq, transaction.groupId, transaction.intent.takeIf { transaction.groupId != null }, batch.changes.flatMap { it.operations }.map { it.toFrozen("") })

        /** The intent as sent, with the chain revision of a series group. */
        private fun intentOf(change: CoalescedChange): JsonObject {
            val intent = wireIntent(change.intent)
            return if (change.groupId in chainRevisions) withChainRevision(intent, chainRevisions[change.groupId]) else intent
        }

        /** Writes [batch] into its entries. False when nothing of it is left to send. */
        private suspend fun write(batch: BatchCoalescer): Boolean {
            batch.cancelled.toList().chunked(MAX_BOUND_IDS).forEach {
                dao.deleteCancelledImages(it)
                dao.deleteCancelledEntries(it)
            }
            val batchId = newId()
            // An operation's ID is its place in the batch, which is all the server needs and keeps the order.
            var opId = 0
            batch.changes.forEach { change ->
                change.operations.forEach { operation ->
                    opId++
                    operation.entries.map { it.seq }.chunked(MAX_BOUND_IDS).forEach { dao.assignOperation(it, batchId, opId.toString()) }
                    if (operation.kind == CREATE) dao.storeCreateValues(operation.entries.first().seq, operation.frozenValues())
                    if (operation.kind != UPDATE && operation.base != null) {
                        dao.storeBase(operation.entries.last { it.kind == operation.kind }.seq, operation.base.toString())
                    }
                }
                val group = change.groupId
                if (group != null && group in chainRevisions) {
                    val stored = checkNotNull(change.intent?.let(::readJson))
                    dao.storeIntent(group, withChainRevision(stored, chainRevisions[group]).toString())
                }
            }
            return opId > 0
        }

        /**
         * Finds the revision a series group is based on: the newest one of its chain that the group had seen. The server
         * compares only the newest of the chain, so a piece that someone else changed since must not hide behind an own
         * later change of another piece. None is sent then, and the server refuses the group. False when the device has not
         * pulled that far yet, so it cannot know.
         */
        private suspend fun isChainSeen(transaction: PendingTransaction, cursor: Long): Boolean {
            val group = transaction.groupId ?: return true
            val intent = transaction.intent?.let(::readJson) ?: return true
            if (intent.text("kind") != SERIES) return true
            chainRevisions[group] = null
            val chain = intent[CHAIN] as? JsonObject ?: return true
            val chainId = chain.text("id") ?: return true
            val pieces = (chain[PIECES] as? JsonObject).orEmpty()
            val seen = pieces.keys.associateWith { JsonObject(pieces).number(it) }
            val newest = seen.values.filterNotNull().maxOrNull() ?: return true

            val keys = seen.keys.map { RowKey(SyncEntity.TASK_SERIES, it) }
            known.load(keys)
            fun isNewer(piece: String, revision: Long) = seen[piece].let { it == null || revision > it }
            val isChanged = keys.any { key -> known.of(key).revision?.let { isNewer(key.id, it) } == true } ||
                dao.findSeenChainPieces(chainId).any { it !in seen } ||
                dao.findStagedSeries().any { row ->
                    (row.id in seen || row.rowValues?.let(::readJson)?.text("chain_id") == chainId) && isNewer(row.id, row.revision)
                }
            if (isChanged) return true
            if (newest > cursor) return false
            chainRevisions[group] = newest
            return true
        }

        private suspend fun endedRows(): List<RowKey> =
            dao.findEndedRows().mapNotNull { row -> entityOf(row.entity)?.let { RowKey(it, row.entityId) } }
    }

    /** What the device knows of the rows asked for, read once. */
    private inner class RowsKnown {
        private val rows = HashMap<RowKey, RowKnowledge>()

        fun of(key: RowKey): RowKnowledge = rows[key] ?: RowKnowledge.NONE

        suspend fun load(keys: Collection<RowKey>) = keys.toSet().filter { it !in rows }.groupBy({ it.entity }, { it.id }).forEach { (entity, ids) ->
            ids.chunked(MAX_BOUND_IDS).forEach { chunk ->
                chunk.forEach { rows[RowKey(entity, it)] = RowKnowledge.NONE }
                dao.findRevisions(entity.wire, chunk).forEach { rows[RowKey(entity, it.id)] = RowKnowledge(it.knownRevision, it.generatedUntouched) }
            }
        }

        suspend fun loadFor(transaction: PendingTransaction) = load(
            transaction.entries.map { it.key } + transaction.entries.mapNotNull { entry ->
                entry.image["task_id"]?.takeIf { entry.key.entity == SyncEntity.TASK_ITEM }?.let { RowKey(SyncEntity.TASK, it) }
            },
        )
    }

    /** The transactions that are in no batch, in order, read in pages. A transaction's entries are neighbours. */
    private inner class WaitingTransactions {
        private val buffer = ArrayDeque<Pair<SyncOutboxEntity, Map<String, String?>>>()
        private var position = 0L
        private var ended = false

        private suspend fun peek(): Pair<SyncOutboxEntity, Map<String, String?>>? {
            if (buffer.isEmpty() && !ended) {
                val rows = dao.findWaitingEntries(position, PAGE)
                ended = rows.size < PAGE
                if (rows.isNotEmpty()) {
                    position = rows.last().seq
                    val images = if (rows.none { it.kind == CREATE || it.kind == DELETE }) emptyMap()
                    else dao.findImages(rows.first().seq, position).groupBy { it.seq }
                    rows.mapTo(buffer) { row -> row to images[row.seq].orEmpty().associate { it.columnName to it.value } }
                }
            }
            return buffer.firstOrNull()
        }

        suspend fun next(): PendingTransaction? {
            val first = peek()?.first ?: return null
            val entries = ArrayList<PendingEntry>()
            while (true) {
                val (row, image) = peek()?.takeIf { it.first.txSeq == first.txSeq } ?: break
                buffer.removeFirst()
                entries += row.toPending(image)
            }
            return PendingTransaction(first.txSeq, entries, first.groupId, first.intent)
        }
    }

    private class Sender(val cursor: Long, val generation: Long, val deviceId: String)

    private suspend fun sender(): Sender {
        val row = dao.findSender() ?: SyncSenderRow(null, null, null)
        return Sender(
            checkNotNull(row.cursor) { "Only a bound installation pushes" },
            checkNotNull(row.dataGeneration) { "Only a bound installation pushes" },
            checkNotNull(row.installationId) { "Only a bound installation pushes" },
        )
    }

    private companion object {
        const val SERIES = "series"
        const val PAGE = 500

        /** Members of one group and changes of one request, by the request's schema (D-173). */
        const val MAX_REQUEST_CHANGES = 10_000

        /** The serialized intent of a group (D-173). */
        const val MAX_INTENT_BYTES = 64 * 1024

        /** The body around its changes: two IDs of at most 64 characters, the cursor and the names. */
        const val ENVELOPE_BYTES = 256
    }
}
