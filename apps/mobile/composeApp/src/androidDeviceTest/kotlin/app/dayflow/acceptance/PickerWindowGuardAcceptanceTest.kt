package app.dayflow.acceptance

import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import app.dayflow.theme.DayflowTheme
import kotlin.math.abs
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F002 regression tests (B1): a second finger anywhere in a picker's own window cancels a month or week swipe. The
 * guard F001 installed sees only a sheet's drag handle and content, or the date dialog's box; the blank strip beside
 * the handle and the dimmed backdrop belong to the same window but not to those nodes.
 *
 * The input is real window-level multi-finger touch ([WindowTouch], `UiAutomation.injectInputEvent` at screen
 * coordinates), because Compose node injection cannot reach a backdrop and a test should take the real path. Finger 0
 * swipes the picker's swipe area left; finger 1 lands on the target.
 *
 * Matrix (a test per cell; "claim" is finger 0 having moved 30 dp, past the slop; "past" is 150 dp, past the 64 dp
 * threshold). Each cell asserts: the picker is still open, the displayed period and the selection are unchanged, the
 * swipe tint is cleared (when finger 1 lands after a claim, after finger 0 has kept moving, and at the end), and the
 * next one-finger swipe steps exactly once. That recovery swipe, like every other touch here, is real window input
 * ([WindowTouch]: down, 150 dp left, up).
 * ```
 *                          finger 1 lands on      contact          release order
 * week picker (sheet)      strip, backdrop        after, before    finger 0 first, finger 1 first
 *                          near the top edge (one case: after claim, finger 0 first; see the note below)
 * compact week chooser     strip, backdrop        after, before    finger 0 first, finger 1 first
 * date calendar dialog     backdrop               after, before    finger 0 first, finger 1 first
 * ```
 * A finger that is already resting when the swipe starts: finger 1 goes down first and holds, finger 0 then swipes the
 * content; week picker (backdrop, handle), chooser (strip) and date dialog (backdrop), both release orders. The
 * picker rule is pinned too: with a finger resting in a picker, a tap by the other finger on a week row does nothing.
 *
 * Controls, which must pass with and without the fix: a one-finger tap on the backdrop dismisses each picker, Android
 * Back closes each picker, a one-finger tap on a sheet's strip leaves it open (the point is on the sheet, not on the
 * backdrop), a one-finger handle drag moves each sheet and a one-finger handle tap dismisses it, as Material3's handle
 * does (both as real window input), and a one-finger tap on a week row still picks it.
 *
 * Limits: a second finger in the system status bar band is taken by System UI, and none of these sheets reaches the
 * status bar with the current content, so the sheet's own top inset strip does not exist to be touched. The "near the
 * top edge" case lands 2 dp below the bar, on the backdrop (it is a backdrop case at another height); the window hook
 * covers the inset by construction because the inset belongs to the sheet's window.
 */
