package app.dayflow.acceptance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.planner.describeWeekHeader
import app.dayflow.planner.describeWeekRange
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The compact header's range on a device (AC-18, F-11): on the current week it is a heading named "{range}, current
 * week" with no click action; on any other week it is a button named "{range}, Next week, Return to current week" (or without the relative label two weeks away) that returns.
 */
@RunWith(AndroidJUnit4::class)
class HeaderSemanticsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()
    private val currentName = describeWeekHeader(current, current)
    private val nextName = describeWeekHeader(current.next(), current)

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val hasNoRole = SemanticsMatcher.keyNotDefined(SemanticsProperties.Role)
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val returnLabel = SemanticsMatcher("click label is ${PlannerText.RETURN_TO_CURRENT_WEEK}") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == PlannerText.RETURN_TO_CURRENT_WEEK
    }

    @Test
    fun currentWeekRangeIsAHeadingWithNoClickAction() {
        val fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()

        assertEquals("${describeWeekRange(current)}, Current week", currentName)
        val range = rule.onNodeWithContentDescription(currentName)
        range.assertIsDisplayed()
        range.assertContentDescriptionEquals(currentName)
        range.assertHasNoClickAction()
        range.assert(isHeading)
        range.assert(hasNoRole)
        range.assertHeightIsAtLeast(48.dp)
        captureScreen("header-current-week")
    }

    @Test
    fun tappingTheCurrentWeekRangeChangesNothing() {
        val fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()
        val observed = rule.onFake(fake) { observedWeeks.toList() }
        val prepared = rule.onFake(fake) { preparedRequests.size }

        rule.onNodeWithContentDescription(currentName).performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(currentName).assertIsDisplayed()
        assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() }, "no week was selected")
        assertEquals(prepared, rule.onFake(fake) { preparedRequests.size }, "nothing was prepared again")
    }

    @Test
    fun otherWeekRangeIsAReturnButtonThatGoesBackToTheCurrentWeek() {
        val fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()

        rule.onNodeWithContentDescription(PlannerText.NEXT_WEEK_LABEL).performClick()
        rule.waitForIdle()

        assertEquals("${describeWeekRange(current.next())}, Next week, Return to current week", nextName)
        val away = rule.onNodeWithContentDescription(nextName)
        away.assertIsDisplayed()
        away.assertContentDescriptionEquals(nextName)
        away.assertHasClickAction()
        away.assert(isButton)
        away.assert(isHeading)
        away.assert(returnLabel)
        away.assertHeightIsAtLeast(48.dp)
        captureScreen("header-next-week")

        away.performClick()
        rule.waitForIdle()

        val back = rule.onNodeWithContentDescription(currentName)
        back.assertIsDisplayed()
        back.assertHasNoClickAction()
        assertEquals(current, rule.onFake(fake) { observedWeeks.last() })
    }
}
