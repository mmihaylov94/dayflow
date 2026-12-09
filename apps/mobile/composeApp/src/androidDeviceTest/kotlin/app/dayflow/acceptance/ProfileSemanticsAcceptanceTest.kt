package app.dayflow.acceptance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Profile page's semantics on a device (AC-TF11): "Dayflow user" is shown; Lists, Completion history and Review
 * unfinished tasks are enabled buttons with a click action; Categories, Profile settings and Log out are buttons that
 * are announced as disabled and have no click action; every row is at least 48 dp high; Log out is the last row; the
 * version caption ("Version <name>", from the harness's [TEST_VERSION_NAME]) is a single plain text node with no click
 * action and no role, below Log out and not merged into it; and at 360 dp wide with 200% font scale (the activity's
 * display is forced, see [ForcedDisplay]) every row and the caption are reachable, whole and inside the window width.
 */
@RunWith(AndroidJUnit4::class)
class ProfileSemanticsAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val enabledRows = listOf(PlannerText.MENU_LISTS, PlannerText.MENU_HISTORY, PlannerText.MENU_REVIEW)
    private val disabledRows = listOf(PlannerText.MENU_CATEGORIES, PlannerText.MENU_PROFILE_SETTINGS, PlannerText.LOG_OUT)

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun openProfile() {
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.PROFILE_NAME_FALLBACK).assertExists()
    }

    @Test
    fun theLocalNameIsShown() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()

        openProfile()

        rule.onNodeWithText("Dayflow user").assertIsDisplayed()
        rule.onNodeWithText(PlannerText.PROFILE_NAME_FALLBACK).assertHasNoClickAction()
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
    fun theDisabledRowsAreButtonsAnnouncedAsDisabledWithNoClickAction() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        disabledRows.forEach { label ->
            val node = rule.onNodeWithText(label)
            node.assertIsDisplayed()
            node.assertIsNotEnabled()
            node.assertHasNoClickAction()
            node.assert(isButton)
            node.assertHeightIsAtLeast(48.dp)
        }
        captureScreen("profile-semantics")
    }

    @Test
    fun logOutIsDisabledAndIsTheLastRowBelowEveryOther() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        rule.onNodeWithText(PlannerText.LOG_OUT).assertIsNotEnabled()
        val logOutTop = rule.onNodeWithText(PlannerText.LOG_OUT).windowBounds().top
        (enabledRows + disabledRows - PlannerText.LOG_OUT).forEach { label ->
            val bottom = rule.onNodeWithText(label).windowBounds().bottom
            assertTrue(bottom <= logOutTop, "$label ends at $bottom, Log out starts at $logOutTop")
        }
    }

    @Test
    fun theRowsAreInTheOrderListsHistoryReviewCategoriesSettingsLogOut() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        val order = enabledRows + disabledRows
        val tops = order.map { rule.onNodeWithText(it).windowBounds().top }
        assertEquals(tops.sorted(), tops, "rows run top to bottom in order: $order")
    }

    @Test
    fun theVersionCaptionIsPlainTextBelowLogOutAndNotPartOfIt() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        val label = PlannerText.versionLabel(TEST_VERSION_NAME)
        assertEquals("Version $TEST_VERSION_NAME", label)
        assertEquals(1, rule.onAllNodesWithText(label).fetchSemanticsNodes().size, "exactly one node carries the caption")
        val caption = rule.onNodeWithText(label)
        caption.performScrollTo()
        caption.assertIsDisplayed()
        caption.assertHasNoClickAction()
        caption.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
        caption.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        caption.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))

        val logOut = rule.onNodeWithText(PlannerText.LOG_OUT)
        val logOutBottom = logOut.windowBounds().bottom
        val captionTop = caption.windowBounds().top
        assertTrue(captionTop >= logOutBottom, "the caption starts at $captionTop, Log out ends at $logOutBottom")
        val logOutText = logOut.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        assertFalse(logOutText.contains("Version"),"Log out is not merged with the caption: $logOutText")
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

        (enabledRows + disabledRows).forEach { label ->
            val node = rule.onNodeWithText(label)
            node.performScrollTo()
            node.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = label)
            node.assertHeightIsAtLeast(48.dp)
            val bounds = node.windowBounds()
            assertTrue(bounds.left >= 0f && bounds.right <= windowWidth, "$label is inside the window width: $bounds")
            assertTrue(bounds.height / density > 0f)
        }
        rule.onNodeWithText(PlannerText.LOG_OUT).assertIsNotEnabled()
        rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled()

        val caption = rule.onNodeWithText(PlannerText.versionLabel(TEST_VERSION_NAME))
        caption.performScrollTo()
        caption.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = "version caption")
        val captionBounds = caption.windowBounds()
        assertTrue(
            captionBounds.left >= 0f && captionBounds.right <= windowWidth,
            "the version caption is inside the window width: $captionBounds",
        )
        captureScreen("profile-360dp-200pct")
    }
}
