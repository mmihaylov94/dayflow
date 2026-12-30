package app.dayflow.sync.conflict

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.SyncConflictEntity
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.restoredBy
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rules.text
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The kinds of entry in `sync_conflicts`. A [NOTICE] only informs; every other kind waits for a decision. */
enum class ConflictKind { FIELD, DELETED, SERIES, COPY, ENDED, INVALID, INVARIANT, NOTICE }

/** The [ConflictEntry.code] of an entry whose stored text cannot be read. It is an [ConflictKind.INVALID] entry without values. */
internal const val UNREADABLE_ENTRY = "unreadable"

/**
 * The values of [root] and its children when the entry was stored. [rows] can lack the root, and hold other rows the
 * change touched. A value this version could not convert is kept as its stored text.
 */
internal data class RowSnapshot(val root: RowKey, val rows: Map<RowKey, WireValues>) {
    /** Never the values. */
    override fun toString() = "RowSnapshot(root=$root, rows=${rows.size})"
}

/**
 * One open entry. [unit], [local] and [server] are set for a merge unit with two values; [snapshot] keeps rows that may be
 * gone locally; [intent] is what the user had asked for, or for a parked transaction which transactions wait
 * ([IntendedChange]).
 */
internal data class ConflictEntry(
    val id: String,
    val kind: ConflictKind,
    val code: String?,
    val key: RowKey,
    val unit: String?,
    val local: JsonElement?,
    val server: JsonElement?,
    val snapshot: RowSnapshot?,
    val groupId: String?,
    val intent: JsonObject?,
    val createdAt: Instant,
) {
    /** Never the values. */
    override fun toString() = "ConflictEntry(id=$id, kind=$kind, code=$code, key=$key, unit=$unit)"
}

internal interface ConflictStore {
    fun observe(): Flow<List<ConflictEntry>>

    suspend fun find(id: String): ConflictEntry?

    /** Merges into the open entry of the same unit, or of the same Deleted root. Returns the entry's ID. */
    suspend fun put(scope: WriteScope, entry: ConflictEntry): String

    suspend fun close(scope: WriteScope, id: String)

    /**
     * Closes what is only about changes of [rows], which the user deleted and the account does not have any more. Not what
     * is about a subtask that Undo brought back under another ID, while the create of that one waits.
     */
    suspend fun closeDeleted(scope: WriteScope, rows: Set<RowKey>)

    /** The transactions (`tx_seq`) each parked entry keeps from being sent, by entry ID. */
    suspend fun parkedTxSeqs(): Map<String, Set<Long>>
}

/**
 * The entries in Room. Every write needs the scope of the caller's transaction, so an entry commits with the change that
 * caused it. Stored text that cannot be read shows as a generic entry ([UNREADABLE_ENTRY]) and is never overwritten by a
 * merge, so a later version can still read it.
 */
internal class RoomConflictStore(database: DayflowDatabase) : ConflictStore {
    private val dao = database.conflictDao()
    private val results = database.pushResultDao()

    override fun observe(): Flow<List<ConflictEntry>> = dao.observeEntries().map { rows -> rows.map(::entryOf) }

    override suspend fun find(id: String): ConflictEntry? = dao.findEntry(id)?.let(::entryOf)

    /**
     * Also stores an entry with the ID of an open one in its place. A Field entry takes the place of the open one for its
     * unit. A Deleted entry takes in every open one that has a row in common with it, or the parent or a child of one, so a
     * row and its children have one; its own values win. The surviving entry keeps the older ID and time, and stays marked when
     * one of them had lost something ([isShortened]). An entry that is too large to be read again loses content ([fitted]).
     */
    override suspend fun put(scope: WriteScope, entry: ConflictEntry): String {
        val open = dao.findEntry(entry.id)
        if (open != null) {
            dao.updateEntry(rowOf(fitted(entry.copy(createdAt = Instant.fromEpochMilliseconds(open.createdAt)))))
            return entry.id
        }
        val merged = when (entry.kind) {
            ConflictKind.FIELD -> openEntries(ConflictKind.FIELD).firstOrNull { it.key == entry.key && it.unit == entry.unit }
                ?.let { entry.copy(id = it.id, createdAt = it.createdAt) }
            ConflictKind.DELETED -> mergeDeleted(entry)
            else -> null
        }
        if (merged == null) dao.insertEntry(rowOf(fitted(entry))) else dao.updateEntry(rowOf(fitted(merged)))
        return (merged ?: entry).id
    }

    override suspend fun close(scope: WriteScope, id: String) {
        dao.deleteEntry(id)
    }

    override suspend fun closeDeleted(scope: WriteScope, rows: Set<RowKey>) {
        if (rows.isEmpty()) return
        val deleted = rows - results.findRestoringCreates().mapNotNullTo(HashSet()) { restoredBy(it.intent) }
        CHANGE_KINDS.flatMap { dao.findEntryRows(it.stored) }
            .filter { row -> entityOf(row.entity)?.let { RowKey(it, row.entityId) } in deleted }
            .mapNotNull { find(it.id) }.filter { it.isOnlyAbout(deleted) }.forEach { close(scope, it.id) }
    }

    /** Every freeze asks this, so it reads nothing else of the entries. */
    override suspend fun parkedTxSeqs(): Map<String, Set<Long>> = dao.findIntents(ConflictKind.INVALID.stored)
        .associate { it.id to IntendedChange.txSeqsOf(ConflictPayloads.intent(it.intent)) }.filterValues { it.isNotEmpty() }

