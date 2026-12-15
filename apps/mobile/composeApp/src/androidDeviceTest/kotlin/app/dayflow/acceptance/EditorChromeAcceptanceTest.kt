package app.dayflow.acceptance

import androidx.compose.ui.test.SemanticsMatcher
import android.content.res.Configuration
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.CategoryColorKey
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.task.CategoryColor
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The task editor's chrome and category colors on a device (post-v2 smoke fixes AC6.1 to AC6.3, AC3.4): a saved task's
 * editor has "Delete task" as a top-bar trash (tag `editorDelete`, at least 48 dp) that is not inside More; a new task
 * and a clone have none; the trash asks, Cancel keeps the task and Delete removes it. The category field, its menu and
 * the chooser sheet draw each icon in its category's color.
 */
@RunWith(AndroidJUnit4::class)
class EditorChromeAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()
    private val alpha = TaskId("alpha")
    private val fake = FakeTaskOperations().apply {
        seed(
            testTask("alpha", title = "Alpha task", category = TestCategories.WORK_TASKS, weekStart = week),
            testTask("bravo", title = "Bravo task", category = TestCategories.EVENTS, weekStart = week),
        )
    }

    private fun start(categories: FakeCategoryOperations = FakeCategoryOperations(tasks = fake)) {
        rule.startApp(fake, categories)
        rule.waitForIdle()
    }

    private val trash get() = rule.onNodeWithTag(PlannerTestTags.EDITOR_DELETE)

    private fun colorKeys(): List<String> = rule.onAllNodes(SemanticsMatcher.keyIsDefined(CategoryColorKey), useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[CategoryColorKey] }

    private fun coloredCatalog() = FakeCategoryOperations(
        TestCategories.all.map {
            when (it.id) {
                TestCategories.WORK_TASKS.id -> it.copy(colorKey = CategoryColor.BLUE.key)
                TestCategories.EVENTS.id -> it.copy(colorKey = CategoryColor.CORAL.key)
                // No task uses it, so only the category menu and the chooser can draw a violet icon.
                TestCategories.PERSONAL_DEVELOPMENT.id -> it.copy(colorKey = CategoryColor.VIOLET.key)
                else -> it
            }
        },
        tasks = fake,
    )

    @Test
    fun aSavedTasksEditorHasATopBarTrashNamedDeleteTaskOfAtLeast48Dp() {
        start()
        rule.openEditorFromRow("Alpha task")

        trash.assert(!hasAnyAncestor(hasScrollAction())) // the normal layout: a pinned top bar, outside the scrolling form
        trash.assertIsDisplayed()
        trash.assertContentDescriptionEquals(PlannerText.DELETE_TASK)
        trash.assertHasClickAction()
        trash.assertWidthIsAtLeast(48.dp)
        trash.assertHeightIsAtLeast(48.dp)
        rule.onAllNodesWithContentDescription(PlannerText.DELETE_TASK).assertCountEquals(1)
        captureScreen("editor-top-bar-trash")
    }

    @Test
    fun theTrashIsNotInsideMore() {
        start()
        rule.openEditorFromRow("Alpha task")
        rule.expandMore()

        rule.onAllNodesWithText(PlannerText.DELETE_TASK).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(PlannerText.DELETE_TASK).assertCountEquals(1)
        trash.assertIsDisplayed()
    }

    @Test
    fun aNewTaskEditorHasNoTrash() {
        start()
        rule.openNewTaskEditor(TestCategories.WORK_TASKS)

        rule.onAllNodesWithTag(PlannerTestTags.EDITOR_DELETE).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(PlannerText.DELETE_TASK).assertCountEquals(0)
    }

    @Test
    fun aClonesEditorHasNoTrash() {
        start()
        rule.onNodeWithTag(PlannerTestTags.taskRowBody(alpha)).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNode(hasText(PlannerText.CLONE) and hasAnyAncestor(hasTestTag(PlannerTestTags.TASK_MENU))).performClick()
        rule.awaitText(PlannerText.NEW_TASK)
        rule.waitForIdle()

        rule.onAllNodesWithTag(PlannerTestTags.EDITOR_DELETE).assertCountEquals(0)
    }

    @Test
    fun theTrashAsksCancelKeepsTheTaskAndDeleteRemovesIt() {
        start()
        rule.openEditorFromRow("Alpha task")

        trash.performClick()
        rule.awaitText(PlannerText.DELETE_CONFIRM_MESSAGE)
        rule.onNode(hasText(PlannerText.CANCEL) and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(PlannerText.DELETE_CONFIRM_MESSAGE).assertCountEquals(0)
        assertEquals(0, rule.onFake(fake) { deleteCalls }, "Cancel deleted nothing")
        trash.assertIsDisplayed()

        trash.performClick()
        rule.awaitText(PlannerText.DELETE_CONFIRM_MESSAGE)
        rule.onNodeWithText(PlannerText.DELETE).performClick()
        rule.awaitText("Bravo task")
        rule.waitForIdle()

        assertEquals(listOf(alpha), rule.onFake(fake) { deletedIds.toList() })
        assertTrue(rule.onFake(fake) { tasks.none { it.id == alpha } })
        rule.onAllNodesWithText("Alpha task").assertCountEquals(0)
    }

    @Test
    fun theCategoryFieldAndItsMenuDrawEachIconInItsCategoryColor() {
        start(coloredCatalog())
        rule.openEditorFromRow("Alpha task")

        val closed = colorKeys()
        assertTrue(CategoryColor.BLUE.key in closed, "the field shows the task's blue category: $closed")
        assertTrue(CategoryColor.VIOLET.key !in closed, "the menu options are not drawn while it is closed: $closed")

        rule.editorField(PlannerText.CATEGORY).performScrollTo().performClick()
        rule.waitForIdle()

        val open = colorKeys()
        assertTrue(CategoryColor.VIOLET.key in open, "the Personal Development option is violet: $open")
        assertTrue(CategoryColor.CORAL.key in open && CategoryColor.BLUE.key in open, "every option has its color: $open")
        captureScreen("editor-category-menu-colors")
    }

    @Test
    fun theCategoryChooserDrawsEachIconInItsCategoryColor() {
        start(coloredCatalog())

        rule.onNodeWithContentDescription(PlannerText.ADD_TASK).performClick()
        rule.awaitText(PlannerText.CHOOSE_CATEGORY)
        rule.waitForIdle()

        val keys = colorKeys()
        assertTrue(
            CategoryColor.BLUE.key in keys && CategoryColor.CORAL.key in keys && CategoryColor.VIOLET.key in keys,
            "the chooser rows are colored: $keys",
        )
        captureScreen("category-chooser-colors")
    }

    // Repair round 1 (R2 test gap 5): AC6.2, AC6.3 in the short-window header and for a repeating task.

    /**
     * The editor is "short" when its window height minus the safe-drawing insets is below 220 dp times the font scale
     * (440 dp at 200%). A real landscape phone at the system's 200% font is about 411 dp tall minus insets, which is
     * below 220 dp x 2, so the short layout applies: the top bar, with the trash, is the first child of the form's
     * scrolling column and scrolls away with it, and the trash must still be shown and work there. The test runs only in
     * that pass (landscape, system font scale 2.0) and is skipped elsewhere. It must not use `@ForcedDisplay`: forcing
     * 360 dp wide in landscape shrinks the window to about 160 dp, where the planner has no room for its list.
     */
    @Test
    fun theTrashIsAlsoInTheShortWindowHeaderLayout() {
        org.junit.Assume.assumeTrue(
            "Runs only in the coordinator's landscape 200% pass: the short-window layout needs a window under 440 dp tall",
            rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
        )
        org.junit.Assume.assumeTrue(
            "Runs only in the coordinator's landscape 200% pass: the system font scale must be 2.0",
            rule.activity.resources.configuration.fontScale == 2f,
        )
        start()
        // In a window this short the planner's lazy list has not composed the row: scroll it into composition first.
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Alpha task"))
        rule.waitForIdle()
        rule.openEditorFromRow("Alpha task")
        // The form may start scrolled: bring the trash (inside the scrolling column) into view.
        trash.performScrollTo()

        trash.assert(hasAnyAncestor(hasScrollAction())) // the short layout: the top bar is inside the scrolling form
        rule.onAllNodesWithTag(PlannerTestTags.EDITOR_DELETE).assertCountEquals(1)
        trash.assertContentDescriptionEquals(PlannerText.DELETE_TASK)
        trash.assertWidthIsAtLeast(48.dp)
        trash.assertHeightIsAtLeast(48.dp)
        trash.assertIsDisplayed()
        trash.performClick()
        rule.awaitText(PlannerText.DELETE_CONFIRM_MESSAGE)
        rule.onNode(hasText(PlannerText.CANCEL) and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()
        assertEquals(0, rule.onFake(fake) { deleteCalls })
        captureScreen("editor-trash-short-window")
    }

    private fun repeatingTask() = testTask(
        "series", title = "Daily run", category = TestCategories.WORK_TASKS, weekStart = week,
        occurrence = app.dayflow.task.Occurrence(
            seriesId = app.dayflow.task.SeriesId("series"),
            occurrenceDate = week.date,
            rule = app.dayflow.task.RepeatRule.DAILY,
            seriesUntil = null,
        ),
    )

    @Test
    fun theTrashOnARepeatingTaskAsksWhichOccurrencesAndCancelDeletesNothing() {
        fake.seed(repeatingTask())
        start()
        rule.openEditorFromRow("Daily run")

        trash.performClick()
        rule.awaitText(PlannerText.DELETE_THIS_OCCURRENCE)
        rule.onNodeWithText(PlannerText.DELETE_THIS_AND_FOLLOWING).assertExists()
        rule.onNode(hasText(PlannerText.CANCEL) and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()

        assertEquals(0, rule.onFake(fake) { deleteCalls }, "Cancel deletes nothing")
        trash.assertIsDisplayed()

        trash.performClick()
        rule.awaitText(PlannerText.DELETE_THIS_AND_FOLLOWING)
        rule.onNodeWithText(PlannerText.DELETE_THIS_AND_FOLLOWING).performClick()
        rule.awaitNoText(PlannerText.EDIT_TASK)

        assertEquals(listOf(app.dayflow.task.ChangeScope.THIS_AND_FOLLOWING), rule.onFake(fake) { deleteScopes.toList() })
        assertEquals(listOf(TaskId("series")), rule.onFake(fake) { deletedIds.toList() })
    }
}
