package app.dayflow.planner

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlinx.coroutines.flow.collectLatest

// Planner gestures (AC-TF45 to AC-TF55, D-70 to D-72). Every gesture is decided once at release, one period at most;
// there is no fling or velocity behaviour. A drag is horizontal once it crosses the platform touch slop with
// |dx| >= 1.5 * |dy|, and must still be at release.

/** How far a week or month swipe must travel horizontally at release (AC-TF45, AC-TF51 to AC-TF53). */
internal val WeekSwipeThreshold = 64.dp

/** How far right a subtask swipe must travel at release to toggle it (AC-TF55). */
internal val SubtaskSwipeThreshold = 72.dp

/** The narrowest window-edge zone in which a drag that starts is inert; the system gesture inset widens it. */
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
 *   right edge is inert (F001 G1): once it crosses the slop horizontally, or in any direction with
 *   [consumeAnyDirection], it consumes every change until release, so the control under it does not tap, and it never
 *   cues or steps. A stationary tap there still reaches the control. Off for surfaces whose window is inset from the
 *   screen (the date calendar dialog).
 * - A second pointer cancels it (F001 G2, F002): from the down on, a second pointer in this surface or anywhere the
 *   window's [ShortcutGestureGuard] covers ends the gesture without a step, clears the cue at once, and the rest of
 *   the gesture is inert until every pointer lifts. In the main window, a down while another pointer is already
 *   pressed does not start a swipe. In a picker window, real input never gets that far: any second finger cancels the
 *   window's whole gesture ([InstallWindowGestureGuard]).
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
    val guard = LocalShortcutGestureGuard.current
    onPlaced { placement.coordinates = it }.pointerInput(enabled, consumeAnyDirection, zones, threshold, guard) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            if (zones != null && placement.startsInEdge(down.position, zones)) {
                absorbEdgeDrag(down.id, down.position, slop, consumeAnyDirection)
                return@awaitEachGesture
            }
            val shortcut = beginShortcut(down.id, guard) { currentOnTurn(0) } ?: return@awaitEachGesture
            try {
                val claimed = when (val wait = awaitSlop(down.id, down.position, slop, guard, watchOthers = true)) {
                    is SlopResult.Crossed -> if (wait.axis == DragAxis.Horizontal) {
                        wait.change
                    } else {
                        if (consumeAnyDirection) wait.change.consume()
                        return@awaitEachGesture
                    }
                    is SlopResult.Interrupted -> {
                        absorbRest(wait.event)
                        return@awaitEachGesture
                    }
                    SlopResult.Ended -> return@awaitEachGesture
                }
                claimed.consume()
                val end = try {
                    currentOnTurn(swipeTurn(claimed.position.x - down.position.x))
                    followClaimedDrag(down.id, guard, watchOthers = true) {
                        currentOnTurn(swipeTurn(it.x - down.position.x))
                    }
                } finally {
                    currentOnTurn(0)
                }
                when (end) {
                    is DragEnd.Released -> {
                        val travel = end.position - down.position
                        val step = periodSwipeStep(travel.x, travel.y, threshold)
                        if (step != 0) currentOnStep(step)
                    }
                    is DragEnd.Interrupted -> absorbRest(end.event)
                    DragEnd.Cancelled -> Unit
                }
            } finally {
                shortcut.end()
            }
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
        val wait = awaitSlop(down.id, down.position, viewConfiguration.touchSlop, guard = null, watchOthers = false)
        if (wait is SlopResult.Crossed && wait.axis == DragAxis.Horizontal) {
            wait.change.consume()
            followClaimedDrag(down.id, guard = null, watchOthers = false, onMove = {})
        }
    }
}

/**
 * A details-page subtask row's swipe (AC-TF55): a horizontal drag reports its offset from the down through [onOffset]
 * while it moves (the row draws a "Check" or "Reopen" hint for a positive offset) and 0 when it ends; released at least
 * [SubtaskSwipeThreshold] to the right while mostly horizontal, it calls [onToggle]. Left, short, vertical and cancelled
 * drags do nothing. A drag that starts in the window's edge zone is inert, and a second pointer cancels the swipe and
 * clears the offset at once, as for [periodSwipe] (F001 G1, G2). While [enabled] is false (a pending tick) nothing is
 * detected.
 */
