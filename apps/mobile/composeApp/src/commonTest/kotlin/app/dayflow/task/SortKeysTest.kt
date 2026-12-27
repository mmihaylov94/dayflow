package app.dayflow.task

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [SortKeys] (P-78): keys that fit between any two others, and the fewest rows written for a wanted order. */
class SortKeysTest {
    private fun rows(vararg rows: Pair<String, String?>) = rows.map { (id, key) -> Keyed(id, key) }

    /** [order] after the writes, which must be exactly its (key, id) order; returns the number of rows written. */
    private fun applied(order: List<Keyed>, writes: Map<String, String>): List<Keyed> {
        val after = order.map { it.copy(key = writes[it.id] ?: it.key) }
        assertTrue(after.all { SortKeys.isValid(it.key!!) }, "$after")
        assertEquals(after.map { it.id }, after.shuffled(Random(1)).sortedWith(SortKeyOrder).map { it.id }, "$order with $writes")
        writes.forEach { (id, key) -> assertTrue(order.single { it.id == id }.key != key, "a write always changes the key") }
        return after
    }

    /** The fewest rows any algorithm can write, by trying every set of rows to keep. */
    private fun fewestWrites(order: List<Keyed>): Int = (0 until (1 shl order.size)).filter { mask ->
        val kept = order.indices.filter { mask and (1 shl it) != 0 }
        kept.all { order[it].key != null } && kept.zipWithNext().all { (a, b) ->
            SortKeyOrder.compare(order[a], order[b]) < 0 && (order[a].key != order[b].key || b == a + 1)
        }
    }.minOf { order.size - it.countOneBits() }

    @Test
    fun aKeyIsNonemptyAsciiDigitsWithoutATrailingZero() {
        listOf("V", "0V", "zzz", "10001").forEach { assertTrue(SortKeys.isValid(it), it) }
        listOf("", "0", "A0", "A_", " ", "Ж", "A\n").forEach { assertFalse(SortKeys.isValid(it), it) }
        assertEquals(SortKeys.ALPHABET.toList().sorted(), SortKeys.ALPHABET.toList(), "the digits are in ASCII order")
        assertEquals(62, SortKeys.ALPHABET.toSet().size)
    }

    @Test
    fun betweenRefusesEqualReversedAndInvalidBounds() {
        listOf("A" to "A", "B" to "A", "A" to "A0", null to "0", "" to null).forEach { (left, right) ->
            assertFailsWith<IllegalArgumentException>("$left, $right") { SortKeys.between(left, right) }
        }
    }

    @Test
    fun initialKeysAscendAndStayShort() {
        for (count in listOf(0, 1, 2, 7, 61, 62, 500)) {
            val keys = SortKeys.initial(count)
            assertEquals(count, keys.size)
            assertTrue(keys.all(SortKeys::isValid))
            assertTrue(keys.zipWithNext().all { (a, b) -> a < b }, "$keys")
            assertTrue(keys.all { it.length <= 3 }, "$keys")
        }
        assertFailsWith<IllegalArgumentException> { SortKeys.initial(-1) }
    }

    @Test
    fun newRowsGetTheInitialKeysAndAnUnchangedOrderWritesNothing() {
        val ids = ('a'..'f').map { it.toString() }
        assertEquals(ids.zip(SortKeys.initial(6)).toMap(), SortKeys.assign(ids.map { Keyed(it, null) }))
        assertEquals(emptyMap(), SortKeys.assign(ids.zip(SortKeys.initial(6)) { id, key -> Keyed(id, key) }))
        assertEquals(emptyMap(), SortKeys.assign(emptyList()))
    }

    @Test
    fun everySingleMoveWritesTheMovedRowOnly() {
        val order = ('a'..'g').map { it.toString() }.zip(SortKeys.initial(7)) { id, key -> Keyed(id, key) }
        for (from in order.indices) for (to in order.indices) if (from != to) {
            val writes = SortKeys.move(order, from, to)
            assertEquals(setOf(order[from].id), writes.keys, "$from to $to")
            val wanted = order.toMutableList().apply { add(to, removeAt(from)) }
            applied(wanted, writes)
        }
    }

    @Test
    fun repeatedMovesToTheSameSlotNeverRunOut() {
        var order = listOf("a", "b", "c").zip(SortKeys.initial(3)) { id, key -> Keyed(id, key) }
        repeat(300) {
            val writes = SortKeys.move(order, 2, 1)
            assertEquals(1, writes.size)
            val next = order.toMutableList().apply { add(1, removeAt(2)) }
            order = applied(next, writes)
        }
    }

    @Test
    fun aBlockOfNewRowsIsSpreadBetweenItsNeighbors() {
        val order = rows("a" to "A", "x" to null, "y" to null, "z" to null, "b" to "B")
        val writes = SortKeys.assign(order)
        assertEquals(setOf("x", "y", "z"), writes.keys)
        assertTrue(applied(order, writes).all { it.key!!.length <= 2 })
    }

