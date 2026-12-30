package app.dayflow.sync.rows

import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.ServerRowDao
import app.dayflow.data.SyncOutboxEntity
import app.dayflow.data.SyncRowStateEntity
import app.dayflow.data.SyncTombstoneEntity
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.wire.Tombstone

internal const val CREATE = "create"
internal const val UPDATE = "update"
internal const val DELETE = "delete"

internal val SyncOutboxEntity.key: RowKey?
    get() = SyncEntity.entries.firstOrNull { it.wire == entity }?.let { RowKey(it, entityId) }

/** The intent of the entry's group. Without a group it is a note that only this device reads. */
internal val SyncOutboxEntity.asked: String? get() = intent?.takeIf { groupId != null }

internal val SyncTombstoneEntity.tombstone: Tombstone
    get() = Tombstone(if (reason == REPLACED) TombstoneReason.REPLACED else TombstoneReason.DELETED, revision, replacedBy)

/** The note of a waiting delete of a subtask that another device has changed since: the server refuses it. */
internal const val HIDES_CHANGE = "{\"hidesChange\":true}"

internal const val REPLACED = "replaced"
internal const val DELETED = "deleted"

/**
 * The planner tables and the outbox as they were before the writer wrote anything, read once per row. The writer plans
 * completely on this before its first write, so nothing here goes stale.
 */
internal class LocalPlanner(private val dao: ServerRowDao) {
    private val rows = HashMap<RowKey, StoredRow?>()
    private val entries = HashMap<RowKey, List<SyncOutboxEntity>>()
    private val states = HashMap<RowKey, SyncRowStateEntity?>()
    private val tombstones = HashMap<RowKey, Tombstone?>()
    private val images = HashMap<Long, Map<String, String?>>()
    private val groups = HashMap<String, List<SyncOutboxEntity>>()
    private val bySeq = HashMap<Long, SyncOutboxEntity>()
    private val lookups = HashMap<Pair<String, String>, Set<RowKey>>()

    /** Reads what the plan needs of [keys] in few statements. Everything else is read when it is asked for. */
    suspend fun load(keys: Collection<RowKey>) {
        keys.filter { it !in rows }.groupBy({ it.entity }, { it.id }).forEach { (entity, all) ->
            all.distinct().chunked(MAX_BOUND_IDS).forEach { ids ->
                val found = dao.findRows(entity, ids)
                val pending = dao.findPendingEntries(entity.wire, ids).groupBy { it.entityId }
                val known = dao.findRowStates(entity.wire, ids).associateBy { it.id }
                val gone = dao.findTombstones(entity.wire, ids).associateBy { it.id }
                ids.forEach { id ->
                    val key = RowKey(entity, id)
                    rows[key] = found[id]
                    entries[key] = pending[id].orEmpty().onEach { bySeq[it.seq] = it }
                    states[key] = known[id]
                    tombstones[key] = gone[id]?.tombstone
                }
            }
        }
    }

    suspend fun row(key: RowKey): StoredRow? = loaded(key, rows)

    /** Every outbox entry of [key] in capture order. */
    suspend fun entries(key: RowKey): List<SyncOutboxEntity> = loaded(key, entries)

    suspend fun hasEntries(): Boolean = dao.hasPendingEntries()

    /** The entries [seqs], which were read before, by row and in capture order. */
    fun entriesBySeq(seqs: Set<Long>): Map<RowKey, List<SyncOutboxEntity>> =
        seqs.sorted().map(bySeq::getValue).groupBy { checkNotNull(it.key) }

    suspend fun state(key: RowKey): SyncRowStateEntity? = loaded(key, states)

    suspend fun tombstone(key: RowKey): Tombstone? = loaded(key, tombstones)

    suspend fun image(seq: Long): Map<String, String?> =
        images.getOrPut(seq) { dao.findRowImage(seq).associate { it.columnName to it.value } }

    suspend fun groupEntries(groupId: String): List<SyncOutboxEntity> =
        groups.getOrPut(groupId) { dao.findGroupEntries(groupId).also { all -> load(all.mapNotNull { it.key }) } }

    /** The rows that belong to [key] and are removed with it, a series' occurrences not included. */
    suspend fun children(key: RowKey): Set<RowKey> = when (key.entity) {
        SyncEntity.TASK -> lookup("items", key.id, SyncEntity.TASK_ITEM) { dao.findItemsOfTask(key.id).map { it.id } }
        SyncEntity.TASK_SERIES -> lookup("template", key.id, SyncEntity.SERIES_ITEM) { dao.findItemsOfSeries(key.id).map { it.id } }
        SyncEntity.LIST -> lookup("list", key.id, SyncEntity.LIST_ITEM) { dao.findItemsOfList(key.id).map { it.id } }
        else -> emptySet()
    }

    suspend fun occurrences(series: RowKey): Set<RowKey> =
        lookup("occurrences", series.id, SyncEntity.TASK) { dao.findTasksOfSeries(series.id).map { it.id } }

    suspend fun occurrenceOn(series: String, date: String): RowKey? = dao.findTaskOn(series, date)?.let { RowKey(SyncEntity.TASK, it.id) }

    suspend fun inCategory(category: RowKey): Set<RowKey> =
        lookup("tasks", category.id, SyncEntity.TASK) { dao.findTasksInCategory(category.id).map { it.id } } +
            lookup("series", category.id, SyncEntity.TASK_SERIES) { dao.findSeriesInCategory(category.id).map { it.id } }

    suspend fun withGoal(goal: RowKey): Set<RowKey> =
        lookup("goal", goal.id, SyncEntity.TASK) { dao.findTasksOfGoal(goal.id).map { it.id } }

    suspend fun linkedTo(task: String): Set<RowKey> =
        lookup("linked", task, SyncEntity.LIST_ITEM) { dao.findItemsLinkedTo(task).map { it.id } }

    suspend fun chain(chainId: String): Set<RowKey> =
        lookup("chain", chainId, SyncEntity.TASK_SERIES) { dao.findChainPieces(chainId).map { it.id } }

    suspend fun categories(): Set<RowKey> =
        lookup("categories", "", SyncEntity.CATEGORY) { dao.findAllCategories().map { it.id } }

    suspend fun categoryTombstones(): Map<RowKey, Tombstone> =
        dao.findCategoryTombstones().associate { RowKey(SyncEntity.CATEGORY, it.id) to it.tombstone }

    private suspend fun lookup(name: String, id: String, entity: SyncEntity, find: suspend () -> List<String>): Set<RowKey> =
        lookups.getOrPut(name to id) { find().mapTo(LinkedHashSet()) { RowKey(entity, it) }.also { load(it) } }

    private suspend fun <T> loaded(key: RowKey, from: Map<RowKey, T>): T {
        if (key !in rows) load(listOf(key))
        return from.getValue(key)
    }
}
