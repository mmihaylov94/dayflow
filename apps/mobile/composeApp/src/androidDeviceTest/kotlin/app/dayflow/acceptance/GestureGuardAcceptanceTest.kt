package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.AndroidTaskDateFormat
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.DueDatePickerDialog
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.SwipeHighlighted
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import app.dayflow.theme.DayflowTheme
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F001 regression tests (G1 and G2) for the gesture shortcuts, with multi-pointer touch paths injected into the real app.
 *
 * - **G1, edge-zone drags.** A drag whose down lands in the window's left or right 18 dp zone, inside a header control or a
 *   subtask row, and that moves 24 dp inward must neither step nor toggle, and must cancel the control's tap.
 * - **G2, second pointer.** On every period surface and on the details subtask row, a second pointer that goes down
 *   anywhere in the same window, before or after the claim, must cancel the shortcut (no step, no toggle), clear the
 *   direction cue or subtask offset at once, and make the rest of the gesture inert (the second finger's tap does not
 *   fire either). After every finger has lifted, a one-finger swipe works again.
 *
 * Each test records every violated expectation and fails once at the end, so one red run lists all symptoms. Limits of
 * the injection: positions are in the root of one window, so a second pointer cannot be injected into another window
 * (a sheet's scrim, or the activity behind a dialog); the system gesture inset is whatever the device has (none with
 * three-button navigation), so the 18 dp zone is what is tested.
 */
