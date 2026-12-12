package app.dayflow.acceptance

import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
import app.dayflow.planner.DueDatePickerDialog
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.SwipeHighlighted
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Dayflow date calendar on a device (AC-TF52, AC-TF61, D-71), hosted directly so the dates do not depend on the
 * device clock: a Monday-first grid in both English locales, every day a Button named by its full date with a selected
 * state and at least 48 dp high, the full-date line and the month title between the arrows, the "Use date" and "Next"
 * confirm labels, bounded weeks (one week, two months, a year end) that disable the arrows, days and swipes beyond them,
 * horizontal month swipes (one month per gesture, never from a short, vertical, cancelled or L-shaped drag), Back and
 * tapping outside cancelling, and the selection and month surviving a state restoration (rotation).
 *
 * The dialog is Material's container only, so its own window is inset from the screen and has no swipe edge zone.
 */
@RunWith(AndroidJUnit4::class)
class DateCalendarAcceptanceTest {
    @get:Rule(order = 0)
    val localeRule = ForcedLocaleRule()

    @get:Rule(order = 1)
    val displayRule = ForcedDisplayRule()

    @get:Rule(order = 2)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val picked = mutableListOf<LocalDate>()
    private var dismissed = 0

    private val locale by lazy { rule.activity.resources.configuration.locales[0] }
    private val ranges by lazy { AndroidWeekRangeFormat(locale) }
    private val dates by lazy { AndroidTaskDateFormat(locale) }

    private val december9 = LocalDate(2026, 12, 9)

    private fun day(year: Int, month: Int, dayOfMonth: Int) = LocalDate(year, month, dayOfMonth)

    private fun dayButton(date: LocalDate) = rule.onNodeWithTag(PlannerTestTags.dateDay(date))

    private val calendar get() = rule.onNodeWithTag(PlannerTestTags.DATE_CALENDAR)

    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Composable
    private fun Hosted(initial: LocalDate, confirmText: String, bounds: WeekStart?) {
        val tag = LocalConfiguration.current.locales[0]
        val weekRanges = remember(tag) { AndroidWeekRangeFormat(tag) }
        val taskDates = remember(tag) { AndroidTaskDateFormat(tag) }
        CompositionLocalProvider(LocalWeekRangeFormat provides weekRanges, LocalTaskDateFormat provides taskDates) {
            DayflowTheme(darkTheme = false) {
                var open by rememberSaveable { mutableStateOf(true) }
                if (open) {
                    DueDatePickerDialog(
                        initial = initial,
                        title = TITLE,
                        confirmText = confirmText,
                        onPick = {
                            picked += it
                            open = false
                        },
                        onDismiss = {
                            dismissed++
                            open = false
                        },
                        bounds = bounds,
                    )
                }
            }
        }
    }

    private fun show(initial: LocalDate = december9, confirmText: String = PlannerText.USE_DATE, bounds: WeekStart? = null) {
        rule.setContent { Hosted(initial, confirmText, bounds) }
        rule.waitForIdle()
        rule.onNodeWithText(TITLE).assertExists()
    }

    private fun title(year: Int, month: Month) = ranges.monthTitle(year, month)

    private fun assertMonthShown(year: Int, month: Month) {
        rule.onNodeWithText(title(year, month)).assertExists()
    }

    private fun assertSelectedLine(date: LocalDate) {
        rule.onNodeWithText(dates.fullDate(date)).assertExists()
    }

    private val previous get() = rule.onNodeWithContentDescription(PlannerText.PREVIOUS_MONTH_LABEL)
    private val next get() = rule.onNodeWithContentDescription(PlannerText.NEXT_MONTH_LABEL)

    private fun confirm(text: String = PlannerText.USE_DATE) = rule.onNodeWithText(text)

    /** One finger through the month area at its vertical centre: from [startFraction] of its width by ([dx], [dy]) dp. */
    private fun swipe(dx: Float, dy: Float = 0f, startFraction: Float = 0.5f, cancel: Boolean = false) {
        calendar.gesture(rule, cancel = cancel) {
            val start = atWidth(startFraction)
            listOf(start, dpOffset(start, dx, dy))
        }
    }