@RunWith(AndroidJUnit4::class)
class PickerWindowGuardAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()
    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }
    private val dates by lazy { AndroidTaskDateFormat(rule.activity.resources.configuration.locales[0]) }
    private val density get() = rule.activity.resources.displayMetrics.density
    private val screenWidth get() = rule.activity.resources.displayMetrics.widthPixels.toFloat()
    private val touch = WindowTouch()
    private val problems = mutableListOf<String>()

    @After
    fun releaseFingers() = touch.releaseAll()

    private fun expect(ok: Boolean, message: () -> String) {
        if (!ok) problems += message()
    }

    private fun finish() {
        assertTrue(problems.isEmpty(), "${problems.size} expectation(s) failed:\n- " + problems.joinToString("\n- "))
    }

    private fun dp(value: Float) = value * density

    private fun exists(description: String) =
        rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()

    private fun textExists(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun highlighted(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SwipeHighlighted) == true

    private fun monthTitle(month: YearMonth) = ranges.monthTitle(month.year, month.month)

    private fun YearMonth.plusMonths(count: Int): YearMonth = plus(count, DateTimeUnit.MONTH)

    private fun inboxTab() = rule.onNode(isSelectable() and hasText(PlannerText.INBOX))

    private val dragHandle get() = rule.onNode(hasContentDescription("Drag handle", ignoreCase = true), useUnmergedTree = true)

    private val statusBarTop: Float
        get() = checkNotNull(ViewCompat.getRootWindowInsets(rule.activity.window.decorView)) { "no insets" }
            .getInsets(WindowInsetsCompat.Type.statusBars()).top.toFloat()

    // The pickers under test.

    /** One picker: how to open it, where finger 0 swipes, and how to read what a swipe would change. */
    private class Picker(
        val name: String,
        val open: () -> Unit,
        val area: () -> SemanticsNodeInteraction,
        val startFraction: Float,
        val isOpen: () -> Boolean,
        /** Null while the period and selection are what they were; otherwise what changed. */
        val changed: () -> String?,
        val previousArrow: String,
        val nextArrow: String,
        /** Whether a one-finger swipe has moved the period exactly one step. */
        val steppedOnce: () -> Boolean,
        val hasHandle: Boolean,
    )

    private fun weekPicker() = Picker(
        name = "week picker",
        open = {
            rule.startApp(FakeTaskOperations().apply { seed(testTask("alpha", title = "Alpha task", weekStart = current)) })
            rule.waitForIdle()
            rule.onNodeWithContentDescription(describeWeekHeader(current, current, ranges)).performClick()
            rule.waitForIdle()
            rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertExists()
        },
        area = { rule.onNodeWithTag(PlannerTestTags.PICKER_MONTH_AREA) },
        startFraction = 0.6f,
        isOpen = { textExists(PlannerText.CHOOSE_WEEK) },
        changed = {
            val month = YearMonth(current.date.year, current.date.month)
            when {
                !textExists(monthTitle(month)) -> "the month changed (not ${monthTitle(month)})"
                !exists(PlannerText.selectedWeek(ranges.describe(current))) -> "the selected week changed"
                else -> null
            }
        },
        previousArrow = PlannerText.PREVIOUS_MONTH_LABEL,
        nextArrow = PlannerText.NEXT_MONTH_LABEL,
        steppedOnce = { textExists(monthTitle(YearMonth(current.date.year, current.date.month).plusMonths(1))) },
        hasHandle = true,
    )

    private fun weekChooser() = Picker(
        name = "week chooser",
        open = {
            val fake = FakeTaskOperations()
            rule.startApp(fake)
            rule.waitForIdle()
            rule.onFake(fake) { seed(testTask("inb", title = "Inbox item", weekStart = null)) }
            inboxTab().performClick()
            rule.awaitText("Inbox item")
            rule.onNode(hasText(PlannerText.SCHEDULE) and hasClickAction()).performClick()
            rule.awaitText(PlannerText.MOVE_TO_WEEK)
            rule.waitForIdle()
        },
        area = { rule.onNodeWithTag(PlannerTestTags.CHOOSER_WEEK_AREA) },
        startFraction = 0.6f,
        isOpen = { textExists(PlannerText.MOVE_TO_WEEK) },
        changed = { if (exists(ranges.describe(current))) null else "the chosen week changed (not ${ranges.describe(current)})" },
        previousArrow = PlannerText.PREVIOUS_WEEK_LABEL,
        nextArrow = PlannerText.NEXT_WEEK_LABEL,
        steppedOnce = { exists(ranges.describe(current.next())) },
        hasHandle = true,
    )

    private val december9 = LocalDate(2026, 12, 9)
    private val calendarTitle = "Choose a planned day"

    private fun dateCalendar() = Picker(
        name = "date calendar dialog",
        open = {
            rule.setContent {
                val tag = LocalConfiguration.current.locales[0]
                val weekRanges = remember(tag) { AndroidWeekRangeFormat(tag) }
                val taskDates = remember(tag) { AndroidTaskDateFormat(tag) }
                CompositionLocalProvider(LocalWeekRangeFormat provides weekRanges, LocalTaskDateFormat provides taskDates) {
                    DayflowTheme(darkTheme = false) {
                        var open by rememberSaveable { mutableStateOf(true) }
                        if (open) {
                            // No bounds: any month can be shown, so the month can really step.
                            DueDatePickerDialog(
                                initial = december9,
                                title = calendarTitle,
                                confirmText = PlannerText.USE_DATE,
                                onPick = { open = false },
                                onDismiss = { open = false },
                            )
                        }
                    }
                }
            }
            rule.waitForIdle()
            rule.onNodeWithText(calendarTitle).assertExists()
        },
        area = { rule.onNodeWithTag(PlannerTestTags.DATE_CALENDAR) },
        startFraction = 0.75f,
        isOpen = { textExists(calendarTitle) },
        changed = {
            // The 9th is not in the tree once another month is shown.
            val selectedDay = rule.onAllNodesWithTag(PlannerTestTags.dateDay(december9)).fetchSemanticsNodes()
                .singleOrNull()?.config?.getOrNull(SemanticsProperties.Selected) == true
            when {
                !textExists(monthTitle(YearMonth(2026, Month.DECEMBER))) -> "the month changed (not December 2026)"
                !textExists(dates.fullDate(december9)) -> "the selected date line changed"
                !selectedDay -> "the 9th is no longer selected"
                else -> null
            }
        },
        previousArrow = PlannerText.PREVIOUS_MONTH_LABEL,
        nextArrow = PlannerText.NEXT_MONTH_LABEL,
        steppedOnce = { textExists(monthTitle(YearMonth(2027, Month.JANUARY))) },
        hasHandle = false,
    )

    // Where finger 1 lands.

    private enum class Target { STRIP, BACKDROP, TOP_EDGE, HANDLE }

    /** The screen point for [target]; computed before any finger is down, from the open picker's layout. */
    private fun point(picker: Picker, target: Target): Offset = when (target) {
        Target.STRIP -> {
            val handle = dragHandle.screenBounds()
            assertTrue(handle.left > dp(96f), "the drag handle ($handle) leaves a strip beside it")
            Offset(handle.left / 2f, handle.center.y)
        }
        Target.BACKDROP -> if (picker.hasHandle) {
            val handle = dragHandle.screenBounds()
            assertTrue(handle.top > dp(160f), "the sheet's top ($handle) leaves a backdrop above it")
            Offset(screenWidth / 2f, handle.top / 2f)
        } else {
            // The dialog is centred and shorter than the screen: just under the status bar is outside its box.
            Offset(screenWidth / 2f, statusBarTop + dp(24f))
        }
        Target.TOP_EDGE -> Offset(screenWidth / 2f, statusBarTop + dp(2f))
        Target.HANDLE -> dragHandle.screenBounds().center
    }

    // The sequence.

    /** One finger through the swipe area on the real input path: down, 150 dp left, up. */
    private fun oneFingerSwipe(picker: Picker) {
        val area = picker.area().screenBounds()
        val start = Offset(area.left + area.width * picker.startFraction, area.center.y)
        touch.down(0, start)
        touch.move(0, start - Offset(dp(150f), 0f))
        touch.up(0)
        rule.waitForIdle()
    }

    private fun noTint(picker: Picker) = !highlighted(picker.previousArrow) && !highlighted(picker.nextArrow)

    private fun secondFinger(picker: Picker, target: Target, afterClaim: Boolean, finger0First: Boolean) {
        picker.open()
        val area = picker.area().screenBounds()
        val start = Offset(area.left + area.width * picker.startFraction, area.center.y)
        val second = point(picker, target)
        val name = "${picker.name}, finger 1 on the ${target.name.lowercase()}"

        touch.down(0, start)
        if (afterClaim) {
            touch.move(0, start - Offset(dp(30f), 0f))
            rule.waitForIdle()
            expect(highlighted(picker.nextArrow)) { "$name: the claimed drag does not tint the next arrow (the setup)" }
        }
        touch.down(1, second)
        rule.waitForIdle()
        // After a claim the tint existed and must be gone at once; before one there was none to clear.
        if (afterClaim) expect(noTint(picker)) { "$name: the tint is still shown after finger 1 landed" }
        // Finger 0 keeps moving past the claim distance: no tint may come back while it does.
        touch.move(0, start - Offset(dp(90f), 0f))
        rule.waitForIdle()
        expect(noTint(picker)) { "$name: a tint is shown while finger 0 keeps moving after finger 1 landed" }
        touch.move(0, start - Offset(dp(150f), 0f))
        rule.waitForIdle()
        expect(noTint(picker)) { "$name: a tint is shown at the end of finger 0's move" }
        if (finger0First) {
            touch.up(0)
            touch.up(1)
        } else {
            touch.up(1)
            touch.up(0)
        }
        rule.waitForIdle()

        val open = picker.isOpen()
        expect(open) { "$name: the ${picker.name} was dismissed" }
        if (!open) finish()
        picker.changed()?.let { change -> expect(false) { "$name: $change" } }
        expect(noTint(picker)) { "$name: a swipe tint remains after release" }
        // After every finger has lifted, a one-finger swipe steps exactly once.
        oneFingerSwipe(picker)
        expect(picker.steppedOnce()) { "$name: a one-finger swipe afterwards does not step exactly once" }
        finish()
    }

    // Week picker.

    @Test
    fun weekPicker_fingerOnStrip_afterClaim_finger0LiftsFirst() =
        secondFinger(weekPicker(), Target.STRIP, afterClaim = true, finger0First = true)

    @Test
    fun weekPicker_fingerOnStrip_afterClaim_finger1LiftsFirst() =
        secondFinger(weekPicker(), Target.STRIP, afterClaim = true, finger0First = false)

    @Test
    fun weekPicker_fingerOnStrip_beforeClaim_finger0LiftsFirst() =
        secondFinger(weekPicker(), Target.STRIP, afterClaim = false, finger0First = true)

    @Test
    fun weekPicker_fingerOnStrip_beforeClaim_finger1LiftsFirst() =
        secondFinger(weekPicker(), Target.STRIP, afterClaim = false, finger0First = false)

    @Test
    fun weekPicker_fingerOnBackdrop_afterClaim_finger0LiftsFirst() =
        secondFinger(weekPicker(), Target.BACKDROP, afterClaim = true, finger0First = true)

    @Test
    fun weekPicker_fingerOnBackdrop_afterClaim_finger1LiftsFirst() =
        secondFinger(weekPicker(), Target.BACKDROP, afterClaim = true, finger0First = false)

    @Test
    fun weekPicker_fingerOnBackdrop_beforeClaim_finger0LiftsFirst() =
        secondFinger(weekPicker(), Target.BACKDROP, afterClaim = false, finger0First = true)

    @Test
    fun weekPicker_fingerOnBackdrop_beforeClaim_finger1LiftsFirst() =
        secondFinger(weekPicker(), Target.BACKDROP, afterClaim = false, finger0First = false)

    @Test
    fun weekPicker_fingerNearTopEdgeOnBackdrop_afterClaim_finger0LiftsFirst() =
        secondFinger(weekPicker(), Target.TOP_EDGE, afterClaim = true, finger0First = true)

    // Compact week chooser.

    @Test
    fun weekChooser_fingerOnStrip_afterClaim_finger0LiftsFirst() =
        secondFinger(weekChooser(), Target.STRIP, afterClaim = true, finger0First = true)

    @Test
    fun weekChooser_fingerOnStrip_afterClaim_finger1LiftsFirst() =
        secondFinger(weekChooser(), Target.STRIP, afterClaim = true, finger0First = false)

    @Test
    fun weekChooser_fingerOnStrip_beforeClaim_finger0LiftsFirst() =
        secondFinger(weekChooser(), Target.STRIP, afterClaim = false, finger0First = true)

    @Test
    fun weekChooser_fingerOnStrip_beforeClaim_finger1LiftsFirst() =
        secondFinger(weekChooser(), Target.STRIP, afterClaim = false, finger0First = false)

    @Test
    fun weekChooser_fingerOnBackdrop_afterClaim_finger0LiftsFirst() =
        secondFinger(weekChooser(), Target.BACKDROP, afterClaim = true, finger0First = true)

    @Test
    fun weekChooser_fingerOnBackdrop_afterClaim_finger1LiftsFirst() =
        secondFinger(weekChooser(), Target.BACKDROP, afterClaim = true, finger0First = false)

    @Test
    fun weekChooser_fingerOnBackdrop_beforeClaim_finger0LiftsFirst() =
        secondFinger(weekChooser(), Target.BACKDROP, afterClaim = false, finger0First = true)

    @Test
    fun weekChooser_fingerOnBackdrop_beforeClaim_finger1LiftsFirst() =
        secondFinger(weekChooser(), Target.BACKDROP, afterClaim = false, finger0First = false)

    // Date calendar dialog.

    @Test
    fun dateCalendar_fingerOnBackdrop_afterClaim_finger0LiftsFirst() =
        secondFinger(dateCalendar(), Target.BACKDROP, afterClaim = true, finger0First = true)

    @Test
    fun dateCalendar_fingerOnBackdrop_afterClaim_finger1LiftsFirst() =
        secondFinger(dateCalendar(), Target.BACKDROP, afterClaim = true, finger0First = false)

    @Test
    fun dateCalendar_fingerOnBackdrop_beforeClaim_finger0LiftsFirst() =
        secondFinger(dateCalendar(), Target.BACKDROP, afterClaim = false, finger0First = true)

    @Test
    fun dateCalendar_fingerOnBackdrop_beforeClaim_finger1LiftsFirst() =
        secondFinger(dateCalendar(), Target.BACKDROP, afterClaim = false, finger0First = false)

    // A finger that is already resting when the swipe starts: finger 1 goes down first and holds; finger 0 then
    // starts the swipe on the content and moves past the threshold; both lift (in either order). Nothing may step, the
    // picker stays open and (for the handle) the sheet neither collapses nor moves, and no tint remains.

    private fun restingFinger(picker: Picker, target: Target, finger0First: Boolean) {
        picker.open()
        val area = picker.area().screenBounds()
        val start = Offset(area.left + area.width * picker.startFraction, area.center.y)
        val resting = point(picker, target)
        val name = "${picker.name}, finger 1 resting on the ${target.name.lowercase()}"

        touch.down(1, resting)
        rule.waitForIdle()
        touch.down(0, start)
        touch.move(0, start - Offset(dp(30f), 0f))
        rule.waitForIdle()
        expect(noTint(picker)) { "$name: a tint is shown for a swipe that started while another finger rested" }
        touch.move(0, start - Offset(dp(90f), 0f))
        rule.waitForIdle()
        expect(noTint(picker)) { "$name: a tint is shown while finger 0 keeps moving" }
        touch.move(0, start - Offset(dp(150f), 0f))
        rule.waitForIdle()
        expect(noTint(picker)) { "$name: a tint is shown at the end of finger 0's move" }
        if (finger0First) {
            touch.up(0)
            touch.up(1)
        } else {
            touch.up(1)
            touch.up(0)
        }
        rule.waitForIdle()

        val open = picker.isOpen()
        expect(open) { "$name: the ${picker.name} was dismissed" }
        if (!open) finish()
        picker.changed()?.let { change -> expect(false) { "$name: $change" } }
        expect(noTint(picker)) { "$name: a swipe tint remains after release" }
        val after = picker.area().screenBounds()
        expect(after == area) { "$name: the sheet moved or collapsed ($area, then $after)" }
        oneFingerSwipe(picker)
        expect(picker.steppedOnce()) { "$name: a one-finger swipe afterwards does not step exactly once" }
        finish()
    }

    @Test
    fun weekPicker_fingerRestingOnBackdrop_swipeStartsLater_finger0LiftsFirst() =
        restingFinger(weekPicker(), Target.BACKDROP, finger0First = true)

    @Test
    fun weekPicker_fingerRestingOnBackdrop_swipeStartsLater_finger1LiftsFirst() =
        restingFinger(weekPicker(), Target.BACKDROP, finger0First = false)

    @Test
    fun weekPicker_fingerRestingOnHandle_swipeStartsLater_finger0LiftsFirst() =
        restingFinger(weekPicker(), Target.HANDLE, finger0First = true)

    @Test
    fun weekPicker_fingerRestingOnHandle_swipeStartsLater_finger1LiftsFirst() =
        restingFinger(weekPicker(), Target.HANDLE, finger0First = false)

    @Test
    fun weekChooser_fingerRestingOnStrip_swipeStartsLater_finger0LiftsFirst() =
        restingFinger(weekChooser(), Target.STRIP, finger0First = true)

    @Test
    fun weekChooser_fingerRestingOnStrip_swipeStartsLater_finger1LiftsFirst() =
        restingFinger(weekChooser(), Target.STRIP, finger0First = false)

    @Test
    fun dateCalendar_fingerRestingOnBackdrop_swipeStartsLater_finger0LiftsFirst() =
        restingFinger(dateCalendar(), Target.BACKDROP, finger0First = true)

    @Test
    fun dateCalendar_fingerRestingOnBackdrop_swipeStartsLater_finger1LiftsFirst() =
        restingFinger(dateCalendar(), Target.BACKDROP, finger0First = false)

    // The picker rule: with a finger resting anywhere in the picker window, the other finger's tap does nothing.

    private fun weekRowCentre(): Offset {
        val month = YearMonth(current.date.year, current.date.month)
        val grid = generateSequence(WeekStart.containing(month.firstDay)) { it.next() }.takeWhile { it.date <= month.lastDay }.toList()
        val other = grid.first { it != current }
        val label = PlannerText.weekRowLabel(isoWeekNumber(other), ranges.describe(other))
        return rule.onNodeWithContentDescription(label).screenBounds().center
    }

    private fun tapWithAFingerResting(target: Target) {
        val picker = weekPicker()
        picker.open()
        val row = weekRowCentre()
        val resting = point(picker, target)
        touch.down(1, resting)
        rule.waitForIdle()
        touch.down(0, row)
        touch.up(0)
        rule.waitForIdle()
        touch.up(1)
        rule.waitForIdle()
        expect(picker.isOpen()) { "a tap on a week row while a finger rested on the ${target.name.lowercase()} closed the picker" }
        picker.changed()?.let { change -> expect(false) { "a tap on a week row while a finger rested on the ${target.name.lowercase()}: $change" } }
        finish()
    }

    @Test
    fun rule_weekPicker_aTapOnAWeekRowDoesNothingWhileAnotherFingerRestsOnTheStrip() = tapWithAFingerResting(Target.STRIP)

    @Test
    fun rule_weekPicker_aTapOnAWeekRowDoesNothingWhileAnotherFingerRestsOnTheBackdrop() = tapWithAFingerResting(Target.BACKDROP)

    // Controls: these must pass with and without the fix.

    private fun oneFingerTapDismisses(picker: Picker, target: Target) {
        picker.open()
        val at = point(picker, target)
        touch.down(0, at)
        touch.up(0)
        rule.waitForIdle()
        rule.waitUntil(5_000) { !picker.isOpen() }
    }

    private fun oneFingerTapOnStripKeepsItOpen(picker: Picker) {
        picker.open()
        val at = point(picker, Target.STRIP)
        touch.down(0, at)
        touch.up(0)
        rule.waitForIdle()
        expect(picker.isOpen()) { "a one-finger tap on the strip closed the ${picker.name}" }
        finish()
    }

    private fun backCloses(picker: Picker) {
        picker.open()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
        rule.waitUntil(5_000) { !picker.isOpen() }
    }

    @Test
    fun control_weekPicker_oneFingerBackdropTapDismisses() = oneFingerTapDismisses(weekPicker(), Target.BACKDROP)

    @Test
    fun control_weekChooser_oneFingerBackdropTapDismisses() = oneFingerTapDismisses(weekChooser(), Target.BACKDROP)

    @Test
    fun control_dateCalendar_oneFingerBackdropTapDismisses() = oneFingerTapDismisses(dateCalendar(), Target.BACKDROP)

    @Test
    fun control_weekPicker_oneFingerStripTapKeepsItOpen() = oneFingerTapOnStripKeepsItOpen(weekPicker())

    @Test
    fun control_weekChooser_oneFingerStripTapKeepsItOpen() = oneFingerTapOnStripKeepsItOpen(weekChooser())

    @Test
    fun control_weekPicker_backCloses() = backCloses(weekPicker())

    @Test
    fun control_weekChooser_backCloses() = backCloses(weekChooser())

    @Test
    fun control_dateCalendar_backCloses() = backCloses(dateCalendar())

    // Controls on the real input path: the sheet's drag handle with one finger.

    private fun oneFingerHandleDragMovesTheSheet(picker: Picker) {
        picker.open()
        val before = picker.area().screenBounds()
        val handle = dragHandle.screenBounds().center
        touch.down(0, handle)
        touch.move(0, handle + Offset(0f, dp(80f)))
        rule.waitForIdle()
        val during = picker.area().screenBounds()
        // Back to where it started, then lift: the sheet settles where it was.
        touch.move(0, handle)
        touch.up(0)
        rule.waitForIdle()
        expect(during.top > before.top + dp(20f)) { "the sheet did not follow a one-finger drag on its handle ($before, then $during)" }
        expect(picker.isOpen()) { "the ${picker.name} closed after a handle drag that returned to its start" }
        if (picker.isOpen()) {
            val after = picker.area().screenBounds()
            expect(abs(after.top - before.top) < 2f) { "the sheet did not settle back ($before, then $after)" }
        }
        finish()
    }

    /**
     * What a one-finger tap on the handle does is Material3's: its handle is clickable and hides an expanded sheet, so
     * on a sheet that is fully open (these two are) the tap dismisses it. Observed with the F002 hook in place and
     * again with the hook a no-op (the mutation run), so the hook does not change it.
     */
    private fun oneFingerHandleTapDismissesTheSheet(picker: Picker) {
        picker.open()
        val handle = dragHandle.screenBounds().center
        touch.down(0, handle)
        touch.up(0)
        rule.waitForIdle()
        rule.waitUntil(5_000) { !picker.isOpen() }
    }

    @Test
    fun control_weekPicker_oneFingerHandleDragMovesTheSheet() = oneFingerHandleDragMovesTheSheet(weekPicker())

    @Test
    fun control_weekChooser_oneFingerHandleDragMovesTheSheet() = oneFingerHandleDragMovesTheSheet(weekChooser())

    @Test
    fun control_weekPicker_oneFingerHandleTapDismissesTheSheet() = oneFingerHandleTapDismissesTheSheet(weekPicker())

    @Test
    fun control_weekChooser_oneFingerHandleTapDismissesTheSheet() = oneFingerHandleTapDismissesTheSheet(weekChooser())

    @Test
    fun control_weekPicker_oneFingerTapOnAWeekRowStillPicksIt() {
        val picker = weekPicker()
        picker.open()
        touch.down(0, weekRowCentre())
        touch.up(0)
        rule.waitForIdle()
        expect(!picker.isOpen() || picker.changed() != null) { "a one-finger tap on another week's row did not pick it" }
        finish()
    }
}