@RunWith(AndroidJUnit4::class)
class GestureGuardAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()
    private val packId = TaskId("pack")
    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }
    private val density get() = rule.activity.resources.displayMetrics.density
    private val problems = mutableListOf<String>()

    private fun expect(ok: Boolean, message: () -> String) {
        if (!ok) problems += message()
    }

    private fun finish() {
        assertTrue(problems.isEmpty(), "${problems.size} expectation(s) failed:\n- " + problems.joinToString("\n- "))
    }

    private fun headerName(week: WeekStart) = describeWeekHeader(week, current, ranges)

    private fun rowName(week: WeekStart) = PlannerText.weekRowLabel(isoWeekNumber(week), ranges.describe(week))

    private fun selectedLine(week: WeekStart) = PlannerText.selectedWeek(ranges.describe(week))

    private fun monthOf(week: WeekStart) = YearMonth(week.date.year, week.date.month)

    private fun monthTitle(month: YearMonth) = ranges.monthTitle(month.year, month.month)

    private fun gridOf(month: YearMonth): List<WeekStart> =
        generateSequence(WeekStart.containing(month.firstDay)) { it.next() }.takeWhile { it.date <= month.lastDay }.toList()

    private fun YearMonth.plusMonths(count: Int): YearMonth = plus(count, DateTimeUnit.MONTH)

    private val header get() = rule.onNodeWithTag(PlannerTestTags.WEEK_HEADER)
    private val panel get() = rule.onNodeWithTag(PlannerTestTags.PLANNER_PANEL)
    private val monthArea get() = rule.onNodeWithTag(PlannerTestTags.PICKER_MONTH_AREA)
    private val chooserArea get() = rule.onNodeWithTag(PlannerTestTags.CHOOSER_WEEK_AREA)

    private fun exists(description: String) =
        rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun textExists(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun highlighted(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SwipeHighlighted) == true

    private fun alpha() = testTask("alpha", title = "Alpha task", category = TestCategories.WORK_TASKS, weekStart = current)
    private fun bravo() = testTask("bravo", title = "Bravo task", category = TestCategories.WORK_TASKS, weekStart = current)

    private fun start(
        fake: FakeTaskOperations = FakeTaskOperations().apply { seed(alpha(), bravo()) },
        preferences: FakePlannerPreferences = FakePlannerPreferences(),
    ): FakeTaskOperations {
        rule.startApp(fake, preferences = preferences)
        rule.waitForIdle()
        return fake
    }

    private fun observed(fake: FakeTaskOperations) = rule.onFake(fake) { observedWeeks.toList() }

    private fun showsWeek(week: WeekStart) = exists(headerName(week))

    private fun weeklyTabIsSelected() = rule.onAllNodes(isSelectable() and hasText(PlannerText.WEEKLY) and isSelected())
        .fetchSemanticsNodes().isNotEmpty()

    private fun inboxTab() = rule.onNode(isSelectable() and hasText(PlannerText.INBOX))

    private fun centreYOfDescription(description: String) = rule.onNodeWithContentDescription(description).windowBounds().center.y

    private fun workHeading() = PlannerText.categoryHeaderLabel(TestCategories.WORK_TASKS, 0, 2)

    // The two-finger sequence.

    /**
     * Finger 0 goes down on [first] at [start]; unless [beforeClaim], it then moves [claimDx] dp, which crosses the slop
     * and claims the drag ([afterClaim] runs). Finger 1 goes down on [second] at [secondAt] ([afterSecondDown] runs).
     * Finger 0 then moves on to [endDx] dp from its start, lifts, and finger 1 lifts after it.
     */
    private fun twoFinger(
        first: SemanticsNodeInteraction,
        start: TouchInjectionScope.() -> Offset,
        claimDx: Float,
        endDx: Float,
        second: SemanticsNodeInteraction,
        secondAt: TouchInjectionScope.() -> Offset,
        beforeClaim: Boolean,
        afterClaim: () -> Unit = {},
        afterSecondDown: () -> Unit = {},
        secondLiftsFirst: Boolean = false,
        afterSecondLift: () -> Unit = {},
    ) {
        var from = Offset.Zero
        var at = Offset.Zero
        first.performTouchInput {
            from = start()
            at = from
            down(0, from)
        }
        if (!beforeClaim) {
            first.performTouchInput {
                at = dpOffset(from, claimDx)
                dragPointer(0, from, at)
            }
            rule.waitForIdle()
            afterClaim()
        }
        second.performTouchInput { down(1, secondAt()) }
        rule.waitForIdle()
        afterSecondDown()
        if (secondLiftsFirst) {
            // A brief second touch: finger 1 lifts at once, before finger 0 moves on. Lifted through the first node.
            first.performTouchInput { up(1) }
            rule.waitForIdle()
            afterSecondLift()
        }
        first.performTouchInput { dragPointer(0, at, dpOffset(from, endDx)) }
        first.performTouchInput { up(0) }
        // Lifted through the first node: the second one may be gone by now (a step can relabel or close it).
        if (!secondLiftsFirst) first.performTouchInput { up(1) }
        rule.waitForIdle()
    }

    /**
     * Finger 0 goes down on [first] at [start] and claims the drag ([claimDx]); finger 1 goes down on [second] and stays
     * down ([afterSecondDown] runs). Finger 0 lifts and lands again at the same start, moves [claimDx] and then to [endDx]
     * and lifts ([whileRelanded] runs after the new landing's claim distance and [whileSecondHeld] once it has lifted,
     * both with finger 1 still down). Finger 1 lifts last.
     */
    private fun reLanding(
        first: SemanticsNodeInteraction,
        start: TouchInjectionScope.() -> Offset,
        claimDx: Float,
        endDx: Float,
        second: SemanticsNodeInteraction,
        secondAt: TouchInjectionScope.() -> Offset,
        afterSecondDown: () -> Unit = {},
        whileRelanded: () -> Unit = {},
        whileSecondHeld: () -> Unit = {},
    ) {
        var from = Offset.Zero
        first.performTouchInput {
            from = start()
            down(0, from)
            dragPointer(0, from, dpOffset(from, claimDx))
        }
        rule.waitForIdle()
        second.performTouchInput { down(1, secondAt()) }
        rule.waitForIdle()
        afterSecondDown()
        first.performTouchInput { up(0) }
        rule.waitForIdle()
        first.performTouchInput {
            down(0, from)
            dragPointer(0, from, dpOffset(from, claimDx))
        }
        rule.waitForIdle()
        whileRelanded()
        first.performTouchInput { dragPointer(0, dpOffset(from, claimDx), dpOffset(from, endDx)) }
        first.performTouchInput { up(0) }
        rule.waitForIdle()
        whileSecondHeld()
        first.performTouchInput { up(1) }
        rule.waitForIdle()
    }

    // G1: an edge-zone drag never activates the control it started on.

    /**
     * The v2 section 3 header is `[search] [<] [range] [>] [eye]`, so the window's edge zones hold the Search button (left)
     * and the Show completed toggle (right). [afterRelease] states what must not have happened to that control.
     */
    private fun edgeDragOnHeaderControl(
        name: String,
        control: () -> SemanticsNodeInteraction,
        fromLeft: Boolean,
        vertical: Boolean,
        preferences: FakePlannerPreferences,
        afterRelease: () -> Unit,
    ) {
        val fake = start(preferences = preferences)
        val before = observed(fake)
        val bounds = control().windowBounds()
        val windowWidth = rule.activity.window.decorView.width.toFloat()
        val startX = if (fromLeft) 10f * density else windowWidth - 10f * density
        // Horizontal: 24 dp inward at the control's centre. Vertical: 24 dp down, from 12 dp above its centre to 12 dp below.
        val endX = if (vertical) startX else if (fromLeft) startX + 24f * density else startX - 24f * density
        val startY = if (vertical) bounds.center.y - 12f * density else bounds.center.y
        val endY = if (vertical) bounds.center.y + 12f * density else bounds.center.y
        assertTrue(
            bounds.left < min(startX, endX) && max(startX, endX) < bounds.right &&
                bounds.top < min(startY, endY) && max(startY, endY) < bounds.bottom,
            "the 10 dp start and the 24 dp move are inside the $name $bounds (x $startX to $endX, y $startY to $endY)",
        )
        val origin = header.windowBounds().topLeft
        val startLocal = Offset(startX, startY) - origin
        val endLocal = Offset(endX, endY) - origin

        header.performTouchInput {
            down(startLocal)
            dragPointer(0, startLocal, endLocal)
        }
        rule.waitForIdle()
        expect(!highlighted(PlannerText.PREVIOUS_WEEK_LABEL) && !highlighted(PlannerText.NEXT_WEEK_LABEL)) {
            "no arrow tint appears for an edge-zone drag"
        }
        header.releaseGesture(rule)

        expect(showsWeek(current)) { "the week is unchanged after releasing inside the $name" }
        expect(observed(fake) == before) { "no week was observed: ${observed(fake)} vs $before" }
        afterRelease()
        finish()
    }

    private fun edgeDragOnSearchButton(vertical: Boolean) {
        val preferences = FakePlannerPreferences()
        edgeDragOnHeaderControl(
            "Search button",
            { rule.onNodeWithTag(PlannerTestTags.SEARCH_BUTTON) },
            fromLeft = true,
            vertical = vertical,
            preferences = preferences,
        ) {
            expect(rule.onAllNodesWithTag(PlannerTestTags.SEARCH_FIELD).fetchSemanticsNodes().isEmpty()) {
                "Search did not open"
            }
            expect(rule.onAllNodesWithTag(PlannerTestTags.SHOW_COMPLETED_TOGGLE).fetchSemanticsNodes().isNotEmpty()) {
                "the Weekly header is still shown"
            }
        }
    }

    private fun edgeDragOnShowCompletedToggle(vertical: Boolean) {
        val preferences = FakePlannerPreferences()
        val stored = preferences.showCompleted
        edgeDragOnHeaderControl(
            "Show completed toggle",
            { rule.onNodeWithTag(PlannerTestTags.SHOW_COMPLETED_TOGGLE) },
            fromLeft = false,
            vertical = vertical,
            preferences = preferences,
        ) {
            expect(preferences.showCompleted == stored && preferences.showCompletedWrites.isEmpty()) {
                "the stored Show completed value is unchanged and was never written"
            }
            expect(rule.onAllNodesWithTag(PlannerTestTags.SEARCH_FIELD).fetchSemanticsNodes().isEmpty()) { "Search did not open" }
        }
    }

    @Test
    fun anEdgeDragStartingOnTheSearchButtonDoesNotOpenSearch() = edgeDragOnSearchButton(vertical = false)

    @Test
    fun anEdgeDragStartingOnTheShowCompletedToggleDoesNotFlipIt() = edgeDragOnShowCompletedToggle(vertical = false)

    @Test
    fun aVerticalEdgeDragStartingOnTheSearchButtonDoesNotOpenSearch() = edgeDragOnSearchButton(vertical = true)

    @Test
    fun aVerticalEdgeDragStartingOnTheShowCompletedToggleDoesNotFlipIt() = edgeDragOnShowCompletedToggle(vertical = true)

    @Test
    fun aStationaryTapOnEachWeekArrowStillChangesTheWeekByOne() {
        val fake = start()

        rule.onNodeWithContentDescription(PlannerText.PREVIOUS_WEEK_LABEL).performClick()
        rule.waitForIdle()
        expect(showsWeek(current.previous())) { "Previous week tap shows the previous week" }
        rule.onNodeWithContentDescription(PlannerText.NEXT_WEEK_LABEL).performClick()
        rule.waitForIdle()
        expect(showsWeek(current)) { "Next week tap returns to the current week" }
        rule.onNodeWithContentDescription(PlannerText.NEXT_WEEK_LABEL).performClick()
        rule.waitForIdle()
        expect(showsWeek(current.next())) { "Next week tap shows the next week" }
        expect(observed(fake).takeLast(3) == listOf(current.previous(), current, current.next())) {
            "one week per tap: ${observed(fake)}"
        }
        finish()
    }

    private fun packWithTwoSubtasks(firstChecked: Boolean): FakeTaskOperations = FakeTaskOperations().apply {
        val checked = if (firstChecked) Instant.parse("2026-12-07T09:00:00Z") else null
        seedChecklistTask(
            testTask("pack", title = "Pack bag", weekStart = current),
            listOf(testChecklistItem("x1", "Passport", checkedAt = checked), testChecklistItem("x2", "Charger")),
        )
    }

    private fun openDetails(title: String = "Pack bag") {
        rule.onAllNodesWithText(title).onFirst().performScrollTo().performClick()
        rule.awaitText(PlannerText.TASK_DETAILS)
        rule.waitForIdle()
    }

    private fun subtaskRow(id: String) = rule.onNodeWithTag(PlannerTestTags.subtaskSwipe(ChecklistItemId(id)))

    private fun subtaskIsChecked(title: String) =
        rule.onNode(isToggleable() and hasText(title)).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ToggleableState) == androidx.compose.ui.state.ToggleableState.On

    private val checkHint get() = rule.onAllNodes(hasText(PlannerText.SWIPE_CHECK), useUnmergedTree = true)

    @Test
    fun anEdgeDragInsideASubtaskRowDoesNotToggleIt() {
        val fake = start(packWithTwoSubtasks(firstChecked = false))
        openDetails()
        val row = subtaskRow("x1").performScrollTo()
        val bounds = row.windowBounds()
        val startX = 17.5f * density // inside the 18 dp edge zone and inside the row, which begins at the page padding
        assertTrue(bounds.left < startX && startX < 18f * density, "the start is inside the row ($bounds) and the edge zone")
        val startLocal = Offset(startX - bounds.left, bounds.height / 2f)
        val endLocal = Offset(startLocal.x + 24f * density, startLocal.y)

        row.performTouchInput {
            down(startLocal)
            dragPointer(0, startLocal, endLocal)
        }
        rule.waitForIdle()
        expect(checkHint.fetchSemanticsNodes().isEmpty()) { "no Check hint is drawn for an edge-zone drag" }
        row.releaseGesture(rule)

        expect(!subtaskIsChecked("Passport")) { "Passport was toggled by the row's tap" }
        expect(rule.onFake(fake) { tickRequests.toList() }.isEmpty()) { "a tick was stored: ${rule.onFake(fake) { tickRequests.toList() }}" }
        finish()
    }

    // G2: a second pointer on the details subtask row.

    private fun secondPointerOnTheLastUnfinishedSubtask(
        secondInsideRow: Boolean,
        beforeClaim: Boolean,
        secondLiftsFirst: Boolean = false,
    ) {
        val fake = start(packWithTwoSubtasks(firstChecked = true))
        openDetails()
        val row = subtaskRow("x2").performScrollTo()
        twoFinger(
            first = row,
            start = { atWidth(0.25f) },
            claimDx = 30f,
            endDx = 110f,
            second = if (secondInsideRow) row else subtaskRow("x1"),
            secondAt = { atWidth(0.8f) },
            beforeClaim = beforeClaim,
            afterClaim = { expect(checkHint.fetchSemanticsNodes().isNotEmpty()) { "the claimed drag shows the Check hint" } },
            afterSecondDown = { expect(checkHint.fetchSemanticsNodes().isEmpty()) { "the offset returns to 0 when the second pointer arrives" } },
            secondLiftsFirst = secondLiftsFirst,
        )

        expect(!subtaskIsChecked("Charger")) { "the last subtask was toggled" }
        expect(subtaskIsChecked("Passport")) { "the other subtask was toggled by the second finger's tap" }
        expect(rule.onFake(fake) { !tasks.single { it.id == packId }.isCompleted }) { "the parent task was completed" }
        expect(rule.onFake(fake) { tickRequests.toList() }.isEmpty()) { "ticks stored: ${rule.onFake(fake) { tickRequests.toList() }}" }
        // After every finger has lifted, a one-finger swipe toggles normally.
        subtaskRow("x2").performScrollTo().gesture(rule) {
            val s = atWidth(0.25f)
            listOf(s, dpOffset(s, 110f))
        }
        expect(subtaskIsChecked("Charger")) { "a one-finger swipe afterwards toggles the subtask" }
        expect(rule.onFake(fake) { tasks.single { it.id == packId }.isCompleted }) { "and completes the parent" }
        finish()
    }

    @Test
    fun aSecondPointerInsideTheRowAfterTheClaimCancelsTheSubtaskSwipe() =
        secondPointerOnTheLastUnfinishedSubtask(secondInsideRow = true, beforeClaim = false)

    @Test
    fun aSecondPointerElsewhereInTheWindowAfterTheClaimCancelsTheSubtaskSwipe() =
        secondPointerOnTheLastUnfinishedSubtask(secondInsideRow = false, beforeClaim = false)

    @Test
    fun aSecondPointerInsideTheRowBeforeTheClaimCancelsTheSubtaskSwipe() =
        secondPointerOnTheLastUnfinishedSubtask(secondInsideRow = true, beforeClaim = true)

    @Test
    fun aSecondPointerElsewhereInTheWindowBeforeTheClaimCancelsTheSubtaskSwipe() =
        secondPointerOnTheLastUnfinishedSubtask(secondInsideRow = false, beforeClaim = true)

    // G2: the Weekly header and panel.

    private fun assertNoWeekTint(state: String) {
        expect(!highlighted(PlannerText.PREVIOUS_WEEK_LABEL) && !highlighted(PlannerText.NEXT_WEEK_LABEL)) {
            "the arrow tint clears $state"
        }
    }

    private fun oneFingerWeekSwipeStepsOnce(fake: FakeTaskOperations) {
        val before = observed(fake).size
        header.gesture(rule) {
            val s = atWidth(0.75f)
            listOf(s, dpOffset(s, -160f))
        }
        expect(observed(fake).size == before + 1) { "a one-finger swipe afterwards steps exactly once (${observed(fake).size - before})" }
    }

    private fun headerWithSecondPointer(
        secondOn: () -> SemanticsNodeInteraction,
        beforeClaim: Boolean,
        secondLiftsFirst: Boolean = false,
    ) {
        val fake = start()
        val before = observed(fake)
        twoFinger(
            first = header,
            start = { atWidth(0.75f) },
            claimDx = -30f,
            endDx = -120f,
            second = secondOn(),
            secondAt = { center },
            beforeClaim = beforeClaim,
            afterClaim = { expect(highlighted(PlannerText.NEXT_WEEK_LABEL)) { "the claimed drag tints the Next arrow" } },
            afterSecondDown = { assertNoWeekTint("when the second pointer arrives") },
            secondLiftsFirst = secondLiftsFirst,
        )

        expect(showsWeek(current)) { "the week is unchanged" }
        expect(observed(fake) == before) { "no week was observed: ${observed(fake)} vs $before" }
        expect(!textExists(PlannerText.CHOOSE_WEEK)) { "the week picker opened" }
        expect(weeklyTabIsSelected()) { "the Weekly tab is no longer selected (finger 2's tap switched screens)" }
        assertNoWeekTint("after release")
        if (showsWeek(current)) oneFingerWeekSwipeStepsOnce(fake)
        finish()
    }

    @Test
    fun aSecondPointerOnTheRangeButtonAfterTheClaimCancelsTheHeaderSwipe() =
        headerWithSecondPointer({ rule.onNodeWithContentDescription(headerName(current)) }, beforeClaim = false)

    @Test
    fun aSecondPointerOnTheRangeButtonBeforeTheClaimCancelsTheHeaderSwipe() =
        headerWithSecondPointer({ rule.onNodeWithContentDescription(headerName(current)) }, beforeClaim = true)

    @Test
    fun aSecondPointerOnAWeekArrowAfterTheClaimCancelsTheHeaderSwipeAndItsTap() =
        headerWithSecondPointer({ rule.onNodeWithContentDescription(PlannerText.PREVIOUS_WEEK_LABEL) }, beforeClaim = false)

    @Test
    fun aSecondPointerOnTheInboxTabAfterTheClaimCancelsTheHeaderSwipeAndTheTabTap() =
        headerWithSecondPointer({ inboxTab() }, beforeClaim = false)

    private fun panelWithSecondPointer(
        secondOn: () -> SemanticsNodeInteraction,
        beforeClaim: Boolean,
        secondLiftsFirst: Boolean = false,
    ) {
        val fake = start()
        val before = observed(fake)
        val top = panel.windowBounds().top
        val y = centreYOfDescription(workHeading()) - top
        twoFinger(
            first = panel,
            start = { Offset(width * 0.5f, y) },
            claimDx = -30f,
            endDx = -120f,
            second = secondOn(),
            secondAt = { center },
            beforeClaim = beforeClaim,
            afterClaim = { expect(highlighted(PlannerText.NEXT_WEEK_LABEL)) { "the claimed panel drag tints the Next arrow" } },
            afterSecondDown = { assertNoWeekTint("when the second pointer arrives") },
            secondLiftsFirst = secondLiftsFirst,
        )

        expect(showsWeek(current)) { "the week is unchanged" }
        expect(observed(fake) == before) { "no week was observed: ${observed(fake)} vs $before" }
        expect(!textExists(PlannerText.CHOOSE_WEEK)) { "the week picker opened (finger 2's tap on the range button)" }
        expect(!textExists(PlannerText.TASK_DETAILS)) { "a task's details opened (finger 2's tap on a row)" }
        assertNoWeekTint("after release")
        if (showsWeek(current)) oneFingerWeekSwipeStepsOnce(fake)
        finish()
    }

    @Test
    fun aSecondPointerOnTheRangeButtonBeforeTheClaimCancelsThePanelSwipe() =
        panelWithSecondPointer({ rule.onNodeWithContentDescription(headerName(current)) }, beforeClaim = true)

    @Test
    fun aSecondPointerOnTheRangeButtonAfterTheClaimCancelsThePanelSwipe() =
        panelWithSecondPointer({ rule.onNodeWithContentDescription(headerName(current)) }, beforeClaim = false)

    @Test
    fun aSecondPointerOnAnotherHeadingAfterTheClaimCancelsThePanelSwipe() =
        panelWithSecondPointer(
            { rule.onNodeWithContentDescription(PlannerText.categoryHeaderLabel(TestCategories.FITNESS, 0, 0)) },
            beforeClaim = false,
        )

    @Test
    fun aSecondPointerOnATaskRowAfterTheClaimCancelsThePanelSwipe() =
        panelWithSecondPointer({ rule.onNodeWithText("Bravo task") }, beforeClaim = false)

    // G2: the week picker.

    private fun openPicker() {
        rule.onNodeWithContentDescription(headerName(current)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertExists()
    }

    private fun pickerWithSecondPointer(
        secondOn: (WeekStart) -> SemanticsNodeInteraction,
        beforeClaim: Boolean,
        secondMovesDownDp: Float = 0f,
    ) {
        start()
        val month = monthOf(current)
        val grid = gridOf(month)
        val other = grid.first { it != current }
        openPicker()
        val sheetBefore = monthArea.windowBounds()
        twoFinger(
            first = monthArea,
            start = { atWidth(0.6f) },
            claimDx = -30f,
            endDx = -150f,
            second = secondOn(other),
            secondAt = { center },
            beforeClaim = beforeClaim,
            afterClaim = { expect(highlighted(PlannerText.NEXT_MONTH_LABEL)) { "the claimed drag tints the next-month arrow" } },
            afterSecondDown = {
                expect(!highlighted(PlannerText.PREVIOUS_MONTH_LABEL) && !highlighted(PlannerText.NEXT_MONTH_LABEL)) {
                    "the arrow tint clears when the second pointer arrives"
                }
                if (secondMovesDownDp != 0f) {
                    secondOn(other).performTouchInput { dragPointer(1, center, dpOffset(center, 0f, secondMovesDownDp)) }
                    rule.waitForIdle()
                    expect(monthArea.windowBounds() == sheetBefore) { "the sheet was dragged by the second finger" }
                }
            },
        )

        val pickerShown = textExists(PlannerText.CHOOSE_WEEK)
        expect(pickerShown) { "the week picker was dismissed" }
        if (!pickerShown) finish() // the rest needs the sheet
        expect(monthArea.windowBounds() == sheetBefore) { "the sheet moved: ${monthArea.windowBounds()} vs $sheetBefore" }
        expect(textExists(monthTitle(month))) { "the month is unchanged" }
        expect(exists(selectedLine(current))) { "the selected week is unchanged" }
        // After every finger has lifted, a one-finger swipe steps exactly once.
        monthArea.gesture(rule) {
            val s = atWidth(0.6f)
            listOf(s, dpOffset(s, -150f))
        }
        expect(textExists(monthTitle(month.plusMonths(1)))) { "a one-finger swipe afterwards shows the next month" }
        finish()
    }

    @Test
    fun aSecondPointerOnAWeekRowAfterTheClaimCancelsTheMonthSwipeAndTheRowTap() =
        pickerWithSecondPointer({ rule.onNodeWithContentDescription(rowName(it)) }, beforeClaim = false)

    @Test
    fun aSecondPointerOnAWeekRowBeforeTheClaimCancelsTheMonthSwipe() =
        pickerWithSecondPointer({ rule.onNodeWithContentDescription(rowName(it)) }, beforeClaim = true)

    @Test
    fun aSecondPointerOnTheNextWeekButtonOutsideTheMonthAreaCancelsTheMonthSwipe() =
        pickerWithSecondPointer({ rule.onNodeWithText(PlannerText.NEXT_WEEK) }, beforeClaim = false)

    // G2: the compact Inbox chooser.

    private fun openScheduleChooser(fake: FakeTaskOperations) {
        rule.onFake(fake) { seed(testTask("inb", title = "Inbox item", weekStart = null)) }
        inboxTab().performClick()
        rule.awaitText("Inbox item")
        rule.onNode(hasText(PlannerText.SCHEDULE) and hasClickAction()).performClick()
        rule.awaitText(PlannerText.MOVE_TO_WEEK)
        rule.waitForIdle()
    }

    private fun chooserWithSecondPointer(
        secondOn: () -> SemanticsNodeInteraction,
        beforeClaim: Boolean,
        secondMovesDownDp: Float = 0f,
    ) {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)
        val sheetBefore = chooserArea.windowBounds()
        twoFinger(
            first = chooserArea,
            start = { atWidth(0.6f) },
            claimDx = -30f,
            endDx = -150f,
            second = secondOn(),
            secondAt = { center },
            beforeClaim = beforeClaim,
            afterClaim = { expect(highlighted(PlannerText.NEXT_WEEK_LABEL)) { "the claimed drag tints the Next week arrow" } },
            afterSecondDown = {
                expect(!highlighted(PlannerText.PREVIOUS_WEEK_LABEL) && !highlighted(PlannerText.NEXT_WEEK_LABEL)) {
                    "the arrow tint clears when the second pointer arrives"
                }
                if (secondMovesDownDp != 0f) {
                    secondOn().performTouchInput { dragPointer(1, center, dpOffset(center, 0f, secondMovesDownDp)) }
                    rule.waitForIdle()
                    expect(chooserArea.windowBounds() == sheetBefore) { "the sheet was dragged by the second finger" }
                }
            },
        )

        val chooserShown = textExists(PlannerText.MOVE_TO_WEEK)
        expect(chooserShown) { "the chooser was dismissed" }
        if (!chooserShown) finish() // the rest needs the sheet
        expect(chooserArea.windowBounds() == sheetBefore) { "the sheet moved: ${chooserArea.windowBounds()} vs $sheetBefore" }
        expect(exists(ranges.describe(current))) { "the chosen week is unchanged" }
        expect(rule.onFake(fake) { moveCalls } == 0) { "nothing was moved" }
        // After every finger has lifted, a one-finger swipe steps exactly once.
        chooserArea.gesture(rule) {
            val s = atWidth(0.6f)
            listOf(s, dpOffset(s, -150f))
        }
        expect(exists(ranges.describe(current.next()))) { "a one-finger swipe afterwards chooses the next week" }
        finish()
    }

    @Test
    fun aSecondPointerOnTheWeekArrowAfterTheClaimCancelsTheChooserSwipe() =
        chooserWithSecondPointer({ rule.onNodeWithContentDescription(PlannerText.NEXT_WEEK_LABEL) }, beforeClaim = false)

    @Test
    fun aSecondPointerOnTheNextWeekChipOutsideTheWeekRowCancelsTheChooserSwipe() =
        chooserWithSecondPointer({ rule.onNodeWithText(PlannerText.NEXT_WEEK) }, beforeClaim = false)

    @Test
    fun aSecondPointerOnTheWeekArrowBeforeTheClaimCancelsTheChooserSwipe() =
        chooserWithSecondPointer({ rule.onNodeWithContentDescription(PlannerText.NEXT_WEEK_LABEL) }, beforeClaim = true)

    // G2, review round: the second finger lifts first (a brief accidental touch).

    @Test
    fun aBriefSecondTouchOnTheRangeButtonAfterTheClaimLeavesTheHeaderSwipeCancelled() =
        headerWithSecondPointer({ rule.onNodeWithContentDescription(headerName(current)) }, beforeClaim = false, secondLiftsFirst = true)

    @Test
    fun aBriefSecondTouchOnATaskRowAfterTheClaimLeavesThePanelSwipeCancelled() =
        panelWithSecondPointer({ rule.onNodeWithText("Bravo task") }, beforeClaim = false, secondLiftsFirst = true)

    @Test
    fun aBriefSecondTouchOnAnotherSubtaskRowAfterTheClaimLeavesTheSubtaskSwipeCancelled() =
        secondPointerOnTheLastUnfinishedSubtask(secondInsideRow = false, beforeClaim = false, secondLiftsFirst = true)

    @Test
    fun aBriefSecondTouchInsideTheSubtaskRowAfterTheClaimLeavesTheSubtaskSwipeCancelled() =
        secondPointerOnTheLastUnfinishedSubtask(secondInsideRow = true, beforeClaim = false, secondLiftsFirst = true)

    // G2, review round: the first finger lands again while the second is still held.

    @Test
    fun aFingerThatLandsAgainWhileTheSecondIsHeldDoesNotStepTheWeek() {
        val fake = start()
        val before = observed(fake)
        reLanding(
            first = header,
            start = { atWidth(0.75f) },
            claimDx = -30f,
            endDx = -120f,
            second = rule.onNodeWithContentDescription(headerName(current)),
            secondAt = { center },
            afterSecondDown = { assertNoWeekTint("when the second pointer arrives") },
            whileRelanded = { assertNoWeekTint("while the finger that landed again drags") },
            whileSecondHeld = {
                expect(showsWeek(current)) { "the week changed while the second finger was still down" }
                expect(observed(fake) == before) { "a week was observed while the second finger was down: ${observed(fake)}" }
                assertNoWeekTint("after the finger that landed again lifted")
            },
        )

        expect(showsWeek(current)) { "the week is unchanged once every finger lifted" }
        expect(observed(fake) == before) { "no week was observed: ${observed(fake)} vs $before" }
        expect(!textExists(PlannerText.CHOOSE_WEEK)) { "the week picker opened (finger 2's tap on the range button)" }
        assertNoWeekTint("after release")
        if (showsWeek(current)) oneFingerWeekSwipeStepsOnce(fake)
        finish()
    }

    @Test
    fun aFingerThatLandsAgainWhileTheSecondIsHeldDoesNotToggleTheSubtask() {
        val fake = start(packWithTwoSubtasks(firstChecked = true))
        openDetails()
        val row = subtaskRow("x2").performScrollTo()
        reLanding(
            first = row,
            start = { atWidth(0.25f) },
            claimDx = 30f,
            endDx = 110f,
            second = subtaskRow("x1"),
            secondAt = { atWidth(0.8f) },
            afterSecondDown = { expect(checkHint.fetchSemanticsNodes().isEmpty()) { "the offset returns to 0 when the second pointer arrives" } },
            whileRelanded = { expect(checkHint.fetchSemanticsNodes().isEmpty()) { "a Check hint is drawn for the finger that landed again" } },
            whileSecondHeld = {
                expect(!subtaskIsChecked("Charger")) { "the last subtask was toggled while the second finger was still down" }
                expect(checkHint.fetchSemanticsNodes().isEmpty()) { "a Check hint stays after the finger that landed again lifted" }
            },
        )

        expect(!subtaskIsChecked("Charger")) { "the last subtask was toggled" }
        expect(subtaskIsChecked("Passport")) { "the other subtask was toggled by the second finger's tap" }
        expect(rule.onFake(fake) { !tasks.single { it.id == packId }.isCompleted }) { "the parent task was completed" }
        expect(rule.onFake(fake) { tickRequests.toList() }.isEmpty()) { "ticks stored: ${rule.onFake(fake) { tickRequests.toList() }}" }
        subtaskRow("x2").performScrollTo().gesture(rule) {
            val s = atWidth(0.25f)
            listOf(s, dpOffset(s, 110f))
        }
        expect(subtaskIsChecked("Charger")) { "a one-finger swipe afterwards toggles the subtask" }
        finish()
    }

    @Test
    fun aFingerThatLandsAgainWhileTheSecondIsHeldDoesNotStepTheMonth() {
        start()
        val month = monthOf(current)
        val other = gridOf(month).first { it != current }
        openPicker()
        reLanding(
            first = monthArea,
            start = { atWidth(0.6f) },
            claimDx = -30f,
            endDx = -150f,
            second = rule.onNodeWithContentDescription(rowName(other)),
            secondAt = { center },
            whileRelanded = {
                expect(!highlighted(PlannerText.PREVIOUS_MONTH_LABEL) && !highlighted(PlannerText.NEXT_MONTH_LABEL)) {
                    "an arrow is tinted while the finger that landed again drags"
                }
            },
            whileSecondHeld = {
                expect(textExists(monthTitle(month))) { "the month changed while the second finger was still down" }
            },
        )

        expect(textExists(monthTitle(month))) { "the month is unchanged once every finger lifted" }
        expect(exists(selectedLine(current))) { "the selected week is unchanged (finger 2's tap on a week row)" }
        monthArea.gesture(rule) {
            val s = atWidth(0.6f)
            listOf(s, dpOffset(s, -150f))
        }
        expect(textExists(monthTitle(month.plusMonths(1)))) { "a one-finger swipe afterwards shows the next month" }
        finish()
    }

    // The second pointer on the date calendar (its guard sits on the dialog box).

    private val locale by lazy { rule.activity.resources.configuration.locales[0] }
    private val dates by lazy { AndroidTaskDateFormat(locale) }
    private val december9 = LocalDate(2026, 12, 9)
    private val december16 = LocalDate(2026, 12, 16)

    private fun calendarDay(date: LocalDate) = rule.onNodeWithTag(PlannerTestTags.dateDay(date))

    private fun daySelected(date: LocalDate) =
        calendarDay(date).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    private fun calendarWithSecondPointer(beforeClaim: Boolean, secondLiftsFirst: Boolean = false) {
        val picked = mutableListOf<LocalDate>()
        var dismissed = 0
        rule.setContent {
            val tag = LocalConfiguration.current.locales[0]
            val weekRanges = remember(tag) { AndroidWeekRangeFormat(tag) }
            val taskDates = remember(tag) { AndroidTaskDateFormat(tag) }
            CompositionLocalProvider(LocalWeekRangeFormat provides weekRanges, LocalTaskDateFormat provides taskDates) {
                DayflowTheme(darkTheme = false) {
                    DueDatePickerDialog(
                        initial = december9,
                        title = "Choose a planned day",
                        confirmText = PlannerText.USE_DATE,
                        onPick = { picked += it },
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Choose a planned day").assertExists()
        val calendar = rule.onNodeWithTag(PlannerTestTags.DATE_CALENDAR)
        val december = YearMonth(2026, kotlinx.datetime.Month.DECEMBER)
        twoFinger(
            first = calendar,
            start = { atWidth(0.75f) },
            claimDx = -30f,
            endDx = -150f,
            second = calendarDay(december16),
            secondAt = { center },
            beforeClaim = beforeClaim,
            afterClaim = { expect(highlighted(PlannerText.NEXT_MONTH_LABEL)) { "the claimed drag tints the next-month arrow" } },
            afterSecondDown = {
                expect(!highlighted(PlannerText.PREVIOUS_MONTH_LABEL) && !highlighted(PlannerText.NEXT_MONTH_LABEL)) {
                    "the arrow tint clears when the second pointer arrives"
                }
            },
            secondLiftsFirst = secondLiftsFirst,
        )

        expect(textExists(monthTitle(december))) { "the month is unchanged" }
        expect(textExists(dates.fullDate(december9))) { "the selected date line is unchanged" }
        expect(daySelected(december9)) { "the 9th is no longer selected" }
        expect(!daySelected(december16)) { "the 16th was picked by the second finger's tap" }
        expect(picked.isEmpty() && dismissed == 0) { "the dialog closed: picked $picked, dismissed $dismissed" }
        expect(!highlighted(PlannerText.PREVIOUS_MONTH_LABEL) && !highlighted(PlannerText.NEXT_MONTH_LABEL)) {
            "the arrow tint remains after release"
        }
        // After every finger has lifted, a one-finger swipe steps exactly once.
        calendar.gesture(rule) {
            val s = atWidth(0.75f)
            listOf(s, dpOffset(s, -150f))
        }
        expect(textExists(monthTitle(december.plusMonths(1)))) { "a one-finger swipe afterwards shows January once" }
        finish()
    }

    @Test
    fun aSecondPointerOnADayButtonAfterTheClaimCancelsTheCalendarMonthSwipe() = calendarWithSecondPointer(beforeClaim = false)

    @Test
    fun aSecondPointerOnADayButtonBeforeTheClaimCancelsTheCalendarMonthSwipe() = calendarWithSecondPointer(beforeClaim = true)

    @Test
    fun aBriefSecondTouchOnADayButtonAfterTheClaimLeavesTheCalendarMonthSwipeCancelled() =
        calendarWithSecondPointer(beforeClaim = false, secondLiftsFirst = true)

    // Two-finger use that starts off a shortcut surface is not touched by the guard.

    private val weeklyTab get() = rule.onNode(isSelectable() and hasText(PlannerText.WEEKLY))

    @Test
    fun aTaskRowStillOpensItsDetailsWhileAFingerRestsOnTheBottomBar() {
        start()
        weeklyTab.performTouchInput { down(0, center) }
        rule.waitForIdle()
        rule.onNodeWithText("Bravo task").performTouchInput {
            down(1, center)
            up(1)
        }
        rule.awaitText(PlannerText.TASK_DETAILS)
        rule.waitForIdle()
        expect(textExists(PlannerText.TASK_DETAILS)) { "the second finger's tap on a task row did not open its details" }
        // The first finger's node may be gone with the page: the system takes the touch away.
        rule.onRoot().performTouchInput { cancel() }
        rule.waitForIdle()
        finish()
    }

    @Test
    fun aWeekArrowStillStepsOnTapWhileAFingerRestsOnTheBottomBar() {
        val fake = start()
        weeklyTab.performTouchInput { down(0, center) }
        rule.waitForIdle()
        rule.onNodeWithContentDescription(PlannerText.NEXT_WEEK_LABEL).performTouchInput {
            down(1, center)
            up(1)
        }
        rule.waitForIdle()
        expect(showsWeek(current.next())) { "the second finger's tap on the Next week arrow did not step the week" }
        expect(observed(fake).last() == current.next()) { "the next week was not observed: ${observed(fake)}" }
        rule.onRoot().performTouchInput { cancel() }
        rule.waitForIdle()
        finish()
    }

    // The second finger on a sheet's drag handle (the handle is guarded too).

    private val dragHandle get() = rule.onNode(hasContentDescription("Drag handle", ignoreCase = true), useUnmergedTree = true)

    @Test
    fun aSecondPointerOnThePickerDragHandleAfterTheClaimCancelsTheMonthSwipe() =
        pickerWithSecondPointer({ dragHandle }, beforeClaim = false, secondMovesDownDp = 80f)

    @Test
    fun aSecondPointerOnThePickerDragHandleBeforeTheClaimCancelsTheMonthSwipe() =
        pickerWithSecondPointer({ dragHandle }, beforeClaim = true, secondMovesDownDp = 80f)

    @Test
    fun aSecondPointerOnTheChooserDragHandleAfterTheClaimCancelsTheWeekRowSwipe() =
        chooserWithSecondPointer({ dragHandle }, beforeClaim = false, secondMovesDownDp = 80f)

    @Test
    fun aSecondPointerOnTheChooserDragHandleBeforeTheClaimCancelsTheWeekRowSwipe() =
        chooserWithSecondPointer({ dragHandle }, beforeClaim = true, secondMovesDownDp = 80f)

    // The second finger presses the handle's centre and does not move: the handle's own click is not cancelled by leaving
    // its bounds here, so only the guard keeps it from firing (finger 1 lifts first, then finger 2).

    @Test
    fun aStationarySecondPointerOnThePickerDragHandleAfterTheClaimCancelsTheMonthSwipe() =
        pickerWithSecondPointer({ dragHandle }, beforeClaim = false, secondMovesDownDp = 0f)

    @Test
    fun aStationarySecondPointerOnThePickerDragHandleBeforeTheClaimCancelsTheMonthSwipe() =
        pickerWithSecondPointer({ dragHandle }, beforeClaim = true, secondMovesDownDp = 0f)

    @Test
    fun aStationarySecondPointerOnTheChooserDragHandleAfterTheClaimCancelsTheWeekRowSwipe() =
        chooserWithSecondPointer({ dragHandle }, beforeClaim = false, secondMovesDownDp = 0f)

    @Test
    fun aStationarySecondPointerOnTheChooserDragHandleBeforeTheClaimCancelsTheWeekRowSwipe() =
        chooserWithSecondPointer({ dragHandle }, beforeClaim = true, secondMovesDownDp = 0f)

    // Controls: with one finger the handle does drag the sheet, so "not dragged" above is a meaningful result.

    @Test
    fun aOneFingerDragOnThePickerDragHandleStillMovesTheSheet() {
        start()
        openPicker()
        val before = monthArea.windowBounds()
        dragHandle.holdGesture(rule) {
            listOf(center, dpOffset(center, 0f, 80f))
        }
        val during = monthArea.windowBounds()
        dragHandle.cancelHeldGesture(rule)
        expect(during.top > before.top) { "the sheet did not follow a one-finger drag on its handle: $before then $during" }
        expect(textExists(PlannerText.CHOOSE_WEEK)) { "the picker closed after the drag was cancelled" }
        finish()
    }

    @Test
    fun aOneFingerDragOnTheChooserDragHandleStillMovesTheSheet() {
        val fake = start(FakeTaskOperations())
        openScheduleChooser(fake)
        val before = chooserArea.windowBounds()
        dragHandle.holdGesture(rule) {
            listOf(center, dpOffset(center, 0f, 80f))
        }
        val during = chooserArea.windowBounds()
        dragHandle.cancelHeldGesture(rule)
        expect(during.top > before.top) { "the sheet did not follow a one-finger drag on its handle: $before then $during" }
        expect(textExists(PlannerText.MOVE_TO_WEEK)) { "the chooser closed after the drag was cancelled" }
        finish()
    }
}
