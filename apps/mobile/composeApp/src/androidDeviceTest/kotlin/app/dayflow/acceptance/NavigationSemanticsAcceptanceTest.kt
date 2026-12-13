package app.dayflow.acceptance

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bottom bar and the Profile page on a device (AC-TF9, AC-TF10): Inbox, Weekly and Profile are selectable tabs;
 * the Profile page shows "Dayflow user", enabled Lists, History and Review rows, disabled Categories, Profile settings
 * and Log out rows that do nothing when tapped; Back from Review returns to Profile, then to the tab Profile was
 * opened from.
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

    private fun openProfile() {
        tab(PlannerText.PROFILE).performClick()
        rule.waitForIdle()
    }

    private fun systemBack() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test
    fun weeklyIsSelectedOnLaunchAndTheTabsSwitchBetweenWeeklyAndInbox() {
        start()

        tab(PlannerText.WEEKLY).assertIsSelected()
        tab(PlannerText.INBOX).assertIsNotSelected()
        tab(PlannerText.PROFILE).assertIsNotSelected()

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
    fun theProfileTabShowsTheProfilePageWithItsRows() {
        start()

        openProfile()

        tab(PlannerText.PROFILE).assertIsSelected()
        tab(PlannerText.WEEKLY).assertIsNotSelected()
        rule.onNodeWithText(PlannerText.PROFILE_NAME_FALLBACK).assertExists()
        listOf(PlannerText.MENU_LISTS, PlannerText.MENU_HISTORY, PlannerText.MENU_REVIEW, PlannerText.MENU_CATEGORIES).forEach {
            rule.onNodeWithText(it).assertIsEnabled()
        }
        listOf(PlannerText.MENU_PROFILE_SETTINGS, PlannerText.LOG_OUT).forEach {
            rule.onNodeWithText(it).assertIsNotEnabled()
        }
        captureScreen("navigation-profile-page")
    }

    @Test
    fun categoriesOpensItsScreenAndBackReturnsToTheProfilePage() {
        start()
        openProfile()

        rule.onNodeWithText(PlannerText.MENU_CATEGORIES).assertIsEnabled().performClick()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
        rule.pressSystemBack()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.PROFILE_NAME_FALLBACK).assertExists()
        tab(PlannerText.PROFILE).assertIsSelected()
    }

    @Test
    fun tappingProfileSettingsOrLogOutChangesNothing() {
        val fake = start()
        val observed = rule.onFake(fake) { observedWeeks.toList() }
        openProfile()

        listOf(PlannerText.MENU_PROFILE_SETTINGS, PlannerText.LOG_OUT).forEach {
            rule.onNodeWithText(it).performClick()
            rule.waitForIdle()
            tab(PlannerText.PROFILE).assertIsSelected()
            rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled()
        }
        assertEquals(0, rule.onFake(fake) { createCalls + editCalls + moveCalls })
        assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() }, "nothing was observed or changed")
    }

    @Test
    fun reviewIsEnabledWithNoUnfinishedTasksAndOpensItsEmptyState() {
        start()
        openProfile()

        rule.onNodeWithText(PlannerText.MENU_REVIEW).assertIsEnabled().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.REVIEW_TITLE).assertExists()
        rule.onNodeWithText(PlannerText.REVIEW_EMPTY).assertExists()
        captureScreen("navigation-review-empty")
    }

    @Test
    fun backFromReviewReturnsToProfileThenToTheTabProfileWasOpenedFromThenToWeekly() {
        start(FakeTaskOperations().apply { seed(testTask("i", weekStart = null)) })
        tab(PlannerText.INBOX).performClick()
        rule.waitForIdle()
        openProfile()
        rule.onNodeWithText(PlannerText.MENU_REVIEW).performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        tab(PlannerText.PROFILE).assertIsSelected()
        rule.onNodeWithText(PlannerText.PROFILE_NAME_FALLBACK).assertExists()

        systemBack()
        tab(PlannerText.INBOX).assertIsSelected()

        systemBack()
        tab(PlannerText.WEEKLY).assertIsSelected()
    }
}
