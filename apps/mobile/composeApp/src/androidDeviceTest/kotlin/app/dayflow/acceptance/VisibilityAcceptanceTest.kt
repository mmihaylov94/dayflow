package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Show completed and category collapse on a device (V2 section 3, AC-CS34 to AC-CS43): the switch's role and state on both
 * headers, completed rows hidden and shown, header counts unchanged, and the collapse toggle with its stored choice.
 */
@RunWith(AndroidJUnit4::class)
class VisibilityAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val fake = FakeTaskOperations()
    private val preferences = FakePlannerPreferences()
    private val categories = FakeCategoryOperations(tasks = fake)
    private val week = currentWeek()
    private val done = Clock.System.now()

    private fun start() {
        fake.seed(
            testTask("open", title = "Open chore", category = TestCategories.WORK_TASKS, weekStart = week),
            testTask("done", title = "Done chore", category = TestCategories.WORK_TASKS, weekStart = week, completedAt = done),
            testTask("pile", title = "Backlog open", weekStart = null),
            testTask("pile-done", title = "Backlog finished", weekStart = null, completedAt = done),
        )
        rule.startApp(fake, categories, preferences)
        rule.waitForIdle()
    }

    private fun toggle() = rule.onNodeWithContentDescription(PlannerText.SHOW_COMPLETED_TASKS)

    private fun tab(label: String) = rule.onNode(isSelectable() and hasText(label))

    private fun exists(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** The Backlog's "Completed (N)" toggle, announced as "Completed, N tasks". */
    private fun completedSection() =
        rule.onAllNodes(hasContentDescription("Completed, ", substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun workHeader() = rule.onNode(
        hasContentDescription(TestCategories.WORK_TASKS.name, substring = true) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
    )

    @Test
    fun theSwitchIsOnByDefaultWithTheSwitchRoleOnTheWeeklyHeader() {
        start()

        toggle().assertIsOn()
        assertTrue(exists("Done chore"))
        captureScreen("visibility-weekly-on")
    }

    @Test
    fun turningItOffHidesCompletedRowsAndKeepsTheHeaderCount() {
        start()
        val before = workHeader().fetchSemanticsNode().config[SemanticsProperties.ContentDescription]

        toggle().performClick()
        rule.waitForIdle()

        toggle().assertIsOff()
        assertTrue(!exists("Done chore"), "the completed row is hidden")
        assertTrue(exists("Open chore"), "the unfinished row stays")
        assertEquals(before, workHeader().fetchSemanticsNode().config[SemanticsProperties.ContentDescription], "counts unchanged")
        assertEquals(listOf(false), preferences.showCompletedWrites)
        captureScreen("visibility-weekly-off")

        toggle().performClick()
        rule.waitForIdle()
        toggle().assertIsOn()
        assertTrue(exists("Done chore"))
    }

    @Test
    fun theChoiceIsSharedWithTheBacklogHeaderAndHidesItsCompletedSection() {
        start()
        toggle().performClick()
        rule.waitForIdle()

        tab(PlannerText.INBOX).performClick()
        rule.waitForIdle()

        toggle().assertIsOff()
        assertTrue(exists("Backlog open"))
        assertTrue(!exists("Backlog finished"))
        assertTrue(!completedSection(), "the whole Completed section is hidden")
        captureScreen("visibility-backlog-off")

        toggle().performClick()
        rule.waitForIdle()
        toggle().assertIsOn()
        assertTrue(completedSection(), "the section is back")
        tab(PlannerText.WEEKLY).performClick()
        rule.waitForIdle()
        toggle().assertIsOn()
    }

    @Test
    fun theCategoryHeaderCollapsesAndExpandsWithItsStateAnnounced() {
        start()
        workHeader().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, PlannerText.expansionState(true)))
        assertTrue(exists("Open chore"))

        workHeader().performClick()
        rule.waitForIdle()

        workHeader().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, PlannerText.expansionState(false)))
        assertTrue(!exists("Open chore"), "a collapsed category hides its rows")
        assertEquals(setOf(TestCategories.WORK_TASKS.id), preferences.collapsedCategories, "stored by id")
        captureScreen("visibility-collapsed")

        workHeader().performClick()
        rule.waitForIdle()
        assertTrue(exists("Open chore"))
        assertTrue(preferences.collapsedCategories.isEmpty())
    }
}
