package app.dayflow.acceptance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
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
import androidx.compose.ui.text.AnnotatedString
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
 * The Profile page's semantics on a device (AC-TF11): "Dayflow user" is shown; Lists, Completion history and Review
 * unfinished tasks are enabled buttons with a click action; Categories, Profile settings and Log out are buttons that
 * are announced as disabled and have no click action; every row is at least 48 dp high; Log out is the last row; the
 * "Version …" caption (D-75) sits below Log out as one plain text node with no role and no click action; and at 360 dp
 * wide with 200% font scale (the activity's display is forced, see [ForcedDisplay]) every row and the caption are
 * reachable and whole.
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
    private val hasNoRole = SemanticsMatcher.keyNotDefined(SemanticsProperties.Role)
    private val caption = PlannerText.versionCaption(TEST_VERSION_NAME)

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
    fun theVersionCaptionIsPlainTextBelowLogOut() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        openProfile()

        assertEquals("Version 9.8.7-test", caption)
        rule.onAllNodesWithText(caption).assertCountEquals(1)
        val node = rule.onNodeWithText(caption)
        node.assertIsDisplayed()
        node.assertHasNoClickAction()
        node.assert(hasNoRole)
        // Not merged into the Log out row: the caption's node carries no other text, and Log out's carries no caption.
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(AnnotatedString(caption))))
        rule.onNodeWithText(PlannerText.LOG_OUT).assert(!hasText(caption))
        val logOutBottom = rule.onNodeWithText(PlannerText.LOG_OUT).windowBounds().bottom
        val captionTop = node.windowBounds().top
        assertTrue(captionTop >= logOutBottom, "the caption starts at $captionTop, Log out ends at $logOutBottom")
        captureScreen("profile-version-caption")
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
        val captionNode = rule.onNodeWithText(caption)
        captionNode.performScrollTo()
        captionNode.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = caption)
        rule.onNodeWithText(PlannerText.LOG_OUT).assertIsNotEnabled()
        rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled()
        captureScreen("profile-360dp-200pct")
    }
}
