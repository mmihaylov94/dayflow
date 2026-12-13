package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.testing.FakeTaskOperations
import java.time.DayOfWeek
import java.time.format.TextStyle
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The weekday chips of Repeat → Weekly → Choose days (AC-TF27a): one chip per weekday, Monday first, each a toggleable
 * (checkbox) node with the full weekday name for its accessible name and its on or off state, so TalkBack can say
 * "Monday, checked". Toggling flips only that chip and Once per week hides them.
 */
@RunWith(AndroidJUnit4::class)
class WeekdayChipSemanticsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val locale get() = rule.activity.resources.configuration.locales[0]

    private val days get() = DayOfWeek.entries

    private fun full(day: DayOfWeek) = day.getDisplayName(TextStyle.FULL, locale)

    private fun chip(day: DayOfWeek) = rule.onNode(hasContentDescription(full(day)) and isToggleable())

    private val isCheckbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

    private fun openChooseDays() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        rule.expandMore()
        rule.onNode(hasText(PlannerText.repeatName(RepeatRule.WEEKLY)) and isSelectable()).performScrollTo().performClick()
        rule.onNode(hasText(PlannerText.CHOOSE_DAYS) and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun eachWeekdayIsOneToggleableCheckboxNamedWithTheFullDayAndStartsOff() {
        openChooseDays()

        rule.onNode(hasText(PlannerText.CHOOSE_DAYS) and isSelectable()).assertIsSelected()
        rule.onNodeWithText(PlannerText.CHOOSE_DAYS_HELP).assertExists()
        days.forEach { day ->
            val node = chip(day).performScrollTo()
            node.assertHasClickAction()
            node.assertIsEnabled()
            node.assert(isCheckbox)
            node.assertIsOff()
            node.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        }
        rule.onAllNodes(isToggleable() and hasContentDescription(full(DayOfWeek.MONDAY))).assertCountEquals(1)
        captureScreen("weekday-chips")
    }

    @Test
    fun theChipsAreOneGroupRunningMondayFirst() {
        openChooseDays()

        val group = rule.onNode(hasContentDescription(PlannerText.REPEAT_WEEKDAYS_GROUP))
        group.performScrollTo()
        val names = group.onChildren().fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull() }
        assertEquals(days.map(::full), names, "seven chips, Monday first, Sunday last")
    }

    @Test
    fun togglingAChipFlipsOnlyThatChipAndItsStateIsExposed() {
        openChooseDays()

        chip(DayOfWeek.WEDNESDAY).performScrollTo().performClick()
        rule.waitForIdle()
        chip(DayOfWeek.WEDNESDAY).assertIsOn()
        assertEquals(ToggleableState.On, chip(DayOfWeek.WEDNESDAY).fetchSemanticsNode("Wed").config.getOrNull(SemanticsProperties.ToggleableState))
        days.filter { it != DayOfWeek.WEDNESDAY }.forEach { chip(it).assertIsOff() }

        chip(DayOfWeek.FRIDAY).performScrollTo().performClick()
        chip(DayOfWeek.WEDNESDAY).performClick()
        rule.waitForIdle()
        chip(DayOfWeek.WEDNESDAY).assertIsOff()
        chip(DayOfWeek.FRIDAY).assertIsOn()
    }

    @Test
    fun oncePerWeekHidesTheChipsAndChooseDaysKeepsTheChoice() {
        openChooseDays()
        chip(DayOfWeek.MONDAY).performScrollTo().performClick()

        rule.onNode(hasText(PlannerText.ONCE_PER_WEEK) and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodes(isToggleable() and hasContentDescription(full(DayOfWeek.MONDAY))).assertCountEquals(0)

        rule.onNode(hasText(PlannerText.CHOOSE_DAYS) and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
        chip(DayOfWeek.MONDAY).performScrollTo().assertIsOn() // the choice is kept while Once per week hides the chips
    }
}
