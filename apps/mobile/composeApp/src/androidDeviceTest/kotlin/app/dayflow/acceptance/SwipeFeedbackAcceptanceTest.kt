package app.dayflow.acceptance

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.SwipeActionRow
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SwipeActionRow's feedback and decisions on a device (V2.1 swipe feedback, AC4.1 to AC4.3), hosted directly with a
 * fake [LocalHapticFeedback] that counts what the row asks for: below and above the 40% threshold both ways, crossing
 * and returning, jitter at the threshold, re-arming below 35%, a cancelled gesture, no duplicate callbacks, the row back
 * at rest after every gesture, and vertical scrolling over the rows. The consumers' business actions (completion,
 * deletion and Undo) are covered by their own acceptance tests (TaskActions, CompletionDialog, Retry, SearchFilter).
 */
@RunWith(AndroidJUnit4::class)
class SwipeFeedbackAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private class CountingHaptics : HapticFeedback {
        val types = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            types += hapticFeedbackType
        }
    }

    private val haptics = CountingHaptics()
    private var lefts = 0
    private var rights = 0
    private var enabled by mutableStateOf(true)

    private fun show() {
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    SwipeActionRow(
                        enabled = enabled,
                        onSwipeLeft = { lefts++ },
                        onSwipeRight = { rights++ },
                        swipeRightIcon = PlannerIcons.Check,
                        modifier = Modifier.fillMaxWidth().testTag(ROW),
                    ) {
                        Box(Modifier.fillMaxWidth().height(64.dp).testTag(CONTENT)) { Text("Row") }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /**
     * One horizontal gesture: down at the start edge for [toRight] (the end edge otherwise), past the touch slop, then
     * through each share of the width in [shares] (the row's offset follows the finger after the slop), then up.
     * [beforeUp] runs while the finger is still down.
     */
    private fun gesture(toRight: Boolean, vararg shares: Float, beforeUp: () -> Unit = {}) {
        rule.onNodeWithTag(ROW).performTouchInput {
            val startX = if (toRight) width * 0.05f else width * 0.95f
            val sign = if (toRight) 1f else -1f
            val slop = viewConfiguration.touchSlop
            down(Offset(startX, centerY))
            moveTo(Offset(startX + sign * (slop + 1f), centerY))
            for (share in shares) {
                val target = startX + sign * (slop + 1f + share * width)
                repeat(4) { step ->
                    val current = (currentPosition() ?: Offset(startX, centerY)).x
                    moveTo(Offset(current + (target - current) / (4 - step), centerY))
                }
            }
        }
        beforeUp()
        rule.onNodeWithTag(ROW).performTouchInput { up() }
        rule.waitForIdle()
    }

    private fun activations() = haptics.types.count { it == HapticFeedbackType.GestureThresholdActivate }

    private fun assertAtRest() {
        val row = rule.onNodeWithTag(ROW).fetchSemanticsNode().boundsInRoot
        val content = rule.onNodeWithTag(CONTENT).fetchSemanticsNode().boundsInRoot
        assertEquals(row.left, content.left, "the row is back at rest")
    }

    @Test
    fun aReleaseBelowTheThresholdDoesNothingAndSpringsBack() {
        show()
        gesture(toRight = true, 0.25f)
        gesture(toRight = false, 0.25f)

        assertEquals(0, rights + lefts)
        assertEquals(0, activations(), "no haptic below the threshold")
        assertAtRest()
    }

    @Test
    fun aReleasePastTheThresholdActsOnceEachWayWithOneHaptic() {
        show()
        gesture(toRight = true, 0.6f)
        assertEquals(1, rights)
        assertEquals(0, lefts)
        assertEquals(1, activations())
        assertAtRest()

        gesture(toRight = false, 0.6f)
        assertEquals(1, rights, "no duplicate right action")
        assertEquals(1, lefts)
        assertEquals(2, activations())
        assertAtRest()
    }

    @Test
    fun crossingTheThresholdAndReturningBelowItDoesNothingButTheOneHaptic() {
        show()
        gesture(toRight = true, 0.55f, 0.2f)

        assertEquals(0, rights + lefts, "the release position decides")
        assertEquals(1, activations())
        assertAtRest()
    }

    @Test
    fun jitterAroundTheThresholdGivesOneHapticAndOneAction() {
        show()
        gesture(toRight = true, 0.43f, 0.38f, 0.43f, 0.37f, 0.45f)

        assertEquals(1, activations(), "no repeated haptic between 35% and 40%")
        assertEquals(1, rights)
    }

    @Test
    fun goingBelowThirtyFivePercentReArms() {
        show()
        gesture(toRight = false, 0.5f, 0.2f, 0.5f)

        assertEquals(2, activations())
        assertEquals(1, lefts, "still one action per gesture")
    }

    @Test
    fun aCancelledGestureNeverActsAndLeavesTheRowAtRest() {
        show()
        gesture(toRight = true, 0.6f) {
            // The row is disabled mid-gesture (as an action elsewhere can do): the gesture is cancelled.
            rule.runOnIdle { enabled = false }
            rule.waitForIdle()
        }

        assertEquals(0, rights + lefts)
        assertAtRest()
        rule.runOnIdle { enabled = true }
        rule.waitForIdle()
        gesture(toRight = true, 0.6f)
        assertEquals(1, rights, "the row is usable again")
    }

    @Test
    fun aVerticalSwipeOverTheRowsScrollsTheListAndActsOnNothing() {
        lateinit var firstVisible: () -> Int
        rule.setContent {
            val list = rememberLazyListState()
            firstVisible = { list.firstVisibleItemIndex }
            MaterialTheme {
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize().testTag(LIST)) {
                        items((1..40).toList()) { n ->
                            SwipeActionRow(
                                enabled = true,
                                onSwipeLeft = { lefts++ },
                                onSwipeRight = { rights++ },
                                swipeRightIcon = PlannerIcons.Check,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(Modifier.fillMaxWidth().height(64.dp)) { Text("Row $n") }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(LIST).performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.2f) }
        rule.waitForIdle()

        assertTrue(firstVisible() > 0, "the list scrolled")
        assertEquals(0, rights + lefts)
        assertEquals(0, activations())
    }

    private companion object {
        const val ROW = "swipeRow"
        const val CONTENT = "swipeContent"
        const val LIST = "swipeList"
    }
}
