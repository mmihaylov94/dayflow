package app.dayflow.planner

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

// Planner gestures (AC-TF45 to AC-TF55, D-70 to D-72). Every gesture is decided once at release, one period at most;
// there is no fling or velocity behaviour. A drag is horizontal once it crosses the platform touch slop with
// |dx| >= 1.5 * |dy|, and must still be at release.

/** How far a week or month swipe must travel horizontally at release (AC-TF45, AC-TF51 to AC-TF53). */
internal val WeekSwipeThreshold = 64.dp

/** How far right a subtask swipe must travel at release to toggle it (AC-TF55). */
internal val SubtaskSwipeThreshold = 72.dp

/** The narrowest window-edge zone in which a drag that starts is ignored; the system gesture inset widens it. */
internal val SwipeEdgeZone = 18.dp

/** How much the horizontal travel must exceed the vertical for a drag to count as horizontal. */
private const val HORIZONTAL_RATIO = 1.5f

/** A drag's axis as decided once it crosses the touch slop. */
internal enum class DragAxis { Undecided, Horizontal, Vertical }

/**
 * The axis of a drag that has travelled ([dx], [dy]) from its down: [DragAxis.Undecided] while neither component reaches
 * [slop], then [DragAxis.Horizontal] when |dx| >= 1.5·|dy|, otherwise [DragAxis.Vertical].
 */
internal fun classifyDrag(dx: Float, dy: Float, slop: Float): DragAxis = when {
    max(abs(dx), abs(dy)) < slop -> DragAxis.Undecided
    abs(dx) >= HORIZONTAL_RATIO * abs(dy) -> DragAxis.Horizontal
    else -> DragAxis.Vertical
}

/**
 * The period step of a horizontal drag released at ([dx], [dy]) from its down: 0 when it ends mostly vertical
 * (|dx| < 1.5·|dy|) or shorter than [threshold]; otherwise +1 (next) for a swipe left (dx < 0) and -1 (previous) for a
 * swipe right.
 */
internal fun periodSwipeStep(dx: Float, dy: Float, threshold: Float): Int = when {
    abs(dx) < HORIZONTAL_RATIO * abs(dy) || abs(dx) < threshold -> 0
    dx < 0f -> 1
    else -> -1
}

/**
 * The direction cue of a claimed period drag that is now [dx] from its down (prototype `data-turn`): +1 (towards the
 * next period) while it points left, -1 (previous) while it points right, 0 while it is back at its start.
 */
internal fun swipeTurn(dx: Float): Int = when {
    dx < 0f -> 1
    dx > 0f -> -1
    else -> 0
}

/** Whether a subtask drag released at ([dx], [dy]) toggles it: a right swipe of at least [threshold], mostly horizontal. */
internal fun subtaskSwipeToggles(dx: Float, dy: Float, threshold: Float): Boolean =
    dx >= threshold && abs(dx) >= HORIZONTAL_RATIO * abs(dy)

/**
 * Whether a down at [xInWindow] lies within the left edge zone [leftZone] or the right edge zone [rightZone] of a window
 * [windowWidth] wide (all in px). Each zone is max(18 dp, the system gesture side inset).
 */
internal fun startsInEdgeZone(xInWindow: Float, windowWidth: Float, leftZone: Float, rightZone: Float): Boolean =
    xInWindow < leftZone || windowWidth - xInWindow < rightZone

/**
 * A period swipe (weeks on the Weekly header and panel, months in the pickers, weeks in the compact chooser): a
 * horizontal drag released after at least [WeekSwipeThreshold] calls [onStep] with +1 (swiped left, next) or -1 (swiped
 * right, previous), exactly once per gesture.
 *
 * - It watches the Main pass, which reaches children first. A drag a child already owns (a consumed position change
 *   before this claims it: a task row's swipe, list scrolling or [blocksPeriodSwipe]) is left alone until release.
 * - Once the drag crosses the slop horizontally it is claimed and every later move is consumed, so child taps cancel.
 * - A vertical crossing gives up without consuming (scrolling continues), except with [consumeAnyDirection] (the Weekly
 *   header), which consumes the crossing move so a tap on the range button or a chevron is cancelled.
 * - A cancelled drag (the system or another handler took the pointer) does nothing.
 * - With [edgeZone], a drag whose down lands within max(18 dp, the system gesture side inset) of the window's left or
 *   right edge is ignored. Off for surfaces whose window is inset from the screen (the date calendar dialog).
 * - While a claimed drag moves, [onTurn] reports its direction cue ([swipeTurn]: +1 next, -1 previous, 0 at its start),
 *   so the surface can tint the arrow in the drag direction; it reports 0 when the drag is released or cancelled.
 * - While [enabled] is false nothing is detected.
 */
