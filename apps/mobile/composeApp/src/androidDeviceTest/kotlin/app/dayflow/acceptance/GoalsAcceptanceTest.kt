package app.dayflow.acceptance

import android.util.Log
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import app.dayflow.goals.ui.GoalsScreenTestTags
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.semantics.LiveRegionMode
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
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.dayflow.goals.GoalId
import app.dayflow.goals.ui.GoalsTestTags
import app.dayflow.goals.ui.GoalsText
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Goals on a device (V2 section 4, D-113): create a goal, link a task through the link sheet's search (its field
 * focused on open), see the progress, unlink it, and delete the goal while its task stays; and moving a task from
 * another goal asks first, Cancel keeping its goal and Move relinking it. F001: the details' Edit goal bar stays inside
 * the safe area (G1), link failures show inside the sheet (G2), and a changed goal form asks before it closes (G3).
 *
 * The Edit goal bar tests read the device as it is. Run them once per navigation mode and orientation, naming the
 * screenshot with `-e g1Shot <name>`: for example gesture navigation, 3-button navigation
 * (`cmd overlay enable com.android.internal.systemui.navbar.threebutton`) and landscape (`settings put system
 * accelerometer_rotation 0`, `settings put system user_rotation 1`), restoring each setting afterwards.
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

    /** The full-screen Create goal / Edit goal page (post-v2 smoke fixes AC6.4): it is a page, not a dialog. */
    private val inEditorPage = hasAnyAncestor(hasTestTag(GoalsScreenTestTags.EDITOR))

    private fun inEditor(text: String) = rule.onNode(hasText(text) and inEditorPage)

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label) and inEditorPage)

    private fun editorShown() = rule.onAllNodes(hasTestTag(GoalsScreenTestTags.EDITOR)).fetchSemanticsNodes().isNotEmpty()

    private fun hasEditorText(text: String) = rule.onAllNodes(hasText(text) and inEditorPage).fetchSemanticsNodes().isNotEmpty()

    private fun awaitEditor(title: String) {
        rule.waitUntil(10_000) { editorShown() }
        inEditor(title).assertExists()
    }

    private fun awaitEditorClosed() = rule.waitUntil(10_000) { !editorShown() }

    private val trash get() = rule.onNodeWithTag(PlannerTestTags.EDITOR_DELETE)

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
        // Scrolled to first: in landscape the Profile page's Goals row starts below the fold.
        rule.onNodeWithText(PlannerText.MENU_GOALS).performScrollTo().performClick()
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
        awaitEditor(GoalsText.CREATE_GOAL)
        rule.onAllNodesWithContentDescription(GoalsText.DELETE_GOAL).assertCountEquals(0)
        rule.onAllNodesWithTag(PlannerTestTags.EDITOR_DELETE).assertCountEquals(0)
        field(GoalsText.NAME).performTextInput("Fitness")
        inEditor(GoalsText.LINKED_TASKS).performClick()
        rule.waitForIdle()
        field(GoalsText.TARGET_TASKS).performTextInput("2")
        inEditor(GoalsText.CREATE).performClick()
        rule.awaitText("0 / 2 tasks completed")
        awaitEditorClosed()
        assertEquals("Fitness", goals.stored.single().name)
        // Create lands on the new goal's details, which have no Delete goal (AC6.6).
        rule.onAllNodesWithText(GoalsText.DELETE_GOAL).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(GoalsText.DELETE_GOAL).assertCountEquals(0)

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
        rule.onAllNodesWithText(GoalsText.DELETE_GOAL).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(GoalsText.DELETE_GOAL).assertCountEquals(0)
        editGoalButton().performClick()
        awaitEditor(GoalsText.EDIT_GOAL)
        trash.assertContentDescriptionEquals(GoalsText.DELETE_GOAL)
        trash.performClick()
        inDialog(GoalsText.deleteTitle("Fitness")).assertExists()
        inDialog(GoalsText.DELETE).performClick()
        rule.awaitText(GoalsText.GOAL_DELETED)
        awaitEditorClosed()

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
    fun atNarrowWidthAndLargeTextTheGoalTypeIsThreeRadioRows() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        awaitEditor(GoalsText.CREATE_GOAL)

        // "Completed tasks" no longer breaks mid-word in half the width: each kind is a full-width radio row instead.
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val completedTasks = rule.onNode(radio and hasText(GoalsText.LINKED_TASKS) and inEditorPage)
        rule.onNode(radio and hasText(GoalsText.NUMERIC) and inEditorPage).assertIsSelected()
        captureScreen("goals-type-stacked")
        completedTasks.performScrollTo().performClick()
        rule.waitForIdle()
        completedTasks.assertIsSelected()
        field(GoalsText.TARGET_TASKS).assertExists()
        val outcome = rule.onNode(radio and hasText(GoalsText.OUTCOME) and inEditorPage)
        outcome.performScrollTo().performClick()
        rule.waitForIdle()
        outcome.assertIsSelected()
        field(GoalsText.PLAN).assertExists()
    }

    @Test
    fun anOutcomeGetsATaskThatIsDoneBeforeTheGoalIsAchieved() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        awaitEditor(GoalsText.CREATE_GOAL)
        inEditor(GoalsText.OUTCOME).performScrollTo().performClick()
        rule.waitForIdle()
        field(GoalsText.TITLE).performTextInput("Find a job")
        rule.onNodeWithContentDescription("Set target date").performScrollTo().performClick()
        inDialog(PlannerText.USE_DATE).performClick()
        rule.waitUntil(10_000) { hasEditorText(GoalsText.CHANGE) }
        inEditor(GoalsText.CREATE).performClick()
        rule.awaitText("Due today")
        rule.awaitText(GoalsText.NO_TASKS)
        captureScreen("goals-outcome-empty")

        val goal = goals.stored.single().id
        fake.seed(testTask("cv", title = "Write the CV", weekStart = week, goalId = goal))
        rule.awaitText("0 of 1 task completed")
        rule.onNodeWithContentDescription(PlannerText.completionLabel("Write the CV", false)).performScrollTo().performClick()
        rule.awaitText("1 of 1 task completed")
        assertEquals(app.dayflow.goals.GoalStatus.ACTIVE, goals.stored.single().status)
        rule.onNode(hasText(GoalsText.MARK_ACHIEVED) and hasClickAction()).performScrollTo().performClick()
        rule.awaitText(GoalsText.REOPEN)
        captureScreen("goals-outcome-achieved")
    }

    // G1: the Edit goal bar

    @Test
    fun theEditGoalBarStaysInsideTheSafeArea() = checkEditGoalBar("goals-edit-bar")

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun theEditGoalBarStaysInsideTheSafeAreaAtNarrowWidthAndLargeText() = checkEditGoalBar("goals-edit-bar-360dp-200pct")

    /**
     * Opens a goal with enough linked tasks to scroll and checks the Edit goal button: inside the system bars and the
     * display cutout on every side, at least 48 dp high, the full content width up to the list's maximum. Screenshot
     * [name] plus the `g1Shot` argument.
     */
    private fun checkEditGoalBar(name: String) {
        goals.seed(testGoal("fitness", name = "Fitness", target = "12"))
        fake.seed(*(1..10).map { testTask("t$it", title = "Task $it", weekStart = week, goalId = GoalId("fitness")) }.toTypedArray())
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 12 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 12 tasks completed")).performClick()
        rule.awaitText("0 / 12 tasks completed")
        val edit = rule.onNode(hasText(GoalsText.EDIT_GOAL) and hasClickAction())
        val bounds = edit.fetchSemanticsNode().boundsInWindow
        val activity = rule.activity
        val safe = activity.safeDrawingInsetsPx()
        val width = activity.window.decorView.width
        val height = activity.window.decorView.height
        val density = activity.resources.displayMetrics.density
        val shot = "$name-" + (InstrumentationRegistry.getArguments().getString("g1Shot") ?: "device")
        Log.i(ACCEPTANCE_TAG, "$shot window=${width}x$height safe=$safe editGoal=$bounds density=$density")
        captureScreen(shot)
        assertTrue(bounds.bottom <= height - safe.bottom + 0.5f, "Edit goal ($bounds) ends above the navigation bar ($safe)")
        assertTrue(bounds.left >= safe.left - 0.5f, "Edit goal ($bounds) starts right of the left inset ($safe)")
        assertTrue(bounds.right <= width - safe.right + 0.5f, "Edit goal ($bounds) ends left of the right inset ($safe)")
        edit.assertTouchTargetIsAtLeast(48f, density)
        assertTrue(bounds.height >= 48f * density - 0.5f, "Edit goal is at least 48 dp high: $bounds")
        val content = minOf(width - safe.left - safe.right, (640 * density).toInt())
        assertTrue(bounds.width >= content - 32 * density - 1f, "Edit goal is full width ($bounds, content $content)")
    }

    // G3: unsaved-change protection

    private fun editGoalButton() = rule.onNode(hasText(GoalsText.EDIT_GOAL) and hasClickAction() and !hasAnyAncestor(isDialog()))

    private fun noDialog() = rule.waitUntil(10_000) { rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }

    private fun awaitFocused(matcher: SemanticsMatcher) = rule.waitUntil(10_000) {
        rule.onAllNodes(matcher and isFocused()).fetchSemanticsNodes().isNotEmpty()
    }

    /** Back that reaches the dialog: a first Back only hides the keyboard when it shows, so Back again until [done]. */
    private fun backUntil(done: () -> Boolean) {
        rule.pressSystemBack()
        if (!done()) rule.pressSystemBack()
        rule.waitUntil(10_000, done)
    }

    private fun hasDialogText(text: String) = rule.onAllNodes(hasText(text) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()

    private val nameField = hasSetTextAction() and hasText(GoalsText.NAME) and inEditorPage

    /**
     * Hides the soft keyboard without a Back press and waits until it is gone, so the next system Back reaches the app
     * (DF4: a Back that lands on the keyboard after text typed through semantics actions made the field's reading
     * unreliable; what is checked here is the app's Back, not the keyboard's).
     */
    private fun hideKeyboard() {
        rule.runOnIdle {
            val window = rule.activity.window
            // Safe call: older androidx.core versions typed this as nullable.
            WindowCompat.getInsetsController(window, window.decorView)?.hide(WindowInsetsCompat.Type.ime())
        }
        rule.waitUntil(10_000) { !rule.activity.imeVisible() }
        rule.waitForIdle()
    }

    /** The Name field shows [expected], given time to settle after a dialog or a recreation; [why] names the step. */
    private fun assertNameShows(expected: String, why: String) {
        runCatching { rule.waitUntil(5_000) { rule.onNode(nameField).editableText() == expected } }
        assertEquals(expected, rule.onNode(nameField).editableText(), why)
    }

    @Test
    fun aChangedGoalFormAsksBeforeClosingKeepsItsValuesAndDiscardSavesNothing() {
        goals.seed(testGoal("fitness", name = "Fitness", target = "3"))
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 3 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 3 tasks completed")).performClick()
        rule.awaitText("0 / 3 tasks completed")

        // Unchanged: Cancel closes at once, and focus goes back to Edit goal.
        editGoalButton().performClick()
        field(GoalsText.NAME).assertExists()
        inEditor(GoalsText.CANCEL).performClick()
        awaitEditorClosed()
        awaitFocused(hasText(GoalsText.EDIT_GOAL) and hasClickAction())

        // Changed and put back (the name retyped, the type switched and back): Back closes at once.
        editGoalButton().performClick()
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Fitness")
        inEditor(GoalsText.NUMERIC).performClick()
        inEditor(GoalsText.LINKED_TASKS).performClick()
        rule.waitForIdle()
        backUntil { !editorShown() }
        assertTrue(!hasDialogText(PlannerText.DISCARD_TITLE))

        // Changed: Back asks. The question names no goal and offers Keep editing, then Discard.
        editGoalButton().performClick()
        awaitEditor(GoalsText.EDIT_GOAL)
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Reading")
        assertNameShows("Reading", "typed")
        hideKeyboard()
        rule.pressSystemBack()
        rule.waitUntil(10_000) { hasDialogText(PlannerText.DISCARD_TITLE) }
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.DISCARD_TEXT).assertExists()
        inDialog(PlannerText.KEEP_EDITING).assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        captureScreen("goals-form-discard-question")

        // Back on the question keeps editing: every value stays and focus goes to Name.
        rule.pressSystemBack()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        assertNameShows("Reading", "Keep editing (Back on the question) keeps the typed name")
        awaitFocused(nameField)

        // Cancel asks too; Keep editing returns to the form; the form survives the activity being recreated.
        inEditor(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.KEEP_EDITING).performClick()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        rule.recreateApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitUntil(10_000) { hasEditorText(GoalsText.SAVE) }
        assertNameShows("Reading", "the typed name survives recreation")
        inEditor(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.recreateApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitUntil(10_000) { hasDialogText(PlannerText.DISCARD_TITLE) }

        // Discard: the form closes, nothing is saved, and focus goes back to Edit goal.
        inDialog(PlannerText.DISCARD).performClick()
        awaitEditorClosed()
        assertEquals("Fitness", rule.runOnIdle { goals.stored.single().name })
        rule.awaitText("0 / 3 tasks completed")
        awaitFocused(hasText(GoalsText.EDIT_GOAL) and hasClickAction())
    }

    @Test
    fun whileTheGoalSavesTheFormIsLockedAndAFailedSaveKeepsTheValuesWithFocusOnSave() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        awaitEditor(GoalsText.CREATE_GOAL)
        field(GoalsText.NAME).performTextInput("Run")
        field(GoalsText.TARGET).performTextInput("50")

        // Saving: "Saving…", every control off, and Back or a tap outside does nothing.
        val gate = CompletableDeferred<Unit>()
        rule.runOnIdle {
            goals.gate = gate
            goals.failNext.add(IllegalStateException("scripted failure"))
        }
        inEditor(GoalsText.CREATE).performClick()
        rule.awaitText(GoalsText.SAVING)
        inEditor(GoalsText.SAVING).assertIsNotEnabled()
        inEditor(GoalsText.CANCEL).assertIsNotEnabled()
        // A disabled field has no SetText action, so it is found by its editable text.
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and hasText(GoalsText.NAME) and inEditorPage)
            .assertIsNotEnabled()
        inEditor(GoalsText.LINKED_TASKS).assertIsNotEnabled()
        captureScreen("goals-form-saving")
        rule.pressSystemBack()
        rule.pressSystemBack()
        trash.assertDoesNotExist() // a Create goal page has no Delete goal
        assertTrue(hasEditorText(GoalsText.SAVING), "the form stays while it saves")
        assertTrue(!hasDialogText(PlannerText.DISCARD_TITLE))

        // The save fails: the values stay, with the failure line, and focus moves to Save.
        gate.complete(Unit)
        rule.awaitText(GoalsText.SAVE_FAILED)
        inEditor(GoalsText.SAVE_FAILED).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals("Run", rule.onNode(nameField).editableText())
        assertEquals("50", field(GoalsText.TARGET).editableText())
        inEditor(GoalsText.CREATE).assertIsEnabled()
        awaitFocused(hasText(GoalsText.CREATE) and inEditorPage)
        captureScreen("goals-form-save-failed")
        assertEquals(emptyList(), rule.runOnIdle { goals.stored })

        // Closing afterwards still asks; Keep editing, then Create saves once.
        rule.runOnIdle { goals.gate = null }
        inEditor(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.KEEP_EDITING).performClick()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        inEditor(GoalsText.CREATE).performClick()
        awaitEditorClosed()
        assertEquals(listOf("Run"), rule.runOnIdle { goals.stored.map { it.name } })
    }

    /** The "Lap NN" rows the link sheet's results currently compose (on screen or just beside it). */
    private fun composedLaps(): Set<String> = (1..24).map { "Lap %02d".format(it) }.filter { title ->
        rule.onAllNodes(hasContentDescription(title, substring = true) and hasAnyAncestor(hasTestTag(GoalsTestTags.LINK_RESULTS)))
            .fetchSemanticsNodes().isNotEmpty()
    }.toSet()

    @Test
    fun aLinkFailureAndItsRetryKeepTheSearchTheActiveFilterAndTheScrollPosition() {
        goals.seed(testGoal("fitness", name = "Fitness", target = "30"))
        fake.seed(
            *(1..24).map { testTask("lap$it", title = "Lap %02d".format(it), weekStart = week) }.toTypedArray(),
            testTask("lapdone", title = "Lap done", weekStart = week, completedAt = Clock.System.now()),
        )
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 30 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 30 tasks completed")).performClick()
        rule.awaitText("0 / 30 tasks completed")
        openLinkSheetFocused()
        linkSearchField().performTextInput("lap")
        awaitDescription("Link Lap 01")

        // An active filter: Status Incomplete hides the completed lap.
        rule.onNodeWithTag(GoalsTestTags.LINK_SEARCH_FILTERS).performClick()
        rule.waitForIdle()
        rule.onNode(hasText(PlannerText.STATUS_INCOMPLETE) and hasAnyAncestor(hasTestTag(PlannerTestTags.SEARCH_FILTER_SHEET))).performClick()
        rule.waitForIdle()
        backUntil { rule.onAllNodes(hasTestTag(PlannerTestTags.SEARCH_FILTER_SHEET)).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription(PlannerText.filtersLabel(1)).assertExists()
        rule.waitUntil(10_000) { rule.onAllNodes(hasContentDescription("Lap done", substring = true)).fetchSemanticsNodes().isEmpty() }

        // A scroll position well below the top.
        val top = composedLaps()
        repeat(3) {
            rule.onNodeWithTag(GoalsTestTags.LINK_RESULTS).performTouchInput { swipeUp() }
            rule.waitForIdle()
        }
        val scrolled = composedLaps()
        assertTrue(scrolled.isNotEmpty() && scrolled.intersect(top).isEmpty(), "scrolled away from the top: $top -> $scrolled")
        val target = scrolled.sorted()[scrolled.size / 2]

        fun assertKept(stage: String) {
            assertEquals("lap", linkSearchField().editableText(), "search text kept $stage")
            rule.onNodeWithContentDescription(PlannerText.filtersLabel(1)).assertExists()
            assertTrue(rule.onAllNodes(hasContentDescription("Lap done", substring = true)).fetchSemanticsNodes().isEmpty(), "filter kept $stage")
            val now = composedLaps()
            assertTrue(now.intersect(top).isEmpty() && target in now, "scroll kept $stage: $top / $scrolled -> $now")
        }

        // The failure notice keeps all three.
        rule.runOnIdle { goals.failNext.add(IllegalStateException("scripted failure")) }
        rule.onNode(hasContentDescription("Link $target", substring = true)).performClick()
        rule.awaitText("Couldn't link “$target”.")
        assertKept("with the notice")
        captureScreen("goals-link-failure-filter-scroll")

        // Retry links it and keeps them still.
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_RETRY).performClick()
        rule.waitUntil(10_000) { rule.runOnIdle { fake.tasks.single { it.title == target }.goalId } == GoalId("fitness") }
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag(GoalsTestTags.LINK_NOTICE)).fetchSemanticsNodes().isEmpty() }
        assertKept("after Retry")
        assertEquals(2, rule.runOnIdle { goals.linkCalls.size }, "the failed write and one retry")
    }

    @Test
    fun linkFailuresShowInsideTheSheetWithRetryDismissAndAMissingTask() {
        goals.seed(testGoal("fitness", name = "Fitness", target = "3"))
        fake.seed(
            testTask("run", title = "Run 5 km", weekStart = week),
            testTask("read", title = "Read a chapter", weekStart = null),
        )
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 3 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 3 tasks completed")).performClick()
        rule.awaitText("0 / 3 tasks completed")
        openLinkSheetFocused()
        linkSearchField().performTextInput("run")
        awaitDescription("Link Run 5 km")
        val notice = rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE)
        val failure = "Couldn't link “Run 5 km”."

        // A failed write shows in the sheet, announced politely, with a 48 dp Retry; nothing is linked.
        rule.runOnIdle { goals.failNext.add(IllegalStateException("scripted failure")) }
        rule.onNode(hasContentDescription("Link Run 5 km", substring = true)).performClick()
        rule.awaitText(failure)
        notice.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val density = rule.activity.resources.displayMetrics.density
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_RETRY).assertTouchTargetIsAtLeast(48f, density)
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_DISMISS).assertTouchTargetIsAtLeast(48f, density)
        captureScreen("goals-link-failure-notice")
        assertNull(rule.runOnIdle { fake.tasks.single { it.title == "Run 5 km" }.goalId })

        // Retry fails again: the notice stays, and exactly one more write ran.
        rule.runOnIdle { goals.failNext.add(IllegalStateException("scripted failure again")) }
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_RETRY).performClick()
        rule.waitUntil(10_000) { rule.runOnIdle { goals.linkCalls.size } == 2 }
        rule.awaitText(failure)

        // Dismiss: the notice goes, nothing is written, and the search is kept.
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_DISMISS).performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag(GoalsTestTags.LINK_NOTICE)).fetchSemanticsNodes().isEmpty() }
        assertEquals(2, rule.runOnIdle { goals.linkCalls.size })
        assertEquals("run", linkSearchField().editableText())

        // Fail once more, then Retry succeeds: linked here, once.
        rule.runOnIdle { goals.failNext.add(IllegalStateException("scripted failure")) }
        rule.onNode(hasContentDescription("Link Run 5 km", substring = true)).performClick()
        rule.awaitText(failure)
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_RETRY).performClick()
        awaitDescription(GoalsText.LINKED_TO_THIS_GOAL)
        rule.onAllNodes(hasTestTag(GoalsTestTags.LINK_NOTICE)).assertCountEquals(0)
        assertEquals(4, rule.runOnIdle { goals.linkCalls.size })
        assertEquals(goals.stored.single().id, rule.runOnIdle { fake.tasks.single { it.title == "Run 5 km" }.goalId })
        assertEquals("run", linkSearchField().editableText(), "the search is kept throughout")

        // A task deleted while its link waits: "That task or goal no longer exists." in the sheet, with no Retry.
        linkSearchField().performTextClearance()
        linkSearchField().performTextInput("chapter")
        awaitDescription("Link Read a chapter")
        val gate = CompletableDeferred<Unit>()
        rule.runOnIdle { goals.gate = gate }
        rule.onNode(hasContentDescription("Link Read a chapter", substring = true)).performClick()
        rule.runOnIdle { runBlocking { fake.deleteTask(app.dayflow.task.TaskId("read"), app.dayflow.task.ChangeScope.THIS_OCCURRENCE) } }
        gate.complete(Unit)
        rule.awaitText(GoalsText.LINK_TARGET_MISSING)
        rule.onAllNodes(hasTestTag(GoalsTestTags.LINK_NOTICE_RETRY)).assertCountEquals(0)
        captureScreen("goals-link-missing-task-notice")
        rule.runOnIdle { goals.gate = null }
        rule.onNodeWithTag(GoalsTestTags.LINK_NOTICE_DISMISS).performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag(GoalsTestTags.LINK_NOTICE)).fetchSemanticsNodes().isEmpty() }
    }

    // Post-v2 smoke fixes (AC6.4 to AC6.9): the full-screen goal editor and Delete goal at the top right of Edit goal.

    private fun seedFitness(vararg extra: app.dayflow.task.Task) {
        goals.seed(testGoal("fitness", name = "Fitness", target = "3"))
        fake.seed(*extra)
    }

    private fun openFitnessDetails() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 3 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 3 tasks completed")).performClick()
        rule.awaitText("0 / 3 tasks completed")
    }

    private fun openEditGoal() {
        editGoalButton().performClick()
        awaitEditor(GoalsText.EDIT_GOAL)
    }

    private fun linkedRun() = testTask("run", title = "Run 5 km", weekStart = week, goalId = GoalId("fitness"))

    private val failedDelete = "Couldn't delete “Fitness”."

    @Test
    fun createOpensAFullScreenPageWithNoDeleteAndACleanCancelClosesAtOnce() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        rule.awaitText(GoalsText.EMPTY)

        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        awaitEditor(GoalsText.CREATE_GOAL)

        rule.onNodeWithTag(GoalsScreenTestTags.EDITOR).assertIsDisplayed()
        assertTrue(rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty(), "the editor is a page, not a dialog")
        inEditor(GoalsText.CANCEL).assertExists()
        inEditor(GoalsText.CREATE).assertExists()
        rule.onAllNodesWithTag(PlannerTestTags.EDITOR_DELETE).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(GoalsText.DELETE_GOAL).assertCountEquals(0)
        captureScreen("goals-create-page")

        inEditor(GoalsText.CANCEL).performClick()
        awaitEditorClosed()
        assertTrue(!hasDialogText(PlannerText.DISCARD_TITLE), "a clean form closes without asking")
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription(GoalsText.NEW_GOAL) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(emptyList(), goals.stored)
    }

    @Test
    fun aDirtyCreateAsksOnTheTopBarBackAndDiscardWritesNothing() {
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        awaitEditor(GoalsText.CREATE_GOAL)

        field(GoalsText.NAME).performTextInput("Draft")
        rule.onNode(hasContentDescription(PlannerText.BACK) and inEditorPage).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.DISCARD).performClick()

        awaitEditorClosed()
        assertEquals(emptyList(), goals.stored)
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription(GoalsText.NEW_GOAL) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun editOpensTheEditGoalPageWithATopBarDeleteAndSaveReturnsToTheDetails() {
        seedFitness()
        openFitnessDetails()
        rule.onAllNodesWithTag(GoalsScreenTestTags.DETAIL_LIST).assertCountEquals(1)
        rule.onAllNodesWithContentDescription(GoalsText.DELETE_GOAL).assertCountEquals(0)

        openEditGoal()

        trash.assertIsDisplayed()
        trash.assertContentDescriptionEquals(GoalsText.DELETE_GOAL)
        trash.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        captureScreen("goals-edit-page")
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Fitness plan")
        inEditor(GoalsText.SAVE).performClick()
        awaitEditorClosed()

        assertEquals("Fitness plan", rule.runOnIdle { goals.stored.single().name })
        rule.onAllNodesWithTag(GoalsScreenTestTags.DETAIL_LIST).assertCountEquals(1)
        rule.onNodeWithText("Fitness plan").assertExists()
        awaitFocused(hasText(GoalsText.EDIT_GOAL) and hasClickAction())
    }

    @Test
    fun cancellingTheDeleteConfirmationKeepsTheEditsAndBackThenAsksToDiscard() {
        seedFitness(linkedRun())
        openFitnessDetails()
        openEditGoal()
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Fitness plan")

        trash.performClick()
        // The question names the saved goal, not the unsaved edit.
        rule.awaitText(GoalsText.deleteTitle("Fitness"))
        inDialog(GoalsText.DELETE_TEXT).assertExists()
        inDialog(GoalsText.CANCEL).performClick()
        rule.awaitNoText(GoalsText.deleteTitle("Fitness"))

        assertTrue(editorShown(), "the editor stays")
        assertEquals("Fitness plan", rule.onNode(hasSetTextAction() and hasText(GoalsText.NAME) and inEditorPage).editableText())
        assertEquals(0, rule.runOnIdle { goals.deleteCalls }, "Cancel deletes nothing")
        assertEquals("Fitness", rule.runOnIdle { goals.stored.single().name })

        backUntil { hasDialogText(PlannerText.DISCARD_TITLE) }
        inDialog(PlannerText.KEEP_EDITING).performClick()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        assertTrue(editorShown())
    }

    @Test
    fun backClosesTheDeleteConfirmationFirstThenAsksToDiscardTheEdits() {
        seedFitness()
        openFitnessDetails()
        openEditGoal()
        field(GoalsText.NAME).performTextInput("!")

        trash.performClick()
        rule.awaitText(GoalsText.deleteTitle("Fitness"))
        backUntil { !hasDialogText(GoalsText.deleteTitle("Fitness")) }
        assertTrue(editorShown(), "the first Back closed only the confirmation")
        assertTrue(!hasDialogText(PlannerText.DISCARD_TITLE), "no discard question is stacked on the confirmation")

        backUntil { hasDialogText(PlannerText.DISCARD_TITLE) }
        inDialog(PlannerText.DISCARD).performClick()
        awaitEditorClosed()
        assertEquals("Fitness", rule.runOnIdle { goals.stored.single().name })
        assertEquals(0, rule.runOnIdle { goals.deleteCalls })
    }

    @Test
    fun deletingFromEditGoalUnlinksTheTaskShowsTheListAndAnnouncesGoalDeleted() {
        seedFitness(linkedRun())
        openFitnessDetails()
        openEditGoal()

        trash.performClick()
        rule.awaitText(GoalsText.deleteTitle("Fitness"))
        inDialog(GoalsText.DELETE).performClick()
        rule.awaitText(GoalsText.GOAL_DELETED)
        awaitEditorClosed()

        assertEquals(emptyList(), rule.runOnIdle { goals.stored })
        rule.awaitText(GoalsText.EMPTY)
        rule.onAllNodesWithTag(GoalsScreenTestTags.DETAIL_LIST).assertCountEquals(0)
        val task = rule.runOnIdle { fake.tasks.single { it.title == "Run 5 km" } }
        assertNull(task.goalId, "the link is removed")
        assertEquals(1, rule.runOnIdle { fake.tasks.size }, "the task stays in the planner")
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasContentDescription(GoalsText.NEW_GOAL) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun theDetailsScrollPositionSurvivesOpeningAndClosingTheEditor() {
        // R2 test gap 7 (AC6.8): the editor replaces the details, which keep their place in the linked tasks.
        goals.seed(testGoal("fitness", name = "Fitness", target = "30"))
        fake.seed(*(1..20).map { testTask("t$it", title = "Task %02d".format(it), weekStart = week, goalId = GoalId("fitness")) }.toTypedArray())
        rule.startApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitForIdle()
        openGoals()
        awaitDescription("Fitness, 0 / 30 tasks completed")
        rule.onNode(hasContentDescription("Fitness, 0 / 30 tasks completed")).performClick()
        rule.awaitText("0 / 30 tasks completed")

        fun composed(title: String) = rule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()

        // Items 0 to 3 are the goal's header, progress, buttons and "To do"; item n + 3 is "Task n".
        rule.onNodeWithTag(GoalsScreenTestTags.DETAIL_LIST).performScrollToIndex(21)
        rule.waitForIdle()
        assertTrue(composed("Task 18"), "scrolled to Task 18")
        assertTrue(!composed("Task 01") && !composed("0 / 30 tasks completed"), "the top is scrolled away")

        openEditGoal()
        rule.onAllNodesWithTag(GoalsScreenTestTags.DETAIL_LIST).assertCountEquals(0)
        inEditor(GoalsText.CANCEL).performClick()
        awaitEditorClosed()
        awaitFocused(hasText(GoalsText.EDIT_GOAL) and hasClickAction())

        rule.onAllNodesWithTag(GoalsScreenTestTags.DETAIL_LIST).assertCountEquals(1)
        assertTrue(composed("Task 18"), "the details still show Task 18")
        assertTrue(!composed("Task 01") && !composed("0 / 30 tasks completed"), "the details did not jump back to the top")
        captureScreen("goals-detail-scroll-kept")
    }

    @Test
    fun aFailedDeleteKeepsTheEditorAndItsEditsAndRetrySucceeds() {
        seedFitness(linkedRun())
        openFitnessDetails()
        openEditGoal()
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Fitness plan")
        rule.runOnIdle { goals.failNext.add(IllegalStateException("scripted failure")) }

        trash.performClick()
        rule.awaitText(GoalsText.deleteTitle("Fitness"))
        inDialog(GoalsText.DELETE).performClick()
        rule.awaitText(failedDelete)

        assertTrue(editorShown(), "a failed delete keeps the editor")
        assertEquals("Fitness plan", rule.onNode(hasSetTextAction() and hasText(GoalsText.NAME) and inEditorPage).editableText())
        assertEquals(1, rule.runOnIdle { goals.deleteCalls })
        assertEquals(1, rule.runOnIdle { goals.stored.size })
        captureScreen("goals-delete-failed")

        rule.onNodeWithText(GoalsText.RETRY).performClick()
        rule.awaitText(GoalsText.GOAL_DELETED)
        awaitEditorClosed()

        assertEquals(2, rule.runOnIdle { goals.deleteCalls }, "one retry")
        assertEquals(emptyList(), rule.runOnIdle { goals.stored })
        assertNull(rule.runOnIdle { fake.tasks.single().goalId })
        rule.awaitText(GoalsText.EMPTY)
    }
}
