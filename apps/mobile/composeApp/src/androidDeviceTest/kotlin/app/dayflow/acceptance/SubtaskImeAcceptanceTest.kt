package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Inline subtask rows with the real editor and the real focus system (AC-TF20, harness level): typing the first
 * character into the trailing row appends exactly one empty row, focus and caret stay in the typed row and the text
 * continues, and the IME's Next action moves to the following row.
 *
 * Limitation: `performTextInput` commits text through the platform's text input service one call at a time, so these
 * tests prove focus, row identity and caret survive an append. They do not run Gboard's composition (an uncommitted
 * word with underline and suggestions); that stays a manual check on a device with Gboard.
 */
@RunWith(AndroidJUnit4::class)
class SubtaskImeAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val isSubtaskField = SemanticsMatcher("is a subtask field") {
        it.config.getOrNull(SemanticsProperties.HintText)?.startsWith("Subtask ") == true
    }

    private fun subtaskRows() = rule.onAllNodes(isSubtaskField)

    private fun row(number: Int) = rule.editorField(PlannerText.subtaskLabel(number))

    private fun caret(number: Int): TextRange =
        row(number).fetchSemanticsNode("caret").config[SemanticsProperties.TextSelectionRange]

    private fun openSubtasksMode() {
        rule.startApp(FakeTaskOperations())
        rule.waitForIdle()
        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        rule.onNode(isSelectable() and hasText(PlannerText.CHECKLIST_MODE)).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun theFirstCharacterTurnsTheTrailingRowIntoASubtaskAndAddsExactlyOneEmptyRow() {
        openSubtasksMode()
        subtaskRows().assertCountEquals(1)
        row(1).assertIsFocusedOrFocus()

        row(1).performTextInput("M")
        rule.waitForIdle()

        subtaskRows().assertCountEquals(2)
        assertEquals("M", row(1).editableText())
        assertEquals("", row(2).editableText(), "the new row is empty")
        captureScreen("subtasks-after-first-character")
    }

    @Test
    fun focusAndTheCaretStayInTheTypedRowWhileTheTextContinues() {
        openSubtasksMode()

        row(1).performTextInput("M")
        rule.waitForIdle()
        row(1).assertIsFocused()
        assertEquals(TextRange(1), caret(1))

        row(1).performTextInput("i")
        row(1).performTextInput("lk")
        rule.waitForIdle()

        row(1).assertIsFocused()
        assertEquals("Milk", row(1).editableText())
        assertEquals(TextRange(4), caret(1), "the caret is still at the end of what was typed")
        subtaskRows().assertCountEquals(2)
        assertEquals("", row(2).editableText())
    }

    @Test
    fun imeNextMovesToTheNextRowAndTypingThereAppendsOneMore() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()

        row(1).performImeAction()
        rule.waitForIdle()
        row(2).assertIsFocused()

        row(2).performTextInput("E")
        rule.waitForIdle()
        row(2).performTextInput("ggs")
        rule.waitForIdle()

        subtaskRows().assertCountEquals(3)
        assertEquals("Milk", row(1).editableText(), "an earlier row is not touched")
        assertEquals("Eggs", row(2).editableText())
        assertEquals("", row(3).editableText())
        row(2).assertIsFocused()
    }

    @Test
    fun clearingARowAddsNoRowAndLeavesItBlank() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()
        row(2).performTextInput("Eggs")
        rule.waitForIdle()
        subtaskRows().assertCountEquals(3)

        row(1).performTextReplacement("")
        rule.waitForIdle()

        subtaskRows().assertCountEquals(3)
        assertEquals("", row(1).editableText(), "a cleared row stays as a blank row until Save drops it")
        assertEquals("Eggs", row(2).editableText())
        assertEquals("", row(3).editableText())
    }

    /** Subtask 1 is the trailing row on opening: request focus on it the way a tap would. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertIsFocusedOrFocus() {
        performClick()
        rule.waitForIdle()
        assertIsFocused()
    }

    // AC-TF56, AC-TF60: the trash buttons never take the IME's Next, and the trailing field has none

    private fun removeButton(title: String, number: Int) =
        rule.onNodeWithContentDescription(PlannerText.removeSubtaskLabel(title, number))

    @Test
    fun everySubtaskRowHasATrashButtonOfAtLeast48DpButTheTrailingFieldHasNone() {
        openSubtasksMode()
        subtaskRows().assertCountEquals(1)
        rule.onAllNodes(hasContentDescription(PlannerText.removeSubtaskLabel("", 1))).assertCountEquals(0)

        row(1).performTextInput("Milk")
        rule.waitForIdle()
        row(2).performTextInput("Eggs")
        rule.waitForIdle()

        subtaskRows().assertCountEquals(3)
        removeButton("Milk", 1).assertExists()
        removeButton("Eggs", 2).assertExists()
        removeButton("Milk", 1).assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        removeButton("Eggs", 2).assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)
        rule.onAllNodes(hasContentDescription(PlannerText.removeSubtaskLabel("", 3))).assertCountEquals(0)
    }

    @Test
    fun aClearedRowsTrashButtonIsNamedByItsNumber() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()
        row(1).performTextReplacement("")
        rule.waitForIdle()

        removeButton("", 1).assertExists()
    }

    @Test
    fun imeNextOnASubtaskRowGoesToTheNextRowsTextFieldNeverToATrashButton() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()
        row(2).performTextInput("Eggs")
        rule.waitForIdle()

        row(1).performImeAction()
        rule.waitForIdle()

        row(2).assertIsFocused()
        removeButton("Milk", 1).assertIsNotFocused()
        removeButton("Eggs", 2).assertIsNotFocused()
    }

    @Test
    fun imeNextOnTheLastSubtaskRowGoesToTheTrailingField() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()
        row(2).performTextInput("Eggs")
        rule.waitForIdle()

        row(2).performImeAction()
        rule.waitForIdle()

        row(3).assertIsFocused()
        removeButton("Eggs", 2).assertIsNotFocused()
    }

    // V2.1 keyboard capitalization (AC3.1): the subtask fields keep their Next action (sentence capitalization is a
    // keyboard option without a semantics property; TextEntryKeyboardTest pins it).

    @Test
    fun everySubtaskFieldAndTheTrailingFieldKeepTheNextImeAction() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()

        row(1).assert(hasImeAction(ImeAction.Next))
        row(2).assert(hasImeAction(ImeAction.Next))
        rule.editorField("Title").assert(hasImeAction(ImeAction.Default) or hasImeAction(ImeAction.Unspecified))
    }

    @Test
    fun removingARowKeepsTheTrailingFieldAndTypingThereStillAppendsARow() {
        openSubtasksMode()
        row(1).performTextInput("Milk")
        rule.waitForIdle()
        row(2).performTextInput("Eggs")
        rule.waitForIdle()

        removeButton("Milk", 1).performClick()
        rule.waitForIdle()

        subtaskRows().assertCountEquals(2)
        assertEquals("Eggs", row(1).editableText())
        assertEquals("", row(2).editableText(), "the trailing field is still last and empty")
        row(2).performTextInput("Bread")
        rule.waitForIdle()
        subtaskRows().assertCountEquals(3)
        assertEquals("Bread", row(2).editableText())
        row(2).assertIsFocused()
    }
}
