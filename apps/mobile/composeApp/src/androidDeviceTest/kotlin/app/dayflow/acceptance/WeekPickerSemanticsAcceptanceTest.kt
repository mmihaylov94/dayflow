package app.dayflow.acceptance

import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.PlannerText
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The week picker's semantics on a device (AC-TF5 to AC-TF7): each Monday-to-Sunday row is one selectable button named
 * "Week {n}, {spoken range}" with its selected state and no separate day nodes; the month arrows, This week, Next week,
 * Cancel and Show week have labels and are at least 48 dp high; a row, the arrows and the shortcuts change only the
 * picker until Show week; Cancel and system Back keep the week; and the sheet fits a 360 dp wide window at 200% font
 * scale (the activity's display is forced, see [ForcedDisplay]).
 *
 * Dates are relative to the device clock, like the app's. Names use the platform formatter in the activity's locale.
 */
@RunWith(AndroidJUnit4::class)
class WeekPickerSemanticsAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()

    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }

    private fun headerName(week: WeekStart) = describeWeekHeader(week, current, ranges)

    private fun rowName(week: WeekStart) = PlannerText.weekRowLabel(isoWeekNumber(week), ranges.describe(week))

    private fun selectedLine(week: WeekStart) = PlannerText.selectedWeek(ranges.describe(week))

    private fun monthOf(week: WeekStart) = YearMonth(week.date.year, week.date.month)

    /** The weeks the picker's grid shows for [month]: the week of the 1st through the week of the last day. */
    private fun gridOf(month: YearMonth): List<WeekStart> =
        generateSequence(WeekStart.containing(month.firstDay)) { it.next() }.takeWhile { it.date <= month.lastDay }.toList()

    private fun row(week: WeekStart) = rule.onNode(hasContentDescription(rowName(week)))

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun start(): FakeTaskOperations {
        val fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    private fun openPicker(viewed: WeekStart = current) {
        rule.onNodeWithContentDescription(headerName(viewed)).performClick()
        rule.waitForIdle()
        rule.onNode(hasText(PlannerText.CHOOSE_WEEK) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }

    private fun systemBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
    }

    @Test
    fun eachWeekRowIsOneSelectableButtonNamedWithItsNumberAndRange() {
        start()
        openPicker()
        val grid = gridOf(monthOf(current))

        grid.forEach { week ->
            val name = rowName(week)
            assertTrue(name.startsWith("Week ${isoWeekNumber(week)}, "), name)
            assertTrue(ranges.describe(week) in name, name)
            val node = row(week)
            node.assertExists()
            node.assertHasClickAction()
            node.assert(isButton)
            node.assert(isSelectable())
            node.assertHeightIsAtLeast(48.dp)
            node.onChildren().assertCountEquals(0)
        }
        val rowTargets = rule.onAllNodes(isSelectable() and SemanticsMatcher("is a week row") {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.startsWith("Week ") == true
        })
        rowTargets.assertCountEquals(grid.size)
        captureScreen("week-picker-rows")
    }

    @Test
    fun theViewedWeekIsTheOnlySelectedRowAndTheSelectedWeekLineSpeaksIt() {
        start()
        openPicker()

        val grid = gridOf(monthOf(current))
        grid.forEach { week ->
            if (week == current) row(week).assertIsSelected() else row(week).assertIsNotSelected()
        }
        rule.onNodeWithContentDescription(selectedLine(current)).assertExists()
    }

    @Test
    fun tappingARowMovesTheSelectionAndTheSelectedWeekLineButNotTheWeek() {
        val fake = start()
        val observed = rule.onFake(fake) { observedWeeks.toList() }
        openPicker()
        val other = gridOf(monthOf(current)).first { it != current }

        row(other).performScrollTo().performClick()
        rule.waitForIdle()

        row(other).assertIsSelected()
        row(current).assertIsNotSelected()
        rule.onNodeWithContentDescription(selectedLine(other)).assertExists()
        assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() }, "nothing navigates before Show week")
    }

    @Test
    fun theMonthArrowsBrowseWithoutChangingTheSelectionAndAMonthsEdgeRowIsSelectable() {
        val month = monthOf(current)
        val nextMonth = month.plus(1, DateTimeUnit.MONTH)
        start()
        openPicker()
        rule.onNodeWithText(ranges.monthTitle(month.year, month.month)).assertExists()

        rule.onNodeWithContentDescription(PlannerText.NEXT_MONTH_LABEL).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(ranges.monthTitle(nextMonth.year, nextMonth.month)).assertExists()
        val first = gridOf(nextMonth).first()
        row(first).performScrollTo().performClick()
        rule.waitForIdle()
        row(first).assertIsSelected()
        rule.onNodeWithContentDescription(selectedLine(first)).assertExists()

        rule.onNodeWithContentDescription(PlannerText.PREVIOUS_MONTH_LABEL).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(ranges.monthTitle(month.year, month.month)).assertExists()
        if (first in gridOf(month)) {
            row(first).assertIsSelected() // the week shared by both months' grids keeps its selection
        } else {
            row(current).assertIsNotSelected()
        }
        rule.onNodeWithContentDescription(selectedLine(first)).assertExists()
    }

    @Test
    fun showWeekMovesToTheSelectedWeekFromAnotherMonthsGrid() {
        val fake = start()
        openPicker()
        val nextMonth = monthOf(current).plus(1, DateTimeUnit.MONTH)
        val target = gridOf(nextMonth).last()
        rule.onNodeWithContentDescription(PlannerText.NEXT_MONTH_LABEL).performClick()
        rule.waitForIdle()
        row(target).performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.SHOW_WEEK).performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.SHOW_WEEK).assertDoesNotExist()
        rule.onNodeWithContentDescription(headerName(target)).assertExists()
        assertEquals(target, rule.onFake(fake) { observedWeeks.last() })
    }

    @Test
    fun theMonthArrowsTheShortcutsAndTheButtonsHaveLabelsAndAreBigEnough() {
        start()
        openPicker()

        listOf(PlannerText.PREVIOUS_MONTH_LABEL, PlannerText.NEXT_MONTH_LABEL).forEach { label ->
            val arrow = rule.onNodeWithContentDescription(label)
            arrow.assertHasClickAction()
            arrow.assertIsEnabled()
            arrow.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        }
        listOf(PlannerText.THIS_WEEK, PlannerText.NEXT_WEEK, PlannerText.CANCEL, PlannerText.SHOW_WEEK).forEach { text ->
            val button = rule.onNodeWithText(text)
            button.performScrollTo()
            button.assertHasClickAction()
            button.assertIsEnabled()
            button.assert(isButton)
            button.assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun theShortcutsSelectTheirWeekAndCancelKeepsTheOriginalWeek() {
        val fake = start()
        val observed = rule.onFake(fake) { observedWeeks.toList() }
        openPicker()

        rule.onNodeWithText(PlannerText.NEXT_WEEK).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(selectedLine(current.next())).assertExists()
        rule.onNodeWithContentDescription(rowName(current.next())).assertIsSelected()
        rule.onNodeWithText(PlannerText.THIS_WEEK).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(selectedLine(current)).assertExists()
        rule.onNodeWithText(PlannerText.NEXT_WEEK).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CANCEL).performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
        rule.onNodeWithContentDescription(headerName(current)).assertExists()
        assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() }, "Cancel selected no week")
    }

    @Test
    fun systemBackClosesThePickerAndKeepsTheWeek() {
        val fake = start()
        val observed = rule.onFake(fake) { observedWeeks.toList() }
        openPicker()
        rule.onNodeWithText(PlannerText.NEXT_WEEK).performClick()
        rule.waitForIdle()

        systemBack()

        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertDoesNotExist()
        rule.onNodeWithContentDescription(headerName(current)).assertExists()
        assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() })
    }

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun theSheetFitsA360DpWindowAtTwoHundredPercentFontScale() {
        start()
        val density = rule.activity.resources.displayMetrics.density
        assertEquals(2f, rule.activity.resources.configuration.fontScale, "the font scale is forced")
        val windowWidth = rule.activity.window.decorView.width.toFloat()
        assertEquals(360f, windowWidth / density, 0.5f, "the scaled window is 360 dp wide")
        openPicker()
        val grid = gridOf(monthOf(current))
        val bottom = rule.activity.bottomLimitPx()

        val targets = listOf(
            "This week" to rule.onNodeWithText(PlannerText.THIS_WEEK),
            "Next week" to rule.onNodeWithText(PlannerText.NEXT_WEEK),
            "Previous month" to rule.onNodeWithContentDescription(PlannerText.PREVIOUS_MONTH_LABEL),
            "Next month" to rule.onNodeWithContentDescription(PlannerText.NEXT_MONTH_LABEL),
            "Month title" to rule.onNodeWithText(ranges.monthTitle(monthOf(current).year, monthOf(current).month)),
            "Cancel" to rule.onNodeWithText(PlannerText.CANCEL),
            "Show week" to rule.onNodeWithText(PlannerText.SHOW_WEEK),
        ) + grid.map { "Row ${isoWeekNumber(it)}" to row(it) }
        targets.forEach { (name, node) ->
            node.performScrollTo()
            node.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = name)
            val bounds = node.windowBounds()
            assertTrue(bounds.left >= 0f && bounds.right <= windowWidth, "$name is inside the window width: $bounds")
        }
        grid.forEach { week ->
            val heightDp = row(week).windowBounds().height / density
            Log.i(ACCEPTANCE_TAG, "week row ${isoWeekNumber(week)} height=$heightDp dp")
            assertTrue(heightDp >= 48f - 0.5f && heightDp < 72f, "week row ${isoWeekNumber(week)} is one line high: $heightDp dp")
        }
        captureScreen("week-picker-360dp-200pct")
    }
}