internal fun Modifier.subtaskSwipe(enabled: Boolean, onOffset: (Float) -> Unit, onToggle: () -> Unit): Modifier = composed {
    val currentOnOffset by rememberUpdatedState(onOffset)
    val currentOnToggle by rememberUpdatedState(onToggle)
    val density = LocalDensity.current
    val threshold = with(density) { SubtaskSwipeThreshold.toPx() }
    val zones = rememberEdgeZones(enabled = true)
    val placement = remember { Placement() }
    val guard = LocalShortcutGestureGuard.current
    onPlaced { placement.coordinates = it }.pointerInput(enabled, zones, threshold, guard) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            if (zones != null && placement.startsInEdge(down.position, zones)) {
                absorbEdgeDrag(down.id, down.position, slop, anyDirection = false)
                return@awaitEachGesture
            }
            val shortcut = beginShortcut(down.id, guard) { currentOnOffset(0f) } ?: return@awaitEachGesture
            try {
                val claimed = when (val wait = awaitSlop(down.id, down.position, slop, guard, watchOthers = true)) {
                    is SlopResult.Crossed ->
                        if (wait.axis == DragAxis.Horizontal) wait.change else return@awaitEachGesture
                    is SlopResult.Interrupted -> {
                        absorbRest(wait.event)
                        return@awaitEachGesture
                    }
                    SlopResult.Ended -> return@awaitEachGesture
                }
                claimed.consume()
                val end = try {
                    currentOnOffset(claimed.position.x - down.position.x)
                    followClaimedDrag(down.id, guard, watchOthers = true) { currentOnOffset(it.x - down.position.x) }
                } finally {
                    currentOnOffset(0f)
                }
                when (end) {
                    is DragEnd.Released -> {
                        val travel = end.position - down.position
                        if (subtaskSwipeToggles(travel.x, travel.y, threshold)) currentOnToggle()
                    }
                    is DragEnd.Interrupted -> absorbRest(end.event)
                    DragEnd.Cancelled -> Unit
                }
            } finally {
                shortcut.end()
            }
        }
    }
}

/**
 * One touch gesture's long-press state, shared by a row's [longPressArbiter] and its `combinedClickable` (V2 section 2,
 * AC-TA60, AC-TA61). The clickable decides the platform long-press timeout and calls its long click; that callback asks
 * [tryFire] whether the menu may open. A gesture that moved past the touch slop or met a second pointer before the
 * timeout may not; once it fires, the arbiter makes the rest of the gesture inert.
 */
internal class LongPressLatch {
    /** Whether a touch gesture is in progress on the row. */
    internal var isActive = false

    /** The gesture moved past the slop or met a second pointer before firing: no menu for it. */
    internal var isBlocked = false

    /** The long press fired for this gesture: every later change is consumed until all pointers lift. */
    internal var hasFired = false

    /** Where the gesture went down, in the row's own coordinates (the menu's anchor). */
    internal var downPosition: Offset? = null

    /**
     * Called by the long click: true when the menu may open. An accessibility or keyboard long click (no touch gesture in
     * progress) always may.
     */
    fun tryFire(): Boolean {
        if (!isActive) return true
        if (isBlocked) return false
        hasFired = true
        return true
    }

    /** Whether this long click came from a touch gesture (the menu anchors at [downPosition] and gives haptic feedback). */
    val isTouch: Boolean get() = isActive
}

/**
 * The long-press arbiter of a row whose `combinedClickable` opens a menu (V2 section 2, plan section 6, AC-TA60,
 * AC-TA61). It watches the Initial pass of the same node, so it sees each change before the clickable and before every
 * ancestor's Main pass (the row's [SwipeActionRow], [subtaskSwipe], [periodSwipe] and the list's scrolling):
 * - movement past the touch slop before the timeout blocks the menu ([LongPressLatch.isBlocked]) without consuming
 *   anything, so the swipe or scroll that owns the drag carries on;
 * - a second pointer before the timeout (on the row, or anywhere the window's [ShortcutGestureGuard] covers) blocks the
 *   menu and, until the drag has moved, consumes the gesture's changes so neither the tap nor the long press happens;
 * - once the long press fired, every later change is consumed until all pointers lift, so the rest of the gesture does
 *   nothing: no tap, swipe, toggle, scroll or week change.
 * The edge zone is not inert here: a stationary long press there opens the menu, as a stationary tap works (P-39).
 */
