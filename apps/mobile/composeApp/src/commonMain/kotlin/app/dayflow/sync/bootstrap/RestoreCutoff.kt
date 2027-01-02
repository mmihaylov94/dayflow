package app.dayflow.sync.bootstrap

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.SyncRowImageEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.data.scheduleFromStorage
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.entityOf
import app.dayflow.sync.push.GENERATED_THROUGH
import app.dayflow.sync.push.RestoredSubtasks
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rows.isDeterministic
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.storedOf
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.wire.completed
import app.dayflow.task.isOccurrenceDate
import kotlinx.datetime.LocalDate

/**
 * Makes the outbox what it would be if the user had begun with the restored account (`docs/SYNC_PROTOCOL.md` section 14,
 * "Account replace journal"). Everything up to the confirmation goes. What the user did afterwards stays and is replayed like
 * after a reset; only changes that depend on something that went are put on new ground here.
 */
internal class RestoreCutoff(private val database: DayflowDatabase, private val conflicts: ConflictStore, private val restored: RestoredSubtasks) {
    private val dao = database.bootstrapDao()
    private val rowDao = database.serverRowDao()
    private val resultDao = database.pushResultDao()
    private val conflictDao = database.conflictDao()
    private val journalDao = database.replaceJournalDao()

    /** Only inside the transaction that replaces the data, before anything else is replayed. */
    suspend fun apply(scope: WriteScope, rows: List<ServerRow>, cutoff: Long) {
        val staged = rows.associateBy { it.key }
        restored.giveUpDeletes(scope, cutoff) { staged[it] is ServerRow.Live }

        val given = journalDao.findRowsBefore(cutoff).mapNotNullTo(HashSet()) { row -> entityOf(row.entity)?.let { RowKey(it, row.entityId) } }
        journalDao.deleteImagesBefore(cutoff)
        journalDao.deleteEntriesBefore(cutoff)

        Later(staged).run()
        closeAnswered(scope, given)
        closeRestored(scope, staged)
    }

    /** The question of an ended series was about a change that the user has given up. */
    private suspend fun closeAnswered(scope: WriteScope, given: Set<RowKey>) = conflictDao.findEntryRows(ENDED).forEach { entry ->
        val key = entityOf(entry.entity)?.let { RowKey(it, entry.entityId) }
        if (key in given && rowDao.findPendingEntries(entry.entity, listOf(entry.entityId)).isEmpty()) conflicts.close(scope, entry.id)
    }

    /**
     * A row was deleted elsewhere, and the backup brought back exactly what the entry still has. Restoring it from there would
     * make a second one. Where anything differs, the entry can be the only place that has the user's version.
     */
    private suspend fun closeRestored(scope: WriteScope, staged: Map<RowKey, ServerRow>) = conflictDao.findEntryRows(DELETED).forEach { entry ->
        val lost = conflicts.find(entry.id)?.snapshot?.rows.orEmpty()
        val isBack = lost.isNotEmpty() && lost.all { (key, values) ->
            val row = (staged[key] as? ServerRow.Live)?.values
            row != null && (row.keys - NOT_CONTENT).all { row[it] == values[it] }
        }
        if (isBack) conflicts.close(scope, entry.id)
    }

