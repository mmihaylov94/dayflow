package app.dayflow.planner

import androidx.compose.ui.unit.dp
import app.dayflow.task.ChecklistItemId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/**
 * The pure rules behind every period swipe and the subtask swipe (AC-TF45 to AC-TF48, AC-TF51 to AC-TF55): the axis
 * decision once slop is crossed, the release decision (one period at most, angle checked again), the subtask toggle and
 * the window edge zone. The pointer-pass behaviour itself is proved on a device by `PlannerShortcutsAcceptanceTest`.
 */
class PlannerGesturesTest {

    private val slop = 10f
    private val week = 64f
    private val subtask = 72f

    // classifyDrag: Undecided below slop, then Horizontal only when |dx| >= 1.5 * |dy|

    @Test
    fun aDragBelowSlopInBothAxesIsUndecided() {
        assertEquals(DragAxis.Undecided, classifyDrag(0f, 0f, slop))
        assertEquals(DragAxis.Undecided, classifyDrag(9f, 9f, slop))
        assertEquals(DragAxis.Undecided, classifyDrag(-9.9f, 3f, slop))
        assertEquals(DragAxis.Undecided, classifyDrag(2f, -9.9f, slop))
    }

    @Test
    fun reachingSlopOnEitherAxisDecidesTheDirection() {
        assertEquals(DragAxis.Horizontal, classifyDrag(10f, 0f, slop))
        assertEquals(DragAxis.Horizontal, classifyDrag(-10f, 0f, slop))
        assertEquals(DragAxis.Vertical, classifyDrag(0f, 10f, slop))
        assertEquals(DragAxis.Vertical, classifyDrag(0f, -10f, slop))
    }

    @Test
    fun horizontalNeedsOneAndAHalfTimesTheVerticalDistance() {
        assertEquals(DragAxis.Horizontal, classifyDrag(30f, 20f, slop), "exactly 1.5 is horizontal")
        assertEquals(DragAxis.Vertical, classifyDrag(29f, 20f, slop), "just under 1.5 is vertical")
        assertEquals(DragAxis.Vertical, classifyDrag(30f, 30f, slop), "a diagonal is vertical")
        assertEquals(DragAxis.Vertical, classifyDrag(20f, 30f, slop))
        assertEquals(DragAxis.Horizontal, classifyDrag(-45f, -30f, slop), "the sign of either axis does not matter")
        assertEquals(DragAxis.Horizontal, classifyDrag(-45f, 30f, slop))
        assertEquals(DragAxis.Vertical, classifyDrag(-44f, -30f, slop))
    }

    @Test
    fun theSlopIsTheCallersValue() {
        assertEquals(DragAxis.Undecided, classifyDrag(20f, 0f, 24f))
        assertEquals(DragAxis.Horizontal, classifyDrag(24f, 0f, 24f))
        assertEquals(DragAxis.Horizontal, classifyDrag(4f, 0f, 4f))
    }

    // periodSwipeStep: one period at most, decided at release, the angle checked again

    @Test
    fun aLeftDragOfTheThresholdShowsTheNextPeriodAndARightDragThePreviousOne() {
        assertEquals(1, periodSwipeStep(-100f, 0f, week), "swiping left shows the next period")
        assertEquals(-1, periodSwipeStep(100f, 0f, week), "swiping right shows the previous period")
        assertEquals(1, periodSwipeStep(-week, 0f, week), "exactly the threshold counts")
        assertEquals(-1, periodSwipeStep(week, 0f, week))
    }

    @Test
    fun aDragShorterThanTheThresholdDoesNothing() {
        assertEquals(0, periodSwipeStep(-63.9f, 0f, week))
        assertEquals(0, periodSwipeStep(63.9f, 0f, week))
        assertEquals(0, periodSwipeStep(0f, 0f, week))
        assertEquals(0, periodSwipeStep(-150f, 0f, 200f), "the threshold is the caller's value")
    }

    @Test
    fun oneGestureNeverMovesMoreThanOnePeriodHoweverFarItGoes() {
        assertEquals(1, periodSwipeStep(-5_000f, 0f, week))
        assertEquals(-1, periodSwipeStep(5_000f, 0f, week))
        assertEquals(1, periodSwipeStep(-320f, 10f, week), "five times the threshold is still one step")
    }

    @Test
    fun aVerticalOrDiagonalDragDoesNothingHoweverFarSideways() {
        assertEquals(0, periodSwipeStep(0f, 300f, week))
        assertEquals(0, periodSwipeStep(-100f, 200f, week))
        assertEquals(0, periodSwipeStep(100f, -200f, week))
        assertEquals(0, periodSwipeStep(-100f, 100f, week), "45 degrees is not horizontal")
    }

    @Test
    fun anLShapedDragThatEndsMostlyVerticalDoesNothing() {
        // Right 120 (past the threshold), then down 200: at release |dx| < 1.5 * |dy|, so nothing happens.
        assertEquals(0, periodSwipeStep(120f, 200f, week))
        assertEquals(0, periodSwipeStep(-120f, 81f, week), "120 is below 1.5 times 81")
        assertEquals(1, periodSwipeStep(-120f, 80f, week), "120 equals 1.5 times 80, so it still counts")
        assertEquals(1, periodSwipeStep(-100f, 66f, week))
        assertEquals(0, periodSwipeStep(-100f, 67f, week))
    }

    // subtaskSwipeToggles: right only, 72 dp, the same angle rule