internal fun Modifier.longPressArbiter(latch: LongPressLatch): Modifier = composed {
    val guard = LocalShortcutGestureGuard.current
    pointerInput(latch, guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            latch.isActive = true
            latch.isBlocked = false
            latch.hasFired = false
            latch.downPosition = down.position
            val othersAtDown = currentEvent.changes.any { it.id != down.id && it.pressed }
            var owner = if (othersAtDown) null else guard?.begin(down.id) { latch.isBlocked = true }
            if (othersAtDown || (guard != null && owner == null)) latch.isBlocked = true
            // Gives up this gesture's window ownership (once).
            fun release() {
                owner?.let { guard?.end(it) }
                owner = null
            }
            val slop = viewConfiguration.touchSlop
            var moved = false
            try {
                var event = currentEvent
                while (true) {
                    if (latch.hasFired) {
                        event.changes.forEach { it.consume() }
                        release()
                    } else {
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (!moved && change != null) {
                            val travel = change.position - down.position
                            if (max(abs(travel.x), abs(travel.y)) >= slop) {
                                moved = true
                                latch.isBlocked = true
                                // The drag belongs to a swipe or the list now; give up the window ownership as the
                                // shortcut detectors do when they give up.
                                release()
                            }
                        }
                        if (interrupted(event, down.id, guard)) {
                            latch.isBlocked = true
                            if (!moved) event.changes.forEach { it.consume() }
                        }
                    }
                    if (event.changes.none { it.pressed }) break
                    event = awaitPointerEvent(PointerEventPass.Initial)
                }
            } finally {
                release()
                latch.isActive = false
            }
        }
    }
}

/**
 * A Categories row's reorder handle gesture (AC-CS5, post-v2 smoke fixes AC4, AC5.6; editor subtasks use
 * [heldReorderHandle] instead): a drag on the handle starts once it crosses the touch
 * slop, in any direction, with no extra delay; [onStart] then gets the down's y in the root and every later move's
 * pointer y in the root goes to [onDrag], consuming it. Root positions are the finger's real ones, unaffected by the row
 * moving or lifting under it. Lifting calls [onDrop]. A second pointer (on the handle or
 * anywhere the window's [ShortcutGestureGuard] covers), a cancelled pointer or leaving the composition calls [onCancel],
 * and the rest of the gesture is inert until every pointer lifts. While [enabled] is false nothing is detected.
 */
internal fun Modifier.reorderHandle(
    enabled: Boolean,
    onStart: (rootY: Float) -> Unit,
    onDrag: (rootY: Float) -> Unit,
    onDrop: () -> Unit,
    onCancel: () -> Unit,
): Modifier = composed {
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDrop by rememberUpdatedState(onDrop)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val placement = remember { Placement() }
    val guard = LocalShortcutGestureGuard.current
    onPlaced { placement.coordinates = it }.pointerInput(enabled, guard) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val shortcut = beginShortcut(down.id, guard) { currentOnCancel() } ?: return@awaitEachGesture
            val downRootY = placement.rootY(down.position)
            var dragging = false
            try {
                val slop = viewConfiguration.touchSlop
                while (!dragging) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (interrupted(event, down.id, guard)) {
                        absorbRest(event)
                        return@awaitEachGesture
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!change.pressed || change.isConsumed) return@awaitEachGesture
                    val travel = change.position - down.position
                    if (max(abs(travel.x), abs(travel.y)) >= slop) {
                        change.consume()
                        dragging = true
                        currentOnStart(downRootY)
                        currentOnDrag(placement.rootY(change.position))
                    }
                }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (interrupted(event, down.id, guard)) {
                        dragging = false
                        currentOnCancel()
                        absorbRest(event)
                        return@awaitEachGesture
                    }
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || (!change.pressed && change.isConsumed)) {
                        dragging = false
                        currentOnCancel()
                        return@awaitEachGesture
                    }
                    if (!change.pressed) {
                        change.consume()
                        dragging = false
                        currentOnDrop()
                        return@awaitEachGesture
                    }
                    change.consume()
                    currentOnDrag(placement.rootY(change.position))
                }
            } finally {
                if (dragging) currentOnCancel()
                shortcut.end()
            }
        }
    }
}

/** What a held-reorder handle does with the gesture so far ([heldReorderStep]). */
internal enum class HeldReorderStep {
    /** Still within the slop and before the timeout: keep waiting, consuming nothing. */
    Wait,

    /** The finger crossed the touch slop before the timeout: the gesture belongs to scrolling; nothing was consumed. */
    YieldToScroll,

