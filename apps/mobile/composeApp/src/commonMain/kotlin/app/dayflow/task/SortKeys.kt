package app.dayflow.task

/**
 * Fractional sort keys (P-78, docs/SYNC_PROTOCOL.md "Ordering"): the order of categories, list items and subtasks is
 * (`sort_key`, `id`) within a parent. A key is a nonempty string over [ALPHABET] that does not end in `0`, compared as a
 * plain ASCII string. Pure functions, shared with the backend through `packages/contracts/conformance/ordering.json`.
 */
object SortKeys {
    /** The 62 digits, in ASCII order. */
    const val ALPHABET: String = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    /** Whether [key] may be stored. A trailing `0` is refused: nothing fits between `A` and `A0`. */
    fun isValid(key: String): Boolean = key.isNotEmpty() && !key.endsWith(ALPHABET.first()) && key.all { it in ALPHABET }

    /**
     * The key strictly between [left] and [right]; null is an open end. Throws [IllegalArgumentException] when a bound is
     * not a valid key or the bounds are equal or reversed (equal neighbors have no interior). The same algorithm as the
     * backend's `between`: copy equal digits, then the floor of the mean at the first gap larger than one.
     */
    fun between(left: String?, right: String?): String {
        require(left == null || isValid(left)) { "Invalid left sort key" }
        require(right == null || isValid(right)) { "Invalid right sort key" }
        require(left == null || right == null || left < right) { "Sort keys are equal or reversed" }
        val key = StringBuilder()
        var upper = right
        var i = 0
        while (true) {
            val low = left?.getOrNull(i)?.let(ALPHABET::indexOf) ?: 0
            val high = upper?.getOrNull(i)?.let(ALPHABET::indexOf) ?: ALPHABET.length
            if (high - low > 1) return key.append(ALPHABET[(low + high) / 2]).toString()
            key.append(ALPHABET[low])
            // Any suffix now sorts below the original upper bound.
            if (high > low) upper = null
            i++
        }
    }

    /**
     * The keys of [count] rows that have none yet, ascending: the middle row (index `count / 2`) gets
     * [between] of the open ends and each half is filled the same way. They depend on the rank only, so the 14 to 15
     * migration, a restore and a new checklist give the same rows the same keys on every device.
     */
    fun initial(count: Int): List<String> {
        require(count >= 0) { "A row count cannot be negative" }
        return spread(null, null, count)
    }

    /**
     * The keys to write so that [order] (the wanted final order of one parent's rows) is their (key, id) order: row id to
     * new key, only for rows that need one. Without [moved] it keeps the largest possible set of stored keys, so a moved,
     * inserted or restored row is the only one written and a save writes the minimum.
     *
     * [moved] are the ids the user moved, when the caller knows them: the same order can come from different moves (B up or
     * A down), and only the moved row may change, or two devices that move one row would not meet on it. As many other
     * rows as possible keep their keys first, then as many moved ones as still fit. That can write more rows than the
     * minimum: with a, b and c moved behind d, those three are written and not d.
     *
     * Rows with equal keys sort by id and nothing fits between them, so a row placed between two of them makes the tied
     * rows on the smaller side move too. Local writes never create equal keys; only a merge of two devices can.
     */
    fun assign(order: List<Keyed>, moved: Set<String> = emptySet()): Map<String, String> {
        val kept = keptRows(order, moved)
        return buildMap {
            var start = 0
            while (start < order.size) {
                if (kept[start]) {
                    start++
                    continue
                }
                var end = start
                while (end < order.size && !kept[end]) end++
                val keys = spread(order.getOrNull(start - 1)?.key, order.getOrNull(end)?.key, end - start)
                keys.forEachIndexed { i, key -> put(order[start + i].id, key) }
                start = end
            }
        }
    }

    /**
     * The keys to write to move the row at [from] of [rows] (in their current order) to [to]: that row's new key, as
     * [assign] gives it when the row's stored key is ignored, so the row the user moved is the one written.
     */
    fun move(rows: List<Keyed>, from: Int, to: Int): Map<String, String> {
        val order = rows.toMutableList()
        order.add(to, order.removeAt(from).copy(key = null))
        return assign(order)
    }

    /** [count] ascending keys strictly between [left] and [right], by bisection. */
    private fun spread(left: String?, right: String?, count: Int): List<String> {
        if (count == 0) return emptyList()
        val middle = count / 2
        val key = between(left, right)
        return spread(left, key, middle) + key + spread(key, right, count - middle - 1)
    }

    /** A run of adjacent rows that share [key] with ascending ids: kept or re-keyed as a whole. */
    private class Block(val start: Int, var size: Int, val key: String)

    /**
     * Marks the rows of [order] whose stored key can stay: the heaviest chain of [Block]s with strictly increasing keys.
     * A run is never split, because nothing can be placed between its equal keys. One row outside [moved] outweighs every
     * moved row together.
     */
    private fun keptRows(order: List<Keyed>, moved: Set<String>): BooleanArray {
        val blocks = mutableListOf<Block>()
        order.forEachIndexed { i, row ->
            val key = row.key ?: return@forEachIndexed
            val last = blocks.lastOrNull()
            val previous = order.getOrNull(i - 1)
            if (last != null && previous?.key == key && SortKeyOrder.compare(previous, row) < 0) last.size++
            else blocks += Block(i, 1, key)
        }
        // Compare keys once, as ranks, so a long checklist stays cheap.
        val ranks = blocks.map { it.key }.distinct().sorted().withIndex().associate { (rank, key) -> key to rank }
        val rank = IntArray(blocks.size) { ranks.getValue(blocks[it].key) }
        val weight = LongArray(blocks.size)
        val before = IntArray(blocks.size) { -1 }
        for (i in blocks.indices) {
            for (j in 0 until i) {
                if (rank[j] < rank[i] && weight[j] > weight[i]) {
                    weight[i] = weight[j]
                    before[i] = j
                }
            }
            val block = blocks[i]
            for (row in block.start until block.start + block.size) weight[i] += if (order[row].id in moved) 1L else order.size + 1L
        }
        val kept = BooleanArray(order.size)
        var at = weight.indices.maxByOrNull { weight[it] } ?: -1
        while (at >= 0) {
            val block = blocks[at]
            for (row in block.start until block.start + block.size) kept[row] = true
            at = before[at]
        }
        return kept
    }
}

/** A row as ordering sees it: its [id] and its sort [key], null when it has none yet. */
data class Keyed(val id: String, val key: String?)

/**
 * The (`sort_key`, `id`) order SQLite gives with `ORDER BY sort_key, id` (BINARY collation: UTF-8 bytes), never a locale
 * order. A row without a key sorts first, as NULL does.
 */
val SortKeyOrder: Comparator<Keyed> = Comparator { a, b ->
    val byKey = compareValues(a.key, b.key)
    if (byKey != 0) byKey else compareBytes(a.id, b.id)
}

/**
 * [a] and [b] in the order of their UTF-8 bytes. Kotlin compares UTF-16 units, which differs only for a surrogate (a
 * character above U+FFFF) against U+E000 to U+FFFF. Sort keys are ASCII, so only ids need this.
 */
internal fun compareBytes(a: String, b: String): Int {
    val i = a.indices.firstOrNull { it >= b.length || a[it] != b[it] } ?: return a.length.compareTo(b.length)
    if (i >= b.length) return 1
    val surrogate = a[i].isSurrogate()
    return if (surrogate != b[i].isSurrogate()) (if (surrogate) 1 else -1) else a[i].compareTo(b[i])
}
