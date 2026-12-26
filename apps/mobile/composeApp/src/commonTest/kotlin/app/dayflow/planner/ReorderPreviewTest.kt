package app.dayflow.planner

import app.dayflow.task.ChecklistItemId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shared drag preview as the editor's subtask rows use it (V2.1 subtask reorder, AC5.1 to AC5.3): slots are
 * measured in the rows column's own layout space, which does not move while the editor scrolls; only the finger does.
 * A small model of that column (rows of given heights, stacked) stands in for the layout; the Compose side is proved on
 * a device by `SubtaskReorderAcceptanceTest`.
 */
class ReorderPreviewTest {

    private fun ids(count: Int) = (0 until count).map { ChecklistItemId("s$it") }

    /** The rows column: rows of [heights] stacked in an order, in the column's space. */
    private class ColumnModel(val heights: (ChecklistItemId) -> Int) {
        fun slots(order: List<ChecklistItemId>): List<MeasuredSlot<ChecklistItemId>> {
            var top = 0
            return order.mapIndexed { index, id ->
                val size = heights(id)
                MeasuredSlot(id, index, top, size).also { top += size }
            }
        }
    }

    private fun lift(
        column: ColumnModel,
        order: List<ChecklistItemId>,
        id: ChecklistItemId,
        grab: Float = 24f,
    ): ReorderPreview<ChecklistItemId> {
        val slot = column.slots(order).first { it.id == id }
        return ReorderPreview(id, order, grabOffset = grab, fingerY = slot.top + grab, size = slot.size)
    }

    /** Moves the finger to [y] and lets the preview follow the layout until it is stable, as frames would. */
    private fun ReorderPreview<ChecklistItemId>.dragTo(column: ColumnModel, y: Float) {
        fingerY = y
        while (update(column.slots(order))) Unit
    }

    @Test
    fun firstToLastIsOneDropTarget() {
        val order = ids(4)
        val column = ColumnModel { 48 }
        val drag = lift(column, order, order[0])
        drag.dragTo(column, 4 * 48f + 10f)
        assertEquals(listOf("s1", "s2", "s3", "s0"), drag.order.map { it.value })
        assertEquals(3, drag.dropTarget())
        assertEquals(order, drag.startOrder, "the start order is kept for a cancel")
    }

    @Test
    fun lastToFirstIsOneDropTarget() {
        val order = ids(4)
        val column = ColumnModel { 48 }
        val drag = lift(column, order, order[3])
        drag.dragTo(column, -20f)
        assertEquals(listOf("s3", "s0", "s1", "s2"), drag.order.map { it.value })
        assertEquals(0, drag.dropTarget())
    }

    @Test
    fun oneUpdatePassesEveryNeighbourItCrossed() {
        val order = ids(6)
        val column = ColumnModel { 48 }
        val drag = lift(column, order, order[1])
        drag.fingerY = 4 * 48f + 30f // centre past rows 2, 3 and 4's midpoints
        assertTrue(drag.update(column.slots(drag.order)))
        assertEquals(4, drag.index, "a fast move crosses several neighbours in one update")
        assertFalse(drag.update(column.slots(drag.order)), "and the laid-out preview is stable")
    }

    @Test
    fun variableHeightsUseEachNeighboursOwnMidpoint() {
        val order = ids(3)
        // s1 shows an error line under its field: 80 px instead of 48.
        val column = ColumnModel { if (it.value == "s1") 80 else 48 }
        val drag = lift(column, order, order[0], grab = 24f) // centre = finger
        drag.fingerY = 48f + 39f // s1 spans 48..128, midpoint 88
        assertFalse(drag.update(column.slots(drag.order)))
        drag.fingerY = 88f
        assertTrue(drag.update(column.slots(drag.order)))
        assertEquals(listOf("s1", "s0", "s2"), drag.order.map { it.value })
    }

    @Test
    fun aStaleOrMismatchedLayoutNeverMovesTheRowAgain() {
        val order = ids(5)
        val column = ColumnModel { 48 }
        val drag = lift(column, order, order[0])
        val stale = column.slots(order)
        drag.fingerY = 80f // centre crossed s1's midpoint (72)
        assertTrue(drag.update(stale))
        // A neighbour still sliding (the same, now stale, slots): no second move.
        drag.fingerY = 90f
        assertFalse(drag.update(stale))
        assertFalse(drag.matches(stale))
        // Slots with an index that does not match the preview (one row recorded, the other not yet): no move.
        val mixed = column.slots(drag.order).toMutableList().apply { this[0] = stale[0] }
        assertFalse(drag.matches(mixed))
        assertFalse(drag.update(mixed))
        assertEquals(1, drag.index)
        // No slots at all (before the first layout): no move.
        assertFalse(drag.update(emptyList()))
    }

