package app.dayflow.planner

import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone

/**
 * The planner's backup hooks (v2 section 5, decision 002 M4 and minor 3): the Profile entry and Back (AC-BR1), the
 * navigation and reminder hold during a restore, the reset at commit, and Done reopening the restored draft (owner Q4).
 */
class WeeklyPlannerBackupTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val goals = FakeGoalOperations(clock, tasks)
    private val weekTask = testTask("w", title = "Plan the review", weekStart = thisWeek)

    private fun TestScope.vm(): WeeklyPlannerViewModel {
        tasks.seed(weekTask)
        return WeeklyPlannerViewModel(
            tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope,
            goals = goals,
        ).also { runCurrent() }
    }

    private fun restoredDraft() = EditorDraft(
        targetTaskId = null,
        newTaskId = TaskId("restored-new"),
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = thisWeek,
        title = "Call the plumber",
        category = TestCategories.RANDOM.id,
        notes = "Ask about Saturday",
        contentMode = TaskContentMode.NOTES,
        weekStart = thisWeek,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = TestCategories.RANDOM.id,
        initialWeekStart = thisWeek,
        updatedAt = Instant.parse("2026-12-06T17:00:00Z"),
        items = emptyList(),
    )

    @Test
    fun profileOpensBackupAndBackReturnsToProfile() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        assertEquals(PlannerDestination.Backup, vm.uiState.destination)
        assertEquals(PlannerTab.Profile, vm.uiState.tab, "Backup belongs to the Profile tab")

        vm.navigateBack()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
    }

    @Test
    fun aRestoreHoldsNavigationAndReminderTapsUntilDone() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        backgroundScope.launch { withTimeout(5.seconds) { vm.quiesceDraftWrites() } }
        runCurrent()

        vm.selectTab(PlannerTab.Week)
        vm.navigateBack()
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "navigation is held while restoring")
        vm.openTaskFromReminder(weekTask.id)
        runCurrent()
        assertNull(vm.uiState.detail, "a reminder tap waits")
        assertEquals(PlannerDestination.Backup, vm.uiState.destination)

        vm.onDataReplaced()
        runCurrent()
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "the Restored screen stays until Done")
        assertNull(vm.uiState.detail)

        vm.onRestoreFinished()
        runCurrent()
        assertNotNull(vm.uiState.detail, "the held reminder tap runs after Done")
        assertEquals(weekTask.id, vm.uiState.detail?.task?.id)
    }

    @Test
    fun aFailedRestoreReleasesTheHold() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        backgroundScope.launch { withTimeout(5.seconds) { vm.quiesceDraftWrites() } }
        runCurrent()
        vm.onRestoreFailed()

        vm.navigateBack()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
    }

    @Test
    fun theCommitResetsTransientStateAndPreparesOccurrencesAgain() = runTest {
        val vm = vm()
        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen)
        val prepared = tasks.preparedRequests.size

        vm.onDataReplaced()
        runCurrent()

        assertFalse(vm.uiState.isCategoryChooserOpen, "the category chooser (V2 section 3) closes")
        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.detail)
        assertEquals(prepared + 1, tasks.preparedRequests.size, "occurrences are generated for the restored series")
    }

    @Test
    fun theCommitObservesTheGoalChoicesAgain() = runTest {
        // The first observation failed, so the editor offers no goals; the restored data has one (V2 section 4).
        goals.failObserve = IllegalStateException("unreadable")
        val vm = vm()
        assertTrue(vm.uiState.goalChoices.isEmpty())
        goals.failObserve = null
        goals.seed(testGoal("restored", name = "Read 12 books"))

        vm.onDataReplaced()
        runCurrent()

        assertEquals(listOf(GoalChoice(GoalId("restored"), "Read 12 books")), vm.uiState.goalChoices)
    }

    @Test
    fun doneShowsWeeklyOnTheCurrentWeekAndReopensTheRestoredDraft() = runTest {
        val vm = vm()
        vm.showNextWeek()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        runCurrent()
        backgroundScope.launch { withTimeout(5.seconds) { vm.quiesceDraftWrites() } }
        runCurrent()
        // The restore wrote the backup's draft into the store at commit.
        drafts.save(restoredDraft())
        vm.onDataReplaced()
        runCurrent()
        assertNull(vm.uiState.editor, "nothing reopens before Done")

        vm.onRestoreFinished()
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        val editor = assertNotNull(vm.uiState.editor, "the restored draft reopens")
        assertEquals("Call the plumber", editor.fields.title)
        assertTrue(editor.isRestored)
    }

    @Test
    fun doneWithoutADraftJustShowsWeekly() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        backgroundScope.launch { withTimeout(5.seconds) { vm.quiesceDraftWrites() } }
        runCurrent()
        vm.onDataReplaced()
        vm.onRestoreFinished()
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNull(vm.uiState.editor)
        vm.selectTab(PlannerTab.Profile)
        assertEquals(PlannerDestination.Profile, vm.uiState.destination, "navigation works again")
    }
}
