package app.dayflow.acceptance

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bottom bar and the Profile menu on a device (AC-78, AC-80): Inbox and Weekly are selectable tabs, the right-hand
 * item is disabled and named "Unavailable", Categories and Profile settings are disabled menu entries that do nothing
 * when tapped, and Review is enabled with no unfinished tasks and opens its empty state.
 */
@RunWith(AndroidJUnit4::class)
class NavigationSemanticsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private fun tab(name: String) = rule.onNode(isSelectable() and hasText(name))

    private fun start(fake: FakeTaskOperations = FakeTaskOperations()): FakeTaskOperations {
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    private fun openMenu() {
        rule.onNodeWithContentDescription(PlannerText.PROFILE).performClick()
        rule.waitForIdle()
    }

    @Test
    fun weeklyIsSelectedOnLaunchAndTheTabsSwitchBetweenWeeklyAndInbox() {
        start()

        tab(PlannerText.WEEKLY).assertIsSelected()
        tab(PlannerText.INBOX).assertIsNotSelected()

        tab(PlannerText.INBOX).performClick()
        rule.waitForIdle()
        tab(PlannerText.INBOX).assertIsSelected()
        tab(PlannerText.WEEKLY).assertIsNotSelected()
        rule.onNodeWithText(PlannerText.INBOX_EMPTY).assertExists()
        captureScreen("navigation-inbox-tab")

        tab(PlannerText.WEEKLY).performClick()
        rule.waitForIdle()
        tab(PlannerText.WEEKLY).assertIsSelected()
    }

    @Test
    fun theRightHandBarItemIsDisabledNamedUnavailableAndTappingItChangesNothing() {
        val fake = start()
        val observed = rule.onFake(fake) { observedWeeks.toList() }

        val unavailable = rule.onNodeWithContentDescription(PlannerText.UNAVAILABLE)
        unavailable.assertIsNotEnabled()
        unavailable.performClick()
        rule.waitForIdle()

        tab(PlannerText.WEEKLY).assertIsSelected()
        tab(PlannerText.INBOX).assertIsNotSelected()
        unavailable.assertIsNotEnabled()
        kotlin.test.assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() }, "nothing was observed or changed")
    }

    @Test
    fun theProfileMenuListsItsFiveEntriesWithCategoriesAndSettingsDisabled() {
        start()

        openMenu()

        listOf(PlannerText.MENU_LISTS, PlannerText.MENU_HISTORY, PlannerText.MENU_REVIEW).forEach {
            rule.onNodeWithText(it).assertIsEnabled()
        }
        listOf(PlannerText.MENU_CATEGORIES, PlannerText.MENU_PROFILE_SETTINGS).forEach {
            rule.onNodeWithText(it).assertIsNotEnabled()
        }
        captureScreen("navigation-profile-menu")
    }

    @Test
    fun tappingCategoriesOrProfileSettingsChangesNothing() {
        val fake = start()
        openMenu()

        listOf(PlannerText.MENU_CATEGORIES, PlannerText.MENU_PROFILE_SETTINGS).forEach {
            rule.onNodeWithText(it).performClick()
            rule.waitForIdle()
            tab(PlannerText.WEEKLY).assertIsSelected()
            rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled()
        }
        kotlin.test.assertEquals(0, rule.onFake(fake) { createCalls + editCalls + moveCalls })
    }

    @Test
    fun reviewIsEnabledWithNoUnfinishedTasksAndOpensItsEmptyState() {
        start()
        openMenu()

        rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.REVIEW_TITLE).assertExists()
        rule.onNodeWithText(PlannerText.REVIEW_EMPTY).assertExists()
        captureScreen("navigation-review-empty")
    }

    @Test
    fun backFromReviewReturnsToTheTabItWasOpenedFromAndBackFromInboxGoesToWeekly() {
        start(FakeTaskOperations().apply { seed(testTask("i", weekStart = null)) })
        tab(PlannerText.INBOX).performClick()
        rule.waitForIdle()
        openMenu()
        rule.onNodeWithText(PlannerText.MENU_REVIEW).performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        tab(PlannerText.INBOX).assertIsSelected()

        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        tab(PlannerText.WEEKLY).assertIsSelected()
    }
}