    private suspend fun openEntries(kind: ConflictKind): List<ConflictEntry> =
        dao.findEntries(kind.stored).map(::entryOf).filter { it.kind == kind && it.code != UNREADABLE_ENTRY }

    private suspend fun mergeDeleted(entry: ConflictEntry): ConflictEntry? {
        val related = openEntries(ConflictKind.DELETED).filter { related(it, entry) }
        val survivor = related.firstOrNull() ?: return null
        related.drop(1).forEach { dao.deleteEntry(it.id) }
        // The root is the topmost row: an open entry of a parent keeps it when a child joins.
        val top = (related + entry).lastOrNull { candidate -> (related + entry).none { other -> isParent(other.key, candidate) } } ?: entry
        val rows = LinkedHashMap<RowKey, WireValues>()
        (related + entry).forEach { rows += it.snapshot?.rows.orEmpty() }
        val merged = entry.copy(
            id = survivor.id,
            key = top.key,
            code = top.code,
            intent = top.intent,
            snapshot = RowSnapshot(top.key, rows),
            createdAt = survivor.createdAt,
        )
        return if ((related + entry).any { it.isShortened }) merged.shortened() else merged
    }

    private fun related(one: ConflictEntry, other: ConflictEntry): Boolean =
        one.key == other.key || one.key in other.snapshot?.rows.orEmpty() || other.key in one.snapshot?.rows.orEmpty() ||
            isParent(one.key, other) || isParent(other.key, one)

    /** Whether [parent] is what the root of [entry] belongs to, by the root's own values. */
    private fun isParent(parent: RowKey, entry: ConflictEntry): Boolean {
        val values = entry.snapshot?.rows?.get(entry.key) ?: return false
        val column = parentColumn(entry.key.entity) ?: return false
        return parentEntity(entry.key.entity) == parent.entity && values.text(column) == parent.id
    }
}

/** The entries that hold a change the server did not take. */
private val CHANGE_KINDS = listOf(ConflictKind.FIELD, ConflictKind.SERIES, ConflictKind.INVALID, ConflictKind.INVARIANT)

/** Whether the entry holds nothing but changes of [rows] that wait no more. A change that created a row is more than that. */
internal fun ConflictEntry.isOnlyAbout(rows: Set<RowKey>): Boolean {
    if (kind !in CHANGE_KINDS || key !in rows) return false
    if (kind == ConflictKind.FIELD) return true
    val change = IntendedChange.from(intent) ?: return false
    return !change.isReduced && change.txSeqs.isEmpty() && change.ops.isNotEmpty() && change.ops.all { it.kind != CREATE && it.key in rows }
}

/** The column with the row that [entity]'s rows belong to and are removed with; for a task, its series. */
internal fun parentColumn(entity: SyncEntity): String? = when (entity) {
    SyncEntity.TASK_ITEM -> "task_id"
    SyncEntity.SERIES_ITEM, SyncEntity.TASK -> "series_id"
    SyncEntity.LIST_ITEM -> "list_id"
    else -> null
}

internal fun parentEntity(entity: SyncEntity): SyncEntity? = when (entity) {
    SyncEntity.TASK_ITEM -> SyncEntity.TASK
    SyncEntity.SERIES_ITEM, SyncEntity.TASK -> SyncEntity.TASK_SERIES
    SyncEntity.LIST_ITEM -> SyncEntity.LIST
    else -> null
}

private val ConflictKind.stored: String get() = name.lowercase()

private fun rowOf(entry: ConflictEntry) = SyncConflictEntity(
    id = entry.id,
    kind = entry.kind.stored,
    code = entry.code,
    entity = entry.key.entity.wire,
    entityId = entry.key.id,
    columnName = entry.unit,
    localValue = entry.local?.toString(),
    serverValue = entry.server?.toString(),
    snapshot = entry.snapshot?.let(ConflictPayloads::snapshotText),
    groupId = entry.groupId,
    intent = entry.intent?.let(ConflictPayloads::intentText),
    createdAt = entry.createdAt.toEpochMilliseconds(),
)

private fun entryOf(row: SyncConflictEntity): ConflictEntry = readableEntry(row) ?: ConflictEntry(
    id = row.id,
    kind = ConflictKind.INVALID,
    code = UNREADABLE_ENTRY,
    // An unknown entity has no key; nothing acts on the row of an unreadable entry.
    key = RowKey(entityOf(row.entity) ?: SyncEntity.TASK, row.entityId),
    unit = null,
    local = null,
    server = null,
    snapshot = null,
    groupId = row.groupId,
    intent = null,
    createdAt = Instant.fromEpochMilliseconds(row.createdAt),
)

/** Null when any part of [row] cannot be read. */
private fun readableEntry(row: SyncConflictEntity): ConflictEntry? {
    return ConflictEntry(
        id = row.id,
        kind = ConflictKind.entries.firstOrNull { it.stored == row.kind } ?: return null,
        code = row.code,
        key = RowKey(entityOf(row.entity) ?: return null, row.entityId),
        unit = row.columnName,
        local = row.localValue?.let { ConflictPayloads.value(it) ?: return null },
        server = row.serverValue?.let { ConflictPayloads.value(it) ?: return null },
        snapshot = row.snapshot?.let { ConflictPayloads.snapshot(it) ?: return null },
        groupId = row.groupId,
        intent = row.intent?.let { ConflictPayloads.intent(it) ?: return null },
        createdAt = Instant.fromEpochMilliseconds(row.createdAt),
    )
}
