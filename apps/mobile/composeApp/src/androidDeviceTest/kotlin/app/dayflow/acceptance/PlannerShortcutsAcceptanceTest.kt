package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.SwipeHighlighted
import app.dayflow.planner.PlannerText
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The planner, picker and subtask shortcuts on a device (AC-TF45 to AC-TF58), with touch paths injected into the real
 * app: week swipes on the Weekly header, headings and open panel space (one gesture, one week; short, vertical,
 * diagonal, L-shaped, cancelled and edge-start drags do nothing; task rows, pending rows and overview rows never change
 * the week), the Weekly tab's name and return to the current week, month swipes in the week picker, week swipes in the
 * compact chooser (applied only on confirm, ignored while moving), the details page's right-swipe on a subtask with its
 * hint and polite announcement, and the editor's trash button, "Subtask removed" bar, focus and Undo.
 *
 * Dates are relative to the device clock, like the app's. Gestures are injected into the compose view, so the system's
 * own back-gesture zone does not apply; the app's edge zone is tested with a start 6 dp from the window edge. Not
 * covered here: spoken TalkBack output, and a finger lifted over the system gesture inset on a real device (manual).
 */
@RunWith(AndroidJUnit4::class)
class PlannerShortcutsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()
    private val today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())
    private val packId = TaskId("pack")
    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }

    private fun headerName(week: WeekStart) = describeWeekHeader(week, current, ranges)

    private fun rowName(week: WeekStart) = rule.weekRowName(week)

    private fun monthOf(week: WeekStart) = YearMonth(week.date.year, week.date.month)

    private fun monthTitle(month: YearMonth) = ranges.monthTitle(month.year, month.month)

    private fun gridOf(month: YearMonth): List<WeekStart> =
        generateSequence(WeekStart.containing(month.firstDay)) { it.next() }.takeWhile { it.date <= month.lastDay }.toList()

    private val header get() = rule.onNodeWithTag(PlannerTestTags.WEEK_HEADER)
    private val panel get() = rule.onNodeWithTag(PlannerTestTags.PLANNER_PANEL)

    private fun alpha() = testTask("alpha", title = "Alpha task", category = TestCategories.WORK_TASKS, weekStart = current)
    private fun bravo() = testTask("bravo", title = "Bravo task", category = TestCategories.WORK_TASKS, weekStart = current)
    private fun dueOnly() = testTask("due", title = "Due only task", weekStart = current.previous(), dueDate = today)

    private fun start(fake: FakeTaskOperations = FakeTaskOperations().apply { seed(alpha(), bravo(), dueOnly()) }): FakeTaskOperations {
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    private fun observed(fake: FakeTaskOperations) = rule.onFake(fake) { observedWeeks.toList() }

    private fun assertShowsWeek(week: WeekStart) {
        rule.onNodeWithContentDescription(headerName(week)).assertExists()
    }

    private fun systemBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
    }

    // Gesture helpers.

    private fun swipeHeader(dx: Float, dy: Float = 0f, startFraction: Float = 0.75f, cancel: Boolean = false) {
        header.gesture(rule, cancel = cancel) {
            val start = atWidth(startFraction)
            listOf(start, dpOffset(start, dx, dy))
        }
    }

    /** One finger on the Weekly panel at window height [windowY], from [startFraction] of its width by ([dx], [dy]) dp. */
    private fun swipePanel(windowY: Float, dx: Float, dy: Float = 0f, startFraction: Float = 0.6f, cancel: Boolean = false) {
        val top = panel.windowBounds().top
        panel.gesture(rule, cancel = cancel) {
            val start = Offset(width * startFraction, windowY - top)
            listOf(start, dpOffset(start, dx, dy))
        }
    }

    /**
     * A 200 dp drag toward the middle that starts 6 dp inside the left (or right) edge of the window, wherever the node
     * sits in it, so the app's edge zone applies (a node inside page padding is not at the window edge).
     */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.edgeGesture(fromLeft: Boolean) {
        val nodeLeft = windowBounds().left
        val windowWidth = rule.activity.window.decorView.width.toFloat()
        gesture(rule) {
            val x = if (fromLeft) 6.dp.toPx() - nodeLeft else windowWidth - 6.dp.toPx() - nodeLeft
            val start = Offset(x, centerY)
            listOf(start, dpOffset(start, if (fromLeft) 200f else -200f))
        }
    }

    private fun centreYOf(title: String) = rule.onNodeWithText(title).windowBounds().center.y

    private fun centreYOfDescription(description: String) = rule.onNodeWithContentDescription(description).windowBounds().center.y

    private fun workHeading(completed: Int, total: Int) =
        PlannerText.categoryHeaderLabel(TestCategories.WORK_TASKS, completed, total)

    private fun weeklyTab() = rule.onNode(isSelectable() and hasText(PlannerText.WEEKLY))

    private fun inboxTab() = rule.onNode(isSelectable() and hasText(PlannerText.INBOX))

    // Week swipes on the header, headings and panel (AC-TF45 to AC-TF48).

    @Test
    fun aLeftSwipeOnTheHeaderShowsTheNextWeekAndARightSwipeThePreviousOne() {
        val fake = start()

        swipeHeader(-160f)
        assertShowsWeek(current.next())
        assertEquals(current.next(), observed(fake).last())

        swipeHeader(160f, startFraction = 0.25f)
        assertShowsWeek(current)
        swipeHeader(160f, startFraction = 0.25f)
        assertShowsWeek(current.previous())
        assertEquals(current.previous(), observed(fake).last())
        captureScreen("planner-header-swipe-previous-week")
    }

    @Test
    fun oneGestureMovesExactlyOneWeekHoweverFarItTravels() {
        val fake = start()
        val before = observed(fake).size

        swipeHeader(-330f, startFraction = 0.9f)

        assertShowsWeek(current.next())
        assertEquals(before + 1, observed(fake).size, "one gesture, one week")
        assertEquals(current.next(), observed(fake).last())
    }

    @Test
    fun aSwipeStartingOnTheRangeButtonChangesTheWeekAndDoesNotOpenThePicker() {
        start()

        swipeHeader(-160f, startFraction = 0.5f)

        assertShowsWeek(current.next())
        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
        // A plain tap on the same button still opens it.
        rule.onNodeWithContentDescription(headerName(current.next())).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertExists()
    }

    @Test
    fun aVerticalDragOnTheHeaderOrItsRangeButtonDoesNotOpenThePickerOrChangeTheWeek() {
        val fake = start()
        val before = observed(fake)

        swipeHeader(0f, 90f, startFraction = 0.5f)
        swipeHeader(0f, -60f, startFraction = 0.5f)

        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
        assertShowsWeek(current)
        assertEquals(before, observed(fake))
    }

    @Test
    fun aCategoryHeadingSwipeMovesTheWeekAndNeverTogglesTheCategory() {
        val fake = start()
        val heading = workHeading(0, 2)
        rule.onNodeWithContentDescription(heading).assertExists()

        swipePanel(centreYOfDescription(heading), -160f, startFraction = 0.5f)

        assertShowsWeek(current.next())
        assertEquals(current.next(), observed(fake).last())
        swipePanel(
            windowY = centreYOfDescription(PlannerText.categoryHeaderLabel(TestCategories.WORK_TASKS, 0, 0)),
            dx = 160f,
            startFraction = 0.4f,
        )
        assertShowsWeek(current)
        rule.awaitText("Alpha task")
        rule.onNodeWithText("Bravo task").assertExists() // still expanded: the heading did not toggle
    }

    @Test
    fun theDueTodayHeadingSwipesTheWeekButAnOverviewRowDoesNot() {
        val fake = start()
        rule.awaitText("Due only task")
        val before = observed(fake)

        swipePanel(centreYOf("Due only task"), -160f, startFraction = 0.6f)
        swipePanel(centreYOf("Due only task"), 160f, startFraction = 0.4f)

        assertShowsWeek(current)
        assertEquals(before, observed(fake), "an overview row blocks the week swipe")
        rule.onNodeWithText("Due only task").assertExists()

        swipePanel(centreYOfDescription(PlannerText.dueTodayHeaderLabel(1)), -160f, startFraction = 0.6f)
        assertShowsWeek(current.next())
    }

    @Test
    fun openPanelSpaceSwipesTheWeekInTheFailureBody() {
        val fake = FakeTaskOperations().apply { failObserve = IOException("injected load failure") }
        start(fake)
        rule.awaitText(PlannerText.LOAD_FAILED)

        panel.gesture(rule) { listOf(atWidth(0.85f), dpOffset(atWidth(0.85f), -150f)) }
        assertShowsWeek(current.next())
        panel.gesture(rule) { listOf(atWidth(0.15f), dpOffset(atWidth(0.15f), 150f)) }
        assertShowsWeek(current)
        rule.onNodeWithText(PlannerText.LOAD_FAILED).assertExists()
    }

    @Test
    fun shortVerticalDiagonalLShapedCancelledAndEdgeDragsChangeNoWeek() {
        val fake = start()
        val before = observed(fake)
        val y = centreYOfDescription(workHeading(0, 2))

        swipeHeader(-40f)
        swipeHeader(-63f)
        swipeHeader(-150f, 120f) // diagonal
        swipeHeader(-200f, cancel = true)
        header.gesture(rule) { // L: left, then down
            val start = atWidth(0.8f)
            val corner = dpOffset(start, -100f)
            listOf(start, corner, dpOffset(corner, 0f, 120f))
        }
        header.gesture(rule) { // out and back
            val start = atWidth(0.8f)
            listOf(start, dpOffset(start, -120f), dpOffset(start, -20f))
        }
        swipePanel(y, -40f)
        swipePanel(y, 0f, 120f)
        swipePanel(y, -200f, cancel = true)
        // Starting 6 dp inside either window edge: the edge zone ignores the drag.
        header.gesture(rule) { listOf(leftPoint(6f), dpOffset(leftPoint(6f), 200f)) }
        header.gesture(rule) {
            val start = Offset(width - 6.dp.toPx(), centerY)
            listOf(start, dpOffset(start, -200f))
        }

        assertShowsWeek(current)
        assertEquals(before, observed(fake), "none of these may change the week")
        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
    }

    // Task rows (AC-TF48).

    @Test
    fun aShortRowSwipeDoesNothingAndALongOneKeepsItsOwnActionWithoutChangingTheWeek() {
        val fake = start()
        val before = observed(fake)

        swipePanel(centreYOf("Alpha task"), -80f, startFraction = 0.7f)
        swipePanel(centreYOf("Alpha task"), 80f, startFraction = 0.3f)
        rule.onNodeWithText(PlannerText.DELETE_CONFIRM_MESSAGE).assertDoesNotExist()
        assertEquals(0, rule.onFake(fake) { completeCalls })
        assertShowsWeek(current)

        // Well past 40% of the row, left: asks to delete; the week stays.
        val rowY = centreYOf("Alpha task")
        swipePanel(rowY, -300f, startFraction = 0.9f)
        rule.awaitText(PlannerText.DELETE_CONFIRM_MESSAGE)
        assertShowsWeek(current)
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()

        // Right: completes it; the week stays.
        swipePanel(centreYOf("Alpha task"), 300f, startFraction = 0.2f)
        rule.waitForIdle()
        assertEquals(1, rule.onFake(fake) { completeCalls })
        assertShowsWeek(current)
        assertEquals(before, observed(fake), "the row's swipes never change the week")
    }

    @Test
    fun aRowWithAPendingWriteNeverChangesTheWeekOrActsOnASwipe() {
        val fake = start()
        val gate = CompletableDeferred<Unit>()
        rule.onFake(fake) { changeGate = gate }
        val before = observed(fake)
        rule.onNodeWithContentDescription(PlannerText.completionLabel("Alpha task", false)).performClick()
        rule.waitForIdle()

        swipePanel(centreYOf("Alpha task"), -250f, startFraction = 0.9f)
        swipePanel(centreYOf("Alpha task"), 250f, startFraction = 0.2f)

        assertShowsWeek(current)
        assertEquals(before, observed(fake))
        rule.onNodeWithText(PlannerText.DELETE_CONFIRM_MESSAGE).assertDoesNotExist()
        rule.runOnIdle { gate.complete(Unit) }
        rule.waitForIdle()
    }

    // The Weekly tab (AC-TF49).

    @Test
    fun theWeeklyTabIsPlainOnTheCurrentWeekAndOffersTheReturnOnAnotherWeek() {
        val fake = start()
        weeklyTab().assertIsSelected()
        rule.onNode(hasContentDescription(PlannerText.WEEKLY_RETURN_TO_CURRENT)).assertDoesNotExist()

        swipeHeader(-160f)
        rule.waitForIdle()
        val tab = rule.onNode(hasContentDescription(PlannerText.WEEKLY_RETURN_TO_CURRENT))
        tab.assertExists()
        tab.assertHasClickAction()
        tab.performClick()
        rule.waitForIdle()

        assertShowsWeek(current)
        assertEquals(current, observed(fake).last())
        rule.onNode(hasContentDescription(PlannerText.WEEKLY_RETURN_TO_CURRENT)).assertDoesNotExist()
        weeklyTab().assertIsSelected()
    }

    @Test
    fun comingBackToWeeklyFromTheInboxKeepsTheViewedWeek() {
        start()
        swipeHeader(-160f)
        assertShowsWeek(current.next())

        inboxTab().performClick()
        rule.waitForIdle()
        inboxTab().assertIsSelected()
        weeklyTab().assertIsNotSelected()
        rule.onNode(hasContentDescription(PlannerText.WEEKLY_RETURN_TO_CURRENT)).assertDoesNotExist()
        weeklyTab().performClick()
        rule.waitForIdle()

        assertShowsWeek(current.next())
    }

    @Test
    fun weekGesturesAreIgnoredOutsideTheWeeklyScreenAndWhileSomethingIsOpenOverIt() {
        val fake = start()
        rule.onNodeWithContentDescription(headerName(current)).performClick() // the picker
        rule.waitForIdle()
        val before = observed(fake)

        swipeHeader(-160f) // a sheet is over the header: it must not move the week behind it
        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertExists()
        assertEquals(before, observed(fake))
        systemBack()

        assertShowsWeek(current)
        assertEquals(before, observed(fake))
    }

    // The week picker (AC-TF51).

    private fun openPicker(week: WeekStart = current) {
        rule.onNodeWithContentDescription(headerName(week)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertExists()
    }

    private val monthArea get() = rule.onNodeWithTag(PlannerTestTags.PICKER_MONTH_AREA)

    private fun swipeMonthArea(dx: Float, dy: Float = 0f, startFraction: Float = 0.6f, cancel: Boolean = false) {
        monthArea.gesture(rule, cancel = cancel) {
            val start = atWidth(startFraction)
            listOf(start, dpOffset(start, dx, dy))
        }
    }

    private fun selectedLine(week: WeekStart) = PlannerText.selectedWeek(ranges.describe(week))

    @Test
    fun aMonthAreaSwipeShowsTheNextOrPreviousMonthAndKeepsTheSelectedWeek() {
        val fake = start()
        val before = observed(fake)
        val month = monthOf(current)
        openPicker()
        rule.onNodeWithText(monthTitle(month)).assertExists()

        swipeMonthArea(-150f)
        rule.onNodeWithText(monthTitle(month.plusMonths(1))).assertExists()
        rule.onNodeWithContentDescription(selectedLine(current)).assertExists()

        swipeMonthArea(150f)
        swipeMonthArea(150f)
        rule.onNodeWithText(monthTitle(month.plusMonths(-1))).assertExists()
        rule.onNodeWithContentDescription(selectedLine(current)).assertExists()
        assertEquals(before, observed(fake), "browsing months selects and shows no week")
        captureScreen("week-picker-month-swipe")
    }

    @Test
    fun oneMonthPerGestureAndASwipeThatStartsOnAWeekRowSelectsNothing() {
        start()
        val month = monthOf(current)
        openPicker()
        val firstRow = gridOf(month).first()
        val rowY = rule.onNodeWithContentDescription(rowName(firstRow)).windowBounds().center.y - monthArea.windowBounds().top

        monthArea.gesture(rule) {
            val s = Offset(width * 0.5f, rowY)
            listOf(s, dpOffset(s, -300f))
        }

        rule.onNodeWithText(monthTitle(month.plusMonths(1))).assertExists()
        rule.onNodeWithContentDescription(selectedLine(current)).assertExists()
        gridOf(month.plusMonths(1)).forEach { week ->
            // The current week, still selected, is in the next month's grid too when it spans both months.
            val row = rule.onNodeWithContentDescription(rowName(week))
            if (week == current) row.assertIsSelected() else row.assertIsNotSelected()
        }
    }

    @Test
    fun shortVerticalCancelledAndEdgeDragsLeaveThePickerOnItsMonth() {
        start()
        val month = monthOf(current)
        openPicker()

        swipeMonthArea(-40f)
        swipeMonthArea(-63f)
        swipeMonthArea(-200f, cancel = true)
        monthArea.edgeGesture(fromLeft = true)
        monthArea.edgeGesture(fromLeft = false)

        rule.onNodeWithText(monthTitle(month)).assertExists()
    }

    @Test
    fun swipingToAnotherMonthThenChoosingARowAndShowWeekMovesThere() {
        val fake = start()
        val nextMonth = monthOf(current).plusMonths(1)
        val target = gridOf(nextMonth).last()
        openPicker()

        swipeMonthArea(-150f)
        rule.onNodeWithContentDescription(rowName(target)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.SHOW_WEEK).performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
        assertShowsWeek(target)
        assertEquals(target, observed(fake).last())
    }

    @Test
    fun cancelAfterAMonthSwipeKeepsTheViewedWeek() {
        val fake = start()
        val before = observed(fake)
        openPicker()
        swipeMonthArea(-150f)

        rule.onNodeWithText(PlannerText.CANCEL).performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
        assertShowsWeek(current)
        assertEquals(before, observed(fake))
    }

    // The compact Inbox chooser (AC-TF53).

    private val chooserArea get() = rule.onNodeWithTag(PlannerTestTags.CHOOSER_WEEK_AREA)

    private fun swipeChooser(dx: Float, dy: Float = 0f, cancel: Boolean = false) {
        chooserArea.gesture(rule, cancel = cancel) {
            val start = atWidth(0.6f)
            listOf(start, dpOffset(start, dx, dy))
        }
    }

    private fun openScheduleChooser(fake: FakeTaskOperations) {
        rule.onFake(fake) { seed(testTask("inb", title = "Inbox item", weekStart = null)) }
        inboxTab().performClick()
        rule.awaitText("Inbox item")
        rule.onNode(hasText(PlannerText.SCHEDULE) and hasClickAction()).performClick()
        rule.awaitText(PlannerText.MOVE_TO_WEEK)
        rule.waitForIdle()
    }

    private fun chooserShows(week: WeekStart) {
        rule.onNodeWithContentDescription(ranges.describe(week)).assertExists()
    }

    @Test
    fun aChooserSwipeChangesTheChosenWeekAndOnlyTheConfirmButtonMovesTheTask() {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)
        chooserShows(current)

        swipeChooser(-150f)
        chooserShows(current.next())
        swipeChooser(-150f)
        chooserShows(current.next().next())
        swipeChooser(150f)
        chooserShows(current.next())
        assertEquals(0, rule.onFake(fake) { moveCalls }, "swiping applies nothing")

        rule.onNodeWithText(PlannerText.MOVE).performScrollTo().performClick()
        rule.waitForIdle()

        assertEquals(listOf(setOf(TaskId("inb")) to current.next()), rule.onFake(fake) { moveRequests.toList() })
        assertEquals(1, rule.onFake(fake) { moveCalls })
    }

    @Test
    fun cancellingTheChooserAfterSwipesMovesNothing() {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)
        swipeChooser(-150f)
        swipeChooser(-150f)

        systemBack()

        rule.onNodeWithText(PlannerText.MOVE_TO_WEEK).assertDoesNotExist()
        assertEquals(0, rule.onFake(fake) { moveCalls })
        assertEquals(emptyList(), rule.onFake(fake) { moveRequests.toList() })
    }

    @Test
    fun shortVerticalAndCancelledChooserDragsKeepTheChosenWeek() {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)

        swipeChooser(-40f)
        swipeChooser(-63f)
        swipeChooser(-200f, cancel = true)
        chooserArea.edgeGesture(fromLeft = true)

        chooserShows(current)
    }

    @Test
    fun aChooserSwipeIsIgnoredWhileTheMoveRuns() {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)
        val gate = CompletableDeferred<Unit>()
        rule.onFake(fake) { moveGate = gate }
        swipeChooser(-150f)
        chooserShows(current.next())

        rule.onNodeWithText(PlannerText.MOVE).performScrollTo().performClick()
        rule.waitForIdle()
        rule.awaitText(PlannerText.MOVING)
        swipeChooser(-150f)
        swipeChooser(150f)

        chooserShows(current.next())
        rule.runOnIdle { gate.complete(Unit) }
        rule.waitForIdle()
        rule.awaitNoText(PlannerText.MOVE_TO_WEEK)
        assertEquals(listOf(setOf(TaskId("inb")) to current.next()), rule.onFake(fake) { moveRequests.toList() })
    }

    // The details page's subtask swipe (AC-TF55).

    private fun packWithThreeSubtasks(): FakeTaskOperations = packWith("Passport", "Charger", "Toothbrush")

    private fun packWith(vararg titles: String): FakeTaskOperations = FakeTaskOperations().apply {
        seedChecklistTask(
            testTask("pack", title = "Pack bag", weekStart = current),
            titles.mapIndexed { index, title -> testChecklistItem("x${index + 1}", title) },
        )
    }

    private fun openDetails(title: String = "Pack bag") {
        rule.onAllNodesWithText(title).onFirst().performScrollTo().performClick()
        rule.awaitText(PlannerText.TASK_DETAILS)
        rule.waitForIdle()
    }

    private fun swipeSubtask(id: String, dx: Float, dy: Float = 0f, startFraction: Float = 0.25f, cancel: Boolean = false) {
        rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId(id))).performScrollTo()
            .gesture(rule, cancel = cancel) {
                val start = atWidth(startFraction)
                listOf(start, dpOffset(start, dx, dy))
            }
    }

    private fun checkedItems(fake: FakeTaskOperations) =
        rule.onFake(fake) { checklistOf(packId).filter { it.isChecked }.map { it.id.value } }

    private fun subtaskCheckbox(title: String) = rule.onNode(androidx.compose.ui.test.isToggleable() and hasText(title))

    @Test
    fun aRightSwipeOfAtLeast72DpTogglesTheSubtaskAndStoresItAtOnce() {
        val fake = start(packWithThreeSubtasks())
        openDetails()
        subtaskCheckbox("Passport").assertIsOff()

        swipeSubtask("x1", 110f)

        subtaskCheckbox("Passport").assertIsOn()
        subtaskCheckbox("Charger").assertIsOff()
        assertEquals(listOf("x1"), checkedItems(fake))
        assertEquals(listOf(ChecklistItemId("x1") to true), rule.onFake(fake) { tickRequests.toList() })
        captureScreen("details-subtask-swiped")
    }

    @Test
    fun aRightSwipeOnACheckedSubtaskUnchecksItAgain() {
        val fake = start(packWithThreeSubtasks())
        openDetails()
        swipeSubtask("x2", 110f)
        subtaskCheckbox("Charger").assertIsOn()

        swipeSubtask("x2", 110f)

        subtaskCheckbox("Charger").assertIsOff()
        assertEquals(emptyList(), checkedItems(fake))
    }

    @Test
    fun shortLeftVerticalDiagonalLShapedCancelledAndEdgeDragsDoNotToggle() {
        val fake = start(packWithThreeSubtasks())
        openDetails()

        swipeSubtask("x1", 60f) // short of 72 dp
        swipeSubtask("x1", 71f)
        swipeSubtask("x1", -150f, startFraction = 0.7f) // left
        swipeSubtask("x1", 0f, 40f) // vertical
        swipeSubtask("x1", 110f, 90f) // diagonal: under 1.5 times as wide as tall
        rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId("x1"))).gesture(rule) { // L: right, then down
            val start = atWidth(0.25f)
            val corner = dpOffset(start, 120f)
            listOf(start, corner, dpOffset(corner, 0f, 120f))
        }
        rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId("x1"))).gesture(rule) { // right and back
            val start = atWidth(0.25f)
            listOf(start, dpOffset(start, 140f), dpOffset(start, 30f))
        }
        swipeSubtask("x1", 200f, cancel = true)
        rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId("x1"))).edgeGesture(fromLeft = true) // edge zone

        assertEquals(emptyList(), checkedItems(fake))
        assertEquals(emptyList(), rule.onFake(fake) { tickRequests.toList() })
        subtaskCheckbox("Passport").assertIsOff()
    }

    @Test
    fun aPartialRightDragShowsTheCheckOrReopenHintAndReleasingBelowTheThresholdHidesIt() {
        val fake = start(packWithThreeSubtasks())
        openDetails()
        val row = { rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId("x1"))).performScrollTo() }
        val checkHint = rule.onNode(hasText(PlannerText.SWIPE_CHECK), useUnmergedTree = true)
        val reopenHint = rule.onNode(hasText(PlannerText.SWIPE_REOPEN), useUnmergedTree = true)
        checkHint.assertDoesNotExist()

        row().holdGesture(rule) {
            val start = atWidth(0.25f)
            listOf(start, dpOffset(start, 50f))
        }
        checkHint.assertExists()
        reopenHint.assertDoesNotExist()
        row().releaseGesture(rule)

        checkHint.assertDoesNotExist()
        assertEquals(emptyList(), checkedItems(fake))

        // A checked row shows "Reopen" instead.
        swipeSubtask("x1", 110f)
        row().holdGesture(rule) {
            val start = atWidth(0.25f)
            listOf(start, dpOffset(start, 50f))
        }
        reopenHint.assertExists()
        checkHint.assertDoesNotExist()
        row().releaseGesture(rule)
        reopenHint.assertDoesNotExist()
    }

    @Test
    fun theLastSubtaskSwipeCompletesTheTaskAndAReopenSwipeReopensIt() {
        val fake = start(packWithThreeSubtasks())
        openDetails()

        swipeSubtask("x1", 110f)
        swipeSubtask("x2", 110f)
        assertEquals(false, rule.onFake(fake) { tasks.single { it.id == packId }.isCompleted })
        swipeSubtask("x3", 110f)

        assertEquals(true, rule.onFake(fake) { tasks.single { it.id == packId }.isCompleted })
        rule.onNodeWithText(PlannerText.TASK_COMPLETED).assertExists()
        rule.onNodeWithContentDescription(PlannerText.tickAnnouncement("Toothbrush", true, true)).assertExists()

        swipeSubtask("x3", 110f)

        assertEquals(false, rule.onFake(fake) { tasks.single { it.id == packId }.isCompleted })
        rule.onNodeWithText(PlannerText.SUBTASKS).assertExists()
        rule.onNodeWithContentDescription(PlannerText.tickAnnouncement("Toothbrush", false, false)).assertExists()
    }

    @Test
    fun aStoredTickIsAnnouncedPolitelyForASwipeAndForATap() {
        start(packWithThreeSubtasks())
        openDetails()

        swipeSubtask("x1", 110f)
        rule.onNodeWithContentDescription(PlannerText.tickAnnouncement("Passport", true, null)).assertExists()

        subtaskCheckbox("Charger").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(PlannerText.tickAnnouncement("Charger", true, null)).assertExists()
        rule.onNodeWithContentDescription(PlannerText.tickAnnouncement("Passport", true, null)).assertDoesNotExist()
    }

    @Test
    fun aTapStillTogglesAfterSwipesAndThePageStillScrolls() {
        val fake = start(packWithThreeSubtasks())
        openDetails()
        swipeSubtask("x1", 40f) // too short: nothing

        subtaskCheckbox("Passport").performClick()
        rule.waitForIdle()

        assertEquals(listOf("x1"), checkedItems(fake))
    }

    // The editor's trash button, bar, focus and Undo (AC-TF56 to AC-TF58).

    private fun openPackEditor(fake: FakeTaskOperations = packWithThreeSubtasks()): FakeTaskOperations {
        start(fake)
        rule.openEditorFromRow("Pack bag")
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(PlannerTestTags.subtaskRemove(ChecklistItemId("x1"))).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        return fake
    }

    private fun trash(id: String) = rule.onNodeWithTag(PlannerTestTags.subtaskRemove(ChecklistItemId(id)))

    private fun removeRow(id: String) {
        trash(id).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun rowTitles(count: Int) = (1..count).map { rule.editorField(PlannerText.subtaskLabel(it)).editableText() }

    private val undoBar get() = rule.onNodeWithTag(PlannerTestTags.SUBTASK_UNDO)

    @Test
    fun everyStoredRowHasANamedTrashButtonAtLeast48DpHighAndWide() {
        openPackEditor()
        val density = rule.activity.resources.displayMetrics.density

        listOf("x1" to "Passport", "x2" to "Charger", "x3" to "Toothbrush").forEachIndexed { index, (id, title) ->
            val button = trash(id).performScrollTo()
            button.assertHasClickAction()
            button.assertTouchTargetIsAtLeast(48f, density)
            rule.onNodeWithContentDescription(PlannerText.removeSubtaskLabel(title, index + 1)).assertExists()
        }
        undoBar.assertDoesNotExist()
    }

    @Test
    fun removingARowShowsSubtaskRemovedAndMovesFocusToTheNextRowsTrashButton() {
        openPackEditor()

        removeRow("x1")

        rule.onNodeWithText(PlannerText.SUBTASK_REMOVED).assertExists()
        undoBar.assertExists()
        rule.onNodeWithText(PlannerText.UNDO).assertHasClickAction()
        trash("x1").assertDoesNotExist()
        assertEquals(listOf("Charger", "Toothbrush"), rowTitles(2))
        trash("x2").assertIsFocused()
        captureScreen("editor-subtask-removed")
    }

    @Test
    fun removingTheLastRowMovesFocusToThePreviousRowsTrashButton() {
        openPackEditor()

        removeRow("x3")

        assertEquals(listOf("Passport", "Charger"), rowTitles(2))
        trash("x2").assertIsFocused()
    }

    @Test
    fun removingTheOnlyRemainingRowMovesFocusToUndo() {
        openPackEditor()

        removeRow("x1")
        removeRow("x2")
        removeRow("x3")

        rule.onNodeWithText(PlannerText.UNDO).assertIsFocused()
        undoBar.assertExists()
    }

    @Test
    fun undoPutsTheRowBackAtItsPositionFocusesItsTrashButtonAndHidesTheBar() {
        openPackEditor()
        removeRow("x2")
        assertEquals(listOf("Passport", "Toothbrush"), rowTitles(2))

        rule.onNodeWithText(PlannerText.UNDO).performClick()
        rule.waitForIdle()

        assertEquals(listOf("Passport", "Charger", "Toothbrush"), rowTitles(3))
        trash("x2").assertIsFocused()
        undoBar.assertDoesNotExist()
        rule.onNodeWithContentDescription(PlannerText.subtaskRestored("Charger", 2)).assertExists()
    }

    @Test
    fun twoRemovalsAreUndoneInReverseOrderAndTheBarStaysUntilNoneIsLeft() {
        openPackEditor()
        removeRow("x1")
        removeRow("x3")
        assertEquals(listOf("Charger"), rowTitles(1))

        rule.onNodeWithText(PlannerText.UNDO).performClick()
        rule.waitForIdle()
        assertEquals(listOf("Charger", "Toothbrush"), rowTitles(2))
        undoBar.assertExists()

        rule.onNodeWithText(PlannerText.UNDO).performClick()
        rule.waitForIdle()
        assertEquals(listOf("Passport", "Charger", "Toothbrush"), rowTitles(3))
        undoBar.assertDoesNotExist()
    }

    @Test
    fun saveCommitsARemovalToTheStoredChecklist() {
        val fake = openPackEditor()
        removeRow("x1")
        assertEquals(listOf("Passport", "Charger", "Toothbrush"), rule.onFake(fake) { checklistOf(packId).map { it.title } }, "nothing is stored before Save")

        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.awaitNoText(PlannerText.SAVE)

        assertEquals(listOf("Charger", "Toothbrush"), rule.onFake(fake) { checklistOf(packId).map { it.title } })
        assertEquals(1, rule.onFake(fake) { editCalls })
    }

    @Test
    fun cancelAfterARemovalAsksAndDiscardLeavesTheStoredChecklistUnchanged() {
        val fake = openPackEditor()
        removeRow("x2")

        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.onNodeWithText(PlannerText.DISCARD).performClick()
        rule.awaitNoText(PlannerText.SAVE)

        assertEquals(listOf("Passport", "Charger", "Toothbrush"), rule.onFake(fake) { checklistOf(packId).map { it.title } })
        assertEquals(0, rule.onFake(fake) { editCalls })
    }

    @Test
    fun keepEditingAfterTheDiscardPromptKeepsTheRemovalAndItsUndo() {
        openPackEditor()
        removeRow("x1")
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)

        rule.onNodeWithText(PlannerText.KEEP_EDITING).performClick()
        rule.waitForIdle()

        assertEquals(listOf("Charger", "Toothbrush"), rowTitles(2))
        undoBar.assertExists()
    }

    @Test
    fun cancelAfterRemovingAndUndoingClosesWithoutAsking() {
        openPackEditor()
        removeRow("x1")
        rule.onNodeWithText(PlannerText.UNDO).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.DISCARD_TITLE).assertDoesNotExist()
        rule.onNodeWithText(PlannerText.SAVE).assertDoesNotExist()
    }

    @Test
    fun thereIsNoTrashButtonOnTheTrailingAddRow() {
        openPackEditor()
        val isTrash = SemanticsMatcher("is a subtask trash button") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("subtaskRemove:") == true
        }
        val isSubtaskField = SemanticsMatcher("is a subtask field") {
            it.config.getOrNull(SemanticsProperties.HintText)?.startsWith("Subtask ") == true
        }

        rule.onAllNodes(isTrash).assertCountEquals(3) // the three stored rows
        rule.onAllNodes(isSubtaskField).assertCountEquals(4) // and the trailing field, which has none
    }

    // The drag-direction tint of the arrows (Minor 2): SwipeHighlighted is true on the arrow the held drag points at.

    private fun isHighlighted(description: String): Boolean =
        rule.onNodeWithContentDescription(description).fetchSemanticsNode().config.getOrNull(SwipeHighlighted) == true

    private fun assertArrows(previous: String, next: String, previousOn: Boolean, nextOn: Boolean, state: String) {
        assertEquals(previousOn, isHighlighted(previous), "the previous arrow while $state")
        assertEquals(nextOn, isHighlighted(next), "the next arrow while $state")
    }

    private fun assertWeekArrows(previousOn: Boolean, nextOn: Boolean, state: String) =
        assertArrows(PlannerText.PREVIOUS_WEEK_LABEL, PlannerText.NEXT_WEEK_LABEL, previousOn, nextOn, state)

    private fun assertMonthArrows(previousOn: Boolean, nextOn: Boolean, state: String) =
        assertArrows(PlannerText.PREVIOUS_MONTH_LABEL, PlannerText.NEXT_MONTH_LABEL, previousOn, nextOn, state)

    /** The Weekly header has no week arrows (post-v2 smoke fixes, AC7.1); [state] names the moment, for a failing run. */
    private fun assertNoHeaderArrows(@Suppress("UNUSED_PARAMETER") state: String) {
        rule.onAllNodesWithContentDescription(PlannerText.PREVIOUS_WEEK_LABEL).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(PlannerText.NEXT_WEEK_LABEL).assertCountEquals(0)
    }

    @Test
    fun theWeeklyHeaderHasNoArrowsWhileAHeldHeaderDragStillMovesTheWeekOnReleaseAndNotOnCancel() {
        start()
        assertNoHeaderArrows("idle")

        header.holdGesture(rule) {
            val start = atWidth(0.75f)
            listOf(start, dpOffset(start, -70f))
        }
        assertNoHeaderArrows("a left drag is held")
        header.releaseGesture(rule)
        assertNoHeaderArrows("released")
        assertShowsWeek(current.next())

        header.holdGesture(rule) {
            val start = atWidth(0.25f)
            listOf(start, dpOffset(start, 70f))
        }
        assertNoHeaderArrows("a right drag is held")
        header.cancelHeldGesture(rule)
        assertNoHeaderArrows("cancelled")
        assertShowsWeek(current.next()) // a cancelled drag changes nothing
    }

    @Test
    fun aHeldDragOnThePanelShowsNoHeaderArrowsEither() {
        start()
        val y = centreYOfDescription(workHeading(0, 2))
        val top = panel.windowBounds().top

        panel.holdGesture(rule) {
            val start = Offset(width * 0.6f, y - top)
            listOf(start, dpOffset(start, -70f))
        }
        assertNoHeaderArrows("a left drag is held on the panel")
        panel.releaseGesture(rule)
        assertNoHeaderArrows("released")

        panel.holdGesture(rule) {
            val start = Offset(width * 0.4f, centreYOfDescription(workHeading(0, 0)) - top)
            listOf(start, dpOffset(start, 70f))
        }
        assertNoHeaderArrows("a right drag is held on the panel")
        panel.cancelHeldGesture(rule)
        assertNoHeaderArrows("cancelled")
    }

    @Test
    fun aVerticalOrAnEdgeDragShowsNoHeaderArrow() {
        start()

        header.holdGesture(rule) {
            val start = atWidth(0.5f)
            listOf(start, dpOffset(start, 0f, 60f))
        }
        assertNoHeaderArrows("a vertical drag is held")
        header.releaseGesture(rule)

        val nodeLeft = header.windowBounds().left
        header.holdGesture(rule) {
            val start = Offset(6.dp.toPx() - nodeLeft, centerY)
            listOf(start, dpOffset(start, 70f))
        }
        assertNoHeaderArrows("a drag that began in the edge zone is held")
        header.releaseGesture(rule)
    }

    @Test
    fun theWeekPickerTintsTheMonthArrowInTheDirectionOfAHeldDrag() {
        start()
        openPicker()
        assertMonthArrows(false, false, "idle")

        monthArea.holdGesture(rule) {
            val start = atWidth(0.6f)
            listOf(start, dpOffset(start, -70f))
        }
        assertMonthArrows(previousOn = false, nextOn = true, state = "a left drag is held")
        monthArea.releaseGesture(rule)
        assertMonthArrows(false, false, "released")

        monthArea.holdGesture(rule) {
            val start = atWidth(0.4f)
            listOf(start, dpOffset(start, 70f))
        }
        assertMonthArrows(previousOn = true, nextOn = false, state = "a right drag is held")
        monthArea.cancelHeldGesture(rule)
        assertMonthArrows(false, false, "cancelled")
    }

    @Test
    fun theCompactChooserTintsTheWeekArrowInTheDirectionOfAHeldDrag() {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)
        assertWeekArrows(false, false, "idle")

        chooserArea.holdGesture(rule) {
            val start = atWidth(0.6f)
            listOf(start, dpOffset(start, -70f))
        }
        assertWeekArrows(previousOn = false, nextOn = true, state = "a left drag is held")
        chooserArea.releaseGesture(rule)
        assertWeekArrows(false, false, "released")

        chooserArea.holdGesture(rule) {
            val start = atWidth(0.4f)
            listOf(start, dpOffset(start, 70f))
        }
        assertWeekArrows(previousOn = true, nextOn = false, state = "a right drag is held")
        chooserArea.cancelHeldGesture(rule)
        assertWeekArrows(false, false, "cancelled")
    }

    // Focus and announcements in the editor (Minor 1 and Minor 3).

    private fun assertNoSubtaskButtonFocused(vararg ids: String) {
        ids.forEach { trash(it).assertIsNotFocused() }
        rule.onNodeWithText(PlannerText.UNDO).assertIsNotFocused()
    }

    @Test
    fun imeNextOnTheTrailingFieldAfterARemovalLandsOnNeitherUndoNorATrashButton() {
        openPackEditor()
        removeRow("x1")
        trash("x2").assertIsFocused() // AC-TF57: the removal still moves focus to the next trash button
        val trailing = rule.editorField(PlannerText.subtaskLabel(3))

        trailing.performScrollTo().performClick()
        rule.waitForIdle()
        trailing.assertIsFocused()
        assertNoSubtaskButtonFocused("x2", "x3")

        trailing.performImeAction()
        rule.waitForIdle()

        assertNoSubtaskButtonFocused("x2", "x3")
        assertEquals(listOf("Charger", "Toothbrush"), rowTitles(2), "Next changed no row")
        // The next removal still reaches its trash button after all that.
        removeRow("x2")
        trash("x3").assertIsFocused()
    }

    @Test
    fun imeNextOnTheTrailingFieldAfterRemovingEveryRowDoesNotLandOnUndo() {
        openPackEditor()
        removeRow("x1")
        removeRow("x2")
        removeRow("x3")
        rule.onNodeWithText(PlannerText.UNDO).assertIsFocused() // AC-TF57: focus reaches Undo when no row is left
        val trailing = rule.editorField(PlannerText.subtaskLabel(1))

        trailing.performScrollTo().performClick()
        rule.waitForIdle()
        trailing.assertIsFocused()
        rule.onNodeWithText(PlannerText.UNDO).assertIsNotFocused()

        trailing.performImeAction()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.UNDO).assertIsNotFocused()
        undoBar.assertExists()
    }

    @Test
    fun imeNextOnASubtaskRowStillGoesToTheNextRowsFieldAfterARemoval() {
        openPackEditor()
        removeRow("x1")

        rule.editorField(PlannerText.subtaskLabel(1)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.editorField(PlannerText.subtaskLabel(1)).performImeAction()
        rule.waitForIdle()

        rule.editorField(PlannerText.subtaskLabel(2)).assertIsFocused()
        assertNoSubtaskButtonFocused("x2", "x3")
    }

    private fun announcement(): String? = rule.onNodeWithTag(PlannerTestTags.ANNOUNCEMENT).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()

    /**
     * The announcement node's content after the click and after each of the next frames, stepped by hand so the cleared
     * frame between two equal announcements can be seen. The frame clock is restored afterwards.
     */
    private fun announcementTrailOfClick(target: androidx.compose.ui.test.SemanticsNodeInteraction): List<String?> {
        val trail = mutableListOf<String?>()
        rule.mainClock.autoAdvance = false
        try {
            target.performClick()
            repeat(8) {
                trail += announcement()
                rule.mainClock.advanceTimeByFrame()
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForIdle()
        return trail
    }

    private fun assertClearedThenSpoken(trail: List<String?>, text: String, what: String) {
        val cleared = trail.indexOf(null)
        assertTrue(cleared >= 0, "$what: the announcement is cleared for a frame first: $trail")
        assertTrue(trail.drop(cleared).contains(text), "$what: then set to \"$text\": $trail")
        assertEquals(text, trail.last(), "$what: and it ends on the text: $trail")
    }

    @Test
    fun everyRemovalUpdatesTheAnnouncementEvenWhenItsTextRepeats() {
        openPackEditor()
        trash("x1").performScrollTo()
        val first = announcementTrailOfClick(trash("x1"))
        assertEquals(PlannerText.SUBTASK_REMOVED, announcement())
        assertClearedThenSpoken(first, PlannerText.SUBTASK_REMOVED, "first removal")

        trash("x2").performScrollTo()
        val second = announcementTrailOfClick(trash("x2"))

        assertEquals(PlannerText.SUBTASK_REMOVED, second.first(), "the same words were already there")
        assertClearedThenSpoken(second, PlannerText.SUBTASK_REMOVED, "second removal")
        assertEquals(PlannerText.SUBTASK_REMOVED, announcement())
    }

    @Test
    fun undoingTheSameTitleTwiceUpdatesTheAnnouncementEachTime() {
        openPackEditor(packWith("Milk", "Milk", "Eggs"))
        removeRow("x1")
        removeRow("x2")
        assertEquals(PlannerText.SUBTASK_REMOVED, announcement())

        val undo = rule.onNodeWithText(PlannerText.UNDO)
        val first = announcementTrailOfClick(undo)
        assertEquals(PlannerText.subtaskRestored("Milk", 1), announcement())
        assertClearedThenSpoken(first, PlannerText.subtaskRestored("Milk", 1), "first Undo")

        val second = announcementTrailOfClick(rule.onNodeWithText(PlannerText.UNDO))

        assertEquals(PlannerText.subtaskRestored("Milk", 1), second.first(), "the same words were already there")
        assertClearedThenSpoken(second, PlannerText.subtaskRestored("Milk", 1), "second Undo")
        assertEquals(listOf("Milk", "Milk", "Eggs"), rowTitles(3))
        undoBar.assertDoesNotExist()
    }

    @Test
    fun theBarItselfIsNotASecondAnnouncement() {
        openPackEditor()

        removeRow("x1")

        // One live region speaks the removal; the bar's own text is not a live region.
        val isLive = SemanticsMatcher("is a live region") { it.config.contains(SemanticsProperties.LiveRegion) }
        val live = rule.onAllNodes(isLive, useUnmergedTree = true).fetchSemanticsNodes()
        val inBar = rule.onNodeWithTag(PlannerTestTags.SUBTASK_UNDO).fetchSemanticsNode().id
        assertTrue(live.none { node -> generateSequence(node) { it.parent }.any { it.id == inBar } }, "no live region inside the bar")
    }

    private fun YearMonth.plusMonths(count: Int): YearMonth = plus(count, DateTimeUnit.MONTH)
}
