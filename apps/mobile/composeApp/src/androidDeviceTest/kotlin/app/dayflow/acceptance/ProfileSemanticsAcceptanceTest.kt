package app.dayflow.acceptance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Profile page's semantics on a device (AC-TF11, amended by V2 section 3 and V3.1): Lists, Completion history, Review
 * unfinished tasks, Goals and Categories are enabled buttons with a click action (Categories opens the Categories screen, AC-CS1);
 * every row is at least 48 dp high; and at 360 dp wide with 200% font scale (the activity's display is forced, see
 * [ForcedDisplay]) every row is reachable and whole. This app shell has no account; [SyncProfileAcceptanceTest] has one.
 */
@RunWith(AndroidJUnit4::class)
class ProfileSemanticsAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val enabledRows =
        listOf(PlannerText.MENU_LISTS, PlannerText.MENU_HISTORY, PlannerText.MENU_REVIEW, PlannerText.MENU_GOALS, PlannerText.MENU_CATEGORIES)

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun openProfile() {
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_LISTS).assertExists()
    }

    @Test
    fun theEnabledRowsAreButtonsWithAClickAction() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        enabledRows.forEach { label ->
            val node = rule.onNodeWithText(label)
            node.assertIsDisplayed()
            node.assertIsEnabled()
            node.assertHasClickAction()
            node.assert(isButton)
            node.assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun categoriesOpensTheCategoriesScreenAndBackReturnsToProfile() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        rule.onNodeWithText(PlannerText.MENU_CATEGORIES).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).assertIsDisplayed()

        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_LISTS).assertExists()
    }

    @Test
    fun theRowsAreInTheOrderListsHistoryReviewGoalsCategories() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        val order = enabledRows
        val tops = order.map { rule.onNodeWithText(it).windowBounds().top }
        assertEquals(tops.sorted(), tops, "rows run top to bottom in order: $order")
    }

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun everyRowIsReachableAndWholeAt360DpAndTwoHundredPercentFontScale() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()
        val windowWidth = rule.activity.window.decorView.width.toFloat()
        val density = rule.activity.resources.displayMetrics.density
        assertEquals(360f, windowWidth / density, 0.5f, "the window is 360 dp wide")
        assertEquals(2f, rule.activity.resources.configuration.fontScale, "the font scale is forced")
        val bottom = rule.activity.bottomLimitPx()

        enabledRows.forEach { label ->
            val node = rule.onNodeWithText(label)
            node.performScrollTo()
            node.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = label)
            node.assertHeightIsAtLeast(48.dp)
            val bounds = node.windowBounds()
            assertTrue(bounds.left >= 0f && bounds.right <= windowWidth, "$label is inside the window width: $bounds")
            assertTrue(bounds.height / density > 0f)
        }
        rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled()
        captureScreen("profile-360dp-200pct")
    }
}