    @Test
    fun aStillFingerAtABoundaryDoesNotOscillate() {
        val order = ids(4)
        val column = ColumnModel { 48 }
        val drag = lift(column, order, order[1])
        drag.fingerY = 2 * 48f + 24f // exactly s2's midpoint
        assertTrue(drag.update(column.slots(drag.order)))
        repeat(10) { assertFalse(drag.update(column.slots(drag.order)), "frame $it") }
        // Back a little: the dragged row's own height is the hysteresis, so it stays.
        drag.fingerY -= 10f
        repeat(10) { assertFalse(drag.update(column.slots(drag.order)), "jitter frame $it") }
        assertEquals(listOf("s0", "s2", "s1", "s3"), drag.order.map { it.value })
    }

    @Test
    fun aReturnToTheStartAndAnUnmovedDropWriteNothing() {
        val order = ids(4)
        val column = ColumnModel { 48 }
        val drag = lift(column, order, order[1])
        assertNull(drag.dropTarget(), "a drop without movement writes nothing")
        drag.dragTo(column, 170f)
        assertEquals(3, drag.dropTarget())
        drag.dragTo(column, 48f + 24f)
        assertEquals(order, drag.order)
        assertNull(drag.dropTarget(), "back at the start the drop writes nothing")
    }

    @Test
    fun theDropReproducesThePreviewFromTheDraft() {
        val order = ids(6)
        val column = ColumnModel { if (it.value == "s2") 96 else 48 }
        val drag = lift(column, order, order[4])
        drag.dragTo(column, 30f)
        val target = drag.dropTarget()!!
        val draft = order.toMutableList().apply { remove(drag.id); add(target, drag.id) }
        assertEquals(drag.order, draft, "one onMoveSubtask(id, target) gives the previewed order")
    }

    @Test
    fun edgeAutoScrollMovesTheFingerNotTheSlotsAndPassesOneRowAtATime() {
        val order = ids(14)
        val column = ColumnModel { if (it.value.removePrefix("s").toInt() % 3 == 0) 80 else 48 }
        val drag = lift(column, order, order[0])
        val viewportHeight = 400
        var scroll = 0
        val fingerInViewport = viewportHeight - 10f // held near the bottom edge
        val total = column.slots(order).sumOf { it.size }
        // The finger first moves to the bottom edge (a finger move may cross several rows), then rests there.
        drag.dragTo(column, fingerInViewport)
        var frames = 0
        while (scroll < total - viewportHeight) {
            val from = drag.index
            scroll = (scroll + 12).coerceAtMost(total - viewportHeight)
            // The finger in the column's space follows the scroll position; the slots stay where they are.
            drag.fingerY = fingerInViewport + scroll
            drag.update(column.slots(drag.order))
            assertTrue(abs(drag.index - from) <= 1, "frame $frames moved ${drag.index - from} rows")
            frames++
        }
        assertTrue(drag.index >= 10, "the row travelled with the scroll to ${drag.index}")
        // The lifted row stays under the finger within the viewport in the column's space.
        val slot = column.slots(drag.order).first { it.id == drag.id }
        val translation = drag.translation(slot.top, scroll, scroll + viewportHeight)
        val expectedTop = minOf(drag.fingerY - drag.grabOffset, (scroll + viewportHeight - drag.size).toFloat())
        assertEquals(expectedTop, slot.top + translation)
    }

    @Test
    fun theLiftedRowTranslationFollowsTheFingerAndItsSlot() {
        val order = ids(4)
        val column = ColumnModel { 50 }
        val drag = lift(column, order, order[2], grab = 20f) // s2 spans 100..150, held at 120
        assertEquals(0f, drag.translation(slotTop = 100, viewportStart = 0, viewportEnd = 500))
        drag.fingerY = 140f
        assertEquals(20f, drag.translation(100, 0, 500))
        // Its slot moved up one row under it: the translation makes up the difference, so it does not jump.
        assertEquals(70f, drag.translation(50, 0, 500))
        // A scrolled viewport (column space 300..500) keeps the row visible.
        assertEquals(200f, drag.translation(100, 300, 500))
        // A fresher finger (the editor scrolled 30 px under a still finger) is used when given, within the same clamp.
        assertEquals(50f, drag.translation(100, 0, 500, finger = 170f))
        assertEquals(350f, drag.translation(100, 0, 500, finger = 900f), "still kept within the viewport")
    }
}
