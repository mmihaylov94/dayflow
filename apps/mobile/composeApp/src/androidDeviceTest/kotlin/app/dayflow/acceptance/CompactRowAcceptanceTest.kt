package app.dayflow.acceptance

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.RowDateStyle
import app.dayflow.planner.TaskRow
import app.dayflow.planner.WeekdayNames
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The compact row (AC-102) at the largest text size and a narrow width: a 200-code-point title wraps, and the deadline
 * at the trailing edge of the title line stays whole on one line. The text scale is applied in the test's own
 * composition, so no device setting is changed.
 */
@RunWith(AndroidJUnit4::class)
class CompactRowAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val today = LocalDate.parse("2026-12-09")
    private val week = WeekStart.containing(today)
    private val longTitle = ("Prepare the quarterly planning review with every stakeholder " + "and note every open question ").repeat(3).take(200)

    private fun show(task: Task, style: RowDateStyle, fontScale: Float, width: Int) {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MaterialTheme {
                    Box(Modifier.width(width.dp)) {
                        CompositionLocalProvider(LocalTaskDateFormat provides EnglishTaskDateFormat) {
                            TaskRow(
                                task = task,
                                today = today,
                                isPending = false,
                                dateStyle = style,
                                weekdayNames = WeekdayNames.English,
                                onOpenTask = {},
                                onSetCompleted = { _, _ -> },
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun layoutOf(node: androidx.compose.ui.test.SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue(action != null && action(results), "the node exposes its text layout")
        return results.first()
    }

    /**
     * The whole text is laid out and visible: one line, not ellipsized, and no wider than the node. (didOverflowWidth is
     * not used: for a single-line, non-wrapping Text it compares with the unconstrained paragraph width.)
     */
    private fun assertWhole(layout: TextLayoutResult) {
        assertFalse(layout.isLineEllipsized(0), "not ellipsized")
        assertTrue(layout.getLineRight(0) <= layout.size.width + 1f, "the line fits its node: ${layout.getLineRight(0)} of ${layout.size.width}")
    }

    @Test
    fun aTwoHundredCodePointTitleWrapsWhileTheWeekdayStaysWholeAtFontScaleTwo() {
        assertEquals(200, longTitle.length)
        val task = testTask("t", title = longTitle, weekStart = week, dueDate = LocalDate.parse("2026-12-11"))

        show(task, RowDateStyle.WEEKDAY, fontScale = 2f, width = 320)

        val due = rule.onNodeWithContentDescription("Planned Friday 11 December", useUnmergedTree = true)
        due.assertIsDisplayed()
        val dueLayout = layoutOf(due)
        assertEquals("Fri", dueLayout.layoutInput.text.text)
        assertEquals(1, dueLayout.lineCount, "the weekday never wraps")
        assertWhole(dueLayout)
        val titleLayout = layoutOf(rule.onNodeWithText(longTitle, useUnmergedTree = true))
        assertTrue(titleLayout.lineCount > 1, "the title wraps beside the deadline: ${titleLayout.lineCount} lines")
        assertFalse(titleLayout.didOverflowHeight)
        val density = rule.activity.resources.displayMetrics.density
        val dueBounds = due.fetchSemanticsNode().boundsInRoot
        val rowRight = 320 * density
        assertTrue(dueBounds.right <= rowRight + 1f, "the deadline stays inside the row: ${dueBounds.right} of $rowRight")
        assertTrue(dueBounds.right >= rowRight - 24 * density, "the deadline sits at the trailing edge: ${dueBounds.right} of $rowRight")
        captureScreen("compact-row-font-scale-2")
    }

    @Test
    fun aDateStyleDeadlineWithAYearAlsoStaysWholeAtFontScaleTwo() {
        val task = testTask("t", title = longTitle, weekStart = null, dueDate = LocalDate.parse("2027-01-04"))

        show(task, RowDateStyle.DATE, fontScale = 2f, width = 320)

        val due = rule.onNodeWithContentDescription("Planned Monday 4 January 2027", useUnmergedTree = true)
        due.assertIsDisplayed()
        val layout = layoutOf(due)
        assertEquals("Mon 4 Jan 2027", layout.layoutInput.text.text)
        assertEquals(1, layout.lineCount)
        assertWhole(layout)
    }

    @Test
    fun aGrandfatheredDeadlineOutsideTheWeekShowsItsDateNotABareWeekday() {
        val task = testTask("t", title = "Old plan", weekStart = week, dueDate = LocalDate.parse("2026-12-14"))

        show(task, RowDateStyle.WEEKDAY, fontScale = 1f, width = 360)

        val due = rule.onNodeWithContentDescription("Planned Monday 14 December, outside this week", useUnmergedTree = true)
        due.assertIsDisplayed()
        assertEquals("14 Dec", layoutOf(due).layoutInput.text.text)
    }

    @Test
    fun aRowWithoutADeadlineShowsNoDateAtAll() {
        val task = testTask("t", title = "No deadline", weekStart = week)

        show(task, RowDateStyle.WEEKDAY, fontScale = 2f, width = 320)

        rule.onNodeWithText("No deadline", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Planned", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }
}
