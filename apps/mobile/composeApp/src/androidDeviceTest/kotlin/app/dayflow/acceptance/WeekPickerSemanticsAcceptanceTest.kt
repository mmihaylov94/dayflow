package app.dayflow.acceptance

import android.util.Log
import android.view.KeyEvent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.planner.AndroidTaskDateFormat
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.WeekPickerDialog
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.theme.DayflowTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import org.junit.After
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
 * Today has a circular outline wherever the grid shows it, and its week's name ends with the full date (V3 run 2). Those
 * tests fix the date: they show the real sheet over a real planner ViewModel with a [TestClock], and find the outline by
 * its pixels ([WeekRowImage]), because it has no semantics.
 *
 * In the other tests dates are relative to the device clock, like the app's. Names use the platform formatter in the
 * activity's locale.
 */
@RunWith(AndroidJUnit4::class)
class WeekPickerSemanticsAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 0)
    val locale = ForcedLocaleRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()

    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }

    private fun headerName(week: WeekStart) = describeWeekHeader(week, current, ranges)

    private val plannerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun stopThePlanner() = plannerScope.cancel()

    private fun rowName(week: WeekStart) = rule.weekRowName(week)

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

    // Today's outline (V3 run 2), on a fixed date

    /** The picker over a real planner ViewModel whose date is [clock]'s: 9:00 UTC on the date it was opened with. */
    private inner class FixedPicker(today: LocalDate) {
        val clock = TestClock(Instant.parse("${today}T09:00:00Z"))
        var zone: TimeZone = TimeZone.UTC
        var dark by mutableStateOf(false)
        var primary = Color.Unspecified
        var onPrimary = Color.Unspecified

        /** The outline's expected diameter by the text alone, and its line width, in pixels. */
        var textDiameter = 0f
        var lineWidth = 0f
        val planner = WeeklyPlannerViewModel(
            FakeTaskOperations(clock), clock, { zone }, FakeEditorDraftStore(), FakeCategoryOperations(),
            FakePlannerPreferences(), plannerScope,
        )

        val today get() = planner.uiState.today
        val picker get() = assertNotNull(planner.uiState.weekPicker)

        fun row(week: WeekStart) = rule.onNode(hasContentDescription(rule.weekRowName(week, today)))

        fun row(date: String) = row(weekOf(date))

        /** The clock moves to [instant] and the app resumes. */
        fun resumeAt(instant: String) {
            rule.runOnIdle {
                clock.now = Instant.parse(instant)
                planner.onDateMayHaveChanged()
            }
            rule.waitForIdle()
        }

        /** Every date of the shown grid that has the outline, each drawn in its row's color. */
        fun outlined(): List<LocalDate> {
            val state = rule.runOnIdle { picker }
            return gridOf(state.month).flatMap { week ->
                row(week).performScrollTo()
                val image = row(week).weekRowImage(rule)
                val color = if (week == state.selected) onPrimary else primary
                val diameter = minOf(textDiameter, image.column(0).let { it.endInclusive - it.start }, image.height.toFloat())
                (0..6).filter { day ->
                    val share = image.outlineShare(day, diameter, lineWidth, color)
                    assertTrue(share < 0.3f || share > 0.9f, "$week day $day has part of an outline: $share")
                    share > 0.9f
                }.map { week.date.plus(it, DateTimeUnit.DAY) }
            }
        }

        fun assertOutlined(expected: String?, message: String) {
            assertEquals(listOfNotNull(expected?.let(LocalDate::parse)), outlined(), message)
            val named = rule.onAllNodes(SemanticsMatcher("names today") { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { ", today is " in it }
            }).fetchSemanticsNodes()
            assertEquals(if (expected == null) 0 else 1, named.size, "$message: rows that name today")
            if (expected != null) row(expected).assertExists()
        }
    }

    private fun weekOf(date: String) = WeekStart.containing(LocalDate.parse(date))

    /** Shows the picker on [today]'s date, opened on the week of [viewed]. */
    private fun fixedPicker(today: String, viewed: String = today): FixedPicker {
        val fixed = rule.runOnUiThread { FixedPicker(LocalDate.parse(today)) }
        rule.setContent {
            val tag = LocalConfiguration.current.locales[0]
            CompositionLocalProvider(
                LocalWeekRangeFormat provides remember(tag) { AndroidWeekRangeFormat(tag) },
                LocalTaskDateFormat provides remember(tag) { AndroidTaskDateFormat(tag) },
            ) {
                DayflowTheme(darkTheme = fixed.dark) {
                    fixed.primary = MaterialTheme.colorScheme.primary
                    fixed.onPrimary = MaterialTheme.colorScheme.onPrimary
                    with(LocalDensity.current) {
                        fixed.textDiameter = MaterialTheme.typography.bodyLarge.fontSize.toPx() * 2.2f
                        fixed.lineWidth = 1.5.dp.toPx()
                    }
                    val planner = fixed.planner
                    planner.uiState.weekPicker?.let { picker ->
                        WeekPickerDialog(
                            selected = picker.selected,
                            month = picker.month,
                            today = planner.uiState.today,
                            confirmText = PlannerText.SHOW_WEEK,
                            onPreviousMonth = planner::showPickerPreviousMonth,
                            onNextMonth = planner::showPickerNextMonth,
                            onSelectWeek = planner::selectPickerWeek,
                            onThisWeek = { planner.selectPickerShortcut(next = false) },
                            onNextWeek = { planner.selectPickerShortcut(next = true) },
                            onConfirm = planner::confirmWeekPicker,
                            onDismiss = planner::dismissWeekPicker,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            fixed.planner.showWeek(weekOf(viewed))
            fixed.planner.openWeekPicker()
        }
        rule.waitForIdle()
        return fixed
    }

    private fun tap(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun arrow(label: String) {
        rule.onNodeWithContentDescription(label).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun swipeMonth(dx: Float) = rule.onNodeWithTag(PlannerTestTags.PICKER_MONTH_AREA).gesture(rule) {
        val start = atWidth(if (dx < 0) 0.75f else 0.35f)
        listOf(start, dpOffset(start, dx))
    }

    @Test
    @ForcedLocale("en-US")
    fun theWeekThatHoldsTodayIsOneButtonWhoseNameEndsWithTheFullDate() {
        val fixed = fixedPicker(today = "2026-12-16")

        val row = fixed.row("2026-12-16")
        val name = row.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertEquals(
            "Week 51, December 14 to 20, 2026, today is Wednesday, December 16, 2026",
            name.replace(Regex("[\\u2009\\u202F\\u00A0]"), " "),
        )
        row.assert(isButton)
        row.assert(isSelectable())
        row.assertHasClickAction()
        row.assertIsSelected()
        row.onChildren().assertCountEquals(0)
        rule.onAllNodes(isSelectable()).assertCountEquals(5) // December's five weeks, and no day of its own
    }

    @Test
    fun todayIsOutlinedInTheSelectedWeekAndInAnotherWeekInLightAndDark() {
        val fixed = fixedPicker(today = "2026-12-16")
        for (dark in listOf(false, true)) {
            rule.runOnIdle { fixed.dark = dark }
            val theme = if (dark) "dark" else "light"

            fixed.row("2026-12-16").performScrollTo().performClick()
            fixed.assertOutlined("2026-12-16", "in the selected week, $theme")
            fixed.row("2026-12-16").assertIsSelected()
            captureScreen("week-picker-today-selected-$theme")

            fixed.row("2026-12-23").performScrollTo().performClick()
            fixed.assertOutlined("2026-12-16", "outside the selected week, $theme")
            fixed.row("2026-12-16").assertIsNotSelected()
            fixed.row("2026-12-23").assertIsSelected()
            captureScreen("week-picker-today-other-$theme")
        }
    }

    @Test
    fun todayIsOutlinedAmongTheMutedDaysOfAnAdjacentMonth() {
        val fixed = fixedPicker(today = "2027-01-02", viewed = "2026-12-09") // Saturday of the week of 28 December

        fixed.assertOutlined("2027-01-02", "in December's last row")
        captureScreen("week-picker-today-adjacent")
        fixed.row("2027-01-02").performScrollTo().performClick()
        fixed.assertOutlined("2027-01-02", "in December's last row, selected")
        captureScreen("week-picker-today-adjacent-selected")
        arrow(PlannerText.NEXT_MONTH_LABEL)
        fixed.assertOutlined("2027-01-02", "in January's first row")
    }

    @Test
    fun theOutlineFollowsTodayAcrossMonthAndYearBoundaries() {
        val fixed = fixedPicker(today = "2026-11-30", viewed = "2026-12-09")
        fixed.assertOutlined("2026-11-30", "the grid's first day")

        listOf("2026-12-01", "2026-12-31", "2027-01-01", "2027-01-03").forEach { date ->
            fixed.resumeAt("${date}T09:00:00Z")
            fixed.assertOutlined(date, "December's grid on $date")
        }
        fixed.resumeAt("2027-01-04T09:00:00Z")
        fixed.assertOutlined(null, "the day after December's grid")
        rule.runOnIdle {
            assertEquals(YearMonth(2026, 12), fixed.picker.month)
            assertEquals(weekOf("2026-12-09"), fixed.picker.selected)
        }
    }

    @Test
    fun browsingAwayHidesTheOutlineAndComingBackShowsItWithArrowsAndSwipes() {
        val fixed = fixedPicker(today = "2026-12-16")

        arrow(PlannerText.NEXT_MONTH_LABEL)
        fixed.assertOutlined(null, "January does not show 16 December")
        captureScreen("week-picker-today-away")
        arrow(PlannerText.PREVIOUS_MONTH_LABEL)
        fixed.assertOutlined("2026-12-16", "back in December with the arrow")

        swipeMonth(150f)
        rule.runOnIdle { assertEquals(YearMonth(2026, 11), fixed.picker.month) }
        fixed.assertOutlined(null, "November")
        swipeMonth(-150f)
        rule.runOnIdle {
            assertEquals(YearMonth(2026, 12), fixed.picker.month)
            assertEquals(weekOf("2026-12-16"), fixed.picker.selected)
        }
        fixed.assertOutlined("2026-12-16", "back in December with a swipe")
    }

    @Test
    fun aNewDateMovesOnlyTheOutlineAndTheSpokenDate() {
        val fixed = fixedPicker(today = "2026-12-19") // Saturday
        fixed.row("2026-12-09").performScrollTo().performClick()
        rule.waitForIdle()
        val before = rule.runOnIdle { fixed.picker }

        fixed.resumeAt("2026-12-20T00:00:00Z")
        fixed.assertOutlined("2026-12-20", "Sunday of the same week")
        fixed.resumeAt("2026-12-21T00:00:00Z")
        fixed.assertOutlined("2026-12-21", "Monday of the next week")
        fixed.zone = TimeZone.of("UTC-5")
        fixed.resumeAt("2026-12-21T00:00:00Z")
        fixed.assertOutlined("2026-12-20", "still Sunday in the new time zone")

        assertEquals(before, rule.runOnIdle { fixed.picker }, "the month and the selection stay")
        fixed.row("2026-12-09").assertIsSelected()
    }

    @Test
    fun theShortcutsSelectTheirWeekAndTheOutlineStaysOnToday() {
        val fixed = fixedPicker(today = "2026-12-31", viewed = "2027-03-10")
        fixed.assertOutlined(null, "March")

        tap(PlannerText.THIS_WEEK)
        fixed.row("2026-12-31").assertIsSelected()
        fixed.assertOutlined("2026-12-31", "This week")
        tap(PlannerText.NEXT_WEEK)
        rule.runOnIdle { assertEquals(YearMonth(2027, 1), fixed.picker.month) }
        fixed.row("2027-01-04").assertIsSelected()
        fixed.assertOutlined("2026-12-31", "Next week, whose month starts with today's week")
    }

    @Test
    fun cancelKeepsTheViewedWeekAndShowWeekShowsTheSelectedOneNotTodays() {
        val fixed = fixedPicker(today = "2026-12-16", viewed = "2026-12-09")
        fixed.row("2026-12-23").performScrollTo().performClick()
        tap(PlannerText.CANCEL)
        rule.runOnIdle {
            assertNull(fixed.planner.uiState.weekPicker)
            assertEquals(weekOf("2026-12-09"), fixed.planner.uiState.selectedWeek)
            fixed.planner.openWeekPicker()
        }
        rule.waitForIdle()

        fixed.row("2026-12-23").performScrollTo().performClick()
        tap(PlannerText.SHOW_WEEK)
        rule.runOnIdle {
            assertNull(fixed.planner.uiState.weekPicker)
            assertEquals(weekOf("2026-12-23"), fixed.planner.uiState.selectedWeek)
        }
    }

    @Test
    fun theOutlineChangesNoRowAndNoNumber() = assertTheOutlineIsRoundAndMovesNothing("default")

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun theOutlineChangesNoRowAndNoNumberAtTwoHundredPercentFontScale() = assertTheOutlineIsRoundAndMovesNothing("360dp-200pct")

    @Test
    @ForcedDisplay(widthDp = 640, fontScale = 2f)
    fun theOutlineStaysInsideItsRowWhereTheColumnIsWiderThanTheRowIsHigh() = assertTheOutlineIsRoundAndMovesNothing("640dp-200pct")

    /**
     * Compares each row with today in it and the same row without: only a round line may differ, inside its column and its
     * row and centred on the number, on an ordinary row, on a muted day and on the selected row.
     */
    private fun assertTheOutlineIsRoundAndMovesNothing(name: String) {
        val fixed = fixedPicker(today = "2027-03-10", viewed = "2026-12-23")
        for (date in listOf("2026-12-16", "2027-01-02", "2026-12-23")) {
            fixed.resumeAt("2027-03-10T09:00:00Z")
            fixed.row(date).performScrollTo()
            val without = fixed.row(date).weekRowImage(rule)
            fixed.resumeAt("${date}T09:00:00Z")
            val with = fixed.row(date).weekRowImage(rule)

            assertEquals(without.screen, with.screen, "$date: the row's place and size")
            val drawn = with.differencesFrom(without)
            assertNotEquals(0, drawn.size, "$date has an outline")
            val day = weekOf(date).date.daysUntil(LocalDate.parse(date))
            val column = with.column(day)
            val centre = with.columnCentre(day)
            val diameter = minOf(fixed.textDiameter, column.endInclusive - column.start, with.height.toFloat())
            // The columns' widths are rounded to whole pixels and the line's edges are blended, hence the 2.5 px.
            val line = (diameter / 2 - fixed.lineWidth - 2.5f)..(diameter / 2 + 2.5f)
            val stray = drawn.filter { it.distanceTo(centre) !in line }
            assertTrue(stray.isEmpty(), "$date: ${stray.size} pixels changed away from the outline, such as ${stray.firstOrNull()}")
            val width = drawn.maxOf { it.x } - drawn.minOf { it.x } + 1
            val height = drawn.maxOf { it.y } - drawn.minOf { it.y } + 1
            Log.i(ACCEPTANCE_TAG, "$name $date outline $width x $height px, column ${column.endInclusive - column.start}, row ${with.height}")
            assertEquals(diameter, width, 2.5f, "$date: the outline's width")
            assertEquals(diameter, height, 2.5f, "$date: the outline's height")
            assertTrue(drawn.minOf { it.x } >= column.start - 1 && drawn.maxOf { it.x } <= column.endInclusive + 1, "$date: inside its column")
        }
        captureScreen("week-picker-today-$name")
    }

    // The three places that open the picker, on the device's date

    private fun assertTheDevicesTodayIsNamed() {
        rule.onNodeWithText(ranges.monthTitle(current.date.year, current.date.month)).assertExists()
        assertTrue(deviceToday() in current.date..current.endDate, "midnight did not pass during the test")
        val name = rowName(current)
        assertTrue(", today is " in name, name)
        rule.onNode(hasContentDescription(name)).assertIsSelected()
    }

    @Test
    fun thePickerOfTheWeeklyHeaderShowsToday() {
        start()
        openPicker()
        assertTheDevicesTodayIsNamed()
    }

    @Test
    fun thePickerOfTheTaskEditorShowsToday() {
        start()
        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        rule.expandMore()
        rule.onNodeWithContentDescription(PlannerText.CHANGE_WEEK_LABEL).performScrollTo().performClick()
        rule.waitForIdle()
        assertTheDevicesTodayIsNamed()
    }

    @Test
    fun thePickerOfTheSearchFilterShowsToday() {
        start()
        rule.onNodeWithContentDescription(PlannerText.SEARCH_TASKS).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.SEARCH_FILTERS).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(PlannerText.SCHEDULING_WEEK_LABEL).performScrollTo().performClick()
        rule.waitForIdle()
        assertTheDevicesTodayIsNamed()
    }
}
