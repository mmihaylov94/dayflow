package app.dayflow.planner

import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupMetadata
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.InMemoryPostRestoreNotice
import app.dayflow.backup.PostRestoreNotice
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.counts
import app.dayflow.backup.populatedSnapshot
import app.dayflow.data.DataEpoch
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftStore
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.testing.EnglishWeekRangeFormat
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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/** Records the [DataEpoch] each draft write was launched with (null: untagged). */
private class EpochRecordingDrafts(val inner: FakeEditorDraftStore) : EditorDraftStore by inner {
    val saveEpochs = mutableListOf<Long?>()

    override suspend fun save(draft: EditorDraft) {
        saveEpochs += currentCoroutineContext()[DataEpoch]?.value
        inner.save(draft)
    }
}

/**
 * The planner's side of backup and restore (v2 section 5, D-147, plan revision 002 sections 6.5 and 6.6): the Profile
 * entry and Back (AC-BR1); navigation ignored and reminder taps queued while the coordinator is not Idle; the epoch
 * adoption order at commit (pending draft write cancelled, transient state reset, new epoch, occurrences prepared);
 * writes tagged with the epoch captured at launch; a planner created during a restore waiting before its draft load;
 * Done showing Weekly on the current week, then the restored draft once, then a queued tap; the one-time
 * "Backup restored" notice after a relaunch.
 */
class WeeklyPlannerBackupTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val goals = FakeGoalOperations(clock, tasks)
    private val weekTask = testTask("w", title = "Plan the review", weekStart = thisWeek)
    private val epoch = MutableStateFlow(0L)
    private val coordinator = RestoreCoordinator(epoch, clock)
    private val summary = BackupSummary(
        BackupMetadata(2, false, Instant.parse("2026-12-06T17:42:00Z"), BackupAppVersion("0.1.0", 1), 13),
        populatedSnapshot().counts(),
    )

    private fun TestScope.vm(
        draftStore: EditorDraftStore = drafts,
        restore: RestoreCoordinator? = coordinator,
        notice: PostRestoreNotice? = null,
    ): WeeklyPlannerViewModel {
        tasks.seed(weekTask)
        return WeeklyPlannerViewModel(
            tasks, clock, { TimeZone.UTC }, draftStore, FakeCategoryOperations(), FakePlannerPreferences(),
            backgroundScope, goals = goals, restore = restore, postRestoreNotice = notice,
        ).also { runCurrent() }
    }

    /** What the backup controller does: begins, commits (the epoch advances), finishes. Returns the restore id. */
    private fun TestScope.restoreCommitted(outcome: RestoreOutcome = RestoreOutcome.Restored(summary, false)): Long {
        val id = assertNotNull(coordinator.begin())
        if (outcome is RestoreOutcome.Restored) epoch.value += 1
        coordinator.finish(id, outcome)
        runCurrent()
        return id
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
        val id = assertNotNull(coordinator.begin())
        runCurrent()

        vm.selectTab(PlannerTab.Week)
        vm.navigateBack()
        vm.openLists()
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "navigation is ignored while restoring")
        vm.openTaskFromReminder(weekTask.id)
        runCurrent()
        assertNull(vm.uiState.detail, "a reminder tap waits")
        assertEquals(PlannerDestination.Backup, vm.uiState.destination)

        epoch.value = 1
        coordinator.finish(id, RestoreOutcome.Restored(summary, false))
        runCurrent()
        vm.selectTab(PlannerTab.Week)
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "the Restored screen stays until Done")
        assertNull(vm.uiState.detail)

        vm.onRestoreFinished(id)
        runCurrent()
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertNotNull(vm.uiState.detail, "the queued reminder tap runs after Done")
        assertEquals(weekTask.id, vm.uiState.detail?.task?.id)
    }

    @Test
    fun showRestoreInProgressForcesTheBackupScreenOnlyWithACoordinator() = runTest {
        val vm = vm()
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        coordinator.begin()
        vm.showRestoreInProgress()
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "a recreated root shows the running restore")

        val without = vm(restore = null)
        without.showRestoreInProgress()
        assertEquals(PlannerDestination.Week, without.uiState.destination)
    }

    @Test
    fun cancelOnAFailedRestoreReleasesTheHoldAndStaysOnBackup() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        val id = restoreCommitted(RestoreOutcome.Failed)
        vm.navigateBack()
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "the failure shows until Cancel")

        vm.onRestoreFinished(id)
        runCurrent()
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertEquals(PlannerDestination.Backup, vm.uiState.destination, "a failure returns to the Backup page")
        vm.navigateBack()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
    }

    @Test
    fun theCommitResetsTransientStateAndPreparesOccurrencesAgain() = runTest {
        val vm = vm()
        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen)
        val prepared = tasks.preparedRequests.size

        epoch.value = 1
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

        epoch.value = 1
        runCurrent()

        assertEquals(listOf(GoalChoice(GoalId("restored"), "Read 12 books")), vm.uiState.goalChoices)
    }

    @Test
    fun theCommitCancelsThePendingDraftWriteAndClosesTheEditor() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds / 2)
        runCurrent()

        epoch.value = 1
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds * 2)
        runCurrent()

        assertNull(vm.uiState.editor, "the editor on the old data closes")
        assertEquals(0, drafts.saveCalls, "the debounced draft write was cancelled, never written over the restore")
        assertNull(drafts.stored)
    }

    @Test
    fun writesCarryTheEpochCapturedAtLaunch() = runTest {
        val recording = EpochRecordingDrafts(drafts)
        val vm = vm(draftStore = recording)
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(listOf<Long?>(0L), recording.saveEpochs)

        val id = restoreCommitted()
        vm.onRestoreFinished(id)
        runCurrent()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Swim")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(listOf<Long?>(0L, 1L), recording.saveEpochs, "after the restore writes carry the new epoch")
    }

    @Test
    fun withoutACoordinatorWritesAreUntagged() = runTest {
        val recording = EpochRecordingDrafts(drafts)
        val vm = vm(draftStore = recording, restore = null)
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(listOf<Long?>(null), recording.saveEpochs)
    }

    @Test
    fun doneShowsWeeklyOnTheCurrentWeekAndReopensTheRestoredDraft() = runTest {
        val vm = vm()
        vm.showNextWeek()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        runCurrent()
        val id = assertNotNull(coordinator.begin())
        // The restore wrote the backup's draft into the store at commit.
        drafts.save(restoredDraft())
        epoch.value = 1
        coordinator.finish(id, RestoreOutcome.Restored(summary, false))
        runCurrent()
        assertNull(vm.uiState.editor, "nothing reopens before Done")

        vm.onRestoreFinished(id)
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        val editor = assertNotNull(vm.uiState.editor, "the restored draft reopens")
        assertEquals("Call the plumber", editor.fields.title)
        assertTrue(editor.isRestored)

        vm.onRestoreFinished(id)
        runCurrent()
        assertEquals(2, drafts.loadCalls, "start-up and Done only: a second Done reloads nothing, the draft reopens once")
    }

    @Test
    fun doneWithoutADraftJustShowsWeekly() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        val id = restoreCommitted()
        vm.onRestoreFinished(id)
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNull(vm.uiState.editor)
        vm.selectTab(PlannerTab.Profile)
        assertEquals(PlannerDestination.Profile, vm.uiState.destination, "navigation works again")
    }

    @Test
    fun aQueuedTapOpensAfterTheRestoredDraftWhichAsksFirst() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        val id = assertNotNull(coordinator.begin())
        vm.openTaskFromReminder(weekTask.id)
        drafts.save(restoredDraft())
        epoch.value = 1
        coordinator.finish(id, RestoreOutcome.Restored(summary, false))
        runCurrent()

        vm.onRestoreFinished(id)
        runCurrent()

        val editor = assertNotNull(vm.uiState.editor, "the restored draft opened first")
        assertEquals("Call the plumber", editor.fields.title)
        assertTrue(editor.isConfirmingDiscard, "the queued tap then asks before replacing the restored draft")
        assertNull(vm.uiState.detail)
    }

    @Test
    fun aQueuedTapForATaskTheRestoreRemovedOpensNothing() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.openBackup()
        val id = assertNotNull(coordinator.begin())
        vm.openTaskFromReminder(TaskId("gone"))
        epoch.value = 1
        coordinator.finish(id, RestoreOutcome.Restored(summary, false))
        runCurrent()
        vm.onRestoreFinished(id)
        runCurrent()

        assertNull(vm.uiState.detail)
        assertNull(vm.uiState.editor)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message, "the existing missing-task message")
    }

    @Test
    fun aPlannerCreatedDuringARestoreLoadsTheDraftOnlyAfterDone() = runTest {
        val id = assertNotNull(coordinator.begin())
        val vm = vm()
        assertEquals(0, drafts.loadCalls, "the start-up draft load waits while restoring")

        drafts.save(restoredDraft())
        epoch.value = 1
        coordinator.finish(id, RestoreOutcome.Restored(summary, false))
        runCurrent()
        assertEquals(0, drafts.loadCalls, "with the result showing, Done owns the draft reopen")
        assertNull(vm.uiState.editor)

        vm.onRestoreFinished(id)
        runCurrent()
        assertEquals(1, drafts.loadCalls)
        assertEquals("Call the plumber", assertNotNull(vm.uiState.editor).fields.title)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun aPlannerCreatedDuringAFailedRestoreLoadsTheUnchangedDraftAfterCancel() = runTest {
        drafts.save(restoredDraft())
        val id = assertNotNull(coordinator.begin())
        val vm = vm()
        coordinator.finish(id, RestoreOutcome.Failed)
        runCurrent()
        assertNull(vm.uiState.editor)

        vm.onRestoreFinished(id)
        runCurrent()
        assertEquals("Call the plumber", assertNotNull(vm.uiState.editor).fields.title)
    }

    @Test
    fun tryAgainAfterARecreatedFailureKeepsTheDraftLoadAndTapForTheNextResult() = runTest {
        // N-1: the planner was recreated while a failure showed, so its start-up draft load is deferred.
        drafts.save(restoredDraft())
        val failed = assertNotNull(coordinator.begin())
        coordinator.finish(failed, RestoreOutcome.Failed)
        val vm = vm()
        vm.openTaskFromReminder(weekTask.id)
        runCurrent()
        val loadsBefore = drafts.loadCalls

        // Try again: acknowledged through the planner, and the next restore begins at once (undispatched).
        vm.onRestoreFinished(failed)
        val retry = assertNotNull(coordinator.begin())
        runCurrent()
        assertNull(vm.uiState.editor, "no draft opens during the retried restore")
        assertNull(vm.uiState.detail, "the queued tap still waits")
        assertEquals(loadsBefore, drafts.loadCalls)

        epoch.value = 1
        coordinator.finish(retry, RestoreOutcome.Restored(summary, false))
        runCurrent()
        assertNull(vm.uiState.editor, "the result shows until Done")

        vm.onRestoreFinished(retry)
        runCurrent()
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        val editor = assertNotNull(vm.uiState.editor, "Done reopens the draft once")
        assertEquals("Call the plumber", editor.fields.title)
        assertTrue(editor.isConfirmingDiscard, "then the queued tap asks before replacing it")
        assertEquals(loadsBefore + 1, drafts.loadCalls)
    }

    @Test
    fun tryAgainThatFailsAgainThenCancelLoadsTheUnchangedDraft() = runTest {
        drafts.save(restoredDraft())
        val failed = assertNotNull(coordinator.begin())
        coordinator.finish(failed, RestoreOutcome.Failed)
        val vm = vm()

        vm.onRestoreFinished(failed)
        val retry = assertNotNull(coordinator.begin())
        coordinator.finish(retry, RestoreOutcome.Failed)
        runCurrent()
        assertNull(vm.uiState.editor)

        vm.onRestoreFinished(retry)
        runCurrent()
        assertEquals("Call the plumber", assertNotNull(vm.uiState.editor).fields.title)
    }

    @Test
    fun thePostRestoreNoticeShowsOnceAndIsConsumed() = runTest {
        val notice = InMemoryPostRestoreNotice(initial = true)
        val vm = vm(notice = notice)
        assertIs<PlannerMessage.BackupRestored>(vm.uiState.message)
        assertEquals("Backup restored", PlannerText.messageText(vm.uiState.message!!, EnglishWeekRangeFormat))
        assertNull(PlannerText.messageAction(vm.uiState.message!!))
        assertFalse(notice.pending.value, "consumed once shown")

        val recreated = vm(notice = notice)
        assertNull(recreated.uiState.message, "a recreated planner does not show it again")
    }
}
