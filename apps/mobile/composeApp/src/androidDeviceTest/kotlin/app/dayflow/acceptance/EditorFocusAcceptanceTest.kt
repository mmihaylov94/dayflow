package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import java.time.format.TextStyle
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Focus and the keyboard in the editor (AC-TF14, AC-TF14a, AC-TF16, AC-TF17 device parts): Title is focused with the
 * keyboard open after the add button and a category and after a category's plus; Edit task from the details page opens
 * with nothing focused and no keyboard; Cancel and Save stay inside the window above the keyboard at 360 dp and 200%
 * font scale; and a refused Save with its error inside the collapsed More opens More and focuses that control.
 *
 * The keyboard assertions need an IME that can show on the emulator (the default Gboard does).
 */
@RunWith(AndroidJUnit4::class)
class EditorFocusAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()

    private val inDialog = hasAnyAncestor(isDialog())

    private var fake = FakeTaskOperations()

    private fun start(withFake: FakeTaskOperations = FakeTaskOperations()): FakeTaskOperations {
        fake = withFake
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    private fun assertTitleFocusedWithKeyboard() {
        rule.awaitFieldFocus("Title")
        rule.editorField("Title").assertIsFocused()
        rule.activity.awaitImeVisible()
        rule.activity.awaitImeSettled()
        rule.waitForIdle()
        assertTrue(rule.activity.imeVisible(), "the keyboard is open")
    }

    @Test
    fun titleIsFocusedWithTheKeyboardAfterTheAddButtonAndACategory() {
        start()

        rule.openNewTaskEditor(Category.WORK_TASKS)

        assertTitleFocusedWithKeyboard()
        captureScreen("editor-focus-after-fab")
    }

    @Test
    fun titleIsFocusedWithTheKeyboardAfterACategorysPlus() {
        start()

        rule.onNodeWithContentDescription(PlannerText.addToCategoryLabel(Category.FITNESS)).performScrollTo().performClick()
        rule.awaitText(PlannerText.NEW_TASK)
        rule.waitForIdle()

        assertTitleFocusedWithKeyboard()
        rule.onNode(hasText(Category.FITNESS.displayName)).assertExists()
    }

    @Test
    fun editTaskFromTheDetailsPageOpensWithNothingFocusedAndNoKeyboard() {
        val fake = FakeTaskOperations().apply { seed(testTask("t", title = "Water plants", weekStart = week, notes = "Back garden")) }
        start(fake)

        rule.openEditorFromRow("Water plants")

        rule.onAllNodes(isFocused()).assertCountEquals(0)
        rule.activity.awaitImeHidden()
        rule.activity.awaitImeSettled()
        assertFalse(rule.activity.imeVisible(), "an edit opens with the keyboard hidden")
        rule.editorField("Title").assertExists()
        captureScreen("editor-edit-no-focus")
    }

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun cancelAndSaveStayInsideA360DpWindowAboveTheKeyboardAtTwoHundredPercent() {
        start()
        rule.openNewTaskEditor(Category.WORK_TASKS)
        assertTitleFocusedWithKeyboard()
        val windowWidth = rule.activity.window.decorView.width.toFloat()
        val density = rule.activity.resources.displayMetrics.density
        assertEquals(360f, windowWidth / density, 0.5f, "the window is 360 dp wide")
        assertEquals(2f, rule.activity.resources.configuration.fontScale, "the font scale is forced")
        val limit = rule.activity.bottomLimitPx()

        listOf(PlannerText.CANCEL, PlannerText.SAVE).forEach { label ->
            val node = rule.onNodeWithText(label)
            node.assertCompletelyVisible(0, limit, label)
            val bounds = node.windowBounds()
            assertTrue(bounds.left >= 0f && bounds.right <= windowWidth, "$label is inside the window width: $bounds")
        }
        captureScreen("editor-360dp-200pct-keyboard")
    }

    /** A new Weekly task with "Choose days" and no day chosen, More collapsed again, then Save. */
    private fun saveWithNoWeekdayChosen() {
        start()
        rule.openNewTaskEditor(Category.WORK_TASKS)
        rule.editorField("Title").performTextInput("Gym")
        rule.expandMore()
        rule.onNode(hasText(PlannerText.repeatName(app.dayflow.task.RepeatRule.WEEKLY)) and isSelectable()).performScrollTo().performClick()
        rule.onNode(hasText(PlannerText.CHOOSE_DAYS) and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
        collapseMore()
        assertEquals(PlannerText.COLLAPSED, moreState())
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
    }

    /** A new Inbox task (no week) repeating Daily, More collapsed again, then Save. */
    private fun saveARepeatWithNoWeek() {
        start()
        rule.onNode(isSelectable() and hasText(PlannerText.INBOX)).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(PlannerText.ADD_TO_INBOX).performClick()
        rule.awaitText(PlannerText.CHOOSE_CATEGORY)
        rule.onNodeWithText(Category.WORK_TASKS.displayName).performClick()
        rule.awaitText(PlannerText.NEW_TASK)
        rule.waitForIdle()
        rule.editorField("Title").performTextInput("Gym")
        rule.expandMore()
        rule.onNode(hasText(PlannerText.repeatName(app.dayflow.task.RepeatRule.DAILY)) and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
        collapseMore()
        assertEquals(PlannerText.COLLAPSED, moreState())
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
    }

    private fun assertFocused(label: String, matcher: androidx.compose.ui.test.SemanticsMatcher) {
        try {
            rule.waitUntil(5_000) { rule.onAllNodes(matcher and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val focused = rule.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.InputText)?.text ?: it.config.toString() }
            throw AssertionError("$label is not focused after the refused Save; the focused nodes hold: $focused", e)
        }
    }

    @Test
    fun aRefusedSaveWithNoWeekdayInCollapsedMoreOpensMoreAndShowsTheError() {
        saveWithNoWeekdayChosen()

        assertEquals(PlannerText.EXPANDED, moreState(), "the refused Save opened More")
        rule.onNodeWithText("Choose at least one weekday.").assertExists()
        rule.onNode(hasContentDescription(monday()) and isToggleable()).assertExists()
        assertEquals(0, rule.onFake(fake) { createCalls }, "nothing was written")
    }

    @Test
    fun aRefusedSaveWithNoWeekdayFocusesTheFirstWeekdayChip() {
        saveWithNoWeekdayChosen()

        assertFocused("The Monday chip", hasContentDescription(monday()) and isToggleable())
    }

    @Test
    fun aRefusedSaveThatNeedsAWeekOpensMoreAndShowsTheError() {
        saveARepeatWithNoWeek()

        assertEquals(PlannerText.EXPANDED, moreState(), "the refused Save opened More")
        rule.onNode(hasContentDescription(PlannerText.SCHEDULE_WEEK_LABEL)).assertExists()
        assertEquals(0, rule.onFake(fake) { createCalls }, "nothing was written")
    }

    @Test
    fun aRefusedSaveThatNeedsAWeekFocusesTheWeekControl() {
        saveARepeatWithNoWeek()

        assertFocused("The Schedule week button", hasContentDescription(PlannerText.SCHEDULE_WEEK_LABEL))
    }

    /** A new task due today, moved to next week (its deadline now outside the week), More collapsed, then Save. */
    private fun saveADeadlineOutsideTheWeek() {
        start()
        rule.openNewTaskEditor(Category.WORK_TASKS)
        rule.editorField("Title").performTextInput("Gym")
        rule.expandMore()
        rule.onNode(hasText(PlannerText.TODAY) and isSelectable()).performScrollTo().performClick()
        rule.onNodeWithContentDescription(PlannerText.CHANGE_WEEK_LABEL).performScrollTo().performClick()
        rule.awaitText(PlannerText.USE_WEEK)
        rule.onNode(hasText(PlannerText.NEXT_WEEK) and hasClickAction()).performClick()
        rule.onNode(hasText(PlannerText.USE_WEEK) and hasClickAction()).performClick()
        rule.awaitNoText(PlannerText.USE_WEEK)
        collapseMore()
        assertEquals(PlannerText.COLLAPSED, moreState())
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
    }

    /**
     * A new Daily task this week with a reminder 12 days ahead, beyond the 6 days a series reminder may lie from the day
     * its row is scheduled; More collapsed, then Save.
     */
    private fun saveARepeatReminderOutsideItsWindow() {
        start()
        rule.openNewTaskEditor(Category.WORK_TASKS)
        rule.editorField("Title").performTextInput("Gym")
        rule.expandMore()
        rule.onNode(hasText(PlannerText.repeatName(app.dayflow.task.RepeatRule.DAILY)) and isSelectable()).performScrollTo().performClick()
        rule.onNodeWithText(PlannerText.SET_REMINDER).performScrollTo().performClick()
        rule.awaitText(PlannerText.CHOOSE_REMINDER_DATE)
        rule.onNode(hasContentDescription("Switch to text input mode") and inDialog).performClick()
        rule.waitForIdle()
        typeDate(java.time.LocalDate.now().plusDays(12))
        rule.onNode(hasText(PlannerText.OK) and inDialog).performClick()
        rule.awaitText(PlannerText.CHOOSE_REMINDER_TIME)
        rule.onNode(hasText(PlannerText.OK) and inDialog).performClick()
        rule.awaitNoText(PlannerText.CHOOSE_REMINDER_TIME)
        collapseMore()
        assertEquals(PlannerText.COLLAPSED, moreState())
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
    }

    /** Types [date] into the date picker's text entry in the order its hint gives ("Date, MM/DD/YYYY" or "DD/MM/YYYY"). */
    private fun typeDate(date: java.time.LocalDate) {
        val hint = rule.onAllNodes(inDialog).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            .first { it.startsWith("Date, ") }
            .removePrefix("Date, ")
        val digits = hint.split(Regex("[^A-Za-z]+")).filter { it.isNotEmpty() }.joinToString("") { part ->
            when (part.first().uppercaseChar()) {
                'M' -> "%02d".format(date.monthValue)
                'D' -> "%02d".format(date.dayOfMonth)
                else -> "%04d".format(date.year)
            }
        }
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and inDialog).performTextReplacement(digits)
        rule.waitForIdle()
    }

    @Test
    fun aRefusedSaveWithADeadlineOutsideTheWeekFocusesPickDate() {
        saveADeadlineOutsideTheWeek()

        assertEquals(PlannerText.EXPANDED, moreState(), "the refused Save opened More")
        assertFocused("The Pick date chip", hasText(PlannerText.PICK_DATE) and isSelectable())
        assertEquals(0, rule.onFake(fake) { createCalls }, "nothing was written")
        captureScreen("r1-focus-due-date")
    }

    @Test
    fun aRefusedSaveWithAReminderOutsideItsWindowFocusesTheReminderControl() {
        saveARepeatReminderOutsideItsWindow()

        assertEquals(PlannerText.EXPANDED, moreState(), "the refused Save opened More")
        rule.onNodeWithText(PlannerText.REMINDER_OUTSIDE_OCCURRENCE_WINDOW).assertExists()
        assertFocused("The Change reminder button", hasContentDescription(PlannerText.CHANGE_REMINDER_LABEL))
        assertEquals(0, rule.onFake(fake) { createCalls }, "nothing was written")
        captureScreen("r1-focus-reminder")
    }

    private fun collapseMore() {
        rule.onNodeWithText(PlannerText.MORE).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun moreState(): String? =
        rule.onNodeWithText(PlannerText.MORE).fetchSemanticsNode("More").config.getOrNull(SemanticsProperties.StateDescription)

    private fun monday(): String = java.time.DayOfWeek.MONDAY.getDisplayName(TextStyle.FULL, rule.activity.resources.configuration.locales[0])
}