    @Test
    fun aRowBetweenTiedRowsMovesTheSmallerTiedSideToo() {
        // a, b, c and d share a key (a merge of two devices). A new row after a: a is the cheaper side.
        val first = rows("a" to "V", "new" to null, "b" to "V", "c" to "V", "d" to "V", "e" to "k")
        assertEquals(setOf("a", "new"), SortKeys.assign(first).also { applied(first, it) }.keys)
        val last = rows("a" to "V", "b" to "V", "c" to "V", "new" to null, "d" to "V", "e" to "k")
        assertEquals(setOf("new", "d"), SortKeys.assign(last).also { applied(last, it) }.keys)
        val outside = rows("a" to "V", "b" to "V", "new" to null, "e" to "k")
        assertEquals(setOf("new"), SortKeys.assign(outside).also { applied(outside, it) }.keys)
        val reversed = rows("b" to "V", "a" to "V")
        assertEquals(1, SortKeys.assign(reversed).also { applied(reversed, it) }.size, "tied rows against their id order")
    }

    @Test
    fun assignAlwaysWritesTheFewestRows() {
        val random = Random(20261227)
        repeat(2_000) {
            val order = List(random.nextInt(1, 8)) { i ->
                Keyed("$i-${random.nextInt(9)}", SortKeys.initial(5).random(random).takeIf { random.nextInt(5) > 0 })
            }.shuffled(random)
            val writes = SortKeys.assign(order)
            applied(order, writes)
            assertEquals(fewestWrites(order), writes.size, "$order")
        }
    }

    @Test
    fun theMovedRowIsWrittenWhicheverMoveGaveTheOrder() {
        val (a, b, c, d) = listOf("a", "b", "c", "d").zip(SortKeys.initial(4)) { id, key -> Keyed(id, key) }
        fun written(order: List<Keyed>, vararg moved: String) = SortKeys.assign(order, moved.toSet()).also { applied(order, it) }.keys
        assertEquals(setOf("b"), written(listOf(b, a, c, d), "b"))
        assertEquals(setOf("a"), written(listOf(b, a, c, d), "a"))
        assertEquals(setOf("b"), written(listOf(a, c, d, b), "b"))
        assertEquals(setOf("a", "b"), written(listOf(c, d, b, a), "a", "b"))
        // One unmoved row outweighs all moved ones, but a moved row whose key still fits stays as it is.
        assertEquals(setOf("b", "c", "d"), written(listOf(b, c, d, a), "b", "c", "d"))
        assertEquals(emptySet(), written(listOf(a, b, c, d), "b"))
        assertEquals(setOf("b", "new"), written(listOf(b, a, Keyed("new", null), c, d), "b"))
        assertEquals(SortKeys.assign(listOf(b, a, c, d)), SortKeys.assign(listOf(b, a, c, d), setOf("gone")))
    }

    /** Tied keys, new rows and any set of moved ids: always the wanted order, and no unmoved row more than needed. */
    @Test
    fun movedIdsNeverChangeTheOrderAndSpareTheOtherRows() {
        val random = Random(20261228)
        repeat(2_000) {
            val order = List(random.nextInt(1, 8)) { i ->
                Keyed("$i-${random.nextInt(9)}", SortKeys.initial(5).random(random).takeIf { random.nextInt(5) > 0 })
            }.shuffled(random)
            val moved = order.map { it.id }.filter { random.nextBoolean() }.toSet()
            val writes = SortKeys.assign(order, moved)
            applied(order, writes)
            // As if the moved rows had no key: the others are written no more than they must be.
            if (order.map { it.key }.distinct().size == order.size) {
                assertEquals(fewestWrites(order.filter { it.id !in moved }), (writes.keys - moved).size, "$order, moved $moved")
            }
            if (moved.isEmpty() || moved.size == order.size) assertEquals(SortKeys.assign(order), writes)
        }
    }

    @Test
    fun aLongReversedChecklistIsAssignedQuickly() {
        val reversed = (0 until 3_000).map { it.toString() }.zip(SortKeys.initial(3_000)) { id, key -> Keyed(id, key) }.reversed()
        assertEquals(2_999, SortKeys.assign(reversed).size)
    }

    @Test
    fun theOrderIsByBytesAndNotByLocaleOrUtf16() {
        val keys = listOf("a", "Z", "0V", "AV", "A")
        assertEquals(listOf("0V", "A", "AV", "Z", "a"), keys.map { Keyed("x", it) }.sortedWith(SortKeyOrder).map { it.key })
        // U+1F600 is above U+FF5E in UTF-8 and in code points, but below it as UTF-16 units.
        val ids = listOf("\uD83D\uDE00", "\uFF5E", "b", "ab", "a", "я", "B")
        assertEquals(listOf("B", "a", "ab", "b", "я", "\uFF5E", "\uD83D\uDE00"), ids.map { Keyed(it, "V") }.sortedWith(SortKeyOrder).map { it.id })
    }
}