    private fun systemBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
    }

    // The layout and semantics.

    private fun assertMondayFirstDecember() {
        show()
        // 1 December 2026 is a Tuesday: the grid starts with one blank, so Monday 7 December starts the second row.
        val tuesday1 = dayButton(day(2026, 12, 1)).windowBounds()
        val wednesday2 = dayButton(day(2026, 12, 2)).windowBounds()
        val sunday6 = dayButton(day(2026, 12, 6)).windowBounds()
        val monday7 = dayButton(day(2026, 12, 7)).windowBounds()
        val monday14 = dayButton(day(2026, 12, 14)).windowBounds()
        val sunday13 = dayButton(day(2026, 12, 13)).windowBounds()
        assertEquals(tuesday1.top, wednesday2.top, "the 1st and the 2nd share a row")
        assertTrue(tuesday1.left > monday7.left, "Tuesday is right of Monday")
        assertEquals(monday7.left, monday14.left, "every Monday is in the first column")
        assertTrue(sunday6.left > tuesday1.left && sunday6.left > monday7.left, "Sunday is the last column")
        assertEquals(sunday6.left, sunday13.left, "every Sunday is in the last column")
        assertEquals(sunday6.top, tuesday1.top, "Sunday the 6th ends the first row")
        assertTrue(monday7.top > sunday6.top, "Monday the 7th starts the next row")
        assertEquals(monday7.top, sunday13.top, "Monday the 7th and Sunday the 13th share a row")
        // The seven columns are evenly spaced.
        val columns = (7..13).map { dayButton(day(2026, 12, it)).windowBounds().left }
        val steps = columns.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it > 0f && kotlin.math.abs(it - steps.first()) < 1.5f }, "evenly spaced columns: $columns")
        captureScreen("date-calendar-monday-first-${locale.toLanguageTag()}")
    }

    @Test
    @ForcedLocale("en-US")
    fun theGridIsMondayFirstInEnglishUS() = assertMondayFirstDecember()

    @Test
    @ForcedLocale("en-GB")
    fun theGridIsMondayFirstInEnglishGB() = assertMondayFirstDecember()

    @Test
    @ForcedLocale("en-US")
    fun aMonthStartingOnAMondayHasNoLeadingBlankAndAMonthEndingMidWeekFillsTheLastRow() {
        // February 2027 starts on a Monday: the 1st is in the first column and the 28th (a Sunday) in the last.
        show(initial = day(2027, 2, 10))
        val first = dayButton(day(2027, 2, 1)).windowBounds()
        val eighth = dayButton(day(2027, 2, 8)).windowBounds()
        val last = dayButton(day(2027, 2, 28)).windowBounds()
        assertEquals(first.left, eighth.left, "the 1st (Monday) and the 8th share a column")
        assertTrue(last.left > first.left, "the 28th is a Sunday, the last column")
        assertTrue(last.top > first.top, "four rows")
        dayButton(day(2027, 3, 1)).assertDoesNotExist()
    }

    @Test
    @ForcedLocale("en-US")
    fun eachDayIsAButtonNamedByItsFullDateWithASelectedStateAndAtLeast48DpHigh() {
        show()

        listOf(1, 2, 9, 15, 30, 31).map { day(2026, 12, it) }.forEach { date ->
            val button = dayButton(date)
            button.performScrollTo()
            button.assertContentDescriptionEquals(dates.fullDate(date))
            button.assert(isButton)
            button.assertHasClickAction()
            button.assertIsEnabled()
            button.assertHeightIsAtLeast(48.dp)
            button.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
            if (date == december9) button.assertIsSelected() else button.assertIsNotSelected()
        }
        // The day number is drawn in the locale's digits and is not a separate node of the merged tree.
        rule.onNode(
            hasText(dates.dayOfMonth(december9)) and hasAnyAncestor(hasTestTag(PlannerTestTags.dateDay(december9))),
            useUnmergedTree = true,
        ).assertExists()
    }

    @Test
    @ForcedLocale("en-GB")
    fun theNamesFollowTheLocaleAndTheSelectedLineAndMonthTitleAreShownBetweenTheArrows() {
        show()

        assertSelectedLine(december9)
        assertMonthShown(2026, Month.DECEMBER)
        dayButton(december9).assertContentDescriptionEquals(dates.fullDate(december9))
        // The title sits between the two arrows.
        val previousBounds = previous.windowBounds()
        val titleBounds = rule.onNodeWithText(title(2026, Month.DECEMBER)).windowBounds()
        val nextBounds = next.windowBounds()
        assertTrue(previousBounds.right <= titleBounds.left + 1f && titleBounds.right <= nextBounds.left + 1f, "$previousBounds $titleBounds $nextBounds")
        listOf(previous, next).forEach {
            it.assertHasClickAction()
            it.assertIsEnabled()
            it.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        }
    }

    @Test
    @ForcedLocale("en-US")
    fun theArrowsStepOneMonthAtATimeWithoutChangingTheSelection() {
        show()

        next.performClick()
        rule.waitForIdle()
        assertMonthShown(2027, Month.JANUARY)
        dayButton(day(2027, 1, 1)).assertExists()
        assertSelectedLine(december9)

        next.performClick()
        rule.waitForIdle()
        assertMonthShown(2027, Month.FEBRUARY)
        previous.performClick()
        previous.performClick()
        rule.waitForIdle()
        assertMonthShown(2026, Month.DECEMBER)
        dayButton(december9).assertIsSelected()
        assertSelectedLine(december9)
    }

    @Test
    @ForcedLocale("en-US")
    fun tappingADayMovesTheSelectionAndTheFullDateLine() {
        show()
        val eleventh = day(2026, 12, 11)

        dayButton(eleventh).performScrollTo().performClick()
        rule.waitForIdle()

        dayButton(eleventh).assertIsSelected()
        dayButton(december9).assertIsNotSelected()
        assertSelectedLine(eleventh)
        assertEquals(emptyList(), picked, "a tap selects; only the confirm button picks")
    }

    // The buttons.

    @Test
    @ForcedLocale("en-US")
    fun useDateConfirmsTheSelectedDateAndClosesTheDialog() {
        show()
        dayButton(day(2026, 12, 20)).performScrollTo().performClick()
        rule.waitForIdle()

        confirm().performClick()
        rule.waitForIdle()

        assertEquals(listOf(day(2026, 12, 20)), picked)
        assertEquals(0, dismissed)
        calendar.assertDoesNotExist()
        rule.onNodeWithText(PlannerText.USE_DATE).assertDoesNotExist()
    }

    @Test
    @ForcedLocale("en-US")
    fun theReminderDateCalendarOffersNextInsteadOfUseDate() {
        show(confirmText = PlannerText.NEXT)

        rule.onNodeWithText(PlannerText.USE_DATE).assertDoesNotExist()
        confirm(PlannerText.NEXT).assertIsEnabled()
        confirm(PlannerText.NEXT).assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        confirm(PlannerText.NEXT).performClick()
        rule.waitForIdle()

        assertEquals(listOf(december9), picked)
        calendar.assertDoesNotExist()
    }

    @Test
    @ForcedLocale("en-US")
    fun cancelClosesWithoutPickingAndKeepsTheOriginalDate() {
        show()
        dayButton(day(2026, 12, 20)).performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()

        assertEquals(emptyList(), picked)
        assertEquals(1, dismissed)
        calendar.assertDoesNotExist()
    }

    @Test
    @ForcedLocale("en-US")
    fun systemBackCancels() {
        show()
        dayButton(day(2026, 12, 20)).performScrollTo().performClick()
        rule.waitForIdle()

        systemBack()

        assertEquals(emptyList(), picked)
        assertEquals(1, dismissed)
        calendar.assertDoesNotExist()
    }

    @Test
    @ForcedLocale("en-US")
    fun tappingOutsideTheCardCancels() {
        show()
        val density = rule.activity.resources.displayMetrics.density
        val metrics = rule.activity.resources.displayMetrics
        val calendarTop = calendar.fetchSemanticsNode().positionOnScreen.y
        val x = metrics.widthPixels / 2
        val y = (calendarTop - 100f * density).toInt()
        // The card's title row and padding lie within 100 dp above the month area; the point must be above them, below
        // the status bar, or there is no scrim to tap on this screen.
        assumeTrue("no scrim above the card on this screen", y > rule.activity.statusBarBottomPx() + 8)

        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input tap $x $y")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
        rule.waitUntil(5_000) { dismissed == 1 }

        assertEquals(emptyList(), picked)
        calendar.assertDoesNotExist()
    }

    // Unbounded, bounded weeks.

    @Test
    @ForcedLocale("en-US")
    fun withoutBoundsAnyMonthAndDayCanBeChosen() {
        show()

        repeat(14) {
            next.performClick()
            rule.waitForIdle()
        }
        assertMonthShown(2028, Month.FEBRUARY)
        next.assertIsEnabled()
        previous.assertIsEnabled()
        val leapDay = day(2028, 2, 29)
        dayButton(leapDay).performScrollTo().assertIsEnabled().performClick()
        rule.waitForIdle()
        confirm().performClick()
        rule.waitForIdle()

        assertEquals(listOf(leapDay), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun aSingleWeekBoundEnablesOnlyItsSevenDaysAndBothArrowsAreDisabled() {
        val week = WeekStart.containing(day(2026, 12, 9))
        show(initial = day(2026, 12, 9), bounds = week)

        assertMonthShown(2026, Month.DECEMBER)
        previous.assertIsNotEnabled()
        next.assertIsNotEnabled()
        (7..13).forEach { dayButton(day(2026, 12, it)).performScrollTo().assertIsEnabled() }
        listOf(1, 6, 14, 31).forEach { dayButton(day(2026, 12, it)).performScrollTo().assertIsNotEnabled() }

        // A disabled day cannot be selected; an enabled one can.
        dayButton(day(2026, 12, 14)).performClick()
        rule.waitForIdle()
        dayButton(december9).assertIsSelected()
        dayButton(day(2026, 12, 11)).performClick()
        rule.waitForIdle()
        dayButton(day(2026, 12, 11)).assertIsSelected()
        confirm().performClick()
        rule.waitForIdle()
        assertEquals(listOf(day(2026, 12, 11)), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun swipesStayOnTheMonthOfASingleWeekBound() {
        show(initial = day(2026, 12, 9), bounds = WeekStart.containing(day(2026, 12, 9)))

        swipe(-200f)
        assertMonthShown(2026, Month.DECEMBER)
        swipe(200f)
        assertMonthShown(2026, Month.DECEMBER)
        assertSelectedLine(december9)
    }

    @Test
    @ForcedLocale("en-US")
    fun aWeekAcrossTwoMonthsReachesBothAndNoOther() {
        // Monday 30 November to Sunday 6 December 2026.
        val week = WeekStart.containing(day(2026, 11, 30))
        show(initial = day(2026, 12, 2), bounds = week)
        assertMonthShown(2026, Month.DECEMBER)
        previous.assertIsEnabled()
        next.assertIsNotEnabled()
        (1..6).forEach { dayButton(day(2026, 12, it)).performScrollTo().assertIsEnabled() }
        dayButton(day(2026, 12, 7)).performScrollTo().assertIsNotEnabled()

        previous.performClick()
        rule.waitForIdle()

        assertMonthShown(2026, Month.NOVEMBER)
        previous.assertIsNotEnabled()
        next.assertIsEnabled()
        dayButton(day(2026, 11, 30)).performScrollTo().assertIsEnabled()
        dayButton(day(2026, 11, 29)).performScrollTo().assertIsNotEnabled()
        dayButton(day(2026, 11, 30)).performClick()
        rule.waitForIdle()
        assertSelectedLine(day(2026, 11, 30))
        confirm().performClick()
        rule.waitForIdle()
        assertEquals(listOf(day(2026, 11, 30)), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun swipesStayWithinTheTwoMonthsOfABoundedWeek() {
        show(initial = day(2026, 12, 2), bounds = WeekStart.containing(day(2026, 11, 30)))

        swipe(200f) // right: the previous month, November, is in the week
        assertMonthShown(2026, Month.NOVEMBER)
        swipe(200f) // October is not
        assertMonthShown(2026, Month.NOVEMBER)
        swipe(-200f)
        assertMonthShown(2026, Month.DECEMBER)
        swipe(-200f) // January is not
        assertMonthShown(2026, Month.DECEMBER)
    }

    @Test
    @ForcedLocale("en-US")
    fun aYearEndWeekReachesDecemberAndJanuaryOnly() {
        // Monday 28 December 2026 to Sunday 3 January 2027.
        val week = WeekStart.containing(day(2026, 12, 30))
        show(initial = day(2026, 12, 30), bounds = week)
        assertMonthShown(2026, Month.DECEMBER)
        previous.assertIsNotEnabled()
        next.assertIsEnabled()
        dayButton(day(2026, 12, 27)).performScrollTo().assertIsNotEnabled()
        (28..31).forEach { dayButton(day(2026, 12, it)).performScrollTo().assertIsEnabled() }

        next.performClick()
        rule.waitForIdle()

        assertMonthShown(2027, Month.JANUARY)
        next.assertIsNotEnabled()
        previous.assertIsEnabled()
        (1..3).forEach { dayButton(day(2027, 1, it)).performScrollTo().assertIsEnabled() }
        dayButton(day(2027, 1, 4)).performScrollTo().assertIsNotEnabled()
        // The selection from the other month is kept until another day is tapped.
        assertSelectedLine(day(2026, 12, 30))
        dayButton(day(2027, 1, 2)).performClick()
        rule.waitForIdle()
        assertSelectedLine(day(2027, 1, 2))
        confirm().performClick()
        rule.waitForIdle()
        assertEquals(listOf(day(2027, 1, 2)), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun aYearEndWeekSwipesBetweenItsTwoMonthsOnly() {
        show(initial = day(2026, 12, 30), bounds = WeekStart.containing(day(2026, 12, 30)))

        swipe(200f) // November is outside
        assertMonthShown(2026, Month.DECEMBER)
        swipe(-200f)
        assertMonthShown(2027, Month.JANUARY)
        swipe(-200f) // February is outside
        assertMonthShown(2027, Month.JANUARY)
        swipe(200f)
        assertMonthShown(2026, Month.DECEMBER)
    }

    @Test
    @ForcedLocale("en-US")
    fun aDateOutsideTheBoundOpensOnTheNearestAllowedMonthWithConfirmDisabled() {
        // The week of 7 to 13 December 2026 with an initial date in November: the month clamps to December.
        show(initial = day(2026, 11, 20), bounds = WeekStart.containing(day(2026, 12, 9)))

        assertMonthShown(2026, Month.DECEMBER)
        confirm().assertIsNotEnabled()

        dayButton(day(2026, 12, 8)).performScrollTo().performClick()
        rule.waitForIdle()

        confirm().assertIsEnabled()
        confirm().performClick()
        rule.waitForIdle()
        assertEquals(listOf(day(2026, 12, 8)), picked)
    }

    // The swipe rules.

    @Test
    @ForcedLocale("en-US")
    fun aLeftSwipeShowsTheNextMonthAndARightSwipeThePreviousOne() {
        show()

        swipe(-150f)
        assertMonthShown(2027, Month.JANUARY)
        swipe(150f)
        assertMonthShown(2026, Month.DECEMBER)
        swipe(150f)
        assertMonthShown(2026, Month.NOVEMBER)
        assertSelectedLine(december9)
    }

    @Test
    @ForcedLocale("en-US")
    fun oneGestureMovesOneMonthHoweverFarItTravels() {
        show()

        swipe(-320f, startFraction = 0.95f)
        assertMonthShown(2027, Month.JANUARY)
        swipe(320f, startFraction = 0.05f)
        assertMonthShown(2026, Month.DECEMBER)
    }

    @Test
    @ForcedLocale("en-US")
    fun aSwipeThatStartsOnADayButtonStillMovesTheMonthAndSelectsNothing() {
        show()
        // Start on the Sunday column of the 13th, drag left across the grid.
        val sunday = dayButton(day(2026, 12, 13)).windowBounds()
        val calendarBounds = calendar.windowBounds()
        val startFraction = (sunday.center.x - calendarBounds.left) / calendarBounds.width

        swipe(-150f, startFraction = startFraction)

        assertMonthShown(2027, Month.JANUARY)
        assertSelectedLine(december9)
        swipe(150f, startFraction = 0.3f)
        assertMonthShown(2026, Month.DECEMBER)
        dayButton(december9).assertIsSelected()
        assertEquals(emptyList(), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun shortVerticalDiagonalLShapedAndCancelledDragsDoNothing() {
        show()

        swipe(-40f) // short of 64 dp
        swipe(-63f)
        swipe(0f, 200f) // vertical
        swipe(-150f, 120f) // diagonal: not 1.5 times as wide as tall
        calendar.gesture(rule) { // L: left, then down, ending mostly vertical
            val start = atWidth(0.7f)
            val corner = dpOffset(start, -100f, 0f)
            listOf(start, corner, dpOffset(corner, 0f, 140f))
        }
        calendar.gesture(rule) { // out and back: net travel under the threshold
            val start = atWidth(0.7f)
            listOf(start, dpOffset(start, -120f), dpOffset(start, -20f))
        }
        swipe(-200f, cancel = true) // the system took the pointer

        assertMonthShown(2026, Month.DECEMBER)
        assertSelectedLine(december9)
        assertEquals(emptyList(), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun aSwipeNearTheScreenEdgeStillWorksBecauseTheDialogIsInset() {
        show()
        // The dialog's window is inset from the screen, so there is no edge zone inside it (AC-TF61).
        swipe(-150f, startFraction = 0.98f)
        assertMonthShown(2027, Month.JANUARY)
        swipe(150f, startFraction = 0.02f)
        assertMonthShown(2026, Month.DECEMBER)
    }

    // The drag-direction tint of the arrows (Minor 2): only an enabled arrow in the drag direction is tinted.

    private fun highlighted(description: String): Boolean =
        rule.onNodeWithContentDescription(description).fetchSemanticsNode().config.getOrNull(SwipeHighlighted) == true

    private fun hold(dx: Float) {
        calendar.holdGesture(rule) {
            val start = atWidth(0.5f)
            listOf(start, dpOffset(start, dx))
        }
    }

    private fun assertTint(previousOn: Boolean, nextOn: Boolean, state: String) {
        assertEquals(previousOn, highlighted(PlannerText.PREVIOUS_MONTH_LABEL), "the previous arrow while $state")
        assertEquals(nextOn, highlighted(PlannerText.NEXT_MONTH_LABEL), "the next arrow while $state")
    }

    @Test
    @ForcedLocale("en-US")
    fun aHeldDragTintsTheArrowItPointsAtAndReleaseAndCancelClearIt() {
        show()
        assertTint(false, false, "idle")

        hold(-70f)
        assertTint(previousOn = false, nextOn = true, state = "a left drag is held")
        calendar.releaseGesture(rule)
        assertTint(false, false, "released")
        assertMonthShown(2027, Month.JANUARY)

        hold(70f)
        assertTint(previousOn = true, nextOn = false, state = "a right drag is held")
        calendar.cancelHeldGesture(rule)
        assertTint(false, false, "cancelled")
        assertMonthShown(2027, Month.JANUARY) // a cancelled drag changes nothing
    }

    @Test
    @ForcedLocale("en-US")
    fun aDisabledArrowIsNeverTintedWhateverTheDragDirection() {
        // Single week: both arrows are disabled.
        show(initial = day(2026, 12, 9), bounds = WeekStart.containing(day(2026, 12, 9)))
        hold(-70f)
        assertTint(false, false, "a left drag is held on a one-month bound")
        calendar.releaseGesture(rule)
        hold(70f)
        assertTint(false, false, "a right drag is held on a one-month bound")
        calendar.releaseGesture(rule)
    }

    @Test
    @ForcedLocale("en-US")
    fun onlyTheEnabledArrowOfATwoMonthWeekIsTinted() {
        // 30 November to 6 December 2026, shown on December: the previous arrow is enabled, the next one is not.
        show(initial = day(2026, 12, 2), bounds = WeekStart.containing(day(2026, 11, 30)))

        hold(70f)
        assertTint(previousOn = true, nextOn = false, state = "a right drag is held towards the enabled arrow")
        calendar.releaseGesture(rule)
        assertMonthShown(2026, Month.NOVEMBER)

        // Now on November the next arrow is the enabled one.
        hold(-70f)
        assertTint(previousOn = false, nextOn = true, state = "a left drag is held towards the enabled arrow")
        calendar.cancelHeldGesture(rule)
        assertTint(false, false, "cancelled")

        hold(70f)
        assertTint(previousOn = false, nextOn = false, state = "a right drag is held towards the disabled arrow")
        calendar.releaseGesture(rule)
        assertMonthShown(2026, Month.NOVEMBER)
    }

    // Large text and narrow windows.

    @Test
    @ForcedLocale("en-US")
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun theCalendarFitsA360DpWindowAtTwoHundredPercentFontScale() {
        show()
        val windowWidth = rule.activity.window.decorView.width.toFloat()

        listOf(previous, next, rule.onNodeWithText(title(2026, Month.DECEMBER))).forEach { node ->
            val bounds = node.windowBounds()
            assertTrue(bounds.left >= 0f && bounds.right <= windowWidth, "inside the window width: $bounds of $windowWidth")
        }
        (1..31).forEach { number ->
            val button = dayButton(day(2026, 12, number))
            button.performScrollTo()
            val bounds = button.windowBounds()
            assertTrue(bounds.left >= 0f && bounds.right <= windowWidth, "day $number is inside the window: $bounds")
            button.assertHeightIsAtLeast(48.dp)
        }
        // Seven columns, so each fits at least a 40 dp circle.
        val density = rule.activity.resources.displayMetrics.density
        assertTrue(dayButton(december9).windowBounds().width / density >= 40f, "a day column is at least 40 dp wide")
        captureScreen("date-calendar-360dp-200pct")
    }

    // State restoration.

    @Test
    @ForcedLocale("en-US")
    fun theSelectionAndTheShownMonthSurviveRotation() {
        val restoration = showRestorable(december9, null)
        next.performClick()
        rule.waitForIdle()
        val january15 = day(2027, 1, 15)
        dayButton(january15).performScrollTo().performClick()
        rule.waitForIdle()

        restoration.restore()
        rule.waitForIdle()

        assertMonthShown(2027, Month.JANUARY)
        assertSelectedLine(january15)
        dayButton(january15).assertIsSelected()
        confirm().performClick()
        rule.waitForIdle()
        assertEquals(listOf(january15), picked)
    }

    @Test
    @ForcedLocale("en-US")
    fun aBoundedCalendarKeepsItsSelectionAcrossRotationToo() {
        val week = WeekStart.containing(day(2026, 12, 30))
        val restoration = showRestorable(day(2026, 12, 30), week)
        next.performClick()
        rule.waitForIdle()
        dayButton(day(2027, 1, 3)).performScrollTo().performClick()
        rule.waitForIdle()

        restoration.restore()
        rule.waitForIdle()

        assertMonthShown(2027, Month.JANUARY)
        assertSelectedLine(day(2027, 1, 3))
        next.assertIsNotEnabled()
        previous.assertIsEnabled()
    }

    /**
     * A saveable-state registry the test owns, standing in for the activity's saved instance state: [restore] saves it,
     * disposes the hosted dialog and composes it again from the saved values, as after a rotation.
     */
    private class Restorer {
        var registry by mutableStateOf(SaveableStateRegistry(null) { true })
        var isShown by mutableStateOf(true)
    }

    private fun showRestorable(initial: LocalDate, bounds: WeekStart?): Restorer {
        val restorer = Restorer()
        rule.setContent {
            // Not key(): its value would change the composite key that saved values are stored under.
            if (restorer.isShown) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides restorer.registry) {
                    Hosted(initial, PlannerText.USE_DATE, bounds)
                }
            }
        }
        rule.waitForIdle()
        return restorer
    }

    private fun Restorer.restore() {
        val saved = rule.runOnIdle { registry.performSave() }
        rule.runOnIdle { isShown = false }
        rule.waitForIdle()
        rule.runOnIdle {
            registry = SaveableStateRegistry(saved) { true }
            isShown = true
        }
        rule.waitForIdle()
    }

    private companion object {
        const val TITLE = "Choose a planned day"
    }
}
