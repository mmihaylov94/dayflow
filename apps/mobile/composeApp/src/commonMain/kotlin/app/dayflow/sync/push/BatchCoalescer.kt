package app.dayflow.sync.push

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.isDeterministic

/** An ordinary operation, or with a [groupId] an all-or-nothing group. */
internal class CoalescedChange(val groupId: String?, val intent: String?, val operations: List<Operation>)

/**
 * Turns the transactions of one batch, added in order, into operations (`docs/SYNC_PROTOCOL.md` section 5). All ordinary
 * entries form one coalescing unit and each group its own. Entries of a row fold only within a unit, and only while no
 * other unit changed the row in between, so a group never travels inside an ordinary operation or the other way round.
 *
 * Pure: it reads nothing but its arguments. [cursor] is how far this device has pulled, and [known] what it knows of a row.
 */
internal class BatchCoalescer(private val cursor: Long, private val known: (RowKey) -> RowKnowledge) {
    /** The entries of one row that are sent as one operation, unless [operation] is null: then nothing is left of them. */
    private class Draft(val key: RowKey, val groupId: String?, val intent: String?, val kind: String, val entries: MutableList<PendingEntry>, val isNew: Boolean) {
        /** Where it stands in the batch: a create or update at its first entry, a delete where the row went. */
        val position: Long = (if (kind == DELETE) entries.last() else entries.first()).seq
        var operation: Operation? = null
        var dropped: Set<Long> = emptySet()
        var bytes = 0
    }

    private val drafts = LinkedHashSet<Draft>()

    /** The drafts of each row since it was last created or deleted, in order. */
    private val current = HashMap<RowKey?, MutableList<Draft>>()

    /** The newest draft of each category that sets its name, which is unique in the account. */
    private val named = HashMap<RowKey, Draft>()
    private val gone = LinkedHashSet<Long>()
    private val intentBytes = HashMap<String, Int>()

    /** Counted as the server counts: every ordinary operation and every member of a group. */
    var changeCount = 0
        private set

    /** The size of all changes in the body, at most a few bytes per group too large. */
    val bytes: Long get() = operationBytes + intentBytes.values.sumOf { it.toLong() }
    private var operationBytes = 0L

    /** Entries without an effect: a row created and deleted here, and units that came back to their first value. */
    val cancelled: Set<Long> get() = gone + drafts.flatMap { it.dropped }

    /** In the order they are sent. */
    val changes: List<CoalescedChange>
        get() {
            val operations = drafts.filter { it.operation != null }.sortedBy { it.position }
            // A group is one transaction, so its drafts are neighbours.
            return operations.groupBy { it.groupId ?: it }.values.map { own ->
                CoalescedChange(own.first().groupId, own.first().intent, own.map { checkNotNull(it.operation) })
            }
        }

    /**
     * Whether [transaction] may join this batch. It may not delete a row whose create is here but cannot fold with the
     * delete: the delete needs the create's result first. Nor may it create the subtask that stands for one deleted here: when
     * the server refuses that delete, the old subtask stays instead.
     */
    fun accepts(transaction: PendingTransaction): Boolean =
        current[restoredBy(transaction.intent)].orEmpty().none { it.kind == DELETE } && transaction.entries.none { entry ->
            val drafts = current[entry.key].orEmpty()
            entry.kind == DELETE && drafts.any { it.kind == CREATE } && drafts.any { it.groupId != transaction.groupId }
        }

    fun add(transaction: PendingTransaction) {
        val touched = LinkedHashSet<Draft>()
        val entries = transaction.entries
        var next = 0
        while (next < entries.size) {
            val first = entries[next]
            when (first.kind) {
                UPDATE -> {
                    // The trigger writes the columns of one statement in a row. They stay together.
                    var end = next + 1
                    while (end < entries.size && entries[end].kind == UPDATE && entries[end].key == first.key) end++
                    touched += update(transaction, entries.subList(next, end))
                    next = end
                }
                DELETE -> {
                    delete(transaction, first)?.let { touched += it }
                    next++
                }
                else -> {
                    val draft = open(transaction, CREATE, listOf(first), isNew = true)
                    current[first.key] = mutableListOf(draft)
                    touched += draft
                    next++
                }
            }
        }
        touched.filter { it in drafts }.forEach(::evaluate)
        if (transaction.groupId != null) {
            intentBytes[transaction.groupId] = wireIntent(transaction.intent).toString().encodeToByteArray().size + GROUP_OVERHEAD
        }
    }

    private fun open(transaction: PendingTransaction, kind: String, entries: List<PendingEntry>, isNew: Boolean): Draft {
        val draft = Draft(entries.first().key, transaction.groupId, transaction.intent, kind, entries.toMutableList(), isNew)
        drafts += draft
        rememberName(draft, entries)
        return draft
    }

    private fun rememberName(draft: Draft, entries: List<PendingEntry>) {
        if (draft.key.entity == SyncEntity.CATEGORY && entries.any { it.kind == CREATE || it.column == NAME }) named[draft.key] = draft
    }

