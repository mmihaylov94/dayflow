package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.advanceEventTime
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reordering subtasks in the editor on a device (AC-TA30 to AC-TA36): a handle per subtask row and none on the trailing
 * row, a drag on the handle reorders, a second finger restores the drag's start order, Move up and Move down as custom
 * actions with the first and last omitted, focus kept across a move, Save writing the order, and auto-scroll near the edge
 * with the keyboard closed and open.
 */
@RunWith(AndroidJUnit4::class)
class SubtaskReorderAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private lateinit var fake: FakeTaskOperations

    private fun handles() = rule.onAllNodes(
        SemanticsMatcher("handle") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Reorder ") } == true
        },
    )

    private fun handle(index: Int): SemanticsNodeInteraction = handles()[index]

    private fun actionLabels(node: SemanticsNodeInteraction): List<String> = node.customActionLabels()

    private fun isSubtaskField() = SemanticsMatcher("subtask field") {
        it.config.getOrNull(SemanticsProperties.HintText)?.startsWith("Subtask ") == true
    }

    /** The texts of the subtask rows in order, trailing empty row excluded. */
    private fun order(): List<String> = rule.onAllNodes(isSubtaskField()).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.EditableText].text }.filter { it.isNotEmpty() }

    private fun openWith(vararg titles: String, titleText: String = "Pack") {
        fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()
        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        rule.editorField("Title").performTextInput(titleText)
        rule.onNode(isSelectable() and hasText(PlannerText.CHECKLIST_MODE)).performScrollTo().performClick()
        rule.waitForIdle()
        titles.forEachIndexed { i, text ->
            rule.editorField(PlannerText.subtaskLabel(i + 1)).performTextInput(text)
            rule.waitForIdle()
        }
    }

    private fun dragHandle(index: Int, dyPx: Float, hold: Boolean = false) {
        handle(index).performTouchInput {
            down(center)
            val steps = 12
            repeat(steps) { moveBy(Offset(0f, dyPx / steps)) }
            if (hold) {
                advanceEventTime(1_500)
                moveBy(Offset(0f, 1f))
            }
            up()
        }
        rule.waitForIdle()
    }

    private fun rowHeightPx() = (handle(1).windowBounds().center.y - handle(0).windowBounds().center.y)

    @Test
    fun everySubtaskRowHasAHandleAndTheTrailingRowHasNone() {
        openWith("Alpha", "Bravo", "Charlie")

        handles().assertCountEquals(3)
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), order())
    }

    @Test
    fun aHandleDragReordersTheRows() {
        openWith("Alpha", "Bravo", "Charlie")

        dragHandle(0, rowHeightPx() * 2.2f)

        assertEquals(listOf("Bravo", "Charlie", "Alpha"), order())
        captureScreen("subtasks-reordered")
    }

    @Test
    fun aSecondFingerPutsTheDraggedRowBack() {
        openWith("Alpha", "Bravo", "Charlie")
        val dy = rowHeightPx() * 2.2f

        handle(0).performTouchInput {
            down(0, center)
            repeat(12) { moveBy(0, Offset(0f, dy / 12)) }
            advanceEventTime(100)
            down(1, center + Offset(0f, 60f))
            advanceEventTime(100)
            up(1)
            up(0)
        }
        rule.waitForIdle()

        assertEquals(listOf("Alpha", "Bravo", "Charlie"), order(), "AC-TA36: the drag's start order is restored")
    }

    @Test
    fun moveUpAndMoveDownAreOfferedExceptAtTheEnds() {
        openWith("Alpha", "Bravo", "Charlie")

        assertEquals(listOf(PlannerText.MOVE_DOWN), actionLabels(handle(0)))
        assertEquals(listOf(PlannerText.MOVE_UP, PlannerText.MOVE_DOWN), actionLabels(handle(1)))
        assertEquals(listOf(PlannerText.MOVE_UP), actionLabels(handle(2)))
        assertTrue(handles().fetchSemanticsNodes().first().config[SemanticsProperties.ContentDescription].single()
            .startsWith("Reorder Alpha"))
    }

    @Test
    fun moveDownMovesTheRowAndAnnouncesIt() {
        openWith("Alpha", "Bravo", "Charlie")

        rule.runOnUiThread {
            handle(0).fetchSemanticsNode("h").config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
                .single { it.label == PlannerText.MOVE_DOWN }.action()
        }
        rule.waitForIdle()

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), order())
        val expected = PlannerText.subtaskMoved("Alpha", 2, 3)
        rule.waitUntil(5_000) {
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(expected) or hasText(expected))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun focusAndTheCaretStayInAFieldWhileARowMoves() {
        openWith("Alpha", "Bravo", "Charlie")
        val bravo = rule.onNode(SemanticsMatcher("Bravo field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Bravo"
        })
        bravo.performClick()
        rule.waitForIdle()
        bravo.assertIsFocused()

        rule.runOnUiThread {
            handle(0).fetchSemanticsNode("h").config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
                .single { it.label == PlannerText.MOVE_DOWN }.action()
        }
        rule.waitForIdle()

        assertEquals(listOf("Bravo", "Alpha", "Charlie"), order())
        bravo.assertIsFocused()
        assertEquals("Bravo", bravo.editableText())
    }

    @Test
    fun saveWritesTheNewOrderAndNothingElse() {
        openWith("Alpha", "Bravo", "Charlie")
        dragHandle(0, rowHeightPx() * 2.2f)

        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
        rule.awaitNoText(PlannerText.SAVE)

        val titles = rule.onFake(fake) { checklistOf(tasks.single().id).map { it.title } }
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), titles)
    }

    @Test
    fun draggingToTheBottomEdgeScrollsTheEditorAndMovesTheRowFar() {
        openWith(*(1..14).map { "Item $it" }.toTypedArray())
        rule.onNode(SemanticsMatcher("Item 1 field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Item 1"
        }).performScrollTo()
        val bottom = rule.activity.bottomLimitPx().toFloat()

        val start = handle(0).windowBounds().center.y
        dragHandle(0, bottom - start - 8f, hold = true)

        val moved = order().indexOf("Item 1")
        assertTrue(moved >= 8, "auto-scroll carried the row to index $moved of 14")
    }

    @Test
    fun autoScrollStillWorksWithTheKeyboardOpen() {
        openWith(*(1..14).map { "Item $it" }.toTypedArray())
        rule.editorField(PlannerText.subtaskLabel(14)).performClick()
        rule.activity.awaitImeVisible()
        rule.activity.awaitImeSettled()
        rule.onNode(SemanticsMatcher("Item 1 field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Item 1"
        }).performScrollTo()
        val limit = rule.activity.imeTopPx().toFloat()

        val start = handle(0).windowBounds().center.y
        dragHandle(0, limit - start - 8f, hold = true)

        val moved = order().indexOf("Item 1")
        assertTrue(moved >= 6, "auto-scroll above the keyboard carried the row to index $moved of 14")
        assertTrue(rule.activity.imeVisible(), "the keyboard stayed open")
    }
}
