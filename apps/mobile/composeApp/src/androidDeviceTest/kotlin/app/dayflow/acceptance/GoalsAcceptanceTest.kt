package app.dayflow.acceptance

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.goals.GoalId
import app.dayflow.goals.ui.GoalsTestTags
import app.dayflow.goals.ui.GoalsText
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Goals on a device (V2 section 4, D-113): create a goal, link a task through the link sheet's search (its field
 * focused on open), see the progress, unlink it, and delete the goal while its task stays; and moving a task from
 * another goal asks first, Cancel keeping its goal and Move relinking it.
 */
@RunWith(AndroidJUnit4::class)
class GoalsAcceptanceTest {
    @get:Rule(order = 0)
    val displayRule = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val fake = FakeTaskOperations()
    private val goals = FakeGoalOperations(tasks = fake)
    private val week = currentWeek()

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label) and hasAnyAncestor(isDialog()))

    private fun linkSearchField() = rule.onNodeWithTag(GoalsTestTags.LINK_SEARCH_FIELD)

    /** Opens the link sheet from the open goal's details and waits until its search field has focus (R-m2). */
    private fun openLinkSheetFocused() {
        rule.onNodeWithText(GoalsText.LINK_TASK).performClick()
        rule.awaitText(PlannerText.SEARCH_HINT)
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasTestTag(GoalsTestTags.LINK_SEARCH_FIELD) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        linkSearchField().assertIsFocused()
    }

    private fun awaitDescription(text: String) = rule.waitUntil(10_000) {
        rule.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openGoals() {
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_GOALS).performClick()
        rule.waitForIdle()
    }

    @Test
    fun createLinkThroughSearchSeeProgressUnlinkAndDeleteKeepingTheTask() {
        fake.seed(
            testTask("run", title = "Run 5 km", weekStart = week, completedAt = Clock.System.now()),
            testTask("read", title = "Read a chapter", weekStart = null),
        )
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_GOALS).performClick()
        rule.awaitText(GoalsText.EMPTY)

        // Create a completed-tasks goal.
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        rule.waitForIdle()
        field(GoalsText.NAME).performTextInput("Fitness")
        inDialog(GoalsText.LINKED_TASKS).performClick()
        rule.waitForIdle()
        field(GoalsText.TARGET_TASKS).performTextInput("2")
        inDialog(GoalsText.CREATE).performClick()
        rule.awaitText("0 / 2 tasks completed")
        assertEquals("Fitness", goals.stored.single().name)

        // Link through the sheet's search: it starts on the hint with the field focused, a tap links and the sheet stays
        // open.
        openLinkSheetFocused()
        rule.onNodeWithTag(GoalsTestTags.LINK_SHEET).assertExists()
        rule.onNodeWithTag(GoalsTestTags.LINK_SEARCH_FIELD).performTextInput("run")
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription("Link Run 5 km", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        captureScreen("goals-link-sheet")
        rule.onNode(hasContentDescription("Link Run 5 km", substring = true)).performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription(GoalsText.LINKED_TO_THIS_GOAL, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasContentDescription(GoalsText.LINKED_TO_THIS_GOAL, substring = true)).assertIsNotEnabled()
        rule.onNodeWithText(GoalsText.DONE).performClick()
        rule.awaitText("1 / 2 tasks completed")
        assertEquals(goals.stored.single().id, fake.tasks.single { it.title == "Run 5 km" }.goalId)

        // Unlink: the task stays, only the link goes.
        rule.onNodeWithContentDescription(GoalsText.unlinkLabel("Run 5 km")).performClick()
        rule.awaitText("0 / 2 tasks completed")
        assertNull(fake.tasks.single { it.title == "Run 5 km" }.goalId)

        // Link again, then delete the goal: the task stays.
        rule.onNodeWithText(GoalsText.LINK_TASK).performClick()
        rule.awaitText(PlannerText.SEARCH_HINT)
        rule.onNodeWithTag(GoalsTestTags.LINK_SEARCH_FIELD).performTextInput("run")
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription("Link Run 5 km", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasContentDescription("Link Run 5 km", substring = true)).performClick()
        rule.waitUntil(10_000) { fake.tasks.single { it.title == "Run 5 km" }.goalId != null }
        rule.onNodeWithText(GoalsText.DONE).performClick()
        rule.awaitText("1 / 2 tasks completed")
        rule.onNodeWithText(GoalsText.DELETE_GOAL).performScrollTo().performClick()
        inDialog(GoalsText.DELETE).performClick()
        rule.awaitText(GoalsText.GOAL_DELETED)

        assertEquals(emptyList(), goals.stored)
        val task = fake.tasks.single { it.title == "Run 5 km" }
        assertNull(task.goalId)
        assertEquals(2, fake.tasks.size, "both tasks stay")
    }

    @Test
    fun aTaskOnAnotherGoalAsksBeforeMovingCancelKeepsItAndMoveRelinksIt() {
        val fitness = GoalId("fitness")
        val reading = GoalId("reading")
        goals.seed(testGoal("fitness", name = "Fitness", target = "3"), testGoal("reading", name = "Reading", target = "3"))
        fake.seed(
            testTask("run", title = "Run 5 km", weekStart = week, completedAt = Clock.System.now(), goalId = reading),
            testTask("read", title = "Read a chapter", weekStart = null),
        )
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 3 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 3 tasks completed")).performClick()
        rule.awaitText("0 / 3 tasks completed")

        // The task shows its other goal; a tap asks first and names both goals.
        openLinkSheetFocused()
        linkSearchField().performTextInput("run")
        awaitDescription("Link Run 5 km")
        rule.onNode(hasContentDescription("Linked to Reading", substring = true)).assertExists()
        rule.onNode(hasContentDescription("Link Run 5 km", substring = true)).performClick()
        rule.awaitText(GoalsText.replaceTitle("Run 5 km", "Fitness"))
        inDialog(GoalsText.replaceTitle("Run 5 km", "Fitness")).assertExists()
        inDialog(GoalsText.replaceText("Reading")).assertExists()
        captureScreen("goals-move-confirmation")

        // Cancel: the dialog closes, the sheet stays and the task keeps its goal.
        inDialog(GoalsText.CANCEL).performClick()
        rule.awaitNoText(GoalsText.replaceTitle("Run 5 km", "Fitness"))
        rule.onNodeWithTag(GoalsTestTags.LINK_SHEET).assertExists()
        assertEquals(reading, rule.runOnIdle { fake.tasks.single { it.title == "Run 5 km" }.goalId })
        assertEquals(emptyList(), rule.runOnIdle { goals.linkCalls.toList() }, "nothing is written before Move")

        // Again, then Move: linked here, removed from Reading, and both goals' counts follow.
        rule.onNode(hasContentDescription("Link Run 5 km", substring = true)).performClick()
        rule.awaitText(GoalsText.replaceTitle("Run 5 km", "Fitness"))
        inDialog(GoalsText.MOVE).performClick()
        awaitDescription(GoalsText.LINKED_TO_THIS_GOAL)
        rule.onNode(hasContentDescription(GoalsText.LINKED_TO_THIS_GOAL, substring = true)).assertIsNotEnabled()
        assertEquals(fitness, rule.runOnIdle { fake.tasks.single { it.title == "Run 5 km" }.goalId })
        rule.onNodeWithText(GoalsText.DONE).performClick()
        rule.awaitText("1 / 3 tasks completed")

        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        awaitDescription("Fitness, 1 / 3 tasks completed")
        rule.onNode(hasContentDescription("Reading, 0 / 3 tasks completed")).assertExists()
    }

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun atNarrowWidthAndLargeTextTheGoalTypeIsTwoRadioRows() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        rule.waitForIdle()

        // "Completed tasks" no longer breaks mid-word in half the width: each kind is a full-width radio row instead.
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val completedTasks = rule.onNode(radio and hasText(GoalsText.LINKED_TASKS) and hasAnyAncestor(isDialog()))
        rule.onNode(radio and hasText(GoalsText.NUMERIC) and hasAnyAncestor(isDialog())).assertIsSelected()
        captureScreen("goals-type-stacked")
        completedTasks.performClick()
        rule.waitForIdle()
        completedTasks.assertIsSelected()
        field(GoalsText.TARGET_TASKS).assertExists()
    }
}
