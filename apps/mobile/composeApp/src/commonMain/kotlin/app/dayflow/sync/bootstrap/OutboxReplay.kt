package app.dayflow.sync.bootstrap

import app.dayflow.data.CategorySeed
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.SyncRowImageEntity
import app.dayflow.data.SyncRowStateEntity
import app.dayflow.data.SyncTombstoneEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.entityOf
import app.dayflow.sync.push.CHAIN
import app.dayflow.sync.push.GENERATED_THROUGH
import app.dayflow.sync.push.PIECES
import app.dayflow.sync.push.RestoredSubtasks
import app.dayflow.sync.push.frozenCreateValues
import app.dayflow.sync.push.readJson
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.Refusal
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.ServerRows
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rows.isDeterministic
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.storedOf
import app.dayflow.sync.rows.unitChange
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rows.writeRow
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.changedUnits
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import app.dayflow.task.SortKeys
import kotlin.time.Clock
import kotlinx.serialization.json.JsonObject

/**
 * The complete account: every live row and the tombstones the server still keeps. [moreWaiting]: the server already has
 * newer changes, so a missing reference may still come. [isFirst]: this installation has never been bound. [isReplaced]: the
 * account's data was replaced as a whole since this device last saw it. [cutoff]: the replacement was this device's own, and
 * the user gave up every change up to this transaction (`tx_seq`).
 */
internal class AccountSnapshot(
    val rows: List<ServerRow>,
    val moreWaiting: Boolean,
    val isFirst: Boolean,
    val isReplaced: Boolean,
    val cutoff: Long? = null,
)

/**
 * [held] rows could not be written yet and stay staged for the next pull. [isIncomplete]: one of them refers to something
 * that the account itself lacks.
 */
internal class ReplayReport(val held: List<ServerRow>, val isIncomplete: Boolean, val remindersChanged: Boolean, val newEntries: Int)

/**
 * Makes the synchronized tables what the account holds plus the changes that still wait (`docs/SYNC_PROTOCOL.md` section
 * 12, "Outbox replay").
 *
 * The rows go through [rowWriter], as after a push or a pull, so a pending change is kept, turned into an entry or dropped by
 * the same rules everywhere. What is special about a complete account is decided here: a local row that it lacks is gone, unless
 * a pending create explains it, and what this device knew before about revisions and tombstones no longer counts.
 */