    /** The long-press timeout passed within the slop: the row lifts and the drag reorders. */
    Activate,

    /** A down another node already consumed (a tap that stops a fling), a release before the timeout, or a change
     * another node consumed: no hold for this gesture. */
    Ignore,
}

/**
 * The held-reorder decision (post-v2 smoke fixes AC5.1, AC5.2) for a gesture that went down [elapsedMs] ago and has
 * travelled [travel] from the down. A consumed down or change and a release before activation are [HeldReorderStep.Ignore];
 * travel of at least [slop] on either axis is [HeldReorderStep.YieldToScroll] (a move past the slop is handled as it
 * arrives, before the timer, so it wins over an elapsed timeout); otherwise [timeoutMs] elapsed is
 * [HeldReorderStep.Activate] and anything less is [HeldReorderStep.Wait].
 */
internal fun heldReorderStep(
    elapsedMs: Long,
    timeoutMs: Long,
    travel: Offset,
    slop: Float,
    downConsumed: Boolean,
    released: Boolean,
): HeldReorderStep = when {
    downConsumed || released -> HeldReorderStep.Ignore
    max(abs(travel.x), abs(travel.y)) >= slop -> HeldReorderStep.YieldToScroll
    elapsedMs >= timeoutMs -> HeldReorderStep.Activate
    else -> HeldReorderStep.Wait
}

/**
 * Whether a reorder row is lifted (held and activated, or being dragged), set on its handle. Read by tests only; it is
 * not exposed to accessibility services (the lift is announced instead).
 */
val ReorderLifted: SemanticsPropertyKey<Boolean> = SemanticsPropertyKey("ReorderLifted")

/** Sets [ReorderLifted]. */
var SemanticsPropertyReceiver.reorderLifted by ReorderLifted

/**
 * An editor subtask's held reorder handle (post-v2 smoke fixes AC5.1 to AC5.3; AC-TA30, AC-TA36):
 * - the down is read in the Final pass, so a down another node consumed (a tap that stops a fling) starts nothing;
 * - until the platform long-press timeout (`viewConfiguration.longPressTimeoutMillis`) nothing is consumed: crossing
 *   the touch slop first, a release, a consumed change or a second pointer ends this gesture's hold, and a drag is left
 *   to the editor's scrolling;
 * - on the timeout within the slop the hold activates: only now does the gesture take its [ShortcutGestureGuard] entry
 *   ([beginShortcut]); it gives haptic feedback, [onStart] gets the finger's y in the root, and from then on every
 *   change is consumed in the Main pass (so the editor does not scroll with it) and each move's root y goes to [onDrag];
 * - lifting calls [onDrop]. After activation, a second pointer, a cancelled pointer or leaving the composition calls
 *   [onCancel], and the rest of the gesture is inert until every pointer lifts.
 * While [enabled] is false nothing is detected.
 */
