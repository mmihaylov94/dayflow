package app.dayflow.planner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SwipeActionRow's pure rules (V2.1 swipe feedback, AC4.1, AC4.2): the release decision is by position only at 40% of
 * the width either way; the activated look equals that rule exactly; and the haptic latch turns on at 40% and re-arms
 * only below 35%, so one gesture that hovers around the threshold fires the haptic and the pulse once.
 */
class SwipeActivationTest {

    private val width = 1000f

    @Test
    fun theReleaseActsOnlyPastFortyPercentEitherWay() {
        assertNull(swipeReleaseAction(0f, width))
        assertNull(swipeReleaseAction(399f, width))
        assertNull(swipeReleaseAction(-399f, width))
        assertEquals(SwipeAction.RIGHT, swipeReleaseAction(400f, width))
        assertEquals(SwipeAction.RIGHT, swipeReleaseAction(1000f, width))
        assertEquals(SwipeAction.LEFT, swipeReleaseAction(-400f, width))
        assertEquals(SwipeAction.LEFT, swipeReleaseAction(-1000f, width))
    }

    @Test
    fun anUnmeasuredRowNeverActs() {
        assertNull(swipeReleaseAction(500f, 0f))
        assertFalse(isPastSwipeThreshold(500f, 0f))
        assertFalse(nextSwipeActivation(500f, 0f, armed = true))
    }

    @Test
    fun theActivatedLookIsExactlyTheReleaseRule() {
        for (offset in listOf(-1000f, -400f, -399f, -360f, 0f, 349f, 360f, 399f, 400f, 1000f)) {
            assertEquals(swipeReleaseAction(offset, width) != null, isPastSwipeThreshold(offset, width), "offset $offset")
        }
    }

    /**
     * Runs the latch over [offsets] as one gesture, as SwipeActionRow does (the side-change reset, then the latch), and
     * counts its off-to-on entries (haptic plus pulse).
     */
    private fun activations(offsets: List<Float>): Int {
        var armed = false
        var previous = 0f
        var count = 0
        for (offset in offsets) {
            val carried = swipeLatchCarried(previous, offset, armed)
            val next = nextSwipeActivation(offset, width, carried)
            if (next && !carried) count++
            armed = next
            previous = offset
        }
        return count
    }

    @Test
    fun crossingTheThresholdFiresOnce() {
        assertEquals(1, activations(listOf(100f, 300f, 410f, 600f, 800f)))
        assertEquals(1, activations(listOf(-100f, -300f, -410f, -600f)))
    }

    @Test
    fun jitterAroundTheThresholdDoesNotRepeat() {
        assertEquals(1, activations(listOf(380f, 401f, 395f, 405f, 360f, 402f, 351f, 420f)))
    }

    @Test
    fun goingBackBelowThirtyFivePercentReArms() {
        assertEquals(2, activations(listOf(410f, 349f, 410f)))
        assertEquals(2, activations(listOf(-410f, -100f, -420f)))
    }

    @Test
    fun aSubThresholdDragNeverFires() {
        assertEquals(0, activations(listOf(100f, 200f, 399f, 300f, 0f)))
    }

    @Test
    fun crossingToTheOtherSidePassesZeroSoItReArms() {
        assertEquals(2, activations(listOf(-450f, -200f, 0f, 200f, 450f)))
    }

    @Test
    fun oneEventJumpingFromPastOneThresholdToPastTheOtherFiresAgain() {
        assertEquals(2, activations(listOf(450f, -450f)))
        assertEquals(2, activations(listOf(-600f, 420f)))
    }

    @Test
    fun theLatchCarriesOnlyOnTheSameSide() {
        assertTrue(swipeLatchCarried(450f, 380f, armed = true))
        assertFalse(swipeLatchCarried(450f, -450f, armed = true), "a side change ends it")
        assertFalse(swipeLatchCarried(-450f, 450f, armed = true))
        assertTrue(swipeLatchCarried(0f, 450f, armed = true), "rest belongs to neither side")
        assertFalse(swipeLatchCarried(450f, 460f, armed = false), "nothing to carry")
    }

    @Test
    fun betweenTheReArmAndTheThresholdTheLatchKeepsItsState() {
        assertTrue(nextSwipeActivation(370f, width, armed = true))
        assertFalse(nextSwipeActivation(370f, width, armed = false))
        assertFalse(nextSwipeActivation(349f, width, armed = true))
        assertTrue(nextSwipeActivation(-400f, width, armed = false))
    }
}
