package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Complete open subtasks too?" on a device (AC-TA37 to AC-TA41) and the details subtask row's menu and Undo bar
 * (AC-TA14, AC-TA16, AC-TA21, AC-TA62): the three outcomes, Cancel and Back leaving the row at rest, no dialog without
 * open items, the Backlog drawing it, and the subtask row keeping its checkbox semantics while gaining a menu.
 */
@RunWith(AndroidJUnit4::class)
class CompletionDialogAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")
    private val packId = TaskId("pack")
    private lateinit var fake: FakeTaskOperations

    private fun start(extra: FakeTaskOperations.() -> Unit = {}) {
        fake = FakeTaskOperations().apply {
            seedChecklistTask(
                testTask("pack", title = "Pack bag", category = TestCategories.WORK_TASKS, weekStart = week),
                listOf(testChecklistItem("x1", "Passport", checkedAt = ticked), testChecklistItem("x2", "Charger", position = 1)),
            )
            extra()
        }
        rule.startApp(fake)
        rule.waitForIdle()
    }

    private fun checkbox(title: String = "Pack bag", completed: Boolean = false) =
        rule.onNodeWithContentDescription(PlannerText.completionLabel(title, completed))

    private fun dialogShown() = rule.onAllNodesWithText(PlannerText.COMPLETE_OPEN_SUBTASKS_TITLE).fetchSemanticsNodes().isNotEmpty()

    private fun completedAt() = rule.onFake(fake) { tasks.single { it.id == packId }.completedAt }

    private fun ticks() = rule.onFake(fake) { checklistOf(packId).map { it.isChecked } }

    private fun flags() = rule.onFake(fake) { checklistOf(packId).map { it.checkedByCompletion } }

    @Test
    fun theCheckboxAsksWithTheCountAndThreeButtonsAndWritesNothing() {
        start()

        checkbox().performClick()
        rule.waitForIdle()

        assertTrue(dialogShown())
        rule.onNodeWithText("1 of 2 subtasks are still open.").assertExists()
        rule.onNodeWithText(PlannerText.COMPLETE_ALL).assertExists()
        rule.onNodeWithText(PlannerText.KEEP_SUBTASKS_OPEN).assertExists()
        rule.onNodeWithText(PlannerText.CANCEL).assertExists()
        assertNull(completedAt())
        captureScreen("completion-dialog")
    }

    @Test
    fun completeAllCompletesAndChecksEveryOpenItem() {
        start()
        checkbox().performClick()

        rule.onNodeWithText(PlannerText.COMPLETE_ALL).performClick()
        rule.waitForIdle()

        assertNotNull(completedAt())
        assertEquals(listOf(true, true), ticks())
        assertEquals(listOf(false, true), flags())
        assertTrue(!dialogShown())
    }

    @Test
    fun keepSubtasksOpenCompletesAndChangesNoItem() {
        start()
        checkbox().performClick()

        rule.onNodeWithText(PlannerText.KEEP_SUBTASKS_OPEN).performClick()
        rule.waitForIdle()

        assertNotNull(completedAt())
        assertEquals(listOf(true, false), ticks())
    }

    @Test
    fun cancelAndBackChangeNothingAndTheCheckboxShowsTheStoredState() {
        start()
        checkbox().performClick()

        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()
        assertTrue(!dialogShown())
        assertNull(completedAt())
        checkbox().assertIsOff()

        checkbox().performClick()
        rule.waitForIdle()
        assertTrue(dialogShown())
        rule.pressSystemBack()
        assertTrue(!dialogShown(), "Back dismisses like Cancel")
        assertNull(completedAt())
        assertEquals(listOf(true, false), ticks())
        checkbox().assertIsOff()
    }

    @Test
    fun aSwipeAsksAndCancelLeavesTheRowAtRest() {
        start()
        val body = rule.onNodeWithTag(PlannerTestTags.taskRowBody(packId))
        val before = body.windowBounds()

        body.performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertTrue(dialogShown(), "left to right completes, which asks")
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.waitForIdle()

        assertNull(completedAt())
        checkbox().assertIsOff()
        assertEquals(before, rule.onNodeWithTag(PlannerTestTags.taskRowBody(packId)).windowBounds(), "the swiped row is back at rest")
    }

    @Test
    fun aSwipeThenCompleteAllCompletes() {
        start()

        rule.onNodeWithTag(PlannerTestTags.taskRowBody(packId)).performTouchInput { swipeRight() }
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.COMPLETE_ALL).performClick()
        rule.waitForIdle()

        assertNotNull(completedAt())
        assertEquals(listOf(true, true), ticks())
    }

    @Test
    fun noDialogForANotesTaskOrWhenEveryItemIsChecked() {
        start {
            seed(testTask("notes", title = "Water plants", weekStart = week, notes = "Back garden"))
            seedChecklistTask(
                testTask("full", title = "Done list", weekStart = week),
                listOf(testChecklistItem("f1", "One", checkedAt = ticked)),
            )
        }

        checkbox("Water plants").performClick()
        rule.waitForIdle()
        assertTrue(!dialogShown())
        assertNotNull(rule.onFake(fake) { tasks.single { it.id == TaskId("notes") }.completedAt })
        checkbox("Done list").performClick()
        rule.waitForIdle()
        assertTrue(!dialogShown())
        assertNotNull(rule.onFake(fake) { tasks.single { it.id == TaskId("full") }.completedAt })
    }

    @Test
    fun theBacklogDrawsTheDialogToo() {
        start {
            seedChecklistTask(
                testTask("inboxpack", title = "Backlog pack", weekStart = null),
                listOf(testChecklistItem("b1", "Tent"), testChecklistItem("b2", "Stove", position = 1)),
            )
        }
        rule.onNode(isSelectable() and hasText(PlannerText.INBOX)).performClick()
        rule.awaitText("Backlog pack")

        checkbox("Backlog pack").performClick()
        rule.waitForIdle()

        assertTrue(dialogShown())
        rule.onNodeWithText("2 of 2 subtasks are still open.").assertExists()
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
    }

    // The details subtask row (AC-TA14, AC-TA16, AC-TA21, AC-TA62)

    private fun openDetails() {
        rule.onAllNodesWithText("Pack bag")[0].performClick()
        rule.awaitText(PlannerText.TASK_DETAILS)
        rule.waitForIdle()
    }

    private fun subtaskRow(title: String) = rule.onNode(isToggleable() and hasText(title))

    private fun subtaskMenuItem(text: String) =
        rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(PlannerTestTags.SUBTASK_MENU)))

    @Test
    fun theSubtaskRowKeepsItsCheckboxSemanticsAndGainsActions() {
        start()
        openDetails()

        val node = subtaskRow("Charger").fetchSemanticsNode("row")
        assertEquals(Role.Checkbox, node.config.getOrNull(SemanticsProperties.Role))
        assertNotNull(node.config.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(
            listOf(PlannerText.CLONE_SUBTASK, PlannerText.CONVERT_TO_TASK, PlannerText.DELETE_SUBTASK),
            subtaskRow("Charger").customActionLabels(),
        )
        assertEquals(PlannerText.SHOW_SUBTASK_ACTIONS, node.config.getOrNull(SemanticsActions.OnLongClick)?.label)
    }

    @Test
    fun aTapStillTogglesAndALongPressOpensTheSubtaskMenu() {
        start()
        openDetails()

        subtaskRow("Charger").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true, true), ticks())

        subtaskRow("Charger").performTouchInput { longClick() }
        rule.waitForIdle()

        subtaskMenuItem(PlannerText.CLONE).assertExists()
        subtaskMenuItem(PlannerText.CONVERT_TO_TASK).assertExists()
        subtaskMenuItem(PlannerText.DELETE).assertExists()
        assertEquals(listOf(true, true), ticks(), "the long press toggled nothing")
    }

    @Test
    fun deleteShowsTheUndoBarAndUndoRestoresTheRow() {
        start()
        openDetails()
        subtaskRow("Charger").performTouchInput { longClick() }
        rule.waitForIdle()

        subtaskMenuItem(PlannerText.DELETE).performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.SUBTASK_DELETED).assertExists()
        assertEquals(listOf("Passport"), rule.onFake(fake) { checklistOf(packId).map { it.title } })
        assertNull(completedAt(), "deleting never completes the parent")
        captureScreen("subtask-deleted-bar")
        rule.onNode(hasText(PlannerText.UNDO) and androidx.compose.ui.test.hasClickAction()).performClick()
        rule.waitForIdle()
        rule.waitUntil(5_000) { rule.onFake(fake) { checklistOf(packId).size } == 2 }

        assertEquals(listOf("Passport", "Charger"), rule.onFake(fake) { checklistOf(packId).map { it.title } })
        assertEquals(ChecklistItemId("x2"), rule.onFake(fake) { checklistOf(packId)[1].id })
    }

    @Test
    fun cloneAddsAnOpenCopyAfterTheRow() {
        start()
        openDetails()
        subtaskRow("Passport").performTouchInput { longClick() }
        rule.waitForIdle()

        subtaskMenuItem(PlannerText.CLONE).performClick()
        rule.waitForIdle()

        assertEquals(listOf("Passport", "Passport", "Charger"), rule.onFake(fake) { checklistOf(packId).map { it.title } })
        assertEquals(listOf(true, false, false), ticks())
    }

    @Test
    fun convertOpensANewTaskEditorWithTheSubtaskTitle() {
        start()
        openDetails()
        subtaskRow("Charger").performTouchInput { longClick() }
        rule.waitForIdle()

        subtaskMenuItem(PlannerText.CONVERT_TO_TASK).performClick()
        rule.awaitText(PlannerText.NEW_TASK)

        assertEquals("Charger", rule.editorField("Title").editableText())
    }
}