internal fun Modifier.heldReorderHandle(
    enabled: Boolean,
    onStart: (rootY: Float) -> Unit,
    onDrag: (rootY: Float) -> Unit,
    onDrop: () -> Unit,
    onCancel: () -> Unit,
): Modifier = composed {
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDrop by rememberUpdatedState(onDrop)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val placement = remember { Placement() }
    val guard = LocalShortcutGestureGuard.current
    val haptic = LocalHapticFeedback.current
    onPlaced { placement.coordinates = it }.pointerInput(enabled, guard) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            // The Final pass: every other node has seen the down, so a fling-stopping consumption shows here.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            val timeout = viewConfiguration.longPressTimeoutMillis
            val slop = viewConfiguration.touchSlop
            if (heldReorderStep(0, timeout, Offset.Zero, slop, down.isConsumed, released = false) == HeldReorderStep.Ignore) {
                return@awaitEachGesture
            }
            if (currentEvent.changes.any { it.id != down.id && it.pressed } || guard?.cancelled == true) {
                return@awaitEachGesture
            }
            var position = down.position
            // True: activate now; false: no hold for this gesture. Null: the timeout passed while waiting.
            val waited: Boolean? = withTimeoutOrNull(timeout) {
                var decided: Boolean? = null
                while (decided == null) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    decided = if (change == null || interrupted(event, down.id, guard)) {
                        false
                    } else {
                        val step = heldReorderStep(
                            elapsedMs = change.uptimeMillis - down.uptimeMillis,
                            timeoutMs = timeout,
                            travel = change.position - down.position,
                            slop = slop,
                            downConsumed = change.isConsumed,
                            released = !change.pressed,
                        )
                        when (step) {
                            HeldReorderStep.Wait -> {
                                position = change.position
                                null
                            }
                            HeldReorderStep.Activate -> {
                                position = change.position
                                true
                            }
                            HeldReorderStep.YieldToScroll, HeldReorderStep.Ignore -> false
                        }
                    }
                }
                decided
            }
            if (waited == false) return@awaitEachGesture
            val shortcut = beginShortcut(down.id, guard) { currentOnCancel() } ?: return@awaitEachGesture
            var dragging = true
            try {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                currentOnStart(placement.rootY(position))
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (interrupted(event, down.id, guard)) {
                        dragging = false
                        currentOnCancel()
                        absorbRest(event)
                        return@awaitEachGesture
                    }
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || (!change.pressed && change.isConsumed)) {
                        dragging = false
                        currentOnCancel()
                        return@awaitEachGesture
                    }
                    if (!change.pressed) {
                        change.consume()
                        dragging = false
                        currentOnDrop()
                        return@awaitEachGesture
                    }
                    // Read before consuming: a consumed change reports no position change (repair DF2).
                    val moved = change.positionChanged()
                    change.consume()
                    if (moved) currentOnDrag(placement.rootY(change.position))
                }
            } finally {
                if (dragging) currentOnCancel()
                shortcut.end()
            }
        }
    }
}

/**
 * The auto-scroll step (px per frame) for a dragged row whose finger is at [y] in a viewport from [top] to [bottom]
 * (all in the root): within [edge] of either end it scrolls that way, faster the closer to the end, up to [maxStep];
 * elsewhere 0 (post-v2 smoke fixes AC4.3, AC4.7; AC-TA34).
 */
internal fun edgeScrollStep(y: Float, top: Float, bottom: Float, edge: Float, maxStep: Float): Float = when {
    bottom <= top -> 0f
    y < top + edge -> -maxStep * ((top + edge - y) / edge).coerceIn(0f, 1f)
    y > bottom - edge -> maxStep * ((y - bottom + edge) / edge).coerceIn(0f, 1f)
    else -> 0f
}

/**
 * Runs a dragged row's edge auto-scroll for as long as the drag lasts (the caller's effect), without keeping Compose
 * busy (repair DF1, DF2): it watches [step] (read from snapshot state: the finger and the viewport) and runs a frame
 * loop only while the step is not 0. Each frame it calls [scrollBy] with the step; the loop ends once the finger leaves
 * the edge zone or the content cannot scroll further that way (until the step changes direction or the finger
 * re-enters). [ready] false skips a frame without scrolling (a layout that has not caught up yet). With no frame loop
 * running nothing awaits a frame, so a still finger leaves Compose idle.
 */
internal suspend fun runEdgeAutoScroll(step: () -> Float, ready: () -> Boolean = { true }, scrollBy: suspend (Float) -> Float) {
    snapshotFlow { step().sign }.collectLatest { direction ->
        if (direction == 0f) return@collectLatest
        while (true) {
            withFrameNanos { }
            val delta = step()
            if (delta == 0f) break
            if (!ready()) continue
            if (scrollBy(delta) == 0f) break
        }
    }
}

/**
 * One visible slot of a reorderable list as measured: list [index], [top] (px, in the list's measured offset space,
 * such as `LazyListItemInfo.offset`) and [size] (px).
 */
internal data class SlotBounds(val index: Int, val top: Int, val size: Int)

/**
 * Where a dragged row at [draggedIndex] belongs while its centre is at [draggedCenterY] (post-v2 smoke fixes AC4.1,
 * AC4.3): it passes a neighbour once its centre reaches that neighbour's midpoint, one neighbour after another, but
 * only across slots in [visible] (the measured, visible slots, contiguous by index). It never passes a slot that is
 * not measured, so a row is never moved past unseen rows; with no move it stays at [draggedIndex].
 */
internal fun previewTargetIndex(draggedIndex: Int, draggedCenterY: Float, visible: List<SlotBounds>): Int {
    val byIndex = visible.associateBy { it.index }
    var target = draggedIndex
    while (true) {
        val next = byIndex[target + 1] ?: break
        if (draggedCenterY >= next.top + next.size / 2f) target += 1 else break
    }
    if (target != draggedIndex) return target
    while (true) {
        val previous = byIndex[target - 1] ?: break
        if (draggedCenterY <= previous.top + previous.size / 2f) target -= 1 else break
    }
    return target
}