internal fun Modifier.periodSwipe(
    enabled: Boolean = true,
    consumeAnyDirection: Boolean = false,
    edgeZone: Boolean = true,
    onTurn: (Int) -> Unit = {},
    onStep: (Int) -> Unit,
): Modifier = composed {
    val currentOnStep by rememberUpdatedState(onStep)
    val currentOnTurn by rememberUpdatedState(onTurn)
    val density = LocalDensity.current
    val threshold = with(density) { WeekSwipeThreshold.toPx() }
    val zones = rememberEdgeZones(edgeZone)
    val placement = remember { Placement() }
    onPlaced { placement.coordinates = it }.pointerInput(enabled, consumeAnyDirection, zones, threshold) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (zones != null && placement.startsInEdge(down.position, zones)) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            val claimed = awaitHorizontalClaim(down.id, down.position, slop, consumeAnyDirection)
                ?: return@awaitEachGesture
            claimed.consume()
            currentOnTurn(swipeTurn(claimed.position.x - down.position.x))
            val release = try {
                trackClaimedDrag(down.id) { currentOnTurn(swipeTurn(it.x - down.position.x)) }
            } finally {
                currentOnTurn(0)
            } ?: return@awaitEachGesture
            val step = periodSwipeStep(release.x - down.position.x, release.y - down.position.y, threshold)
            if (step != 0) currentOnStep(step)
        }
    }
}

/**
 * Keeps a horizontal drag that starts here from changing a period: once the drag crosses the slop horizontally it
 * consumes every move until release, and does nothing else. Vertical drags pass through (lists still scroll). Put on
 * controls that must never start a week swipe (overview rows, the category plus, pending task rows).
 */
internal fun Modifier.blocksPeriodSwipe(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val claimed = awaitHorizontalClaim(down.id, down.position, viewConfiguration.touchSlop, consumeVertical = false)
            ?: return@awaitEachGesture
        claimed.consume()
        trackClaimedDrag(down.id, onMove = {})
    }
}

/**
 * A details-page subtask row's swipe (AC-TF55): a horizontal drag reports its offset from the down through [onOffset]
 * while it moves (the row draws a "Check" or "Reopen" hint for a positive offset) and 0 when it ends; released at least
 * [SubtaskSwipeThreshold] to the right while mostly horizontal, it calls [onToggle]. Left, short, vertical and cancelled
 * drags do nothing. A drag that starts in the window's edge zone is ignored. While [enabled] is false (a pending tick)
 * nothing is detected.
 */
internal fun Modifier.subtaskSwipe(enabled: Boolean, onOffset: (Float) -> Unit, onToggle: () -> Unit): Modifier = composed {
    val currentOnOffset by rememberUpdatedState(onOffset)
    val currentOnToggle by rememberUpdatedState(onToggle)
    val density = LocalDensity.current
    val threshold = with(density) { SubtaskSwipeThreshold.toPx() }
    val zones = rememberEdgeZones(enabled = true)
    val placement = remember { Placement() }
    onPlaced { placement.coordinates = it }.pointerInput(enabled, zones, threshold) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (zones != null && placement.startsInEdge(down.position, zones)) return@awaitEachGesture
            val claimed = awaitHorizontalClaim(down.id, down.position, viewConfiguration.touchSlop, consumeVertical = false)
                ?: return@awaitEachGesture
            claimed.consume()
            currentOnOffset(claimed.position.x - down.position.x)
            try {
                val release = trackClaimedDrag(down.id) { currentOnOffset(it.x - down.position.x) }
                    ?: return@awaitEachGesture
                if (subtaskSwipeToggles(release.x - down.position.x, release.y - down.position.y, threshold)) {
                    currentOnToggle()
                }
            } finally {
                currentOnOffset(0f)
            }
        }
    }
}

