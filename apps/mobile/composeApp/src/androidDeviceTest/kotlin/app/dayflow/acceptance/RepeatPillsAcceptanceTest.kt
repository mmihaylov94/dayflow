package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.testing.FakeTaskOperations
import java.time.DayOfWeek
import java.time.format.TextStyle
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The recurrence controls in the prototype's shape (F001 FU4), at the test device's width and the default font: with
 * Repeat → Weekly → Choose days and Mon, Wed and Fri chosen, all seven weekday pills share one row, Monday to Sunday,
 * each label whole, Mon/Wed/Fri on and the others off; the Repeat and Weekly schedule options are one row each.
 *
 * Run on the Pixel_8 AVD (411 dp) at font scale 1.0; a narrower device or larger text may wrap the pills by design.
 */
@RunWith(AndroidJUnit4::class)
class RepeatPillsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val locale get() = rule.activity.resources.configuration.locales[0]

    private fun full(day: DayOfWeek) = day.getDisplayName(TextStyle.FULL, locale)

    private fun pill(day: DayOfWeek) = rule.onNode(hasContentDescription(full(day)) and isToggleable())

    /** The pill's label text node (unmerged), for its layout. */
    private fun label(day: DayOfWeek) = rule.onNode(
        hasText(day.getDisplayName(TextStyle.SHORT, locale)) and hasAnyAncestor(hasContentDescription(full(day))),
        useUnmergedTree = true,
    )

    private fun choice(label: String) = rule.onNode(hasText(label) and isSelectable())

    private val chosen = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)

    private fun openChooseDaysWithMonWedFri() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        rule.expandMore()
        choice(PlannerText.repeatName(RepeatRule.WEEKLY)).performScrollTo().performClick()
        choice(PlannerText.CHOOSE_DAYS).performScrollTo().performClick()
        rule.waitForIdle()
        chosen.forEach { pill(it).performScrollTo().performClick() }
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue(action != null && action(results), "the pill exposes its text layout")
        return results.first()
    }

    @Test
    fun theSevenWeekdayPillsShareOneRowMondayToSundayWithMonWedFriOn() {
        openChooseDaysWithMonWedFri()
        assertEquals(1f, rule.activity.resources.configuration.fontScale, "the default font")

        val bounds = DayOfWeek.entries.map { day -> pill(day).performScrollTo().fetchSemanticsNode().boundsInRoot }
        val tops = bounds.map { it.top }
        assertTrue(tops.all { abs(it - tops.first()) < 1f }, "one row: tops $tops")
        bounds.zipWithNext().forEach { (left, right) ->
            assertTrue(left.right <= right.left + 1f, "Monday to Sunday, left to right: $left then $right")
        }
        val widths = bounds.map { it.width }
        assertTrue(widths.all { abs(it - widths.first()) < 2f }, "equal widths: $widths")

        DayOfWeek.entries.forEach { day ->
            if (day in chosen) pill(day).assertIsOn() else pill(day).assertIsOff()
            val text = label(day).layout()
            assertEquals(1, text.lineCount, "${full(day)}'s label stays on one line")
            assertFalse(text.isLineEllipsized(0), "${full(day)}'s label is whole")
        }
        captureScreen("repeat-pills-mon-wed-fri")
    }

    @Test
    fun theRepeatAndScheduleOptionsAreOneRowEachWithTheChoiceSelected() {
        openChooseDaysWithMonWedFri()

        listOf(
            listOf(null, RepeatRule.DAILY, RepeatRule.WEEKLY).map { PlannerText.repeatName(it) },
            listOf(PlannerText.ONCE_PER_WEEK, PlannerText.CHOOSE_DAYS),
        ).forEach { labels ->
            val tops = labels.map { choice(it).performScrollTo().fetchSemanticsNode().boundsInRoot.top }
            assertTrue(tops.all { abs(it - tops.first()) < 1f }, "$labels share a row: $tops")
        }
        choice(PlannerText.repeatName(RepeatRule.WEEKLY)).assertIsSelected()
        choice(PlannerText.CHOOSE_DAYS).assertIsSelected()
        assertEquals(
            null,
            choice(PlannerText.ONCE_PER_WEEK).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected)
                ?.takeIf { it },
            "Once per week is not selected",
        )
    }
}
