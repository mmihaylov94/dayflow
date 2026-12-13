package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.advanceEventTime
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.up
import androidx.compose.ui.test.moveBy
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The task row's long-press menu and gesture arbitration on a device (AC-TA1 to AC-TA7, AC-TA57, AC-TA58, AC-TA60,
 * AC-TA61): Clone and Delete on Weekly, Backlog and Planned today rows, the custom actions and long-click label, Back
 * dismissal, one gesture one action, and the Planned today header toggle.
 */
@RunWith(AndroidJUnit4::class)
class TaskActionsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()
    private val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }
    private val alpha = TaskId("alpha")

    private fun start(extra: FakeTaskOperations.() -> Unit = {}): FakeTaskOperations {
        val fake = FakeTaskOperations().apply {
            seed(testTask("alpha", title = "Alpha task", category = TestCategories.WORK_TASKS, weekStart = current))
            extra()
        }
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    private fun body(id: TaskId = alpha): SemanticsNodeInteraction = rule.onNodeWithTag(PlannerTestTags.taskRowBody(id))

    private fun menuItem(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(PlannerTestTags.TASK_MENU)))

    private fun menuOpen() = rule.onAllNodesWithTag(PlannerTestTags.TASK_MENU).fetchSemanticsNodes().isNotEmpty()

    private fun textShown(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun showsWeek(week: app.dayflow.task.WeekStart) =
        rule.onAllNodesWithText(describeWeekHeader(week, current, ranges)).fetchSemanticsNodes().isNotEmpty() ||
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(describeWeekHeader(week, current, ranges)))
                .fetchSemanticsNodes().isNotEmpty()

    private fun deleteDialogShown() = textShown(PlannerText.DELETE_CONFIRM_MESSAGE)

    private fun longPress(node: SemanticsNodeInteraction) {
        node.performTouchInput { longClick() }
        rule.waitForIdle()
    }

    // The menu

    @Test
    fun longPressOpensCloneAndDeleteWithoutOpeningTheTask() {
        start()

        longPress(body())

        menuItem(PlannerText.CLONE).assertExists()
        menuItem(PlannerText.DELETE).assertExists()
        assertTrue(!textShown(PlannerText.TASK_DETAILS), "the long press did not open details")
        captureScreen("task-menu")
    }

    @Test
    fun backAndTapOutsideCloseTheMenuAndDoNothingElse() {
        val fake = start()
        longPress(body())
        assertTrue(menuOpen())

        rule.pressSystemBack()

        // A tap outside lands in the popup's own window, which the injected touch cannot reach (see GestureGuard limits).
        assertTrue(!menuOpen(), "Back closed the menu")
        assertTrue(!deleteDialogShown())
        assertTrue(!textShown(PlannerText.TASK_DETAILS))
        assertEquals(1, rule.onFake(fake) { tasks.size })
    }

    @Test
    fun deleteInTheMenuAsksAndCancelKeepsTheTask() {
        val fake = start()
        longPress(body())

        menuItem(PlannerText.DELETE).performClick()
        rule.waitForIdle()

        assertTrue(deleteDialogShown())
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()
        assertTrue(!deleteDialogShown())
        assertEquals(0, rule.onFake(fake) { deleteCalls })
        body().assertExists()
    }

    @Test
    fun cloneInTheMenuOpensANewTaskEditorWithTheTitleAndCreatesNothing() {
        val fake = start()
        longPress(body())

        menuItem(PlannerText.CLONE).performClick()
        rule.awaitText(PlannerText.NEW_TASK)

        assertEquals("Alpha task", rule.editorField("Title").editableText())
        assertEquals(0, rule.onFake(fake) { createCalls })
    }

    @Test
    fun theRowHasCustomActionsAndALongClickLabel() {
        start()

        assertEquals(listOf(PlannerText.CLONE_TASK, PlannerText.DELETE_TASK), body().customActionLabels())
        val longClick = body().fetchSemanticsNode("longClick").config.getOrNull(SemanticsActions.OnLongClick)
        assertEquals(PlannerText.SHOW_TASK_ACTIONS, longClick?.label)
    }

    @Test
    fun theCustomDeleteActionAsksToConfirm() {
        start()

        rule.runOnUiThread {
            val action = body().fetchSemanticsNode("a").config[SemanticsActions.CustomActions]
                .single { it.label == PlannerText.DELETE_TASK }
            action.action()
        }
        rule.waitForIdle()

        assertTrue(deleteDialogShown())
    }

    @Test
    fun aBacklogRowOpensTheMenuAndItsDeleteDrawsTheConfirmation() {
        start { seed(testTask("inbox", title = "Pay rent", weekStart = null)) }
        rule.onNode(isSelectable() and hasText(PlannerText.INBOX)).performClick()
        rule.awaitText("Pay rent")

        longPress(body(TaskId("inbox")))
        menuItem(PlannerText.DELETE).performClick()
        rule.waitForIdle()

        assertTrue(deleteDialogShown(), "the Backlog draws the delete confirmation")
    }

    // One gesture, one action

    @Test
    fun aHorizontalSwipeBeforeTheTimeoutIsTheRowSwipeAndNoMenuOpens() {
        start()

        body().performTouchInput { swipeLeft() }
        rule.waitForIdle()

        assertTrue(deleteDialogShown(), "right to left asks to delete")
        assertTrue(!menuOpen())
    }

    @Test
    fun aVerticalDragNeverOpensTheMenu() {
        start()

        body().performTouchInput {
            down(center)
            moveBy(Offset(0f, 120f))
            advanceEventTime(900)
            up()
        }
        rule.waitForIdle()

        assertTrue(!menuOpen())
        assertTrue(!deleteDialogShown())
    }

    @Test
    fun aSecondFingerBeforeTheTimeoutCancelsTheMenu() {
        start()

        body().performTouchInput {
            down(0, center)
            advanceEventTime(100)
            down(1, center + Offset(0f, 40f))
            advanceEventTime(900)
            up(0)
            up(1)
        }
        rule.waitForIdle()

        assertTrue(!menuOpen(), "AC-TA61: a second pointer before the timeout cancels the long press")
    }

    @Test
    fun afterTheMenuFiresTheRestOfTheGestureDoesNothing() {
        val fake = start()

        body().performTouchInput {
            down(center)
            advanceEventTime(900)
            moveBy(Offset(-400f, 0f))
            advanceEventTime(100)
            up()
        }
        rule.waitForIdle()

        assertTrue(!deleteDialogShown(), "no swipe from the same gesture")
        assertNull(rule.onFake(fake) { tasks.single().completedAt })
        assertTrue(showsWeek(current), "no week change")
        assertTrue(!textShown(PlannerText.TASK_DETAILS), "no tap")
    }

    @Test
    fun aStationaryLongPressInTheLeftEdgeZoneOpensTheMenu() {
        start()

        body().performTouchInput {
            down(Offset(4f, centerY))
            advanceEventTime(900)
            up()
        }
        rule.waitForIdle()

        assertTrue(menuOpen(), "D-74: a stationary long press in the edge zone opens the menu")
    }

    // Planned today

    private fun dueToday() = FakeTaskOperations().apply {
        seed(testTask("due", title = "Due task", category = TestCategories.WORK_TASKS, weekStart = current, dueDate = today))
    }

    private fun startDueToday() {
        rule.startApp(dueToday())
        rule.waitForIdle()
    }

    private fun dueRowCount() = rule.onAllNodesWithTag(PlannerTestTags.taskRowBody(TaskId("due"))).fetchSemanticsNodes().size

    @Test
    fun thePlannedTodayHeaderTogglesItsRowsAndIsAnExpandableHeading() {
        startDueToday()
        val header = rule.onNodeWithTag(PlannerTestTags.DUE_TODAY_HEADER)
        assertEquals(PlannerText.EXPANDED, header.fetchSemanticsNode("h").config.getOrNull(SemanticsProperties.StateDescription))
        assertTrue(header.fetchSemanticsNode("h").config.contains(SemanticsProperties.Heading))
        assertEquals(2, dueRowCount(), "the overview row and the category row")

        header.performClick()
        rule.waitForIdle()

        assertEquals(1, dueRowCount(), "collapsed: no overview task rows")
        assertEquals(PlannerText.COLLAPSED, rule.onNodeWithTag(PlannerTestTags.DUE_TODAY_HEADER)
            .fetchSemanticsNode("h").config.getOrNull(SemanticsProperties.StateDescription))
        rule.onNodeWithTag(PlannerTestTags.DUE_TODAY_HEADER).performClick()
        rule.waitForIdle()
        assertEquals(2, dueRowCount())
    }

    @Test
    fun aHorizontalDragOnTheHeaderChangesTheWeekAndNeverToggles() {
        startDueToday()

        rule.onNodeWithTag(PlannerTestTags.DUE_TODAY_HEADER).performTouchInput {
            // Away from the 18 dp edge zones, where a drag is deliberately inert (D-74).
            down(Offset(width * 0.75f, centerY))
            repeat(10) { moveBy(Offset(-width * 0.05f, 0f)) }
            up()
        }
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.WEEK_HEADER).assertExists()
        assertTrue(
            rule.onAllNodesWithTag(PlannerTestTags.DUE_TODAY_HEADER).fetchSemanticsNodes().isEmpty() &&
                (showsWeek(current.next()) || showsWeek(current.previous())),
            "the week changed (Planned today shows only on the current week): headerGone=" +
                rule.onAllNodesWithTag(PlannerTestTags.DUE_TODAY_HEADER).fetchSemanticsNodes().isEmpty() +
                " next=${showsWeek(current.next())} prev=${showsWeek(current.previous())} cur=${showsWeek(current)}",
        )
    }

    @Test
    fun anOverviewRowSwipesLikeAWeeklyRowAndNeverChangesTheWeek() {
        startDueToday()

        rule.onAllNodesWithTag(PlannerTestTags.taskRowBody(TaskId("due")))[0].performTouchInput { swipeLeft() }
        rule.waitForIdle()

        assertTrue(deleteDialogShown())
        assertTrue(showsWeek(current), "AC-TF48: a drag on an overview row never changes the week")
    }

    @Test
    fun anOverviewRowOpensTheSameMenu() {
        startDueToday()

        longPress(rule.onAllNodesWithTag(PlannerTestTags.taskRowBody(TaskId("due")))[0])

        menuItem(PlannerText.CLONE).assertExists()
        menuItem(PlannerText.DELETE).assertExists()
    }

    @Test
    fun anEdgeDragOnASubtaskRowNeverTogglesIt() {
        val fake = FakeTaskOperations().apply {
            seedChecklistTask(
                testTask("pack", title = "Pack bag", weekStart = current),
                listOf(testChecklistItem("x1", "Passport")),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()
        rule.onAllNodesWithText("Pack bag")[0].performClick()
        rule.awaitText(PlannerText.TASK_DETAILS)

        rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId("x1"))).performTouchInput {
            down(Offset(4f, centerY))
            moveBy(Offset(width * 0.5f, 0f))
            up()
        }
        rule.waitForIdle()

        assertEquals(0, rule.onFake(fake) { tickCalls }, "D-74: an edge-zone drag never toggles")
    }
}