/** The left and right edge zones in px. */
private data class EdgeZones(val left: Float, val right: Float)

/** The edge zones of this composition's window, or null when [enabled] is false. */
@Composable
private fun rememberEdgeZones(enabled: Boolean): EdgeZones? {
    if (!enabled) return null
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val insets = WindowInsets.systemGestures
    val minimum = with(density) { SwipeEdgeZone.toPx() }
    val left = max(minimum, insets.getLeft(density, layoutDirection).toFloat())
    val right = max(minimum, insets.getRight(density, layoutDirection).toFloat())
    return remember(left, right) { EdgeZones(left, right) }
}

/** The detector's last placement, so a down can be measured in window coordinates. */
private class Placement {
    var coordinates: LayoutCoordinates? = null

    /** Whether [local] (a position in this layout) lies in the window's edge zones; false while not attached. */
    fun startsInEdge(local: Offset, zones: EdgeZones): Boolean {
        val layout = coordinates?.takeIf { it.isAttached } ?: return false
        val x = layout.localToWindow(local).x
        val width = layout.findRootCoordinates().size.width.toFloat()
        return startsInEdgeZone(x, width, zones.left, zones.right)
    }
}

/**
 * Waits in the Main pass until the drag of [pointer] (down at [start]) crosses [slop]. Returns the change that crossed it
 * horizontally, unconsumed, for the caller to consume. Returns null when the pointer lifts or is cancelled first, when a
 * child consumed a move first (it owns the drag), or when the drag crossed vertically; [consumeVertical] then consumes
 * the crossing move.
 */
private suspend fun AwaitPointerEventScope.awaitHorizontalClaim(
    pointer: PointerId,
    start: Offset,
    slop: Float,
    consumeVertical: Boolean,
): PointerInputChange? {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointer } ?: return null
        if (!change.pressed || change.isConsumed) return null
        val travel = change.position - start
        when (classifyDrag(travel.x, travel.y, slop)) {
            DragAxis.Undecided -> Unit
            DragAxis.Horizontal -> return change
            DragAxis.Vertical -> {
                if (consumeVertical) change.consume()
                return null
            }
        }
    }
}

/**
 * Follows a claimed drag of [pointer], consuming every change and reporting each move's position through [onMove].
 * Returns the release position, or null when the drag was cancelled (a consumed up: the system or another handler
 * took the pointer) or the pointer disappeared.
 */
private suspend inline fun AwaitPointerEventScope.trackClaimedDrag(
    pointer: PointerId,
    onMove: (Offset) -> Unit,
): Offset? {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointer } ?: return null
        if (!change.pressed) {
            val cancelled = change.isConsumed
            change.consume()
            return if (cancelled) null else change.position
        }
        change.consume()
        onMove(change.position)
    }
}

/**
 * Whether an arrow shows the drag-direction tint of a claimed period swipe (Minor 2, prototype `data-turn`). Read by
 * tests only; it is not exposed to accessibility services.
 */
val SwipeHighlighted: SemanticsPropertyKey<Boolean> = SemanticsPropertyKey("SwipeHighlighted")
private var SemanticsPropertyReceiver.swipeHighlighted by SwipeHighlighted

/**
 * A previous- or next-period arrow (48 dp icon button) that takes [highlightColor] behind it while [highlighted] (the
 * drag points its way) and it is [enabled], like the prototype's `[data-turn]` arrow. Its [SwipeHighlighted] semantics
 * say whether the tint shows.
 */
@Composable
internal fun SwipeArrowButton(
    icon: ImageVector,
    contentDescription: String,
    highlighted: Boolean,
    highlightColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tinted = highlighted && enabled
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = if (tinted) {
            IconButtonDefaults.iconButtonColors(containerColor = highlightColor)
        } else {
            IconButtonDefaults.iconButtonColors()
        },
        modifier = modifier.semantics { swipeHighlighted = tinted },
    ) {
        Icon(icon, contentDescription = contentDescription)
    }
}
