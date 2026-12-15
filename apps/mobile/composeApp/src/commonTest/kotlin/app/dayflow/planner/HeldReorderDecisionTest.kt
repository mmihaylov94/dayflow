package app.dayflow.planner

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The held subtask reorder decision (post-v2 smoke fixes AC5.1, AC5.2): a hold activates only after the long-press
 * timeout within the touch slop; crossing the slop first leaves the gesture to scrolling; a consumed down (a tap that
 * stops a fling), a consumed change or a release before the timeout never starts it. The pointer passes themselves
 * (nothing consumed while waiting, the guard entry taken only on activation, Main-pass consumption after it) are in
 * [heldReorderHandle] and proved on a device by `SubtaskReorderAcceptanceTest`.
 */
class HeldReorderDecisionTest {

    private val timeout = 400L
    private val slop = 18f

    private fun step(
        elapsed: Long,
        travel: Offset = Offset.Zero,
        downConsumed: Boolean = false,
        released: Boolean = false,
    ) = heldReorderStep(elapsed, timeout, travel, slop, downConsumed, released)

    @Test
    fun aStillPressBeforeTheTimeoutWaits() {
        assertEquals(HeldReorderStep.Wait, step(0))
        assertEquals(HeldReorderStep.Wait, step(200, Offset(5f, -5f)))
        assertEquals(HeldReorderStep.Wait, step(timeout - 1, Offset(17.9f, 17.9f)))
    }

    @Test
    fun theTimeoutWithinTheSlopActivates() {
        assertEquals(HeldReorderStep.Activate, step(timeout))
        assertEquals(HeldReorderStep.Activate, step(timeout, Offset(-17f, 17f)))
        assertEquals(HeldReorderStep.Activate, step(timeout + 500, Offset(3f, 0f)))
    }

    @Test
    fun crossingTheSlopBeforeTheTimeoutYieldsToScrolling() {
        assertEquals(HeldReorderStep.YieldToScroll, step(50, Offset(0f, slop)), "a quick swipe down")
        assertEquals(HeldReorderStep.YieldToScroll, step(50, Offset(0f, -slop)), "a quick swipe up")
        assertEquals(HeldReorderStep.YieldToScroll, step(timeout - 1, Offset(slop, 0f)), "sideways counts too")
        assertEquals(HeldReorderStep.YieldToScroll, step(1, Offset(-40f, 90f)))
    }

    @Test
    fun aMovePastTheSlopWinsOverAnElapsedTimeout() {
        // A move past the slop is handled as it arrives, before the timer; it never activates.
        assertEquals(HeldReorderStep.YieldToScroll, step(timeout, Offset(0f, slop)))
        assertEquals(HeldReorderStep.YieldToScroll, step(timeout + 100, Offset(0f, -60f)))
    }

    @Test
    fun aConsumedDownNeverStartsTheHold() {
        assertEquals(HeldReorderStep.Ignore, step(0, downConsumed = true), "a tap that stops a fling")
        assertEquals(HeldReorderStep.Ignore, step(timeout, downConsumed = true))
        assertEquals(HeldReorderStep.Ignore, step(50, Offset(0f, 40f), downConsumed = true))
    }

    @Test
    fun aReleaseBeforeActivationIsIgnored() {
        assertEquals(HeldReorderStep.Ignore, step(100, released = true), "a tap on the handle reorders nothing")
        assertEquals(HeldReorderStep.Ignore, step(timeout, released = true))
        assertEquals(HeldReorderStep.Ignore, step(100, Offset(0f, 40f), released = true))
    }

    @Test
    fun theSlopAndTimeoutAreTheCallersValues() {
        assertEquals(HeldReorderStep.Wait, heldReorderStep(499, 500, Offset(0f, 7.9f), 8f, false, false))
        assertEquals(HeldReorderStep.Activate, heldReorderStep(500, 500, Offset(0f, 7.9f), 8f, false, false))
        assertEquals(HeldReorderStep.YieldToScroll, heldReorderStep(10, 500, Offset(0f, 8f), 8f, false, false))
    }

    @Test
    fun theLiftIsAnnouncedWithTheTitleOrTheRowNumber() {
        assertEquals("Milk lifted. Drag up or down to move it.", PlannerText.subtaskLifted("Milk", 2))
        assertEquals("Milk lifted. Drag up or down to move it.", PlannerText.subtaskLifted("  Milk ", 2))
        assertEquals("Subtask 3 lifted. Drag up or down to move it.", PlannerText.subtaskLifted(" ", 3))
    }
}
