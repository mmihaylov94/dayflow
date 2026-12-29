package app.dayflow.sync.conflict

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rules.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The bytes of an entry's snapshot and intent together. Android reads a row through a window of 2 MB, all its columns at once. */
internal const val MAX_ENTRY_BYTES: Int = 512 * 1024

/**
 * Keeps an entry readable. What is too large loses content in a fixed order until it fits: first what no action needs, then
 * other rows, then long texts, and last the names of the created rows and the entry's own row. The transactions of a parked
 * change always stay. A change that lost something its repetition needs is marked [IntendedChange.isReduced], and its page
 * then offers only Discard. A Deleted entry that lost something Restore would bring back is marked for good, and its page says
 * so ([isShortened]).
 */
internal fun fitted(entry: ConflictEntry): ConflictEntry {
    if (sizeOf(entry) <= MAX_ENTRY_BYTES) return entry
    val reduction = Reduction(entry)
    return reduction.steps.firstNotNullOfOrNull { step ->
        step()
        reduction.result().takeIf { sizeOf(it) <= MAX_ENTRY_BYTES }
    } ?: reduction.result()
}

private fun sizeOf(entry: ConflictEntry): Int =
    bytes(entry.snapshot?.let(ConflictPayloads::snapshotText)) + bytes(entry.intent?.let(ConflictPayloads::intentText))

private fun bytes(text: String?): Int = text?.encodeToByteArray()?.size ?: 0

private class Reduction(private val entry: ConflictEntry) {
    private var snapshot: RowSnapshot? = entry.snapshot
    private var change: IntendedChange? = IntendedChange.from(entry.intent)

    /** The rows the entry is about: its own, and those the user's request names. */
    private val main: Set<String> = setOfNotNull(entry.key.id, entry.snapshot?.root?.id) +
        change?.declared?.values.orEmpty().mapNotNull { (it as? JsonPrimitive)?.text }

    val steps: List<() -> Unit> = listOf(
        ::dropUnusedRows, ::dropOtherChanges, ::shortenOtherCreates, ::dropTexts, ::shortenOwnCreates, ::dropTheEnd, ::shortenTheMainRow, ::dropContent,
    )

    fun result(): ConflictEntry {
        val result = entry.copy(snapshot = snapshot, intent = change?.toJson() ?: entry.intent)
        val isWhole = entry.kind != ConflictKind.DELETED || snapshot?.let(::restorable) == entry.snapshot?.let(::restorable)
        return if (isWhole) result else result.shortened()
    }

    private fun isMain(key: RowKey) = key.id in main

    /** Whether [op] is about a main row or one of its children. A child that does not say whose it is counts as one. */
    private fun isOwn(op: IntendedOp): Boolean {
        if (isMain(op.key)) return true
        if (op.key.entity !in CHILDREN) return false
        val values = op.values ?: op.base ?: entry.snapshot?.rows?.get(op.key) ?: return true
        return parentColumn(op.key.entity)?.let(values::text) in main
    }

    /** [reduce] returns another operation, or null to leave it out. */
    private fun reduceOps(reduce: (IntendedOp) -> IntendedOp?) {
        val before = change ?: return
        // Without a request that its repository operation repeats, the change consists of its operations alone.
        val needsAll = before.declared?.text("type") !in REPEATED_BY_REQUEST
        var isReduced = before.isReduced
        val ops = before.ops.mapNotNull { op -> reduce(op).also { if (it != op && (needsAll || isOwn(op))) isReduced = true } }
        change = before.copy(ops = ops, isReduced = isReduced)
    }

    private fun reduceRows(reduce: (Map.Entry<RowKey, WireValues>) -> WireValues?) {
        val before = snapshot ?: return
        snapshot = before.copy(rows = before.rows.entries.mapNotNull { row -> reduce(row)?.let { row.key to it } }.toMap())
    }

