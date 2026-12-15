package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Retry acceptance on a device (AC-01, AC-04, AC-06, AC-07, AC-09, AC-11): each failure is injected once through
 * [FakeTaskOperations]; the test taps the one visible Retry exactly once and asserts one further call, a success, and
 * that the stored data is exactly what the failed attempt left, whole [Task] values compared.
 */
@RunWith(AndroidJUnit4::class)
class RetryAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()

    private fun start(fake: FakeTaskOperations) {
        rule.startApp(fake)
        rule.waitForIdle()
    }

    /** Lets any unintended further call happen, so the counters asserted afterwards are final. */
    private fun settle() {
        rule.waitForIdle()
        SystemClock.sleep(700)
        rule.waitForIdle()
    }

    private fun alpha(): Task =
        testTask("alpha", title = "Alpha task", category = TestCategories.PERSONAL_DEVELOPMENT, weekStart = week, notes = "Alpha notes")

    private fun bravo(): Task =
        testTask("bravo", title = "Bravo task", category = TestCategories.EVENTS, weekStart = week, notes = null)

    private fun log(message: String) = Log.i(ACCEPTANCE_TAG, message)

    @Test
    fun r1_loadFailureRetriedOnce() {
        val a = alpha()
        val fake = FakeTaskOperations().apply {
            seed(a)
            failObserve = IOException("injected load failure")
        }

        start(fake)
        rule.awaitText(PlannerText.LOAD_FAILED)
        rule.onNodeWithText(PlannerText.TRY_AGAIN).assertIsDisplayed()
        settle()
        assertEquals(1, rule.onFake(fake) { observedWeeks.size }, "observeWeek calls before Retry")
        assertEquals(0, rule.onFake(fake) { activeObservers }, "active observers after the failure")
        rule.onNodeWithText("Alpha task").assertDoesNotExist()
        captureScreen("r1-before-retry")

        rule.onFake(fake) { failObserve = null }
        rule.onNodeWithText(PlannerText.TRY_AGAIN).performClick()
        rule.awaitText("Alpha task")
        settle()

        assertEquals(listOf(week, week), rule.onFake(fake) { observedWeeks.toList() }, "observeWeek calls after one Retry")
        assertEquals(1, rule.onFake(fake) { activeObservers }, "active observers after Retry")
        assertEquals(listOf(a), rule.onFake(fake) { tasks.toList() }, "stored tasks")
        rule.onNodeWithText("Alpha task").assertIsDisplayed()
        rule.awaitNoText(PlannerText.LOAD_FAILED)
        captureScreen("r1-after-retry")
    }

    @Test
    fun r2_saveOnCreateRetriedOnce() {
        val fake = FakeTaskOperations().apply { saveFailures += IOException("injected save failure") }
        start(fake)

        rule.openNewTaskEditor(TestCategories.FITNESS)
        rule.editorField("Title").performTextInput("Plan the week")
        rule.editorField("Notes (optional)").performScrollTo().performTextInput("Three runs")
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.awaitText(PlannerText.SAVE_FAILED)
        settle()

        assertEquals(1, rule.onFake(fake) { createCalls }, "createTask calls before Retry")
        assertEquals(emptyList(), rule.onFake(fake) { tasks.toList() }, "stored tasks before Retry")
        assertEquals("Plan the week", rule.editorField("Title").editableText())
        assertEquals("Fitness", rule.editorField("Category").editableText())
        assertEquals("Three runs", rule.editorField("Notes (optional)").editableText())
        // Documents where the banner and Retry are right after the failure (no assertion about their visibility).
        rule.logBannerBeforeScroll("r2", PlannerText.SAVE_FAILED, PlannerText.NEW_TASK, rule.activity)
        captureScreen("r2-banner-before-scroll")
        // The banner heads the scrolling form; scroll it into view as the user would before tapping Retry.
        rule.onNodeWithText(PlannerText.RETRY).performScrollTo().assertIsDisplayed()
        captureScreen("r2-before-retry")

        rule.onNodeWithText(PlannerText.RETRY).performClick()
        rule.awaitText("Plan the week")
        rule.awaitNoText(PlannerText.SAVE)
        settle()

        val expectedDraft = TaskDraft("Plan the week", TestCategories.FITNESS.id, "Three runs", week)
        assertEquals(2, rule.onFake(fake) { createCalls }, "createTask calls after one Retry")
        assertEquals(0, rule.onFake(fake) { editCalls }, "editTask calls")
        assertEquals(listOf(expectedDraft, expectedDraft), rule.onFake(fake) { savedDrafts.toList() }, "drafts sent")
        // The editor generates the new task's id once when it opens; the retry sends the same id.
        val createIds = rule.onFake(fake) { createIds.toList() }
        assertEquals(2, createIds.size, "ids sent")
        assertEquals(createIds[0], createIds[1], "the retry reuses the editor's id")
        val created = Task(
            id = createIds[0],
            title = "Plan the week",
            categoryId = TestCategories.FITNESS.id,
            notes = "Three runs",
            weekStart = week,
            createdAt = FAKE_NOW,
            updatedAt = FAKE_NOW,
            completedAt = null,
        )
        assertEquals(listOf(created), rule.onFake(fake) { tasks.toList() }, "stored tasks after Retry")
        rule.onNodeWithText("Plan the week").assertIsDisplayed()
        captureScreen("r2-after-retry")
    }

    @Test
    fun r3_saveOnEditRetriedOnce() {
        val a = alpha()
        val fake = FakeTaskOperations().apply {
            seed(a)
            saveFailures += IOException("injected save failure")
        }
        start(fake)

        rule.openEditorFromRow("Alpha task")
        rule.editorField("Title").performTextReplacement("Alpha renamed")
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.awaitText(PlannerText.SAVE_FAILED)
        settle()

        assertEquals(1, rule.onFake(fake) { editCalls }, "editTask calls before Retry")
        assertEquals(0, rule.onFake(fake) { createCalls }, "createTask calls")
        assertEquals(listOf(a), rule.onFake(fake) { tasks.toList() }, "stored task before Retry")
        assertEquals("Alpha renamed", rule.editorField("Title").editableText())
        // Documents where the banner and Retry are right after the failure (no assertion about their visibility).
        rule.logBannerBeforeScroll("r3", PlannerText.SAVE_FAILED, PlannerText.EDIT_TASK, rule.activity)
        captureScreen("r3-banner-before-scroll")
        // The banner heads the scrolling form; scroll it into view as the user would before tapping Retry.
        rule.onNodeWithText(PlannerText.RETRY).performScrollTo().assertIsDisplayed()
        captureScreen("r3-before-retry")

        rule.onNodeWithText(PlannerText.RETRY).performClick()
        rule.awaitText("Alpha renamed")
        rule.awaitNoText(PlannerText.SAVE)
        settle()

        assertEquals(2, rule.onFake(fake) { editCalls }, "editTask calls after one Retry")
        assertEquals(0, rule.onFake(fake) { createCalls }, "createTask calls after Retry")
        assertEquals(
            listOf(a.copy(title = "Alpha renamed", updatedAt = FAKE_NOW)),
            rule.onFake(fake) { tasks.toList() },
            "stored task after Retry",
        )
        // Save returns to the updated details page; Back returns to the week.
        rule.awaitText(PlannerText.TASK_DETAILS)
        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.awaitNoText(PlannerText.TASK_DETAILS)
        rule.onNodeWithText("Alpha renamed").assertIsDisplayed()
        rule.onNodeWithText("Alpha task").assertDoesNotExist()
        captureScreen("r3-after-retry")
    }

    @Test
    fun r4a_deleteFromEditorRetriedOnce() {
        val a = alpha()
        val b = bravo()
        val fake = FakeTaskOperations().apply {
            seed(a, b)
            deleteFailures += IOException("injected delete failure")
        }
        start(fake)

        rule.openEditorFromRow("Alpha task")
        // Post-v2 smoke fixes (AC6.2): Delete is the editor's top-bar trash, not an item inside More.
        rule.onNodeWithTag(PlannerTestTags.EDITOR_DELETE).assertContentDescriptionEquals(PlannerText.DELETE_TASK).performClick()
        rule.awaitText(PlannerText.DELETE_CONFIRM_MESSAGE)
        rule.onNodeWithText(PlannerText.DELETE).performClick()
        rule.awaitText(PlannerText.DELETE_FAILED)
        settle()

        assertEquals(1, rule.onFake(fake) { deleteCalls }, "deleteTask calls before Retry")
        assertEquals(listOf(a, b), rule.onFake(fake) { tasks.toList() }, "stored tasks before Retry")
        assertEquals("Alpha task", rule.editorField("Title").editableText())
        assertEquals("Alpha notes", rule.editorField("Notes (optional)").editableText())
        // Documents where the banner and Retry are right after the failure (no assertion about their visibility).
        rule.logBannerBeforeScroll("r4a", PlannerText.DELETE_FAILED, PlannerText.EDIT_TASK, rule.activity)
        captureScreen("r4a-banner-before-scroll")
        // The banner heads the scrolling form; scroll it into view as the user would before tapping Retry.
        rule.onNodeWithText(PlannerText.RETRY).performScrollTo().assertIsDisplayed()
        captureScreen("r4a-before-retry")

        rule.onNodeWithText(PlannerText.RETRY).performClick()
        rule.awaitText("Bravo task")
        rule.awaitNoText(PlannerText.EDIT_TASK)
        settle()

        assertEquals(2, rule.onFake(fake) { deleteCalls }, "deleteTask calls after one Retry")
        assertEquals(listOf(a.id, a.id), rule.onFake(fake) { deletedIds.toList() }, "deleted ids")
        assertEquals(listOf(b), rule.onFake(fake) { tasks.toList() }, "stored tasks after Retry")
        rule.onNodeWithText("Alpha task").assertDoesNotExist()
        rule.onNodeWithText("Bravo task").assertIsDisplayed()
        captureScreen("r4a-after-retry")
    }

    @Test
    fun r4b_deleteFromListRetriedOnce() {
        val a = alpha()
        val b = bravo()
        val fake = FakeTaskOperations().apply {
            seed(a, b)
            deleteFailures += IOException("injected delete failure")
        }
        start(fake)

        rule.onNodeWithText("Alpha task").performTouchInput { swipeLeft() }
        rule.awaitText(PlannerText.DELETE_CONFIRM_MESSAGE)
        rule.onNodeWithText(PlannerText.DELETE).performClick()
        val failure = "Couldn't delete “Alpha task”."
        rule.awaitText(failure)
        settle()

        assertEquals(1, rule.onFake(fake) { deleteCalls }, "deleteTask calls before Retry")
        assertEquals(listOf(a, b), rule.onFake(fake) { tasks.toList() }, "stored tasks before Retry")
        rule.onNodeWithText(PlannerText.RETRY).assertIsDisplayed()
        captureScreen("r4b-before-retry")

        rule.onNodeWithText(PlannerText.RETRY).performClick()
        rule.awaitNoText("Alpha task")
        settle()

        assertEquals(2, rule.onFake(fake) { deleteCalls }, "deleteTask calls after one Retry")
        assertEquals(listOf(a.id, a.id), rule.onFake(fake) { deletedIds.toList() }, "deleted ids")
        assertEquals(listOf(b), rule.onFake(fake) { tasks.toList() }, "stored tasks after Retry")
        rule.onNodeWithText("Bravo task").assertIsDisplayed()
        captureScreen("r4b-after-retry")
    }

    @Test
    fun r5_completionRetriedOnce() {
        val a = alpha()
        val fake = FakeTaskOperations().apply {
            seed(a)
            changeFailures += IOException("injected change failure")
        }
        start(fake)

        rule.onNodeWithContentDescription(PlannerText.completionLabel("Alpha task", isCompleted = false)).performClick()
        val failure = "Couldn't mark “Alpha task” complete."
        rule.awaitText(failure)
        settle()

        assertEquals(1, rule.onFake(fake) { completeCalls }, "completeTask calls before Retry")
        assertEquals(listOf(a), rule.onFake(fake) { tasks.toList() }, "stored task before Retry (incomplete)")
        rule.onNodeWithText(PlannerText.RETRY).assertIsDisplayed()
        captureScreen("r5-before-retry")

        rule.onNodeWithText(PlannerText.RETRY).performClick()
        rule.awaitText(PlannerText.countText(1, 1), unmerged = true)
        settle()

        assertEquals(2, rule.onFake(fake) { completeCalls }, "completeTask calls after one Retry")
        assertEquals(0, rule.onFake(fake) { reopenCalls }, "reopenTask calls")
        val stored = rule.onFake(fake) { tasks.toList() }.single()
        assertNotNull(stored.completedAt, "completedAt after Retry")
        assertTrue(stored.isCompleted, "stored task is completed")
        // Everything except the two timestamps the completion sets is what was seeded.
        assertEquals(a, stored.copy(completedAt = null, updatedAt = a.updatedAt), "stored task apart from timestamps")
        rule.onNodeWithContentDescription(PlannerText.completionLabel("Alpha task", isCompleted = true)).assertIsDisplayed()
        rule.onNodeWithText(PlannerText.countText(1, 1), useUnmergedTree = true).assertIsDisplayed()
        log("r5 stored after Retry: $stored")
        captureScreen("r5-after-retry")
    }

    private companion object {
        /** The fake's default clock. */
        val FAKE_NOW: Instant = Instant.parse("2026-12-07T09:00:00Z")
    }
}