/**
 * The window-level half of the second-pointer rule (F001 G2). Each window that shows a shortcut surface creates one
 * ([rememberShortcutGestureGuard]), provides it as [LocalShortcutGestureGuard] and installs [shortcutGestureGuard] on
 * the nodes that cover it, so it sees, in [PointerEventPass.Initial], every pointer pressed within them, including
 * those outside the shortcut surface itself. The nodes are:
 * - the activity window: a full-size box around the app content (`App`);
 * - the week picker and the week chooser sheets: the drag handle ([GuardedDragHandle]) and the content column, which
 *   also takes the bottom inset padding ([sheetBottomInsets]). Not the sheet's `modifier`: Material3 offsets the sheet
 *   after that modifier (its anchored drag places the Surface's content lower), so a node there keeps the un-offset
 *   bounds at the top of the window, over the scrim, and misses the lower part of the visible sheet;
 * - the date calendar dialog: the dialog box (`DatePickerDialog`'s `modifier`), so the calendar and its buttons.
 *
 * In the picker windows (the two sheets and the date dialog), real input is covered as a whole by the window hook
 * ([InstallWindowGestureGuard], F002): any second finger, anywhere in the window, cancels the window's whole gesture
 * before Compose sees it, calling [cancelFromWindow] to clear the cue. The Compose nodes there remain for Compose test
 * injection, which bypasses the window, and as a fallback where the window cannot be found. The activity window has no
 * hook; its full-size box covers it.
 *
 * It is inactive unless a shortcut gesture is in progress (a [periodSwipe] or [subtaskSwipe] from its down until it is
 * released or gives up, see [begin] and [end]). While one is, a pointer other than the gesture's own going down cancels
 * it: the gesture's cancel callback runs at once (it clears the cue or offset, whichever node saw the pointer first),
 * and from then until every pointer has lifted, each change the guard sees is consumed in its Initial pass, so the
 * shortcut does nothing and no control under either finger taps. Ancestors of a guarded node see that pass first, so
 * with Compose test injection a long-held second finger on a sheet's drag handle can still show Material3's "Drag
 * handle" tooltip (cosmetic); with real input a picker's second finger never reaches Compose.
 *
 * The resulting rule: in a picker window, any second finger cancels the window's whole gesture, swipe or not; in the
 * main window (F001), only a shortcut in progress is cancelled, and other two-finger use there is unaffected.
 */
internal class ShortcutGestureGuard {
    /** One [shortcutGestureGuard] node's pressed pointers (identity, not content, tells nodes apart). */
    private class Installation {
        val pressed = mutableSetOf<PointerId>()
    }

    /**
     * A shortcut gesture in progress: its [pointer] and what to do when it is cancelled. [begin] hands it out and [end]
     * takes it back, so two detectors following the same pointer each end only their own entry.
     */
    class Owner internal constructor(val pointer: PointerId, internal val onCancel: () -> Unit)

    private val installations = mutableListOf<Installation>()

    /** The shortcut gestures in progress (one entry per detector). */
    private val owners = mutableListOf<Owner>()

    /** Whether a second pointer cancelled the shortcut; reset once no pointer is pressed. */
    var cancelled: Boolean = false
        private set

    private fun othersPressed(own: Collection<PointerId>): Boolean =
        installations.any { node -> node.pressed.any { it !in own } }

    private fun anyPressed(): Boolean = installations.any { it.pressed.isNotEmpty() }

    /**
     * The window hook's cancel ([InstallWindowGestureGuard]): runs the cancel callback of every shortcut gesture in
     * progress now, so its cue or offset clears at once (nothing when none is). The hook then cancels the window's
     * touch stream, which ends the gestures.
     */
    fun cancelFromWindow() {
        owners.toList().forEach { it.onCancel() }
    }

    /**
     * Starts a shortcut gesture of [pointer], whose [onCancel] runs once if a second pointer cancels it, and returns
     * its [Owner] for [end]; null (and nothing starts) when cancelled or another pointer is down.
     */
    fun begin(pointer: PointerId, onCancel: () -> Unit): Owner? {
        if (cancelled || othersPressed(listOf(pointer))) return null
        return Owner(pointer, onCancel).also { owners += it }
    }

