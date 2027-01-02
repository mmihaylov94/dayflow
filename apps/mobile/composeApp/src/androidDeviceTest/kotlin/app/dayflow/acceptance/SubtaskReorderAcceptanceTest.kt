package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.advanceEventTime
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.PlannerStore
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.ReorderLifted
import app.dayflow.planner.WeeklyPlannerViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import kotlin.reflect.KClass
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

    /**
     * The handle of the row titled [title], by its exact label. A lifted row has zIndex(1f), and semantics children are
     * ordered by z-index, so while a row is lifted its handle moves to the end of [handles]: index lookups
     * ([handle], [order]) are only valid while no row is lifted. Use this for everything read during a held drag.
     */
    private fun handleOf(title: String): SemanticsNodeInteraction =
        rule.onNode(hasContentDescription(PlannerText.reorderSubtaskLabel(title, 0)))

    private fun actionLabels(node: SemanticsNodeInteraction): List<String> = node.customActionLabels()

    private fun isSubtaskField() = SemanticsMatcher("subtask field") {
        it.config.getOrNull(SemanticsProperties.HintText)?.startsWith("Subtask ") == true
    }

    /** The texts of the subtask rows in order, trailing empty row excluded. Call only while no row is lifted (z-order). */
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

    /**
     * The held drag (post-v2 smoke fixes AC5.1, AC5.2): the finger goes down on the handle and stays still for the
     * platform long-press timeout plus a margin, which lifts the row; it then moves [dyPx] and lifts. [hold] pauses
     * at the end of the move, for the auto-scroll tests.
     */
    private fun dragHandle(index: Int, dyPx: Float, hold: Boolean = false) {
        handle(index).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LIFT_MARGIN_MS)
            moveBy(Offset(0f, 1f))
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

    private fun isLiftedRow(title: String) = handleOf(title).fetchSemanticsNode().config.getOrNull(ReorderLifted) == true

    private fun isLifted(index: Int) = handle(index).fetchSemanticsNode().config.getOrNull(ReorderLifted) == true

    private fun announced(text: String) = rule.onAllNodes(
        hasTestTag(PlannerTestTags.ANNOUNCEMENT) and hasContentDescription(text),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().isNotEmpty()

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
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LIFT_MARGIN_MS)
            moveBy(0, Offset(0f, 1f))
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

    // Post-v2 smoke fixes change 5 (AC5.1 to AC5.3): the handle waits for the long-press timeout before it reorders.

    private fun scrollFirstOfManyIntoView() {
        openWith(*(1..14).map { "Item $it" }.toTypedArray())
        rule.onNode(SemanticsMatcher("Item 1 field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Item 1"
        }).performScrollTo()
    }

    @Test
    fun aQuickVerticalSwipeStartingOnTheHandleScrollsTheEditorAndKeepsTheOrder() {
        scrollFirstOfManyIntoView()
        val before = order()
        val y = handle(0).windowBounds().center.y

        handle(0).performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -30f)) }
            up()
        }
        rule.waitForIdle()

        assertEquals(before, order(), "a quick swipe does not reorder")
        assertTrue(handle(0).windowBounds().center.y < y - 50f, "the editor scrolled under the swipe")
    }

    @Test
    fun aTapOnTheHandleBeforeTheTimeoutNeitherLiftsNorReorders() {
        openWith("Alpha", "Bravo", "Charlie")

        handle(0).performTouchInput {
            down(center)
            advanceEventTime(100)
            moveBy(Offset(0f, 1f))
        }
        rule.waitForIdle()
        assertTrue(!isLifted(0), "not lifted before the timeout")
        handle(0).performTouchInput { up() }
        rule.waitForIdle()

        assertEquals(listOf("Alpha", "Bravo", "Charlie"), order())
    }

    @Test
    fun aHeldHandleLiftsTheRowAnnouncesItAndAMoveThenReorders() {
        openWith("Alpha", "Bravo", "Charlie")

        val distance = rowHeightPx() * 2.2f // read before the lift: indexes shift while a row is lifted
        handleOf("Alpha").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LIFT_MARGIN_MS)
            moveBy(Offset(0f, 1f))
        }
        // No waitForIdle in between: the lift is asserted as soon as it shows.
        rule.waitUntil(5_000) { isLiftedRow("Alpha") }

        assertTrue(isLiftedRow("Alpha"), "ReorderLifted is true while the handle is held")
        rule.waitUntil(5_000) { announced(PlannerText.subtaskLifted("Alpha", 1)) }
        captureScreen("subtask-lifted")
        handleOf("Alpha").performTouchInput {
            repeat(12) { moveBy(Offset(0f, distance / 12)) }
        }
        rule.waitForIdle()
        handleOf("Alpha").performTouchInput { up() }
        rule.waitForIdle()

        assertEquals(listOf("Bravo", "Charlie", "Alpha"), order())
        assertTrue(!handles().fetchSemanticsNodes().any { it.config.getOrNull(ReorderLifted) == true }, "no row stays lifted")
    }

    @Test
    fun theTrailingBlankInputStillHasNoHandleAndMoveActionsStillWork() {
        openWith("Alpha", "Bravo")

        handles().assertCountEquals(2)
        assertEquals(listOf(PlannerText.MOVE_DOWN), actionLabels(handle(0)))
        rule.runOnUiThread {
            handle(0).fetchSemanticsNode("h").config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
                .single { it.label == PlannerText.MOVE_DOWN }.action()
        }
        rule.waitForIdle()
        assertEquals(listOf("Bravo", "Alpha"), order())
    }

    // Repair round 1 (R2 test gaps 2 and 3): AC5.1, AC5.2, AC5.4.

    private fun isTrash() = SemanticsMatcher("a subtask trash button") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("subtaskRemove:") == true
    }

    @Test
    fun aTapThatStopsAFlingOnTheHandleNeitherLiftsNorReorders() {
        scrollFirstOfManyIntoView()
        val before = order()
        rule.mainClock.autoAdvance = false
        try {
            rule.onRoot().performTouchInput {
                swipeUp(startY = height * 0.8f, endY = height * 0.2f, durationMillis = 80)
            }
            rule.mainClock.advanceTimeBy(48)
            // The fling is still running: this down stops it and must not start a hold.
            handle(2).performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(ViewConfigurationDefaults.LONG_PRESS_MS + LIFT_MARGIN_MS)
            handle(2).performTouchInput { moveBy(Offset(0f, 1f)) }
            rule.mainClock.advanceTimeBy(100)
            assertTrue(!isLifted(2), "a fling-stopping tap does not lift the row")
            handle(2).performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForIdle()

        assertEquals(before, order(), "no reorder")
    }

    @Test
    fun aSecondPointerBeforeTheHoldActivatesNeitherLiftsNorCancelsAnything() {
        openWith("Alpha", "Bravo", "Charlie")

        handle(0).performTouchInput {
            down(0, center)
            advanceEventTime(100)
            down(1, center + Offset(0f, 150f))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LIFT_MARGIN_MS)
            moveBy(0, Offset(0f, 1f))
        }
        rule.waitForIdle()
        assertTrue(!isLifted(0), "no lift with a second finger down before the timeout")
        handle(0).performTouchInput {
            up(1)
            up(0)
        }
        rule.waitForIdle()
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), order())

        // Nothing is stuck: a fresh held drag still reorders.
        dragHandle(0, rowHeightPx() * 2.2f)
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), order())
    }

    @Test
    fun theEditorDoesNotScrollWhileARowIsHeldAndDragged() {
        scrollFirstOfManyIntoView()
        val before = order()
        val density = rule.activity.resources.displayMetrics.density
        val rowHeight = rowHeightPx()
        // A row well inside the viewport, away from both 56 dp edge-scroll zones (the first row sits at the top edge).
        val top = 140f * density // status bar and top bar
        val bottom = rule.activity.bottomLimitPx().toFloat() - 80f * density // the pinned Cancel and Save row
        val middle = (top + bottom) / 2f
        val held = handles().fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.ContentDescription].first { it.startsWith("Reorder ") }.removePrefix("Reorder ") to node.boundsInWindow.center.y }
            .filter { (_, y) -> y in top..bottom }
            .minByOrNull { (_, y) -> kotlin.math.abs(y - middle) }
        assertTrue(held != null, "a handle is visible between $top and $bottom")
        val (title, centre) = held!!
        val edge = 56f * density + rowHeight
        assertTrue(
            centre - top > edge && bottom - centre > edge,
            "$title (y $centre) is more than 56 dp plus a row from the viewport edges ($top, $bottom)",
        )
        val neighbour = "Item ${title.removePrefix("Item ").toInt() + 1}"
        val neighbourY = handleOf(neighbour).windowBounds().center.y
        val small = rowHeight * 0.3f

        handleOf(title).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LIFT_MARGIN_MS)
            moveBy(Offset(0f, 1f))
        }
        rule.waitUntil(5_000) { isLiftedRow(title) }
        handleOf(title).performTouchInput { repeat(6) { moveBy(Offset(0f, small / 6)) } }
        rule.waitForIdle()

        assertEquals(neighbourY, handleOf(neighbour).windowBounds().center.y, "the editor did not scroll under the held drag")
        handleOf(title).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(before, order(), "a drag shorter than half a row keeps the order")
    }

    @Test
    fun focusAndUndoStillWorkAfterAHeldDrag() {
        openWith("Alpha", "Bravo", "Charlie")
        val bravo = rule.onNode(SemanticsMatcher("Bravo field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Bravo"
        })
        bravo.performClick()
        rule.waitForIdle()
        bravo.assertIsFocused()

        dragHandle(0, rowHeightPx() * 2.2f)

        assertEquals(listOf("Bravo", "Charlie", "Alpha"), order())
        bravo.assertIsFocused()
        assertEquals("Bravo", bravo.editableText())

        rule.onAllNodes(isTrash())[0].performClick()
        rule.waitForIdle()
        assertEquals(listOf("Charlie", "Alpha"), order())
        rule.onNodeWithText(PlannerText.UNDO).performClick()
        rule.waitForIdle()
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), order(), "Undo puts the removed row back after a held drag")
    }

    // V2.1 subtask reorder (AC5.1 to AC5.3): the preview model, one draft write per changed drop.

    private fun dropSlotShown() =
        rule.onAllNodes(hasTestTag(PlannerTestTags.SUBTASK_DROP_SLOT)).fetchSemanticsNodes().isNotEmpty()

    /** Lifts the row titled [title] and moves it [dyPx] without lifting the finger. */
    private fun holdAndMove(title: String, dyPx: Float) {
        handleOf(title).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LIFT_MARGIN_MS)
            moveBy(Offset(0f, 1f))
        }
        rule.waitUntil(5_000) { isLiftedRow(title) }
        handleOf(title).performTouchInput { repeat(12) { moveBy(Offset(0f, dyPx / 12)) } }
        rule.waitForIdle()
    }

    private fun release(title: String) {
        handleOf(title).performTouchInput { up() }
        rule.waitForIdle()
    }

    /**
     * Records every change of the editor's draft subtask order (the ViewModel's `editor.fields.subtasks`, which
     * `moveSubtask` writes) from now on, by observing each applied global snapshot. [writes] counts the changes it sees:
     * every write still visible when the assertions check (0 mid-drag, 1 after a changed drop, 0 after a cancel or a
     * no-op drop). A write and its revert applied within one frame could count as 0. Close it at the end of the test.
     */
    private inner class DraftOrderWrites : AutoCloseable {
        private val existing = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
                error("the app's ${modelClass.simpleName} exists already")
        }

        /** The planner's ViewModels are in a store of their own, which is in the activity's. */
        private val planner = ViewModelProvider.create(rule.activity, existing)[PlannerStore::class]
        private val viewModel = ViewModelProvider.create(planner, existing)[WeeklyPlannerViewModel::class]

        private fun draftOrder() = viewModel.uiState.editor?.fields?.subtasks?.map { it.title }

        private val seen = mutableListOf<List<String>?>(rule.runOnIdle { draftOrder() })

        private val handle = Snapshot.registerApplyObserver { _, _ ->
            val now = draftOrder()
            if (now != seen.last()) seen += now
        }

        val writes: Int get() = rule.runOnIdle { seen.size - 1 }

        val last: List<String>? get() = rule.runOnIdle { seen.last() }

        override fun close() = handle.dispose()
    }

    @Test
    fun theDraftIsUnchangedDuringTheDragAndChangesOnceOnTheDrop() {
        openWith("Alpha", "Bravo", "Charlie")
        val distance = rowHeightPx() * 2.2f
        val draft = DraftOrderWrites()

        holdAndMove("Alpha", distance)

        assertEquals(0, draft.writes, "no draft write while the row is dragged")
        assertTrue(dropSlotShown(), "the landing slot shows while the row is lifted")
        // Move up and Move down follow the draft order (the ViewModel's): Alpha is still first there.
        assertEquals(listOf(PlannerText.MOVE_DOWN), actionLabels(handleOf("Alpha")), "the draft is unchanged mid-drag")
        assertEquals(listOf(PlannerText.MOVE_UP, PlannerText.MOVE_DOWN), actionLabels(handleOf("Bravo")))
        assertEquals(listOf(PlannerText.MOVE_UP), actionLabels(handleOf("Charlie")), "Charlie is still last in the draft")

        release("Alpha")

        assertEquals(listOf("Bravo", "Charlie", "Alpha"), order())
        assertEquals(listOf(PlannerText.MOVE_UP), actionLabels(handleOf("Alpha")), "the drop wrote the draft")
        assertTrue(!dropSlotShown(), "no landing slot after the drop")
        rule.waitUntil(5_000) { announced(PlannerText.subtaskMoved("Alpha", 3, 3)) }
        assertEquals(1, draft.writes, "exactly one draft write for the changed drop")
        assertEquals(listOf("Bravo", "Charlie", "Alpha"), draft.last)
        draft.close()
    }

    @Test
    fun aDropBackAtTheStartWritesNothing() {
        openWith("Alpha", "Bravo", "Charlie")
        val row = rowHeightPx()
        val draft = DraftOrderWrites()

        // Past Bravo's midpoint and back, away from the edge zones (the keyboard is open, so the bottom edge is near).
        holdAndMove("Alpha", row * 1.2f)
        // A little past the start point: the dragged row's own height is the hysteresis, so exactly back would stay.
        handleOf("Alpha").performTouchInput { repeat(12) { moveBy(Offset(0f, -row * 1.4f / 12)) } }
        rule.waitForIdle()
        release("Alpha")

        assertEquals(listOf("Alpha", "Bravo", "Charlie"), order())
        assertEquals(listOf(PlannerText.MOVE_DOWN), actionLabels(handle(0)))
        assertTrue(!announced(PlannerText.subtaskMoved("Alpha", 1, 3)), "a no-op drop announces no move")
        assertEquals(0, draft.writes, "a no-op drop writes nothing, not even a move and its revert")
        draft.close()
    }

    @Test
    fun aCancelledDragWritesNothingEvenAfterCrossingRows() {
        openWith("Alpha", "Bravo", "Charlie", "Delta")
        val draft = DraftOrderWrites()

        holdAndMove("Alpha", rowHeightPx() * 2.5f)
        assertEquals(0, draft.writes, "no draft write while the row is dragged")
        assertEquals(listOf(PlannerText.MOVE_DOWN), actionLabels(handleOf("Alpha")))
        handleOf("Alpha").performTouchInput {
            down(1, center + Offset(0f, 60f))
            advanceEventTime(100)
            up(1)
            up(0)
        }
        rule.waitForIdle()

        assertEquals(listOf("Alpha", "Bravo", "Charlie", "Delta"), order())
        assertEquals(listOf(PlannerText.MOVE_DOWN), actionLabels(handle(0)))
        assertEquals(0, draft.writes, "a cancelled drag writes nothing, not even a move and its revert")
        draft.close()
    }

    @Test
    fun theLastRowMovesToTheFirstPosition() {
        openWith("Alpha", "Bravo", "Charlie")

        dragHandle(2, -rowHeightPx() * 2.4f)

        assertEquals(listOf("Charlie", "Alpha", "Bravo"), order())
    }

    @Test
    fun oneDragCrossesSeveralNeighboursBothWays() {
        openWith("A1", "B2", "C3", "D4", "E5")
        val row = rowHeightPx()

        dragHandle(1, row * 3.2f)
        assertEquals(listOf("A1", "C3", "D4", "E5", "B2"), order())

        dragHandle(3, -row * 3.2f)
        assertEquals(listOf("E5", "A1", "C3", "D4", "B2"), order())
    }

    @Test
    fun unsavedTextAndFocusSurviveAHeldDragAndTheTrailingRowStaysLast() {
        openWith("Alpha", "Bravo", "Charlie")
        val bravo = rule.onNode(SemanticsMatcher("Bravo field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Bravo"
        })
        bravo.performClick()
        bravo.performTextInput(" and more")
        rule.waitForIdle()

        dragHandle(1, -rowHeightPx() * 1.4f)

        assertEquals(listOf("Bravo and more", "Alpha", "Charlie"), order())
        val fields = rule.onAllNodes(isSubtaskField()).fetchSemanticsNodes()
        assertEquals("", fields.last().config[SemanticsProperties.EditableText].text, "the trailing row is still last")
        assertEquals(PlannerText.subtaskLabel(4), fields.last().config[SemanticsProperties.HintText])
        rule.onNode(SemanticsMatcher("Bravo field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Bravo and more"
        }).assertIsFocused()
    }

    @Test
    fun aTallRowWithAnErrorIsPassedByItsOwnMidpoint() {
        val long = "B".repeat(app.dayflow.task.TASK_TITLE_MAX_CODE_POINTS + 1)
        openWith("Alpha", long, "Charlie")
        val row = rowHeightPx()
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
        // The too-long subtask shows its error under the field, so its row is taller than the others.
        val alphaY = handleOf("Alpha").windowBounds().center.y
        val charlieY = handleOf("Charlie").windowBounds().center.y
        assertTrue(charlieY - alphaY > row * 2.2f, "the middle row is taller ($alphaY, $charlieY, $row)")

        dragHandle(0, charlieY - alphaY + row * 0.2f)

        assertEquals(listOf(long, "Charlie", "Alpha"), order())
    }

    @Test
    fun aCompletedSubtaskMovesWithItsTickAndTheOrderSurvivesSaveAndReopen() {
        fake = FakeTaskOperations().apply {
            seedChecklistTask(
                app.dayflow.testing.testTask("pack", title = "Pack bag", category = TestCategories.WORK_TASKS, weekStart = currentWeek()),
                listOf(
                    app.dayflow.testing.testChecklistItem("x1", "Passport", checkedAt = kotlin.time.Instant.parse("2026-12-08T10:00:00Z")),
                    app.dayflow.testing.testChecklistItem("x2", "Charger", position = 1),
                    app.dayflow.testing.testChecklistItem("x3", "Socks", position = 2),
                ),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()
        rule.openEditorFromRow("Pack bag")
        rule.onNode(SemanticsMatcher("Passport field") {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Passport"
        }).performScrollTo()
        assertEquals(listOf("Passport", "Charger", "Socks"), order())

        dragHandle(0, rowHeightPx() * 2.2f)
        assertEquals(listOf("Charger", "Socks", "Passport"), order())

        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.waitForIdle()
        rule.awaitNoText(PlannerText.SAVE)
        val items = rule.onFake(fake) { checklistOf(app.dayflow.task.TaskId("pack")) }
        assertEquals(listOf("x2", "x3", "x1"), items.map { it.id.value }, "ids kept, one move")
        assertTrue(items.single { it.id.value == "x1" }.checkedAt != null, "the tick moved with the subtask")
        assertTrue(items.filter { it.id.value != "x1" }.all { it.checkedAt == null })

        rule.openEditorFromRow("Pack bag")
        assertEquals(listOf("Charger", "Socks", "Passport"), order(), "the reopened editor shows the saved order")
    }
}

private const val LIFT_MARGIN_MS = 200L

private object ViewConfigurationDefaults {
    /** Longer than the platform long-press timeout (400 ms), so the clock passes it. */
    const val LONG_PRESS_MS = 500L
}
