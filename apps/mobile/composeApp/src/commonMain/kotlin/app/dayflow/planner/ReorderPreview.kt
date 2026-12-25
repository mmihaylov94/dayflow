package app.dayflow.planner

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** How long rows take to slide aside, and a dropped row to settle into its slot (prototype flow 4: 150 ms). */
internal const val ReorderSlideMillis = 150

/**
 * One reorderable row as its list measured it: row [id] at list [index], [top] its laid-out offset and [size] its
 * height, in px, both in the list's measured space (a lazy list's `LazyListItemInfo.offset`, or a column's local
 * layout position, which stays put while the enclosing editor scrolls).
 */
internal data class MeasuredSlot<K>(val id: K, val index: Int, val top: Int, val size: Int)

/**
 * A drag reorder in progress (post-v2 smoke fixes AC4.1 to AC4.4; V2.1 subtask reorder AC5.1 to AC5.3), independent of
 * Compose layout so its rules are testable. Categories and editor subtasks share it. Positions are in the list's
 * measured space (see [MeasuredSlot]).
 * - [order] is the observable preview order, keyed by id; the list shows it while the drag lasts. It starts as
 *   [startOrder]. Nothing is written while it changes.
 * - [fingerY] is the finger's position; [grabOffset] is where the finger held the row (its distance from the row's top)
 *   and [size] the row's height at the lift, so the row's centre is `fingerY - grabOffset + size / 2`.
 * - [update] moves [id] in [order] by [previewTargetIndex] over the measured rows, but only when they show the current
 *   [order] (a move waits for the list to lay out the previous one, so it never moves twice on stale positions).
 * - [translation] keeps the lifted row under the finger, within the viewport.
 * - [dropTarget] is the one move a drop writes, or null when the order is unchanged.
 */
internal class ReorderPreview<K>(
    val id: K,
    val startOrder: List<K>,
    val grabOffset: Float,
    fingerY: Float,
    val size: Int,
) {
    /** The preview order (observable). */
    var order: List<K> by mutableStateOf(startOrder)
        private set

    /** The finger's position (observable). */
    var fingerY: Float by mutableFloatStateOf(fingerY)

    /** The dragged row's place in [order]. */
    val index: Int get() = order.indexOf(id)

    /** The dragged row's centre now. */
    val centerY: Float get() = fingerY - grabOffset + size / 2f

    /** Whether [rows] were measured with the current [order] (each measured row's index matches its id). */
    fun matches(rows: List<MeasuredSlot<K>>): Boolean =
        rows.isNotEmpty() && rows.all { order.getOrNull(it.index) == it.id }

    /** Updates the preview from [rows]; true when [order] changed. */
    fun update(rows: List<MeasuredSlot<K>>): Boolean {
        if (!matches(rows)) return false
        val from = index
        if (from < 0) return false
        val to = previewTargetIndex(from, centerY, rows.map { SlotBounds(it.index, it.top, it.size) })
        if (to == from) return false
        order = order.toMutableList().apply {
            removeAt(from)
            add(to, id)
        }
        return true
    }

    /**
     * The lifted row's translation from its laid-out slot at [slotTop]: the finger's travel keeps it under the finger
     * (`fingerY - grabOffset - slotTop`), its top kept within [viewportStart] to [viewportEnd] minus its height so it
     * stays visible. [finger] defaults to [fingerY]; a caller that knows a fresher finger position (the editor scrolled
     * under a still finger) passes it.
     */
    fun translation(slotTop: Int, viewportStart: Int, viewportEnd: Int, finger: Float = fingerY): Float {
        val top = finger - grabOffset
        val clamped = if (viewportEnd - viewportStart >= size) {
            top.coerceIn(viewportStart.toFloat(), (viewportEnd - size).toFloat())
        } else {
            top
        }
        return clamped - slotTop
    }

    /** The index a drop moves [id] to, or null when the preview equals [startOrder] (no write). */
    fun dropTarget(): Int? = if (order != startOrder) index else null
}

/** [animateSlotPlacement]'s per-row state; only [target] is observable (it is read during placement). */
private class SlotPlacement {
    var target: Float by mutableFloatStateOf(Float.NaN)
    var animation: Animatable<Float, AnimationVector1D>? = null
    var animatingTo: Float = Float.NaN
}

/**
 * Slides a row of a plain (non-lazy) column into its new laid-out position over [ReorderSlideMillis] while [active]
 * (a reorder preview is showing or settling), instead of letting it jump: when its laid-out top changes, it is drawn
 * from where it was and eased to the new slot. Inactive, it follows its layout at once. Its position is read in the
 * placement phase only, so a slide recomposes nothing. Put it after the modifier that records the row's measured slot,
 * so measurement never sees the slide's offset.
 */
internal fun Modifier.animateSlotPlacement(active: Boolean): Modifier = composed {
    val scope = rememberCoroutineScope()
    val state = remember { SlotPlacement() }
    val isActive by rememberUpdatedState(active)
    onPlaced { state.target = it.positionInParent().y }
        .offset {
            val target = state.target
            if (target.isNaN()) return@offset IntOffset.Zero
            val animation = state.animation ?: Animatable(target).also {
                state.animation = it
                state.animatingTo = target
            }
            if (target != state.animatingTo) {
                state.animatingTo = target
                if (isActive) {
                    scope.launch { animation.animateTo(target, tween(ReorderSlideMillis)) }
                } else {
                    scope.launch { animation.snapTo(target) }
                }
            }
            val shift = if (isActive || animation.isRunning) animation.value - target else 0f
            IntOffset(0, shift.roundToInt())
        }
}
