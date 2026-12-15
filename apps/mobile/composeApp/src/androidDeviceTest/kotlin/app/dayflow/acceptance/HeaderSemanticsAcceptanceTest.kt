package app.dayflow.acceptance

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.describeWeekHeader
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The compact header's range on a device (AC-TF5, AC-TF6): on every week it is a heading and a button named
 * "{spoken range}[, relative label], choose week", whose click action has no label, so "choose week" is spoken once
 * (N1). It opens the week picker on the
 * viewed week; Show week moves to the selected week and Cancel keeps the original week. V2 section 3 adds Search
 * ("Search tasks", a button) before Previous and the Show completed switch ("Show completed tasks", on by default) after
 * Next (AC-CS18, AC-CS35, decisions/003).
 *
 * Names are computed with the platform formatter in the activity's locale, as the app does.
 */
@RunWith(AndroidJUnit4::class)
class HeaderSemanticsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val current = currentWeek()

    private val ranges by lazy { AndroidWeekRangeFormat(rule.activity.resources.configuration.locales[0]) }

    private fun headerName(week: WeekStart) = describeWeekHeader(week, current, ranges)

    private fun rowName(week: WeekStart) = PlannerText.weekRowLabel(isoWeekNumber(week), ranges.describe(week))

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val unlabelledClick = SemanticsMatcher("one click action with no label") {
        val click = it.config.getOrNull(SemanticsActions.OnClick)
        click != null && click.label == null
    }

    private fun assertSaysChooseWeekOnce(name: String) =
        assertEquals(1, Regex(PlannerText.CHOOSE_WEEK_ACTION, RegexOption.IGNORE_CASE).findAll(name).count(), name)

    private fun start(): FakeTaskOperations {
        val fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    @Test
    fun theHeaderHasSearchAndAShowCompletedSwitch() {
        start()

        val search = rule.onNodeWithContentDescription(PlannerText.SEARCH_TASKS)
        search.assertIsDisplayed()
        search.assertHasClickAction()
        search.assertHeightIsAtLeast(48.dp)
        val toggle = rule.onNodeWithContentDescription(PlannerText.SHOW_COMPLETED_TASKS)
        toggle.assertIsDisplayed()
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        toggle.assertIsOn()
        toggle.assertHeightIsAtLeast(48.dp)
        val searchLeft = search.fetchSemanticsNode().boundsInWindow.left
        val rangeLeft = rule.onNodeWithContentDescription(headerName(current)).fetchSemanticsNode().boundsInWindow.left
        val toggleLeft = toggle.fetchSemanticsNode().boundsInWindow.left
        assertEquals(listOf(searchLeft, rangeLeft, toggleLeft).sorted(), listOf(searchLeft, rangeLeft, toggleLeft), "Search, the range, Show completed")
        rule.onAllNodesWithContentDescription(PlannerText.PREVIOUS_WEEK_LABEL).assertCountEquals(0)
        rule.onAllNodesWithContentDescription(PlannerText.NEXT_WEEK_LABEL).assertCountEquals(0)

        toggle.performClick()
        rule.waitForIdle()
        toggle.assertIsOff()
    }

    @Test
    fun theCurrentWeekRangeIsAChooseWeekButton() {
        start()

        val name = headerName(current)
        assertEquals("${ranges.describe(current)}, Current week, choose week", name)
        assertSaysChooseWeekOnce(name)
        val range = rule.onNodeWithContentDescription(name)
        range.assertIsDisplayed()
        range.assertContentDescriptionEquals(name)
        range.assertHasClickAction()
        range.assert(isButton)
        range.assert(isHeading)
        range.assert(unlabelledClick)
        range.assertHeightIsAtLeast(48.dp)
        captureScreen("header-current-week")
    }

    @Test
    fun anotherWeeksRangeIsAlsoAChooseWeekButtonAndOpensThePickerOnThatWeek() {
        val fake = start()
        // With no header arrows, another week is reached through the picker (Next week chip, then Show week).
        rule.onNodeWithContentDescription(headerName(current)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.NEXT_WEEK).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.SHOW_WEEK).performClick()
        rule.waitForIdle()
        assertEquals(current.next(), rule.onFake(fake) { observedWeeks.last() })

        val name = headerName(current.next())
        assertEquals("${ranges.describe(current.next())}, Next week, choose week", name)
        assertSaysChooseWeekOnce(name)
        val range = rule.onNodeWithContentDescription(name)
        range.assertHasClickAction()
        range.assert(isButton)
        range.assert(isHeading)
        range.assert(unlabelledClick)
        range.assertHeightIsAtLeast(48.dp)

        range.performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.CHOOSE_WEEK).assertIsDisplayed()
        rule.onNodeWithContentDescription(PlannerText.selectedWeek(ranges.describe(current.next()))).assertExists()
        rule.onNodeWithContentDescription(rowName(current.next())).assertIsSelected()
        captureScreen("header-week-picker")
    }

    @Test
    fun nextWeekThenShowWeekMovesToThatWeek() {
        val fake = start()
        rule.onNodeWithContentDescription(headerName(current)).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.NEXT_WEEK).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.SHOW_WEEK).performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(headerName(current.next())).assertIsDisplayed()
        assertEquals(current.next(), rule.onFake(fake) { observedWeeks.last() })
    }

    @Test
    fun cancelKeepsTheOriginalWeek() {
        val fake = start()
        val observed = rule.onFake(fake) { observedWeeks.toList() }
        rule.onNodeWithContentDescription(headerName(current)).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.NEXT_WEEK).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription(headerName(current)).assertIsDisplayed()
        rule.onNodeWithText(PlannerText.SHOW_WEEK).assertDoesNotExist()
        assertEquals(observed, rule.onFake(fake) { observedWeeks.toList() }, "no week was selected")
    }

    /** AC7.1 (R2 test gap 8): with no arrows the range is centred between Search and Show completed. */
    @Test
    fun theRangeIsCentredBetweenSearchAndShowCompleted() {
        start()

        val header = rule.onNodeWithTag(PlannerTestTags.WEEK_HEADER).fetchSemanticsNode().boundsInWindow
        val search = rule.onNodeWithContentDescription(PlannerText.SEARCH_TASKS).fetchSemanticsNode().boundsInWindow
        val toggle = rule.onNodeWithContentDescription(PlannerText.SHOW_COMPLETED_TASKS).fetchSemanticsNode().boundsInWindow
        val range = rule.onNodeWithContentDescription(headerName(current)).fetchSemanticsNode().boundsInWindow
        val density = rule.activity.resources.displayMetrics.density

        assertTrue(search.right <= range.left + 0.5f, "Search ($search) ends before the range ($range)")
        assertTrue(range.right <= toggle.left + 0.5f, "the range ($range) ends before Show completed ($toggle)")
        assertEquals(header.center.x, range.center.x, 8f * density, "the range is centred in the header $header")
    }
}