    /**
     * Ends the shortcut gesture [owner] (released, given up or cancelled): removes exactly that entry, never another
     * detector's entry for the same pointer. Ending it again does nothing.
     */
    fun end(owner: Owner) {
        owners.removeAll { it === owner }
    }

    /** Records a node's Initial-pass event and consumes it while cancelled. */
    private fun observe(node: Installation, event: PointerEvent) {
        event.changes.forEach { if (it.pressed) node.pressed += it.id else node.pressed -= it.id }
        if (!cancelled && owners.isNotEmpty() && othersPressed(owners.map { it.pointer })) {
            cancelled = true
            owners.toList().forEach { it.onCancel() }
        }
        if (cancelled) event.changes.forEach { it.consume() }
        if (!anyPressed()) cancelled = false
    }

    /** The pointer input body of [shortcutGestureGuard]. */
    suspend fun PointerInputScope.watch() {
        val node = Installation()
        installations += node
        try {
            awaitPointerEventScope {
                while (true) observe(node, awaitPointerEvent(PointerEventPass.Initial))
            }
        } finally {
            installations.remove(node)
            if (!anyPressed()) cancelled = false
        }
    }
}

/** The current window's [ShortcutGestureGuard]; null where none is installed (detectors then cancel locally only). */
internal val LocalShortcutGestureGuard = staticCompositionLocalOf<ShortcutGestureGuard?> { null }

/** A new guard for one window (CompositionLocals reach dialogs and sheets, so each window remembers its own). */
@Composable
internal fun rememberShortcutGestureGuard(): ShortcutGestureGuard = remember { ShortcutGestureGuard() }

/** Installs [guard] on this node, one of those that cover its window; see [ShortcutGestureGuard]. */
internal fun Modifier.shortcutGestureGuard(guard: ShortcutGestureGuard): Modifier =
    pointerInput(guard) { with(guard) { watch() } }

/**
 * A modal sheet's default drag handle with [guard] installed on it (pass as `ModalBottomSheet(dragHandle = …)`).
 * Material3 puts the handle's click and accessibility actions on a wrapper of this slot that is the slot's size, so a
 * second pointer on the handle is seen and its tap cancelled. Real input there is also covered by the window hook
 * ([InstallWindowGestureGuard]); this node remains for Compose test injection and as a fallback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GuardedDragHandle(guard: ShortcutGestureGuard) {
    Box(Modifier.shortcutGestureGuard(guard)) { BottomSheetDefaults.DragHandle() }
}

/** The part of Material3's modal sheet insets the sheet still applies itself (`contentWindowInsets`): the top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun sheetTopInsets(): WindowInsets = BottomSheetDefaults.modalWindowInsets.only(WindowInsetsSides.Top)

/**
 * The part a guarded sheet content column applies instead, so the bottom inset strip is inside its Compose guard too
 * (for Compose test injection and as a fallback; real input is covered by [InstallWindowGestureGuard]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun sheetBottomInsets(): WindowInsets = BottomSheetDefaults.modalWindowInsets.only(WindowInsetsSides.Bottom)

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

    /** [local]'s y in the root; [local]'s own y while not attached. */
    fun rootY(local: Offset): Float = coordinates?.takeIf { it.isAttached }?.localToRoot(local)?.y ?: local.y
}

/** How the wait for a drag to cross the touch slop ended. */
private sealed interface SlopResult {
    /** The drag crossed the slop along [axis]; [change] is the crossing move, unconsumed. */
    class Crossed(val change: PointerInputChange, val axis: DragAxis) : SlopResult

    /** A second pointer cancelled the gesture in [event] (see [interrupted]). */
    class Interrupted(val event: PointerEvent) : SlopResult

    /** The pointer lifted or was cancelled first, or a child consumed a move first (it owns the drag). */
    data object Ended : SlopResult
}

/** How a claimed drag ended. */
private sealed interface DragEnd {
    /** Lifted at [position]. */
    class Released(val position: Offset) : DragEnd

    /** A second pointer cancelled the gesture in [event] (see [interrupted]). */
    class Interrupted(val event: PointerEvent) : DragEnd

    /** Cancelled (a consumed up: the system or another handler took the pointer) or the pointer disappeared. */
    data object Cancelled : DragEnd
}

/**
 * Whether a second pointer cancels the shortcut gesture of [pointer] in [event]: the window's [guard] saw one, or this
 * detector's own event has another pressed pointer (the fallback where no guard reaches).
 */