    /** A Deleted entry brings back its root with what belongs to it. Other entries compare the rows they change with now. */
    private fun dropUnusedRows() {
        val before = snapshot ?: return
        val used = if (entry.kind == ConflictKind.DELETED) restorable(before).keys
        else change?.ops.orEmpty().filter { it.kind != CREATE }.mapTo(HashSet()) { it.key }
        reduceRows { (key, values) -> values.takeIf { key == before.root || key == entry.key || key in used } }
    }

    private fun dropOtherChanges() {
        reduceOps { op -> op.takeIf { it.kind == CREATE || isOwn(it) } }
        if (entry.kind != ConflictKind.DELETED) dropUnusedRows()
    }

    private fun shortenOtherCreates() = reduceOps { op -> if (isOwn(op)) op else op.named() }

    private fun dropTexts() {
        reduceRows { (key, values) -> if (isMain(key)) values else values.withoutText() }
        reduceOps { op -> if (isMain(op.key)) op else op.copy(values = op.values?.withoutText(), base = op.base?.withoutText()) }
    }

    private fun shortenOwnCreates() = reduceOps { op -> if (isMain(op.key)) op else op.named().takeIf { it.kind == CREATE } }

    /** As many rows and operations as fit, parents first. */
    private fun dropTheEnd() {
        val rows = snapshot?.rows.orEmpty()
        val ops = change?.ops.orEmpty()
        reduceRows { (key, values) -> values.takeIf { isMain(key) } }
        change = change?.let { all -> all.copy(ops = all.ops.filter { isMain(it.key) }) }
        var left = MAX_ENTRY_BYTES - sizeOf(result())
        fun fits(size: Int): Boolean = (size <= left).also { if (it) left -= size else left = 0 }
        val keptRows = rows.entries.sortedBy { it.key.entity.ordinal }.filter { (key, values) ->
            isMain(key) || fits(bytes(ConflictPayloads.snapshotText(RowSnapshot(key, mapOf(key to values)))))
        }.mapTo(HashSet()) { it.key }
        val keptOps = ops.filterTo(HashSet()) { isMain(it.key) || fits(bytes(IntendedChange(null, listOf(it)).toJson().toString())) }
        snapshot = snapshot?.copy(rows = rows.filterKeys { it in keptRows })
        change = change?.copy(ops = ops)
        reduceOps { op -> op.takeIf { it in keptOps } }
    }

    private fun shortenTheMainRow() {
        val rows = snapshot
        reduceRows { (_, values) -> values.withoutText() }
        // Without the whole row nobody can tell whether it changed since.
        if (entry.kind != ConflictKind.DELETED && snapshot != rows) change = change?.copy(isReduced = true)
        reduceOps { op -> op.named().copy(units = op.units.filterValues { bytes(it.from.toString()) + bytes(it.to.toString()) <= SHORT }) }
        val before = change ?: return
        val declared = before.declared ?: return
        val short = JsonObject(declared.filterValues { bytes(it.toString()) <= SHORT })
        change = before.copy(declared = short, isReduced = before.isReduced || short != declared)
    }

    private fun dropContent() {
        snapshot = null
        change = change?.copy(ops = emptyList(), isReduced = true)
    }

    private fun IntendedOp.named() = copy(values = values?.names(key), base = base?.names(key))

    private fun WireValues.names(key: RowKey) = JsonObject(filterKeys { it in NAMES || it == parentColumn(key.entity) })

    private fun WireValues.withoutText(): WireValues = if (TEXT in this) JsonObject(this + (TEXT to JsonNull)) else this

    private companion object {
        val CHILDREN = setOf(SyncEntity.TASK_ITEM, SyncEntity.SERIES_ITEM, SyncEntity.LIST_ITEM)
        val NAMES = setOf("title", "name")
        const val TEXT = "notes"

        /** The bytes of a value that stays to the end: every ID, date and type is shorter. */
        const val SHORT = 1024
    }
}
