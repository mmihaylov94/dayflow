package app.dayflow.acceptance

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry

private const val STEPS_PER_LEG = 8

/**
 * Plays one finger through [path] on the node: down at its first point, a run of moves along each leg, then up (or
 * `cancel()` when [cancel] is set, as when the system takes the gesture away). [path] is in the node's own pixel
 * coordinates; build it with [TouchInjectionScope.dpOffset]. Waits for idle afterwards.
 */
fun SemanticsNodeInteraction.gesture(
    rule: ComposeTestRule,
    cancel: Boolean = false,
    path: TouchInjectionScope.() -> List<Offset>,
) {
    performTouchInput {
        val points = path()
        down(points.first())
        points.zipWithNext().forEach { (from, to) ->
            for (step in 1..STEPS_PER_LEG) moveTo(from + (to - from) * (step / STEPS_PER_LEG.toFloat()))
        }
        if (cancel) this.cancel() else up()
    }
    rule.waitForIdle()
}

/**
 * Starts a gesture and leaves the finger down after moving through [path], so the test can look at what is shown mid
 * drag; finish it with [releaseGesture].
 */
fun SemanticsNodeInteraction.holdGesture(rule: ComposeTestRule, path: TouchInjectionScope.() -> List<Offset>) {
    performTouchInput {
        val points = path()
        down(points.first())
        points.zipWithNext().forEach { (from, to) ->
            for (step in 1..STEPS_PER_LEG) moveTo(from + (to - from) * (step / STEPS_PER_LEG.toFloat()))
        }
    }
    rule.waitForIdle()
}

/** Cancels the finger left down by [holdGesture], as when the system takes the gesture away. */
fun SemanticsNodeInteraction.cancelHeldGesture(rule: ComposeTestRule) {
    performTouchInput { this.cancel() }
    rule.waitForIdle()
}

/** Lifts the finger left down by [holdGesture]. */
fun SemanticsNodeInteraction.releaseGesture(rule: ComposeTestRule) {
    performTouchInput { up() }
    rule.waitForIdle()
}

/** [from] moved by [dxDp] and [dyDp] density-independent pixels. */
fun TouchInjectionScope.dpOffset(from: Offset, dxDp: Float, dyDp: Float = 0f): Offset =
    from + Offset(dxDp.dp.toPx(), dyDp.dp.toPx())

/** A point [fromEdgeDp] inside the node's left edge, at its vertical centre. */
fun TouchInjectionScope.leftPoint(fromEdgeDp: Float): Offset = Offset(fromEdgeDp.dp.toPx(), centerY)

/** A point at [fraction] of the node's width, at its vertical centre. */
fun TouchInjectionScope.atWidth(fraction: Float): Offset = Offset(width * fraction, centerY)

/** Moves the finger [pointerId] in a run of steps from [from] to [to] (node pixels); the other fingers stay put. */
fun TouchInjectionScope.dragPointer(pointerId: Int, from: Offset, to: Offset, steps: Int = STEPS_PER_LEG) {
    for (step in 1..steps) moveTo(pointerId, from + (to - from) * (step / steps.toFloat()))
}

/** [windowPoint] (window pixels) in the node's own coordinates, for injecting at a place found by window bounds. */
fun SemanticsNodeInteraction.localOf(windowPoint: Offset): Offset = windowPoint - windowBounds().topLeft

/**
 * The node's bounds in screen pixels: its window position plus where its own window sits on the screen (a dialog's
 * window is not necessarily at the screen origin). The input of [WindowTouch] is in these coordinates.
 */
fun SemanticsNodeInteraction.screenBounds(): Rect {
    val node = fetchSemanticsNode("screenBounds")
    val view = checkNotNull(node.root as? View) { "the node's root is not an Android view" }
    val onScreen = IntArray(2)
    val inWindow = IntArray(2)
    view.getLocationOnScreen(onScreen)
    view.getLocationInWindow(inWindow)
    val originX = (onScreen[0] - inWindow[0]).toFloat()
    val originY = (onScreen[1] - inWindow[1]).toFloat()
    val position = node.positionInWindow
    return Rect(
        position.x + originX,
        position.y + originY,
        position.x + node.size.width + originX,
        position.y + node.size.height + originY,
    )
}

/**
 * Real multi-finger touch at screen coordinates, through the window manager's input path (`UiAutomation`), so it
 * reaches whichever window is under the finger: a sheet's backdrop, a dialog's scrim or the strip beside a drag
 * handle, none of which Compose node injection can address. Each finger has an id; the events are `ACTION_DOWN`,
 * `ACTION_POINTER_DOWN`, `ACTION_MOVE`, `ACTION_POINTER_UP` and `ACTION_UP` with the touchscreen source, the pointers
 * in the order they went down (the index in the action is the index in that list, as the platform expects).
 */
class WindowTouch {
    private class Finger(val id: Int, var x: Float, var y: Float)

    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val fingers = mutableListOf<Finger>()
    private var downTime = 0L

    /** Whether any finger is down. */
    val isDown: Boolean get() = fingers.isNotEmpty()

    /** Puts finger [id] down at [at]: `ACTION_DOWN` for the first finger, `ACTION_POINTER_DOWN` for the others. */
    fun down(id: Int, at: Offset) {
        require(fingers.none { it.id == id }) { "finger $id is already down" }
        fingers += Finger(id, at.x, at.y)
        val action = if (fingers.size == 1) {
            downTime = SystemClock.uptimeMillis()
            MotionEvent.ACTION_DOWN
        } else {
            MotionEvent.ACTION_POINTER_DOWN or ((fingers.size - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        }
        inject(action)
    }

    /** Moves finger [id] from where it is to [to] in [steps] `ACTION_MOVE` events, [STEP_MILLIS] apart. */
    fun move(id: Int, to: Offset, steps: Int = MOVE_STEPS) {
        val finger = fingers.single { it.id == id }
        val from = Offset(finger.x, finger.y)
        for (step in 1..steps) {
            val point = from + (to - from) * (step / steps.toFloat())
            finger.x = point.x
            finger.y = point.y
            Thread.sleep(STEP_MILLIS)
            inject(MotionEvent.ACTION_MOVE)
        }
    }

    /** Lifts finger [id]: `ACTION_UP` for the last finger, `ACTION_POINTER_UP` otherwise. */
    fun up(id: Int) {
        val index = fingers.indexOfFirst { it.id == id }
        require(index >= 0) { "finger $id is not down" }
        val action = if (fingers.size == 1) {
            MotionEvent.ACTION_UP
        } else {
            MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        }
        inject(action)
        fingers.removeAt(index)
    }

    /** Lifts every finger still down, last one first, so a failed test does not leave a finger on the screen. */
    fun releaseAll() {
        while (fingers.isNotEmpty()) up(fingers.last().id)
    }

    private fun inject(action: Int) {
        val properties = Array(fingers.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = fingers[index].id
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(fingers.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = fingers[index].x
                y = fingers[index].y
                pressure = 1f
                size = 1f
            }
        }
        val event = MotionEvent.obtain(
            downTime,
            SystemClock.uptimeMillis(),
            action,
            fingers.size,
            properties,
            coordinates,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        try {
            check(automation.injectInputEvent(event, true)) { "the input event was not injected: $event" }
        } finally {
            event.recycle()
        }
    }

    private companion object {
        const val MOVE_STEPS = 8
        const val STEP_MILLIS = 12L
    }
}
