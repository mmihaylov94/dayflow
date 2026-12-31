package app.dayflow.sync.push

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.SyncRowStateEntity
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.HIDES_CHANGE
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.deleteRow
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rows.writeRow
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.task.ChecklistItemId
import kotlin.time.Clock

/**
 * Subtasks that Undo put back under a new ID while the server had not answered the delete of the old one (D-206). When the
 * delete does not happen, the two are one subtask again: the old one stays, and what the user did to the restored one since
 * becomes its changes. The restored one was never sent, so no other device knows it. When the delete happens, the restored one
 * is an ordinary new subtask and nothing here applies.
 *
 * The restored one can be deleted and restored again before the answer. Each restore has a new ID and stands for the first
 * subtask, whose delete is the one that waits; the last of them tells what the user wants.
 *
 * They are found by the note of the create alone (`WriteScope.restores`), never by a title or a place.
 */
internal class RestoredSubtasks(private val database: DayflowDatabase, private val conflicts: ConflictStore, private val clock: Clock) {
    private val dao = database.serverRowDao()
    private val results = database.pushResultDao()

    /** A subtask that Undo made: its waiting [create], and its waiting [delete] once the user removed it again. */
    private class Copy(val create: SyncOutboxEntity, val delete: SyncOutboxEntity?) {
        val key: RowKey = checkNotNull(create.key)
    }

    /** The deleted subtasks that a restored one stands for. */
    suspend fun find(): Set<RowKey> = copies().keys

    /** By deleted subtask, in the order they were made. */
    private suspend fun copies(): Map<RowKey, List<Copy>> {
        val creates = results.findRestoringCreates()
        val (present, deletes) = creates.map { it.entityId }.chunked(MAX_BOUND_IDS).map { ids ->
            dao.findRows(SyncEntity.TASK_ITEM, ids).keys to dao.findPendingEntries(SyncEntity.TASK_ITEM.wire, ids).filter { it.kind == DELETE }
        }.let { parts -> parts.flatMap { it.first }.toSet() to parts.flatMap { it.second }.associateBy { it.entityId } }
        return creates.mapNotNull { create ->
            val delete = if (create.entityId in present) null else deletes[create.entityId] ?: return@mapNotNull null
            restoredBy(create.intent)?.let { it to Copy(create, delete) }
        }.groupBy({ it.first }, { it.second })
    }

    /**
     * Before a batch is frozen: a delete that was not sent, or that the server did not apply, is taken back, so the subtask
     * was never away for anyone. Not one that hides another device's change: the server refuses it and brings that change.
     * Nor one of a subtask that this device never saw in the account, because only the server can say whether it is there.
     */
    suspend fun takeBackDeletes(scope: WriteScope) = copies().filterValues { it.last().delete == null }.keys.forEach { gone ->
        val delete = dao.findPendingEntries(gone.entity.wire, listOf(gone.id)).lastOrNull { it.kind == DELETE } ?: return@forEach
        if (delete.groupId == null && delete.baseRevision != null && delete.intent != HIDES_CHANGE) settle(scope, delete)
    }

    /**
     * Ends [delete], a delete in no group that does not happen, of a subtask that was restored. While the last restored one is
     * here, the subtask is back in its place. When that one was deleted again too, that delete is one of the subtask itself
     * and waits for its own answer. Inside a transaction with origin `remote`.
     */
    suspend fun settle(scope: WriteScope, delete: SyncOutboxEntity) {
        val gone = checkNotNull(delete.key)
        val copies = copies()[gone] ?: return
        val copy = copies.last()
        val done = hashSetOf(delete.txSeq, copy.create.txSeq)
        copies.dropLast(1).filter { it.delete != null && it.delete.groupId == null }.forEach { earlier ->
            done += remove(dao.findPendingEntries(earlier.key.entity.wire, listOf(earlier.key.id)))
        }
        if (copy.delete == null) putBack(scope, delete, copy) else handOver(delete, copy, copy.delete)
        closeEmptied(scope, done)
    }

    /**
     * Before the changes up to [cutoff] go, which a restore gave up: their deletes do not happen, and where [isRestored] says
     * that the backup has the subtask, it is back. A copy that the user made or changed later is that subtask then, or there
     * would be two of them.
     */
    suspend fun giveUpDeletes(scope: WriteScope, cutoff: Long, isRestored: (RowKey) -> Boolean) = copies().filterKeys(isRestored).forEach { (gone, copies) ->
        val delete = dao.findPendingEntries(gone.entity.wire, listOf(gone.id)).lastOrNull { it.kind == DELETE && it.txSeq <= cutoff } ?: return@forEach
        val last = copies.last().key
        if (dao.findPendingEntries(last.entity.wire, listOf(last.id)).none { it.txSeq > cutoff }) return@forEach
        // Its group goes as a whole, so nothing of it is left to say.
        settle(scope, delete.copy(groupId = null, intent = null))
    }

    /**
     * Puts the subtask of a refused [delete] back as this device had it, with nothing else to say about it: the changes made
     * before the delete wait again and are merged like any other.
     */
    suspend fun bringBack(delete: SyncOutboxEntity) {
        val key = checkNotNull(delete.key)
        dao.writeRow(key, StoredRow(imageOf(delete), clock.now().toEpochMilliseconds()), exists = false)
        storeRevision(key, delete.baseRevision)
    }

