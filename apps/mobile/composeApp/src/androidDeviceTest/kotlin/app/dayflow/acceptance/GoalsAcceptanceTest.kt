package app.dayflow.acceptance

import android.util.Log
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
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
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

    /** A tap just under the status bar: outside the centred dialog's box. */
    private fun tapOutsideDialog() {
        val activity = rule.activity
        tapScreenAt(activity.window.decorView.width / 2f, activity.statusBarBottomPx() + 24 * activity.resources.displayMetrics.density)
        rule.waitForIdle()
    }

    private fun hasDialogText(text: String) = rule.onAllNodes(hasText(text) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()

    private val nameField = hasSetTextAction() and hasText(GoalsText.NAME) and hasAnyAncestor(isDialog())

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
        inDialog(GoalsText.CANCEL).performClick()
        noDialog()
        awaitFocused(hasText(GoalsText.EDIT_GOAL) and hasClickAction())

        // Changed and put back (the name retyped, the type switched and back): Back closes at once.
        editGoalButton().performClick()
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Fitness")
        inDialog(GoalsText.NUMERIC).performClick()
        inDialog(GoalsText.LINKED_TASKS).performClick()
        rule.waitForIdle()
        backUntil { rule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        assertTrue(!hasDialogText(PlannerText.DISCARD_TITLE))

        // Changed: a tap outside asks. The question names no goal and offers Keep editing, then Discard.
        editGoalButton().performClick()
        field(GoalsText.NAME).performTextClearance()
        field(GoalsText.NAME).performTextInput("Reading")
        tapOutsideDialog()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.DISCARD_TEXT).assertExists()
        inDialog(PlannerText.KEEP_EDITING).assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        captureScreen("goals-form-discard-question")

        // Back on the question keeps editing: every value stays and focus goes to Name.
        rule.pressSystemBack()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        assertEquals("Reading", rule.onNode(nameField).editableText())
        awaitFocused(nameField)

        // Cancel asks too; Keep editing returns to the form; the form survives the activity being recreated.
        inDialog(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.KEEP_EDITING).performClick()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        rule.recreateApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitUntil(10_000) { hasDialogText(GoalsText.SAVE) }
        assertEquals("Reading", rule.onNode(nameField).editableText(), "the typed name survives recreation")
        inDialog(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.recreateApp(fake, preferences = FakePlannerPreferences(), goals = goals)
        rule.waitUntil(10_000) { hasDialogText(PlannerText.DISCARD_TITLE) }

        // Discard: the form closes, nothing is saved, and focus goes back to Edit goal.
        inDialog(PlannerText.DISCARD).performClick()
        noDialog()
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
        rule.waitForIdle()
        field(GoalsText.NAME).performTextInput("Run")
        field(GoalsText.TARGET).performTextInput("50")

        // Saving: "Saving…", every control off, and Back or a tap outside does nothing.
        val gate = CompletableDeferred<Unit>()
        rule.runOnIdle {
            goals.gate = gate
            goals.failNext.add(IllegalStateException("scripted failure"))
        }
        inDialog(GoalsText.CREATE).performClick()
        rule.awaitText(GoalsText.SAVING)
        inDialog(GoalsText.SAVING).assertIsNotEnabled()
        inDialog(GoalsText.CANCEL).assertIsNotEnabled()
        // A disabled field has no SetText action, so it is found by its editable text.
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and hasText(GoalsText.NAME) and hasAnyAncestor(isDialog()))
            .assertIsNotEnabled()
        inDialog(GoalsText.LINKED_TASKS).assertIsNotEnabled()
        captureScreen("goals-form-saving")
        rule.pressSystemBack()
        rule.pressSystemBack()
        tapOutsideDialog()
        assertTrue(hasDialogText(GoalsText.SAVING), "the form stays while it saves")
        assertTrue(!hasDialogText(PlannerText.DISCARD_TITLE))

        // The save fails: the values stay, with the failure line, and focus moves to Save.
        gate.complete(Unit)
        rule.awaitText(GoalsText.SAVE_FAILED)
        inDialog(GoalsText.SAVE_FAILED).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals("Run", rule.onNode(nameField).editableText())
        assertEquals("50", field(GoalsText.TARGET).editableText())
        inDialog(GoalsText.CREATE).assertIsEnabled()
        awaitFocused(hasText(GoalsText.CREATE) and hasAnyAncestor(isDialog()))
        captureScreen("goals-form-save-failed")
        assertEquals(emptyList(), rule.runOnIdle { goals.stored })

        // Closing afterwards still asks; Keep editing, then Create saves once.
        rule.runOnIdle { goals.gate = null }
        inDialog(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        inDialog(PlannerText.KEEP_EDITING).performClick()
        rule.awaitNoText(PlannerText.DISCARD_TITLE)
        inDialog(GoalsText.CREATE).performClick()
        noDialog()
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
}