    /** The changes after the confirmation. */
    private inner class Later(private val staged: Map<RowKey, ServerRow>) {
        private lateinit var pending: Map<RowKey, List<SyncOutboxEntity>>
        private val tasks = LinkedHashMap<RowKey, StoredRow>()
        private val items = LinkedHashMap<RowKey, StoredRow>()

        /** By task: its subtasks, and those that were removed from it. */
        private val itemsOf = HashMap<String, List<RowKey>>()
        private val removedFrom = HashSet<String>()

        suspend fun run() {
            pending = dao.findAllEntries().groupBy { checkNotNull(it.key) { "Unknown entity ${it.entity}" } }
            dao.findAllRowNames().filter { it.entity == SyncEntity.TASK.wire || it.entity == SyncEntity.TASK_ITEM.wire }.groupBy { it.entity }.forEach { (wire, names) ->
                val entity = checkNotNull(entityOf(wire))
                val target = if (entity == SyncEntity.TASK) tasks else items
                rowDao.findRows(entity, names.map { it.entityId }).forEach { (id, row) -> target[RowKey(entity, id)] = row }
            }
            itemsOf += items.keys.groupBy { items.getValue(it)["task_id"].orEmpty() }
            pending.filterKeys { it.entity == SyncEntity.TASK_ITEM }.values.flatten().filter { it.kind == DELETE && it.origin == WriteOrigin.USER.id }
                .forEach { delete -> rowDao.findRowImage(delete.seq).firstOrNull { it.columnName == "task_id" }?.value?.let(removedFrom::add) }

            dropDerived()
            val touched = tasks.keys.filter { isTouchedOccurrence(it) }.groupBy { admits(it) }
            touched[false].orEmpty().forEach { key -> delete(pending[key].orEmpty().filter { it.kind == CREATE }) }
            create(touched[true].orEmpty())
            rebaseDeletes()
        }

        private fun hasCreate(key: RowKey) = pending[key].orEmpty().any { it.kind == CREATE }

        private fun isLive(key: RowKey) = staged[key] is ServerRow.Live

        private fun seriesOf(task: RowKey): RowKey? = tasks[task]?.get("series_id")?.let { RowKey(SyncEntity.TASK_SERIES, it) }

        /**
         * Occurrences that nobody touched and how far a series was generated follow from the series as it was. Generation
         * makes them again from the restored one. A series that began after the confirmation keeps its own.
         */
        private suspend fun dropDerived() {
            val rows = tasks.keys.filter { key -> hasCreate(key) && seriesOf(key)?.let { !hasCreate(it) } == true }
            val untouched = rows.map { it.id }.chunked(MAX_BOUND_IDS).flatMap { rowDao.findRowStates(SyncEntity.TASK.wire, it) }
                .filter { it.generatedUntouched }.map { RowKey(SyncEntity.TASK, it.id) }
            val derived = untouched.map { key -> (itemsOf[key.id].orEmpty() + key).flatMap { pending[it].orEmpty() } }
                .filter { entries -> entries.all { it.origin == WriteOrigin.GENERATED.id } }.flatten()
            val reached = pending.filterKeys { it.entity == SyncEntity.TASK_SERIES && !hasCreate(it) }.values.flatten()
                .filter { it.kind == UPDATE && it.columnName == GENERATED_THROUGH }
            delete(derived + reached)
        }

        private suspend fun delete(entries: List<SyncOutboxEntity>) {
            if (entries.isEmpty()) return
            entries.map { it.seq }.chunked(MAX_BOUND_IDS).forEach {
                rowDao.deleteRowImages(it)
                rowDao.deletePendingEntries(it)
            }
            val gone = entries.mapTo(HashSet()) { it.seq }
            pending = pending.mapValues { (_, left) -> left.filter { it.seq !in gone } }.filterValues { it.isNotEmpty() }
        }

        /** An occurrence of a restored series that the backup did not have and that the user changed. Its ID is the same everywhere. */
        private fun isTouchedOccurrence(key: RowKey): Boolean {
            val row = staged[key]
            if (!isDeterministic(key) || row is ServerRow.Live || row is ServerRow.Gone && row.reason != TombstoneReason.REPLACED) return false
            if (seriesOf(key)?.let(::isLive) != true) return false
            return key.id in removedFrom || (itemsOf[key.id].orEmpty() + key).any { own -> pending[own].orEmpty().any { it.origin == WriteOrigin.USER.id } }
        }

        /** Whether the series, as it is with the changes that stay, has an occurrence on the day of [key]. */
        private suspend fun admits(key: RowKey): Boolean {
            val series = checkNotNull(seriesOf(key))
            val date = tasks.getValue(key)["occurrence_date"] ?: return false
            val values = LinkedHashMap(storedOf(SyncEntity.TASK_SERIES, (staged.getValue(series) as ServerRow.Live).values) ?: return false)
            val changed = pending[series].orEmpty().filter { it.kind == UPDATE }.mapTo(HashSet()) { it.columnName }
            val here = rowDao.findRows(SyncEntity.TASK_SERIES, listOf(series.id))[series.id]
            if (here != null) MergeUnits.of(SyncEntity.TASK_SERIES).filter { unit -> unit.columns.any { it in changed } }.forEach { unit ->
                unit.columns.forEach { values[it] = here[it] }
            }
            return try {
                val until = values["until_date"]
                // ISO dates compare as text.
                (until == null || date <= until) && isOccurrenceDate(
                    scheduleFromStorage(values["repeat_rule"], values["weekdays"], "Series ${series.id}"),
                    LocalDate.parse(checkNotNull(values["anchor_date"])), LocalDate.parse(date),
                )
            } catch (_: IllegalArgumentException) {
                false
            } catch (_: IllegalStateException) {
                false
            }
        }

        /**
         * Gives each of [occurrences] and its subtasks a create where none waits, with the row as it was before the changes
         * that do, so the account gets it as this device shows it. The creates come first, because the changes follow them.
         */
        private suspend fun create(occurrences: List<RowKey>) {
            val missing = occurrences.map { key -> (listOf(key) + itemsOf[key.id].orEmpty()).filter { !hasCreate(it) && !isLive(it) } }.filter { it.isNotEmpty() }
            occurrences.forEach { rowDao.markTouched(it.entity.wire, it.id) }
            val count = missing.sumOf { it.size }
            if (count == 0) return
            dao.negateEntrySeqs(count)
            dao.restoreEntrySeqs()
            dao.negateImageSeqs(count)
            dao.restoreImageSeqs()
            var seq = 0L
            missing.forEachIndexed { index, keys ->
                val entries = keys.map { key ->
                    SyncOutboxEntity(
                        seq = ++seq,
                        // Every occurrence is a transaction of its own, before all captured ones.
                        txSeq = index.toLong() - missing.size,
                        entity = key.entity.wire,
                        entityId = key.id,
                        kind = CREATE,
                        origin = WriteOrigin.USER.id,
                        columnName = null,
                        fromValue = null,
                        toValue = null,
                        baseRevision = null,
                        groupId = null,
                        intent = null,
                        opId = null,
                        batchId = null,
                    )
                }
                dao.insertEntries(entries)
                entries.zip(keys).forEach { (entry, key) ->
                    dao.insertImages(before(key).map { (column, value) -> SyncRowImageEntity(entry.seq, column, value) })
                }
            }
            pending = dao.findAllEntries().groupBy { checkNotNull(it.key) }
        }

        /** The row of [key] without the changes that wait. */
        private fun before(key: RowKey): Map<String, String?> {
            val row = tasks[key] ?: items.getValue(key)
            return row.values + pending[key].orEmpty().filter { it.kind == UPDATE }.distinctBy { it.columnName }.associate { it.columnName.orEmpty() to it.fromValue }
        }

        /**
         * A delete of exactly what the backup brought back is one of the restored row. Any other keeps what it had seen: when
         * the account's row has changed since, the server refuses it, and the user is told that the row is still there. The
         * place of a row is not part of it (M10). An edit that was never sent and the delete after it are one delete of the row
         * as the account knew it, as always, so it applies if the restore left that row as it was.
         */
        private suspend fun rebaseDeletes() = pending.forEach { (key, entries) ->
            val row = staged[key] as? ServerRow.Live ?: return@forEach
            val delete = entries.lastOrNull { it.kind == DELETE } ?: return@forEach
            val before = rowDao.findRowImage(delete.seq).associate { it.columnName to it.value } +
                entries.filter { it.kind == UPDATE && it.seq < delete.seq }.distinctBy { it.columnName }.associate { it.columnName.orEmpty() to it.fromValue }
            val known = completed(key.entity, before)
            val now = storedOf(key.entity, row.values)
            when {
                now != null && (now.keys - NOT_CONTENT).all { now[it] == known[it] } -> resultDao.storeDeleteBase(delete.seq, row.revision, null)
                // It was never known from the account, so it is compared by its content.
                delete.baseRevision == null -> resultDao.storeDeleteBase(delete.seq, null, delete.fromValue ?: wireOf(key.entity, before).toString())
            }
        }
    }

    private companion object {
        const val ENDED = "ended"
        const val DELETED = "deleted"
        val NOT_CONTENT = setOf("sort_key", GENERATED_THROUGH)
    }
}
