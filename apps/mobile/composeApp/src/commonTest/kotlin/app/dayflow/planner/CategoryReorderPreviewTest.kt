package app.dayflow.planner

import app.dayflow.task.CategoryId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The category drag preview (post-v2 smoke fixes AC4.1 to AC4.4, AC4.7): the measured-midpoint target, clamped to the
 * visible slots; the observable preview order that waits for the list to lay out its last move (no double movement);
 * no oscillation; edge auto-scroll both ways in one drag without jumping past unseen rows; the lifted row under the
 * finger; and one write per changed drop. A small model of the lazy list's measured rows stands in for the layout;
 * the Compose side (animation, pinning, the landing slot, the pointer gesture) is proved on a device by
 * `CategoryManagementAcceptanceTest`.
 */
class CategoryReorderPreviewTest {

    // previewTargetIndex

    private val even = (0..5).map { SlotBounds(index = it, top = it * 100, size = 100) }

    @Test
    fun theRowStaysUntilItsCentreCrossesANeighboursMidpoint() {
        // Row 2 spans 200..300; its neighbours' midpoints are 150 and 350.
        assertEquals(2, previewTargetIndex(2, 250f, even))
        assertEquals(2, previewTargetIndex(2, 349f, even))
        assertEquals(2, previewTargetIndex(2, 151f, even))
        assertEquals(3, previewTargetIndex(2, 350f, even), "reaching the midpoint moves")
        assertEquals(1, previewTargetIndex(2, 150f, even), "reaching the midpoint moves")
    }

    @Test
    fun aFastMovePassesEveryVisibleRowItCrossed() {
        assertEquals(5, previewTargetIndex(1, 590f, even))
        assertEquals(0, previewTargetIndex(4, 10f, even))
    }

    @Test
    fun theTargetIsClampedToMeasuredVisibleSlots() {
        val visible = even.filter { it.index in 1..3 }
        assertEquals(3, previewTargetIndex(2, 5000f, visible), "never past the last measured row")
        assertEquals(1, previewTargetIndex(2, -5000f, visible), "never past the first measured row")
        // A gap in the measured slots (an unmeasured row 3) stops the move.
        val gap = even.filter { it.index != 3 }
        assertEquals(2, previewTargetIndex(2, 590f, gap))
    }

    @Test
    fun theFirstAndLastPositionsAreLimits() {
        assertEquals(0, previewTargetIndex(0, -300f, even))
        assertEquals(5, previewTargetIndex(5, 9000f, even))
        assertEquals(5, previewTargetIndex(0, 9000f, even))
        assertEquals(0, previewTargetIndex(5, -9000f, even))
    }

    @Test
    fun aTallTwoLineNeighbourUsesItsOwnMidpoint() {
        val slots = listOf(SlotBounds(0, 0, 100), SlotBounds(1, 100, 200), SlotBounds(2, 300, 100))
        assertEquals(0, previewTargetIndex(0, 199f, slots))
        assertEquals(1, previewTargetIndex(0, 200f, slots))
    }

    // CategoryReorder with a model of the list's measured rows

    private fun ids(count: Int) = (0 until count).map { CategoryId("c$it") }

    /** A lazy list model: rows of [heights] in [order], scrolled [scroll] px, showing [viewport] px. */
    private class ListModel(val heights: (CategoryId) -> Int, val viewport: Int) {
        var scroll = 0

        fun total(order: List<CategoryId>) = order.sumOf(heights)

        fun rows(order: List<CategoryId>): List<MeasuredRow> {
            var top = 0
            val rows = mutableListOf<MeasuredRow>()
            order.forEachIndexed { index, id ->
                val size = heights(id)
                val offset = top - scroll
                if (offset + size > 0 && offset < viewport) rows += MeasuredRow(id, index, offset, size)
                top += size
            }
            return rows
        }

        fun slotTop(order: List<CategoryId>, id: CategoryId) = rows(order).first { it.id == id }.top
    }

    /** Lifts [id] grabbed [grab] px below its top, as the screen does at the drag's start. */
    private fun lift(list: ListModel, order: List<CategoryId>, id: CategoryId, grab: Float = 50f): CategoryReorder {
        val row = list.rows(order).first { it.id == id }
        return CategoryReorder(id, order, grabOffset = grab, fingerY = row.top + grab, size = row.size)
    }

    @Test
    fun theOrderMovesOnlyOnceTheListShowsThePreviousMove() {
        val order = ids(5)
        val list = ListModel({ 100 }, viewport = 1000)
        val drag = lift(list, order, order[0])
        val stale = list.rows(order)
        drag.fingerY = 200f // centre 200 crossed row 1's midpoint (150)
        assertTrue(drag.update(stale))
        assertEquals(1, drag.index)
        drag.fingerY = 210f
        // The same, now stale, measurement must not move the row again (the old double movement).
        assertFalse(drag.update(stale))
        assertEquals(1, drag.index)
        assertFalse(drag.matches(stale))
        // Once laid out, the next crossing moves it again.
        drag.fingerY = 310f
        assertTrue(drag.update(list.rows(drag.order)))
        assertEquals(2, drag.index)
    }