private fun interrupted(event: PointerEvent, pointer: PointerId, guard: ShortcutGestureGuard?): Boolean =
    guard?.cancelled == true || event.changes.any { it.id != pointer && it.pressed }

/**
 * Starts a shortcut gesture of [pointer] (just down) unless another pointer is already pressed, in this detector's
 * event or (through [guard]) in the window; null when it must not start. [onCancel] clears the gesture's cue or
 * offset as soon as the guard sees a second pointer.
 */
private fun AwaitPointerEventScope.beginShortcut(
    pointer: PointerId,
    guard: ShortcutGestureGuard?,
    onCancel: () -> Unit,
): ShortcutStart? {
    if (currentEvent.changes.any { it.id != pointer && it.pressed }) return null
    if (guard == null) return ShortcutStart(null, null)
    val owner = guard.begin(pointer, onCancel) ?: return null
    return ShortcutStart(guard, owner)
}

/** A shortcut gesture [beginShortcut] started: [end] gives back exactly its own guard entry (nothing without a guard). */
private class ShortcutStart(private val guard: ShortcutGestureGuard?, private val owner: ShortcutGestureGuard.Owner?) {
    fun end() {
        if (guard != null && owner != null) guard.end(owner)
    }
}

/**
 * Waits in the Main pass until the drag of [pointer] (down at [start]) crosses [slop]. With [watchOthers], a second
 * pointer ([interrupted]) ends the wait first.
 */
private suspend fun AwaitPointerEventScope.awaitSlop(
    pointer: PointerId,
    start: Offset,
    slop: Float,
    guard: ShortcutGestureGuard?,
    watchOthers: Boolean,
): SlopResult {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        if (watchOthers && interrupted(event, pointer, guard)) return SlopResult.Interrupted(event)
        val change = event.changes.firstOrNull { it.id == pointer } ?: return SlopResult.Ended
        if (!change.pressed || change.isConsumed) return SlopResult.Ended
        val travel = change.position - start
        val axis = classifyDrag(travel.x, travel.y, slop)
        if (axis != DragAxis.Undecided) return SlopResult.Crossed(change, axis)
    }
}

/**
 * Follows a claimed drag of [pointer], consuming every change of it and reporting each move's position through
 * [onMove]. With [watchOthers], a second pointer ([interrupted]) ends it as [DragEnd.Interrupted].
 */
private suspend fun AwaitPointerEventScope.followClaimedDrag(
    pointer: PointerId,
    guard: ShortcutGestureGuard?,
    watchOthers: Boolean,
    onMove: (Offset) -> Unit,
): DragEnd {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        if (watchOthers && interrupted(event, pointer, guard)) return DragEnd.Interrupted(event)
        val change = event.changes.firstOrNull { it.id == pointer } ?: return DragEnd.Cancelled
        if (!change.pressed) {
            val cancelled = change.isConsumed
            change.consume()
            return if (cancelled) DragEnd.Cancelled else DragEnd.Released(change.position)
        }
        change.consume()
        onMove(change.position)
    }
}

/**
 * The inert rest of a cancelled shortcut gesture: consumes every change in [event] and in each later event of this
 * detector until none of its pointers is pressed.
 */
private suspend fun AwaitPointerEventScope.absorbRest(event: PointerEvent) {
    var current = event
    while (true) {
        current.changes.forEach { it.consume() }
        if (current.changes.none { it.pressed }) return
        current = awaitPointerEvent(PointerEventPass.Main)
    }
}

/**
 * An edge-zone drag of [pointer] (F001 G1): inert. Once it crosses [slop] horizontally, or in any direction with
 * [anyDirection], it consumes every change of the pointer until release, so the control under it does not tap. A
 * stationary tap, a drag a child owns and (without [anyDirection]) a vertical drag are left alone.
 */
private suspend fun AwaitPointerEventScope.absorbEdgeDrag(
    pointer: PointerId,
    start: Offset,
    slop: Float,
    anyDirection: Boolean,
) {
    val wait = awaitSlop(pointer, start, slop, guard = null, watchOthers = false)
    if (wait is SlopResult.Crossed && (wait.axis == DragAxis.Horizontal || anyDirection)) {
        wait.change.consume()
        followClaimedDrag(pointer, guard = null, watchOthers = false, onMove = {})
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
