package app.dayflow.acceptance

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp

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