    /**
     * Puts back the subtask that [delete] removed, with the values that [restored] has now, and removes that one. The
     * row that [delete] holds is what the server had last; every difference from it is a pending change.
     */
    private suspend fun putBack(scope: WriteScope, delete: SyncOutboxEntity, restored: Copy) {
        val gone = checkNotNull(delete.key)
        val copy = restored.key
        val shown = checkNotNull(dao.findRows(copy.entity, listOf(copy.id))[copy.id])
        val later = dao.findPendingEntries(copy.entity.wire, listOf(copy.id)).filter { it.kind == UPDATE }
        val before = imageOf(delete)
        val first = LinkedHashMap(imageOf(restored.create))
        val values = LinkedHashMap(shown.values)
        values[CREATED_AT] = before[CREATED_AT]
        // Undo gave the copy a new sort key. The old one stays while it means the same place.
        if (later.none { it.columnName == SORT_KEY } && isSamePlace(copy, shown, gone, before)) {
            first[SORT_KEY] = before[SORT_KEY]
            values[SORT_KEY] = before[SORT_KEY]
        }
        val changed = MergeUnits.of(gone.entity).filter { unit -> unit.columns.any { before[it] != first[it] } }.flatMap { unit ->
            val own = later.filter { it.columnName in unit.columns }.distinctBy { it.columnName }
            // A later change of the unit starts from the old subtask's value then, and is the whole difference.
            own.forEach { dao.updateFromValue(it.seq, before[it.columnName]) }
            if (own.isEmpty()) unit.columns else emptyList()
        }

        remove(listOf(delete, restored.create))
        dao.deleteRow(copy)
        move(copy, gone)
        val now = clock.now().toEpochMilliseconds()
        val row = StoredRow(values, now)
        dao.writeRow(gone, row.with(changed.associateWith { before[it] }), exists = false)
        storeRevision(gone, delete.baseRevision)
        if (changed.isNotEmpty()) scope.asOrigin(WriteOrigin.USER) { dao.writeRow(gone, row, exists = true) }
    }

    /** [again], the delete of [restored], is the delete of its subtask then, with all that the user did to it before. */
    private suspend fun handOver(delete: SyncOutboxEntity, restored: Copy, again: SyncOutboxEntity) {
        val gone = checkNotNull(delete.key)
        val before = imageOf(delete)
        val later = dao.findPendingEntries(gone.entity.wire, listOf(restored.key.id)).filter { it.kind == UPDATE }
        later.distinctBy { it.columnName }.forEach { dao.updateFromValue(it.seq, before[it.columnName]) }
        (before + later.associate { it.columnName.orEmpty() to it.toValue }).forEach { (column, value) -> results.storeImageValue(again.seq, column, value) }
        val base = if (delete.baseRevision == null) delete.fromValue ?: wireOf(gone.entity, before).toString() else null
        results.storeDeleteBase(again.seq, delete.baseRevision, base)
        if (again.groupId == null) delete.intent?.let { results.storeNote(again.seq, it) }
        remove(listOf(delete, restored.create))
        move(restored.key, gone)
    }

    /** Everything that names [copy] means [gone] from now on, also where only the user's draft or an open screen does. */
    private suspend fun move(copy: RowKey, gone: RowKey) {
        dao.deleteRowState(copy.entity.wire, copy.id)
        results.moveItemEntries(copy.id, gone.id)
        results.moveItemIntents(copy.id, gone.id)
        database.editorDraftDao().moveSubtask(copy.id, gone.id)
        database.movedSubtasks.move(ChecklistItemId(copy.id), ChecklistItemId(gone.id))
    }

    /** Returns their transactions. */
    private suspend fun remove(entries: List<SyncOutboxEntity>): List<Long> {
        entries.map { it.seq }.chunked(MAX_BOUND_IDS).forEach {
            dao.deleteRowImages(it)
            dao.deletePendingEntries(it)
        }
        return entries.map { it.txSeq }
    }

    /** An entry that kept one of [transactions] from being sent has nothing left to decide once all of its are gone. */
    private suspend fun closeEmptied(scope: WriteScope, transactions: Set<Long>) =
        conflicts.parkedTxSeqs().filterValues { parked -> parked.any { it in transactions } }.forEach { (id, parked) ->
            if (parked.chunked(MAX_BOUND_IDS).all { dao.findPendingTransactions(it).isEmpty() }) conflicts.close(scope, id)
        }

    private suspend fun imageOf(entry: SyncOutboxEntity): Map<String, String?> = dao.findRowImage(entry.seq).associate { it.columnName to it.value }

    private suspend fun isSamePlace(copy: RowKey, shown: StoredRow, gone: RowKey, before: Map<String, String?>): Boolean {
        val order = compareBy<Pair<String, String>>({ it.first }, { it.second })
        val here = shown[SORT_KEY].orEmpty() to copy.id
        val there = before[SORT_KEY].orEmpty() to gone.id
        return dao.findItemsOfTask(shown["task_id"].orEmpty()).filter { it.id != copy.id }.map { it.sortKey to it.id }
            .all { order.compare(it, here) < 0 == order.compare(it, there) < 0 }
    }

    /** A reset can have forgotten it while the row was away. */
    private suspend fun storeRevision(key: RowKey, revision: Long?) {
        if (revision == null || dao.updateKnownRevision(key.entity.wire, key.id, revision) > 0) return
        dao.insertRowState(SyncRowStateEntity(key.entity.wire, key.id, revision, generatedUntouched = false))
    }

    private companion object {
        const val SORT_KEY = "sort_key"
        const val CREATED_AT = "created_at"
    }
}
