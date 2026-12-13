package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.task.CategoryId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Category management on a device (V2 section 3, AC-CS1 to AC-CS13): Profile opens Categories; create validates; rename;
 * the handle drag and the Move up and Move down accessibility actions reorder; delete asks for a replacement when used.
 */
@RunWith(AndroidJUnit4::class)
class CategoryManagementAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val fake = FakeTaskOperations()
    private val categories = FakeCategoryOperations(tasks = fake)
    private val week = currentWeek()

    private fun openCategories() {
        rule.startApp(fake, categories, FakePlannerPreferences())
        rule.waitForIdle()
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_CATEGORIES).assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
    }

    private fun row(id: CategoryId) = rule.onNodeWithTag(PlannerTestTags.categoryRow(id))

    private fun SemanticsNodeInteraction.perform(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnUiThread { action.action() }
        rule.waitForIdle()
    }

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun nameField() = rule.onNode(hasAnyAncestor(isDialog()) and androidx.compose.ui.test.hasSetTextAction())

    private fun exists(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun profileOpensCategoriesWithEverySeededRow() {
        openCategories()

        TestCategories.all.forEach { row(it.id).assertExists() }
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).assertExists()
        captureScreen("categories-list")
    }

    @Test
    fun createValidatesBlankAndDuplicateThenAddsTheCategory() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.NEW_CATEGORY).assertExists()

        inDialog(PlannerText.CREATE).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.CATEGORY_NAME_BLANK).assertExists()

        nameField().performTextInput("fitness")
        inDialog(PlannerText.CREATE).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.categoryNameDuplicate("Fitness")).assertExists()
        captureScreen("categories-duplicate")

        nameField().performTextClearance()
        nameField().performTextInput("Garden")
        inDialog(PlannerText.CREATE).performClick()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
        assertEquals("Garden", categories.categories.last().name)
        assertTrue(exists("Garden"))
    }

    @Test
    fun aNameOverFortyCharactersShowsTheTooLongError() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()

        nameField().performTextInput("x".repeat(41))
        rule.waitForIdle()

        inDialog(PlannerText.CATEGORY_NAME_TOO_LONG).assertExists()
    }

    @Test
    fun renameChangesTheNameAndKeepsTheOrder() {
        openCategories()

        row(TestCategories.EVENTS.id).perform(PlannerText.RENAME)
        inDialog(PlannerText.RENAME_CATEGORY).assertExists()
        nameField().performTextClearance()
        nameField().performTextInput("Parties")
        inDialog(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        assertEquals("Parties", categories.categories.single { it.id == TestCategories.EVENTS.id }.name)
        assertEquals(TestCategories.EVENTS.id, categories.categories[3].id)
        assertTrue(exists("Parties"))
    }

    @Test
    fun moveUpAndMoveDownAreAccessibilityActionsOnTheHandleAndTheRow() {
        openCategories()
        val handle = rule.onNodeWithTag(PlannerTestTags.categoryHandle(TestCategories.SHOPPING.id))
        val labels = handle.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertTrue(PlannerText.MOVE_UP in labels && PlannerText.MOVE_DOWN in labels, "handle actions: $labels")
        assertEquals(PlannerText.reorderCategory("Shopping"), handle.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())

        handle.perform(PlannerText.MOVE_UP)
        assertEquals(TestCategories.SHOPPING.id, categories.categories[3].id)

        row(TestCategories.SHOPPING.id).perform(PlannerText.MOVE_DOWN)
        assertEquals(TestCategories.SHOPPING.id, categories.categories[4].id)
    }

    @Test
    fun theFirstRowOffersNoMoveUpAndTheLastNoMoveDown() {
        openCategories()

        val first = row(TestCategories.WORK_TASKS.id).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        val last = row(TestCategories.RANDOM.id).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }

        assertTrue(PlannerText.MOVE_UP !in first && PlannerText.MOVE_DOWN in first, "first: $first")
        assertTrue(PlannerText.MOVE_DOWN !in last && PlannerText.MOVE_UP in last, "last: $last")
    }

    @Test
    fun draggingTheHandleDownReordersTheCategory() {
        openCategories()
        val rowHeight = row(TestCategories.WORK_TASKS.id).fetchSemanticsNode().size.height

        rule.onNodeWithTag(PlannerTestTags.categoryHandle(TestCategories.WORK_TASKS.id)).performTouchInput {
            swipeDown(startY = centerY, endY = centerY + rowHeight * 1.6f, durationMillis = 600)
        }
        rule.waitForIdle()

        assertTrue(categories.categories.indexOfFirst { it.id == TestCategories.WORK_TASKS.id } >= 1, "the first category moved down")
        captureScreen("categories-dragged")
    }

    @Test
    fun deletingAnUnusedCategoryAsksOnceAndRemovesIt() {
        openCategories()

        row(TestCategories.SHOPPING.id).perform(PlannerText.DELETE)
        inDialog(PlannerText.deleteCategoryTitle("Shopping")).assertExists()
        inDialog(PlannerText.DELETE).performClick()
        rule.waitForIdle()

        assertTrue(categories.categories.none { it.id == TestCategories.SHOPPING.id })
        row(TestCategories.SHOPPING.id).assertDoesNotExist()
    }

    @Test
    fun deletingAUsedCategoryNeedsAReplacementAndMovesItsTasks() {
        fake.seed(
            testTask("a", category = TestCategories.EVENTS, weekStart = week),
            testTask("b", category = TestCategories.EVENTS, weekStart = null),
        )
        openCategories()

        row(TestCategories.EVENTS.id).perform(PlannerText.DELETE)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("2 tasks", substring = true).fetchSemanticsNodes().isNotEmpty(), "the impact is listed")
        inDialog(PlannerText.MOVE_AND_DELETE).assertIsNotEnabled()
        captureScreen("categories-delete-used")

        inDialog(TestCategories.FITNESS.name).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.MOVE_AND_DELETE).assertIsEnabled().performClick()
        rule.waitForIdle()

        assertTrue(categories.categories.none { it.id == TestCategories.EVENTS.id })
        assertTrue(fake.tasks.all { it.categoryId == TestCategories.FITNESS.id })
    }

    @Test
    fun theLastCategoryCannotBeDeleted() {
        categories.setCategories(listOf(TestCategories.WORK_TASKS))
        openCategories()

        row(TestCategories.WORK_TASKS.id).perform(PlannerText.DELETE)
        rule.waitForIdle()

        inDialog(PlannerText.KEEP_ONE_CATEGORY).assertExists()
        assertEquals(1, categories.categories.size)
    }
}