    private fun update(transaction: PendingTransaction, entries: List<PendingEntry>): Draft {
        val key = entries.first().key
        val last = current[key]?.lastOrNull()
        if (last != null && last.groupId == transaction.groupId && last.kind != DELETE && !mustFollow(entries, last)) {
            last.entries += entries
            rememberName(last, entries)
            return last
        }
        val isNew = current[key].orEmpty().any { it.isNew }
        return open(transaction, UPDATE, entries, isNew).also { current.getOrPut(key) { mutableListOf() } += it }
    }

    /**
     * Whether [entries] would run too early inside [draft]: they name a row that is created or changed after it, or take a
     * category name that is only given up after it. They become an operation of their own then.
     */
    private fun mustFollow(entries: List<PendingEntry>, draft: Draft): Boolean = entries.any { entry ->
        referencesOf(entry, null).any { row -> current[row].orEmpty().any { it.position > draft.position } } ||
            draft.key.entity == SyncEntity.CATEGORY && entry.column == NAME &&
            named.any { (category, other) -> category != draft.key && other.position > draft.position }
    }

    private fun delete(transaction: PendingTransaction, entry: PendingEntry): Draft? {
        val own = current[entry.key].orEmpty().takeLastWhile { it.groupId == transaction.groupId && it.kind != DELETE }
        val entries = own.flatMap { it.entries } + entry
        own.forEach(::remove)
        val create = entries.firstOrNull { it.kind == CREATE }
        // A create with a base may have reached the server before a reset, so only a fresh random ID is unknown to everyone.
        if (create != null && create.from == null && !isDeterministic(entry.key)) {
            gone += entries.map { it.seq }
            current.remove(entry.key)
            return null
        }
        return open(transaction, DELETE, entries, isNew = false).also { current[entry.key] = mutableListOf(it) }
    }

    private fun remove(draft: Draft) {
        count(draft, -1)
        drafts -= draft
        if (named[draft.key] === draft) named -= draft.key
    }

    private fun count(draft: Draft, sign: Int) {
        if (draft.operation == null) return
        changeCount += sign
        operationBytes += sign * draft.bytes
    }

    private fun evaluate(draft: Draft) {
        count(draft, -1)
        draft.dropped = if (draft.kind == UPDATE) unchanged(draft) else emptySet()
        val left = draft.entries.filter { it.seq !in draft.dropped }
        draft.operation = if (left.isEmpty()) null else operationOf(left, known(ownerOf(left.first())), draft.intent)
        draft.bytes = draft.operation?.let { it.toJson(SAMPLE_ID).toString().encodeToByteArray().size + 1 } ?: 0
        count(draft, 1)
    }

    /** Whose knowledge an operation needs: a copied subtask is untouched exactly as long as its occurrence is. */
    private fun ownerOf(entry: PendingEntry): RowKey {
        val task = if (entry.kind == CREATE && entry.key.entity == SyncEntity.TASK_ITEM) entry.image["task_id"] else null
        return task?.let { RowKey(SyncEntity.TASK, it) } ?: entry.key
    }

    /**
     * The entries of units that ended where they started. One is dropped only when the device surely shows the server's
     * value. A pull between the change and its undoing keeps the local value and hides a newer one, so the unit is sent
     * unchanged then, and the server's answer brings its value.
     */
    private fun unchanged(draft: Draft): Set<Long> {
        val revision = known(draft.key).revision
        val nothingHidden = draft.isNew || revision != null && cursor <= revision
        return draft.entries.groupBy(::unitOf).filter { (unit, entries) ->
            val change = changeOf(draft.key.entity, unit, entries)
            val undoneAtOnce = entries.distinctBy { it.txSeq }.size == 1 && entries.distinctBy { it.column }.size < entries.size
            // A group member can start at its end value after a refused change was taken out of it; the group needs it.
            change.from == change.to && (unit == GENERATED_THROUGH || undoneAtOnce || draft.groupId == null && nothingHidden)
        }.values.flatten().mapTo(HashSet()) { it.seq }
    }

    private companion object {
        const val NAME = "name"
        const val SAMPLE_ID = "00000000-0000-0000-0000-000000000000"

        /** The keys and brackets around a group's members, its ID and a chain revision. */
        const val GROUP_OVERHEAD = 128
    }
}

/**
 * The changes that must wait because an earlier one does: every transaction in [parked], and each later one that touches a
 * row of a waiting transaction, refers to a row one created or restores a subtask one deleted, so nothing overtakes. [rows]
 * wait from the start.
 */
internal class HeldChanges(private val parked: Set<Long>, rows: Collection<RowKey>) {
    private val touched = HashSet(rows)
    private val created = HashSet(rows)

    /** Whether [transaction] waits; its rows then wait too. Ask in transaction order. */
    fun holds(transaction: PendingTransaction): Boolean {
        val waits = transaction.txSeq in parked || restoredBy(transaction.intent).let { it != null && it in touched } || transaction.entries.any { entry ->
            entry.key in touched || referencesOf(entry, transaction.intent).any { it in created }
        }
        if (waits) hold(transaction)
        return waits
    }

    fun hold(transaction: PendingTransaction) = transaction.entries.forEach { entry ->
        touched += entry.key
        if (entry.kind == CREATE) created += entry.key
    }
}