    @Test
    fun aStillFingerJustPastAMidpointDoesNotOscillate() {
        val order = ids(4)
        val list = ListModel({ 100 }, viewport = 1000)
        val drag = lift(list, order, order[1])
        drag.fingerY = 201f // row 2 spans 200..300: its midpoint is 250
        assertFalse(drag.update(list.rows(drag.order)))
        drag.fingerY = 251f
        assertTrue(drag.update(list.rows(drag.order)))
        repeat(10) { assertFalse(drag.update(list.rows(drag.order)), "frame $it") }
        assertEquals(listOf("c0", "c2", "c1", "c3"), drag.order.map { it.value })
    }

    @Test
    fun aReversalBackToTheStartWritesNothing() {
        val order = ids(5)
        val list = ListModel({ 100 }, viewport = 1000)
        val drag = lift(list, order, order[1])
        for (y in listOf(200f, 300f, 400f, 300f, 200f, 150f)) {
            drag.fingerY = y
            drag.update(list.rows(drag.order))
        }
        assertEquals(order, drag.order, "back at the exact start point (150) the start order returns")
        assertNull(drag.dropTarget(), "an unchanged drop writes nothing")
        assertEquals(ids(5), drag.startOrder, "the order a cancel restores is kept")
    }

    @Test
    fun theDropIsThePreview() {
        val order = ids(6)
        val list = ListModel({ if (it.value == "c2") 160 else 100 }, viewport = 1000) // c2 has a two-line name
        val drag = lift(list, order, order[0])
        drag.fingerY = 420f
        assertTrue(drag.update(list.rows(drag.order)), "one update passes every crossed visible row")
        assertFalse(drag.update(list.rows(drag.order)), "and the laid-out preview is stable")
        val preview = drag.order
        assertEquals(listOf("c1", "c2", "c3", "c0", "c4", "c5"), preview.map { it.value })
        assertEquals(3, drag.dropTarget())
        // The one move a drop writes reproduces the preview from the stored order.
        val stored = order.toMutableList().apply { remove(drag.id); add(drag.dropTarget()!!, drag.id) }
        assertEquals(preview, stored)
    }

    @Test
    fun edgeAutoScrollBothWaysInOneDragNeverJumpsPastUnseenRows() {
        val order = ids(20)
        val list = ListModel({ if (it.value.removePrefix("c").toInt() % 4 == 0) 150 else 100 }, viewport = 500)
        val drag = lift(list, order, order[2])
        var frames = 0

        // A scroll frame moves the row one slot at most; a finger move may pass every visible row it crossed.
        fun frame(scrollStep: Int) {
            val from = drag.index
            if (scrollStep != 0) {
                list.scroll = (list.scroll + scrollStep).coerceIn(0, list.total(drag.order) - list.viewport)
            }
            val visible = list.rows(drag.order)
            drag.update(visible)
            val to = drag.index
            if (scrollStep != 0) assertTrue(abs(to - from) <= 1, "frame $frames moved $from to $to")
            assertTrue(visible.any { it.index == to } || to == from, "frame $frames landed on an unseen slot $to")
            frames++
        }

        // Down: the finger rests near the bottom edge while the list scrolls 12 px a frame to its end.
        drag.fingerY = 470f
        frame(0)
        while (list.scroll < list.total(drag.order) - list.viewport) frame(12)
        repeat(5) { frame(12) }
        assertEquals(19, drag.index, "the row reached the end with the list")
        // Reversal in the same drag: up to the top edge and back to the start of the list.
        drag.fingerY = 20f
        frame(0)
        while (list.scroll > 0) frame(-12)
        repeat(5) { frame(-12) }
        assertEquals(0, drag.index, "the row reached the start with the list")
        assertEquals(0, drag.dropTarget())
    }

    @Test
    fun theLiftedRowStaysUnderTheFingerWithinTheViewport() {
        val order = ids(5)
        val list = ListModel({ 100 }, viewport = 500)
        val drag = lift(list, order, order[3], grab = 40f) // row 3 spans 300..400, held at 340
        assertEquals(0f, drag.translation(slotTop = 300, viewportStart = 0, viewportEnd = 500))
        drag.fingerY = 365f
        assertEquals(25f, drag.translation(300, 0, 500), "it follows the finger's travel")
        // Its slot moved up one row under it: the translation makes up the difference, so it does not jump.
        assertEquals(125f, drag.translation(200, 0, 500))
        drag.fingerY = 10f
        assertEquals(-300f, drag.translation(300, 0, 500), "its top stays within the viewport")
        drag.fingerY = 900f
        assertEquals(100f, drag.translation(300, 0, 500), "its bottom stays within the viewport")
        // A negative viewport start (the content padding area) is still visible.
        drag.fingerY = 10f
        assertEquals(-308f, drag.translation(300, -8, 500))
    }
}
