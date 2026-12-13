package app.dayflow.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Search on a device (V2 section 3, AC-CS18, AC-CS25 to AC-CS33): opened from Weekly and the Backlog, typing, the filter
 * sheet with its badge and Clear all, a result's details and Back keeping the query, and the empty state.
 */
@RunWith(AndroidJUnit4::class)
class SearchFilterAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val fake = FakeTaskOperations()
    private val week = currentWeek()

    private fun start() {
        fake.seed(
            testTask("milk", title = "Buy oat milk", category = TestCategories.SHOPPING, weekStart = week),
            testTask("bank", title = "Call the bank", category = TestCategories.WORK_TASKS, weekStart = null),
        )
        rule.startApp(fake, FakeCategoryOperations(tasks = fake), FakePlannerPreferences(), FakeTaskSearch(fake))
        rule.waitForIdle()
    }

    private fun tab(label: String) = rule.onNode(isSelectable() and hasText(label))

    private fun openSearch() {
        rule.onNodeWithContentDescription(PlannerText.SEARCH_TASKS).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertExists()
    }

    private fun exists(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun type(text: String) {
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).performTextInput(text)
        rule.waitForIdle()
    }

    @Test
    fun searchOpensFromWeeklyShowsTheHintAndBackReturnsToWeekly() {
        start()

        openSearch()

        rule.onNodeWithText(PlannerText.SEARCH_HINT).assertExists()
        captureScreen("search-hint")
        rule.pressSystemBack()
        rule.waitForIdle()
        tab(PlannerText.WEEKLY).assertIsSelected()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertDoesNotExist()
    }

    @Test
    fun searchOpensFromTheBacklogAndBackReturnsThere() {
        start()
        tab(PlannerText.INBOX).performClick()
        rule.waitForIdle()

        openSearch()
        rule.pressSystemBack()
        rule.waitForIdle()

        tab(PlannerText.INBOX).assertIsSelected()
    }

    @Test
    fun aDragOnTheHeaderDoesNotOpenSearch() {
        start()

        rule.onNodeWithContentDescription(PlannerText.SEARCH_TASKS).performTouchInput { swipeLeft() }
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertDoesNotExist()
    }

    @Test
    fun typingShowsMatchingResultsFromEveryWeekAndTheBacklog() {
        start()
        openSearch()

        type("oat")
        rule.waitUntil(5_000) { exists("Buy oat milk") }
        assertTrue(!exists("Call the bank"))
        captureScreen("search-results")

        rule.onNodeWithTag(PlannerTestTags.SEARCH_CLEAR).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.SEARCH_HINT).assertExists()

        type("BANK")
        rule.waitUntil(5_000) { exists("Call the bank") }
    }

    @Test
    fun anUnmatchedQueryShowsTheEmptyState() {
        start()
        openSearch()

        type("zzzz")

        rule.waitUntil(5_000) { exists(PlannerText.SEARCH_EMPTY) }
        captureScreen("search-empty")
    }

    @Test
    fun theFilterSheetCountsActiveGroupsAndClearAllResetsThem() {
        start()
        openSearch()
        assertEquals(0, rule.onAllNodesWithContentDescription(PlannerText.filtersLabel(1)).fetchSemanticsNodes().size)

        rule.onNodeWithTag(PlannerTestTags.SEARCH_FILTERS).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FILTER_SHEET).assertExists()
        captureScreen("search-filter-sheet")
        rule.onNode(hasText(TestCategories.SHOPPING.name) and hasAnyAncestor(hasTestTag(PlannerTestTags.SEARCH_FILTER_SHEET))).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CLEAR_ALL).assertExists()
        rule.onNodeWithText(PlannerText.CLEAR_ALL).performClick()
        rule.waitForIdle()
        rule.pressSystemBack()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FILTERS).assertExists()
        rule.onNodeWithContentDescription(PlannerText.filtersLabel(0)).assertExists()
    }

    @Test
    fun aCategoryFilterBadgesTheButtonAndNarrowsTheResults() {
        start()
        openSearch()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FILTERS).performClick()
        rule.waitForIdle()

        rule.onNode(hasText(TestCategories.SHOPPING.name) and hasAnyAncestor(hasTestTag(PlannerTestTags.SEARCH_FILTER_SHEET))).performClick()
        rule.waitForIdle()
        rule.pressSystemBack()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(PlannerText.filtersLabel(1)).assertExists()
        rule.waitUntil(5_000) { exists("Buy oat milk") }
        assertTrue(!exists("Call the bank"))
    }

    @Test
    fun openingAResultsDetailsAndGoingBackKeepsTheQuery() {
        start()
        openSearch()
        type("oat")
        rule.waitUntil(5_000) { exists("Buy oat milk") }

        rule.onNodeWithTag(PlannerTestTags.taskRowBody(app.dayflow.task.TaskId("milk"))).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertDoesNotExist()
        rule.pressSystemBack()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertExists()
        assertEquals("oat", rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).editableText())
        assertTrue(exists("Buy oat milk"))
        captureScreen("search-back-from-details")
    }

    private fun rowBody(id: String) = rule.onNodeWithTag(PlannerTestTags.taskRowBody(app.dayflow.task.TaskId(id)))

    private fun rowExists(id: String) =
        rule.onAllNodesWithTag(PlannerTestTags.taskRowBody(app.dayflow.task.TaskId(id))).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theScrollPositionSurvivesOpeningAResultsDetailsAndGoingBack() {
        val ids = (0 until 30).map { "s%02d".format(it) }
        fake.seed(*ids.map { testTask(it, title = "Scroll item $it", category = TestCategories.SHOPPING, weekStart = week) }.toTypedArray())
        rule.startApp(fake, FakeCategoryOperations(tasks = fake), FakePlannerPreferences(), FakeTaskSearch(fake))
        rule.waitForIdle()
        openSearch()
        type("scroll item")
        rule.waitUntil(5_000) { exists("Scroll item") }
        // Whichever end of the list is on screen first is the top row; the other end is far below the fold.
        val top = ids.first { rowExists(it) }
        val lower = listOf(ids.first(), ids.last()).first { it != top && !rowExists(it) }

        rule.onNodeWithTag(PlannerTestTags.SEARCH_RESULTS).performScrollToNode(hasTestTag(PlannerTestTags.taskRowBody(app.dayflow.task.TaskId(lower))))
        rule.waitForIdle()
        rowBody(lower).assertIsDisplayed()
        assertTrue(!rowExists(top), "the top row has scrolled out")

        rowBody(lower).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertDoesNotExist()
        rule.pressSystemBack()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.SEARCH_FIELD).assertExists()
        rowBody(lower).assertIsDisplayed()
        assertTrue(!rowExists(top), "the list was not reset to its first row")
        captureScreen("search-scroll-kept")
    }
}