internal class OutboxReplay(
    database: DayflowDatabase,
    private val rowWriter: ServerRowWriter,
    private val conflicts: ConflictStore,
    private val clock: Clock,
) {
    private val dao = database.bootstrapDao()
    private val rowDao = database.serverRowDao()
    private val outboxDao = database.outboxDao()
    private val conflictDao = database.conflictDao()
    private val resultDao = database.pushResultDao()
    private val restore = RestoreCutoff(database, conflicts, RestoredSubtasks(database, conflicts, clock))

    /** Only inside the transaction that replaces the data, with every row of [snapshot] still staged. */
    suspend fun apply(scope: WriteScope, snapshot: AccountSnapshot): ReplayReport {
        snapshot.cutoff?.let { restore.apply(scope, snapshot.rows, it) }
        releaseBatch(snapshot)
        forgetLostRevisions(snapshot)
        val replay = Replay(snapshot)
        replay.load()
        val report = replay.run(scope)
        closeSettledEntries(scope)
        return report
    }

    /** The server may hold the frozen batch although its answer never came. What it holds of it is no other device's value. */
    private suspend fun releaseBatch(snapshot: AccountSnapshot) {
        val server = snapshot.rows.filterIsInstance<ServerRow.Live>().associate { it.key to it.values }
        outboxDao.findFrozenEntries().groupBy { checkNotNull(it.key) }.forEach { (key, frozen) ->
            val create = frozen.firstOrNull { it.kind == CREATE && it.toValue != null }
            if (create != null) rebase(create, server[key], frozen.maxOf { it.seq })
            // What was folded into a create is part of the values it was sent with.
            server[key]?.let { row -> dropSent(key, row, frozen.filter { it.kind == UPDATE && it.opId != create?.opId }) }
        }
        outboxDao.releaseBatch()
    }

    /**
     * What a frozen create was sent with is its base: the server may hold exactly that. One that already had a base keeps it
     * for the units in which the server does not have the sent values, unless the user has set such a unit back to its base
     * since, after [lastSent]: the create would no longer change it, and nobody would ask about another device's value.
     */
    private suspend fun rebase(create: SyncOutboxEntity, server: WireValues?, lastSent: Long) {
        val sentText = frozenCreateValues(checkNotNull(create.toValue))
        val base = create.fromValue?.let(::readJson)
        val sent = readJson(sentText)
        if (base == null || sent == null || server == null) {
            if (create.fromValue == null) outboxDao.storeBase(create.seq, sentText)
            return
        }
        val key = checkNotNull(create.key)
        val later = rowDao.findPendingEntries(key.entity.wire, listOf(key.id)).filter { it.seq > lastSent && it.kind == UPDATE }
            .associate { it.columnName.orEmpty() to wireOf(key.entity, it.columnName.orEmpty(), it.toValue) }
        val own = MergeUnits.of(key.entity).filter { unit ->
            val hasArrived = unit.columns.all { it in sent && sent[it] == server[it] }
            val isSetBack = unit.columns.any { it in later } && unit.columns.all { it in sent && (later[it] ?: sent[it]) == base[it] }
            hasArrived || isSetBack
        }
        outboxDao.storeBase(create.seq, JsonObject(base + own.flatMap { it.columns }.associateWith(sent::getValue)).toString())
    }

    /**
     * Drops the [frozen] changes of a unit up to the last one whose value the server has, when the user changed the unit again
     * since: the later change starts from that value. Alone, such a change is settled like any other equal value. A group
     * keeps its members; the server sees that they are done.
     *
     * When what is left ends at the value it started from, it would count as changed and changed back, but another device can
     * have answered to the value in between. The way back from what was sent stays then, and the server decides about it.
     */
    private suspend fun dropSent(key: RowKey, server: WireValues, frozen: List<SyncOutboxEntity>) = MergeUnits.of(key.entity).forEach { unit ->
        // An operation's ID is its place in the batch.
        val sent = frozen.filter { it.columnName in unit.columns }.groupBy { it.opId?.toIntOrNull() ?: 0 }.entries.sortedBy { it.key }.map { it.value }
        if (sent.isEmpty()) return@forEach
        val all = rowDao.findPendingEntries(key.entity.wire, listOf(key.id)).filter { it.kind == UPDATE && it.columnName in unit.columns }
        val arrived = sent.indexOfLast { unitChange(key.entity, unit, it)?.to == unit.valueIn(server) }
        val done = sent.take(arrived + 1).flatten().filter { it.groupId == null }.mapTo(HashSet()) { it.seq }
        if (done.isNotEmpty() && all.any { it.seq > done.max() }) delete(done) else done.clear()

        fun isUndone(entries: List<SyncOutboxEntity>) = unitChange(key.entity, unit, entries)?.let { it.from == it.to } == true
        val left = all.filter { it.seq !in done }
        if (left.any { it.groupId != null } || !isUndone(left)) return@forEach
        val way = sent.indices.map { count -> sent.take(count + 1).flatten().mapTo(HashSet()) { it.seq } }
            .firstOrNull { seqs -> left.any { it.seq !in seqs } && !isUndone(left.filter { it.seq !in seqs }) } ?: return@forEach
        delete(way - done)
    }

    /**
     * An account that went back to an older state has none of the newer revisions that a waiting change had seen, and may never
     * reach them. Without a revision the server refuses a series change as `chain_changed`, and its entry asks the user. It
     * compares a delete by value, so another device's change is not deleted unseen.
     */
    private suspend fun forgetLostRevisions(snapshot: AccountSnapshot) {
        val revisions = snapshot.rows.associate { it.key to it.revision }
        val newest = revisions.values.maxOrNull() ?: 0
        fun isLost(key: RowKey, seen: Long?) = (seen ?: 0) > (revisions[key] ?: newest)
        resultDao.findWaitingIntents().forEach { group ->
            val intent = readJson(group.intent) ?: return@forEach
            val seen = (intent[CHAIN] as? JsonObject)?.get(PIECES) as? JsonObject ?: return@forEach
            if (seen.keys.any { id -> isLost(RowKey(SyncEntity.TASK_SERIES, id), seen.number(id)) }) {
                outboxDao.storeIntent(group.groupId, JsonObject(intent - CHAIN).toString())
            }
        }
        dao.findAllEntries().groupBy { checkNotNull(it.key) { "Unknown entity ${it.entity}" } }.forEach { (key, entries) ->
            entries.filter { it.kind == DELETE && isLost(key, it.baseRevision) }.forEach { compareByValue(key, it, entries) }
        }
    }

    /** Takes the revision from [delete] and gives it the row as the account had it, before the changes among [entries] that go with it. */
    private suspend fun compareByValue(key: RowKey, delete: SyncOutboxEntity, entries: List<SyncOutboxEntity>) {
        val folded = entries.filter { it.seq < delete.seq }.takeLastWhile { it.kind == UPDATE && it.groupId == delete.groupId }
        val before = rowDao.findRowImage(delete.seq).associate { it.columnName to it.value } +
            folded.distinctBy { it.columnName }.associate { it.columnName.orEmpty() to it.fromValue }
        rowDao.deletePendingEntries(listOf(delete.seq))
        dao.insertEntries(listOf(delete.copy(fromValue = wireOf(key.entity, before).toString(), baseRevision = null)))
    }

    private suspend fun delete(seqs: Collection<Long>) = seqs.chunked(MAX_BOUND_IDS).forEach {
        rowDao.deleteRowImages(it)
        rowDao.deletePendingEntries(it)
    }

    /** A parked change whose last transaction was dropped has nothing left to send. */
    private suspend fun closeSettledEntries(scope: WriteScope) = conflicts.parkedTxSeqs().forEach { (id, parked) ->
        if (parked.chunked(MAX_BOUND_IDS).all { rowDao.findPendingTransactions(it).isEmpty() }) conflicts.close(scope, id)
    }

    /** One replay. [local] and [pending] follow what it changes before the rows are written. */
    private inner class Replay(private val snapshot: AccountSnapshot) {
        private val staged = snapshot.rows.associateBy { it.key }
        private val isEmpty = snapshot.rows.none { it is ServerRow.Live }
        private val now = clock.now().toEpochMilliseconds()
        private val local = LinkedHashMap<RowKey, StoredRow>()
        private val pending = LinkedHashMap<RowKey, List<SyncOutboxEntity>>()

        suspend fun load() {
            dao.findAllRowNames().groupBy({ checkNotNull(entityOf(it.entity)) }, { it.entityId }).forEach { (entity, ids) ->
                rowDao.findRows(entity, ids).forEach { (id, row) -> local[RowKey(entity, id)] = row }
            }
            dao.findAllEntries().groupByTo(LinkedHashMap()) { checkNotNull(it.key) { "Unknown entity ${it.entity}" } }.let { pending += it }
        }

        private fun hasPendingCreate(key: RowKey) = pending[key].orEmpty().any { it.kind == CREATE }

        suspend fun run(scope: WriteScope): ReplayReport {
            giveCreatesTheirBase()
            dropDecidedDefaults()
            val aside = settleDeletes(scope)
            forgetTheOldAccount()
            val defaults = if (snapshot.isFirst && isEmpty) defaultsToKeep() else emptyList()
            val missing = missingRows(defaults.toSet())
            // Where the tasks of such a category went is in the tasks themselves, so no notice may guess it.
            missing.filter { it.key.entity == SyncEntity.CATEGORY }.forEach { storeTombstone(it) }

            val rows = staged.values.filter { it.key !in aside }
            val unchanged = unchangedRows(rows)
            unchanged.forEach { storeRevision(it) }
            val report = rowWriter.apply(
                scope,
                ServerRows(rows - unchanged.toSet() + missing, refusals = alreadyGenerated(), mayDefer = snapshot.moreWaiting),
            )

            // The server has no tombstone of these; they only had to leave the planner.
            missing.forEach { rowDao.deleteTombstone(it.key.entity.wire, it.key.id) }
            aside.mapNotNull { staged[it] as? ServerRow.Gone }.forEach { storeTombstone(it) }
            enqueue(defaults)
            return ReplayReport(
                held = (staged.values + missing).filter { it.key in report.held },
                isIncomplete = report.unresolved.any { it in staged },
                remindersChanged = report.remindersChanged,
                newEntries = report.newEntries,
            )
        }

        /**
         * A create that waited may have reached the server before the reset. With its base the server can tell a later edit
         * from the row it already has.
         */
        private suspend fun giveCreatesTheirBase() = pending.forEach { (key, entries) ->
            entries.filter { it.kind == CREATE && it.fromValue == null }.forEach {
                outboxDao.storeBase(it.seq, wireOf(key.entity, imageOf(it)).toString())
            }
        }

        private suspend fun imageOf(entry: SyncOutboxEntity) = rowDao.findRowImage(entry.seq).associate { it.columnName to it.value }

        /**
         * The default categories go only into an empty account. One that still waits unchanged gives way when the account knows
         * its ID, deleted or not, or got data from elsewhere, unless another pending change needs it.
         */
        private suspend fun dropDecidedDefaults() {
            val needed = pending.filter { (_, entries) -> entries.any { it.kind == CREATE || it.columnName == "category_id" } }
                .mapNotNullTo(HashSet()) { (key, _) -> local[key]?.get("category_id") }
            pending.keys.filter { it.entity == SyncEntity.CATEGORY && isUnchangedDefault(it) }
                .filter { it in staged || !isEmpty && it.id !in needed }
                .forEach { drop(it, pending.getValue(it)) }
        }

        private suspend fun isUnchangedDefault(key: RowKey): Boolean {
            val create = pending.getValue(key).singleOrNull { it.kind == CREATE && it.origin == WriteOrigin.SEED.id } ?: return false
            val base = create.fromValue?.let(::readJson) ?: return false
            return key in local && pending.getValue(key).size == 1 && changedUnits(key.entity, base, wireOf(key.entity, imageOf(create))).isEmpty()
        }

        /**
         * A row deleted here that the account does not have either needs no delete (M6). Only a generated ID keeps it, so that
         * the account records it and no device generates the row again. Returns the rows that must not reach the row writer,
         * because it would settle such a delete by the rules of a pull.
         */
        private suspend fun settleDeletes(scope: WriteScope): Set<RowKey> {
            val aside = HashSet<RowKey>()
            val settled = HashSet<RowKey>()
            pending.entries.filter { it.key !in local }.map { it.toPair() }.forEach { (key, entries) ->
                val row = staged[key]
                if (row is ServerRow.Live || row is ServerRow.Gone && row.reason == TombstoneReason.DELETED) return@forEach
                val isCreated = hasPendingCreate(key)
                when {
                    isDeterministic(key) -> {
                        aside += key
                        val delete = entries.lastOrNull { it.kind == DELETE }
                        if (!isCreated) drop(key, entries.filter { it != delete })
                    }
                    // Its create may be on the way, and the delete follows it.
                    isCreated && row == null -> Unit
                    else -> {
                        drop(key, entries)
                        settled += key
                    }
                }
            }
            conflicts.closeDeleted(scope, settled)
            return aside
        }

        private suspend fun drop(key: RowKey, entries: List<SyncOutboxEntity>) {
            if (entries.isEmpty()) return
            delete(entries.map { it.seq })
            val left = pending.getValue(key) - entries.toSet()
            if (left.isEmpty()) pending -= key else pending[key] = left
        }

        /**
         * Tombstones and revisions from before the snapshot. A series also gives up how far it was generated, unless that is
         * still to be sent: otherwise occurrences that the account lacks would never be generated again.
         */
        private suspend fun forgetTheOldAccount() {
            dao.deleteAllTombstones()
            dao.deleteStaleRowStates()
            staged.values.filter { it is ServerRow.Live && it.key.entity == SyncEntity.TASK_SERIES }.forEach { row ->
                val here = local[row.key] ?: return@forEach
                val reached = (row as ServerRow.Live).values.text(GENERATED_THROUGH) ?: return@forEach
                if (pending[row.key].orEmpty().any { it.kind == CREATE || it.columnName == GENERATED_THROUGH }) return@forEach
                if (checkNotNull(here[GENERATED_THROUGH]) <= reached) return@forEach
                local[row.key] = here.with(GENERATED_THROUGH to reached).also { rowDao.writeRow(row.key, it, exists = true) }
            }
        }

        /** The local rows that the account does not have and that nothing here is about to create in it. */
        private fun missingRows(kept: Set<RowKey>): List<ServerRow.Gone> {
            val reason = if (snapshot.isReplaced) TombstoneReason.REPLACED else TombstoneReason.DELETED
            return local.keys.filter { it !in staged && it !in kept && !hasPendingCreate(it) }.map { ServerRow.Gone(it, 0, reason, null) }
        }

        /** Rows that are already as the account has them and that no pending change or open question is about. */
        private suspend fun unchangedRows(rows: Collection<ServerRow>): List<ServerRow.Live> {
            val asked = conflictDao.findEntryRows(ConflictKind.FIELD.name.lowercase()).mapTo(HashSet()) { it.entity to it.entityId }
            return rows.filterIsInstance<ServerRow.Live>().filter { row ->
                val here = local[row.key]
                here != null && row.key !in pending && (row.key.entity.wire to row.key.id) !in asked && here.values == storedOf(row.key.entity, row.values)
            }
        }

        private suspend fun storeRevision(row: ServerRow) {
            if (rowDao.updateKnownRevision(row.key.entity.wire, row.key.id, row.revision) == 0) {
                rowDao.insertRowState(SyncRowStateEntity(row.key.entity.wire, row.key.id, row.revision, generatedUntouched = false))
            }
        }

        private suspend fun storeTombstone(row: ServerRow.Gone) {
            rowDao.deleteTombstone(row.key.entity.wire, row.key.id)
            rowDao.insertTombstone(
                SyncTombstoneEntity(row.key.entity.wire, row.key.id, row.revision, row.reason.name.lowercase(), row.replacedBy, now),
            )
        }

        /**
         * M25: occurrences nobody touched on dates that the account has generated already. It would have them, so they were
         * deleted there. The writer removes them, with their subtasks, as it does after the server's own refusal.
         */
        private suspend fun alreadyGenerated(): List<Refusal> {
            val waiting = pending.filter { (key, entries) ->
                key.entity == SyncEntity.TASK && key in local && key !in staged && hasPendingCreate(key) &&
                    entries.all { it.origin == WriteOrigin.GENERATED.id }
            }.keys.filter { key ->
                val task = local.getValue(key)
                val series = task["series_id"]?.let { staged[RowKey(SyncEntity.TASK_SERIES, it)] as? ServerRow.Live }
                val reached = series?.values?.text(GENERATED_THROUGH)
                val date = task["occurrence_date"]
                // ISO dates compare as text.
                reached != null && date != null && date <= reached
            }
            return waiting.chunked(MAX_BOUND_IDS).flatMap { keys -> rowDao.findRowStates(SyncEntity.TASK.wire, keys.map { it.id }) }
                .filter { it.generatedUntouched }.map { Refusal(RowKey(SyncEntity.TASK, it.id), "already_generated", emptyMap()) }
        }

        // The default categories of an empty account.

        private fun defaultsToKeep(): List<RowKey> = CategorySeed.defaults.map { (id) -> RowKey(SyncEntity.CATEGORY, id) }
            .filter { it in local && it !in staged && !hasPendingCreate(it) }

        /**
         * Creates of the default categories, first in the outbox. Each has the seed values as its base, and changes made to it
         * since are part of its values, so of two new devices the one that changed something prevails.
         */
        private suspend fun enqueue(defaults: List<RowKey>) {
            if (defaults.isEmpty()) return
            defaults.forEach { key -> pending[key]?.let { drop(key, it) } }
            dao.negateEntrySeqs(defaults.size)
            dao.restoreEntrySeqs()
            dao.negateImageSeqs(defaults.size)
            dao.restoreImageSeqs()
            val entries = defaults.mapIndexed { index, key ->
                SyncOutboxEntity(
                    seq = index + 1L,
                    txSeq = DEFAULTS_TX_SEQ,
                    entity = key.entity.wire,
                    entityId = key.id,
                    kind = CREATE,
                    origin = WriteOrigin.SEED.id,
                    columnName = null,
                    fromValue = wireOf(key.entity, seedValues(key)).toString(),
                    toValue = null,
                    baseRevision = null,
                    groupId = null,
                    intent = null,
                    opId = null,
                    batchId = null,
                )
            }
            dao.insertEntries(entries)
            entries.forEach { entry ->
                val row = local.getValue(checkNotNull(entry.key))
                dao.insertImages(row.values.map { (column, value) -> SyncRowImageEntity(entry.seq, column, value) })
            }
        }

        /** The row as [CategorySeed] wrote it. */
        private fun seedValues(key: RowKey): Map<String, String?> {
            val position = CategorySeed.defaults.indexOfFirst { (id) -> id == key.id }
            val (_, name, icon) = CategorySeed.defaults[position]
            return local.getValue(key).values + mapOf(
                "name" to name,
                "icon" to icon.key,
                "color" to CategorySeed.defaultColor.key,
                "sort_key" to SortKeys.initial(CategorySeed.defaults.size)[position],
            )
        }
    }

    private companion object {
        /** Before every captured transaction: those count from 1. */
        const val DEFAULTS_TX_SEQ = 0L
    }
}