    @Test
    fun aRightDragOfTheThresholdTogglesTheSubtask() {
        assertTrue(subtaskSwipeToggles(72f, 0f, subtask))
        assertTrue(subtaskSwipeToggles(100f, 0f, subtask))
        assertTrue(subtaskSwipeToggles(500f, 12f, subtask))
    }

    @Test
    fun aShortLeftVerticalOrDiagonalDragDoesNotToggle() {
        assertFalse(subtaskSwipeToggles(71.9f, 0f, subtask), "short")
        assertFalse(subtaskSwipeToggles(0f, 0f, subtask))
        assertFalse(subtaskSwipeToggles(-100f, 0f, subtask), "left does nothing")
        assertFalse(subtaskSwipeToggles(-500f, 0f, subtask))
        assertFalse(subtaskSwipeToggles(20f, 200f, subtask), "vertical")
        assertFalse(subtaskSwipeToggles(100f, 70f, subtask), "100 is below 1.5 times 70")
        assertTrue(subtaskSwipeToggles(100f, 66f, subtask), "100 is above 1.5 times 66")
    }

    @Test
    fun anLShapedSubtaskDragThatEndsMostlyVerticalDoesNotToggle() {
        assertFalse(subtaskSwipeToggles(150f, 150f, subtask))
        assertFalse(subtaskSwipeToggles(90f, 200f, subtask))
    }

    // startsInEdgeZone: window coordinates, per-side zones

    @Test
    fun aDownInsideTheLeftOrRightZoneIsAnEdgeStart() {
        assertTrue(startsInEdgeZone(0f, 1000f, 18f, 18f))
        assertTrue(startsInEdgeZone(10f, 1000f, 18f, 18f))
        assertTrue(startsInEdgeZone(1000f, 1000f, 18f, 18f))
        assertTrue(startsInEdgeZone(990f, 1000f, 18f, 18f))
    }

    @Test
    fun aDownAwayFromTheEdgesIsNotAnEdgeStart() {
        assertFalse(startsInEdgeZone(30f, 1000f, 18f, 18f))
        assertFalse(startsInEdgeZone(500f, 1000f, 18f, 18f))
        assertFalse(startsInEdgeZone(970f, 1000f, 18f, 18f))
    }

    @Test
    fun theZonesAreIndependentPerSide() {
        // A system gesture inset can differ left and right; each side uses its own width.
        assertTrue(startsInEdgeZone(50f, 1000f, 60f, 18f))
        assertFalse(startsInEdgeZone(950f, 1000f, 60f, 18f), "the right zone is only 18 wide")
        assertFalse(startsInEdgeZone(50f, 1000f, 18f, 60f), "the left zone is only 18 wide")
        assertTrue(startsInEdgeZone(950f, 1000f, 18f, 60f))
    }

    // Constants and tags

    @Test
    fun theThresholdsAreTheDesignValues() {
        assertEquals(64.dp, WeekSwipeThreshold)
        assertEquals(72.dp, SubtaskSwipeThreshold)
        assertEquals(18.dp, SwipeEdgeZone)
        assertTrue(SubtaskSwipeThreshold > WeekSwipeThreshold)
    }

    @Test
    fun theTestTagsAreStable() {
        assertEquals("weekHeader", PlannerTestTags.WEEK_HEADER)
        assertEquals("plannerPanel", PlannerTestTags.PLANNER_PANEL)
        assertEquals("pickerMonthArea", PlannerTestTags.PICKER_MONTH_AREA)
        assertEquals("chooserWeekArea", PlannerTestTags.CHOOSER_WEEK_AREA)
        assertEquals("dateCalendar", PlannerTestTags.DATE_CALENDAR)
        assertEquals("subtaskUndo", PlannerTestTags.SUBTASK_UNDO)
        assertEquals("politeAnnouncement", PlannerTestTags.ANNOUNCEMENT)
        assertEquals("subtaskSwipe:x1", PlannerTestTags.subtaskSwipe(ChecklistItemId("x1")))
        assertEquals("subtaskRemove:x1", PlannerTestTags.subtaskRemove(ChecklistItemId("x1")))
        assertEquals("dateDay:2026-12-09", PlannerTestTags.dateDay(LocalDate(2026, 12, 9)))
    }

    // The direction cue of a held drag (the arrow tint).

    @Test
    fun aDragToTheLeftPointsAtTheNextPeriodAndOneToTheRightAtThePreviousOne() {
        assertEquals(1, swipeTurn(-1f))
        assertEquals(1, swipeTurn(-180f))
        assertEquals(-1, swipeTurn(1f))
        assertEquals(-1, swipeTurn(180f))
    }

    @Test
    fun aDragBackAtItsStartPointsNowhere() {
        assertEquals(0, swipeTurn(0f))
        assertEquals(0, swipeTurn(-0f))
    }

    @Test
    fun theCueChangesSignAsTheFingerCrossesItsStartingPoint() {
        val path = listOf(-30f, -5f, 0f, 5f, 40f, 0f, -2f)
        assertEquals(listOf(1, 1, 0, -1, -1, 0, 1), path.map(::swipeTurn))
    }

    @Test
    fun theCueNeedsNoThresholdAndAgreesWithTheStepOnceThePeriodWouldChange() {
        // The tint shows at any distance; the step needs 64 dp.
        assertEquals(1, swipeTurn(-3f))
        assertEquals(0, periodSwipeStep(-3f, 0f, 64f))
        listOf(-300f, -64f, 64f, 300f).forEach { dx ->
            assertEquals(periodSwipeStep(dx, 0f, 64f), swipeTurn(dx), "dx=$dx")
        }
    }
}
