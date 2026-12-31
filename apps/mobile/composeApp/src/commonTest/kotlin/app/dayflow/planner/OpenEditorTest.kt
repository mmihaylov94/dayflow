package app.dayflow.planner

import app.dayflow.backup.DraftFlush
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.data.DataEpochCounter
import app.dayflow.backup.UnsavedWork
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.task.TaskDraft
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/** What the open editor answers to whoever is about to replace the planner's data (F001-1), on virtual time. */
class OpenEditorTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val epoch = DataEpochCounter()
    private val coordinator = RestoreCoordinator(epoch.value, clock)
    private val unsaved = UnsavedWork(epoch, coordinator) { 5.seconds }
    private val task = testTask("w", title = "Water plants", weekStart = week("2026-12-07"))
    private val shopping = testTask("c", title = "Shopping", weekStart = week("2026-12-07"))

    private fun TestScope.planner(scope: CoroutineScope = backgroundScope): WeeklyPlannerViewModel {
        tasks.seed(task)
        return WeeklyPlannerViewModel(
            tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope, restore = coordinator,
        ).also { runCurrent() }
    }

    private fun WeeklyPlannerViewModel.type(title: String) {
        startNewTask(TestCategories.FITNESS.id)
        updateTitle(title)
    }

    @Test
    fun everyAnswerSaysWhatBecameOfTheText() = runTest {
        assertEquals(DraftFlush.NOTHING, coordinator.flushDraft(), "no planner")
        val vm = planner()
        assertEquals(DraftFlush.NOTHING, coordinator.flushDraft(), "no editor")
        vm.type("Run")
        assertTrue(coordinator.hasUnstoredText, "it waits for its debounce")
        assertEquals(DraftFlush.STORED, coordinator.flushDraft())
        assertFalse(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.UNCHANGED, coordinator.flushDraft())
        assertEquals(1, drafts.saveCalls)

        vm.updateTitle("Run far")
        drafts.saveFailures += IllegalStateException("disk full")
        assertEquals(DraftFlush.FAILED, coordinator.flushDraft())
        assertTrue(coordinator.hasUnstoredText, "the write has ended and stored nothing")
        assertEquals("Run", drafts.stored?.title)
        assertEquals(DraftFlush.STORED, coordinator.flushDraft())
        assertEquals("Run far", drafts.stored?.title)
        assertEquals(listOf(true, true, true, false, false, false, false), DraftFlush.entries.map { it.isStored })
    }

    /** A write that another one has cancelled is not a stored draft; the one after it is waited for. */
    @Test
    fun aNewerLetterSupersedesTheFlush() = runTest {
        val vm = planner()
        vm.type("Run")
        val gate = CompletableDeferred<Unit>()
        drafts.saveGate = gate
        val flush = async { coordinator.flushDraft() }
        runCurrent()
        vm.updateTitle("Run far")
        runCurrent()
        assertEquals(DraftFlush.SUPERSEDED, flush.await())
        assertTrue(coordinator.hasUnstoredText)

        val settled = async { unsaved.settle() }
        runCurrent()
        vm.updateTitle("Run farther")
        gate.complete(Unit)
        assertEquals(DraftFlush.STORED, settled.await())
        assertEquals("Run farther", drafts.stored?.title)
        unsaved.requireSettled()
    }

    @Test
    fun theLimitEndsOnlyTheWait() = runTest {
        val vm = planner()
        vm.type("Run")
        val gate = CompletableDeferred<Unit>()
        drafts.saveGate = gate
        assertEquals(DraftFlush.TIMED_OUT, unsaved.settle())
        assertEquals(5_000, currentTime)
        assertNull(drafts.stored)
        assertTrue(epoch.hasOpenWrites)
        gate.complete(Unit)
        runCurrent()
        assertEquals("Run", drafts.stored?.title)
        assertEquals(DraftFlush.UNCHANGED, unsaved.settle())
        assertEquals(1, drafts.saveCalls)
    }

    /** What the screen is showing when a draft is stored is no input, and neither is an editor in which nothing was changed. */
    @Test
    fun onlyWhatTheUserTypedOrChoseCounts() = runTest {
        val vm = planner()
        drafts.saveFailures += List(3) { IllegalStateException("disk full") }
        vm.startEditing(task)
        assertFalse(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.NOTHING, unsaved.settle(), "it cannot be stored, and nothing would be lost")
        vm.updateTitle("Water the garden")
        assertEquals(DraftFlush.FAILED, unsaved.settle())
        drafts.saveFailures.clear()
        assertEquals(DraftFlush.STORED, unsaved.settle())
        val stored = drafts.stored
        vm.toggleMore()
        vm.showNextWeek()
        assertFalse(coordinator.hasUnstoredText)
        coordinator.begin()
        vm.showRestoreInProgress()
        assertEquals(PlannerDestination.Week, vm.uiState.destination, "an open editor keeps the screen it belongs to")
        coordinator.flushDraft()
        assertEquals(stored?.editorReturn to stored?.tab, drafts.stored?.editorReturn to drafts.stored?.tab)
    }

    /** The rows of a checklist that is still loading are nobody's input; the title typed meanwhile is, and is stored without them. */
    @Test
    fun aChecklistThatIsStillLoadingDoesNotStandInTheWay() = runTest {
        tasks.checklistLoadGate = CompletableDeferred()
        val vm = planner()
        tasks.seedChecklistTask(shopping, listOf(testChecklistItem("x1", "Bread")))
        vm.startEditing(tasks.getTask(shopping.id)!!)
        vm.updateTitle("Groceries")
        assertEquals(DraftFlush.STORED, unsaved.settle())
        assertEquals("Groceries" to true, drafts.stored?.title to drafts.stored?.checklistPending)
        assertFalse(coordinator.hasUnstoredText)
    }

    /** A save can still fail, so its text counts until it has ended. A task that is being deleted takes its text with it. */
    @Test
    fun aTaskThatIsBeingSavedOrDeletedIsWaitedFor() = runTest {
        val vm = planner()
        val saving = CompletableDeferred<Unit>()
        tasks.saveGate = saving
        tasks.saveFailures += IllegalStateException("disk full")
        vm.type("Run")
        vm.save()
        runCurrent()
        assertTrue(vm.uiState.editor?.isSaving == true)
        assertEquals(DraftFlush.TIMED_OUT, unsaved.settle())
        assertEquals("Run", drafts.stored?.title, "it is stored as a draft for the case that the save fails")
        saving.complete(Unit)
        runCurrent()
        assertTrue(unsaved.settle().isStored)
        assertEquals("Run", vm.uiState.editor?.fields?.title)
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(DraftFlush.NOTHING, unsaved.settle())

        val deleting = CompletableDeferred<Unit>()
        tasks.deleteGate = deleting
        vm.startEditing(task)
        vm.updateTitle("Typed")
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        runCurrent()
        assertTrue(vm.uiState.editor?.isDeleting == true)
        assertFalse(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.TIMED_OUT, unsaved.settle(), "the delete itself is a write")
        deleting.complete(Unit)
        runCurrent()
        assertTrue(unsaved.settle().isStored)
    }

    /** An editor for a conflict can have no category at all, and no draft is without one. Its text is only on the screen. */
    @Test
    fun anEditorThatCannotBeADraftStandsInTheWay() = runTest {
        val vm = planner()
        vm.openConflictEditor(ResolveOutcome.OpenEditor("entry", null, TaskDraft("Mine", null, "", null), rule = "T1"), null, null, "Hint")
        assertTrue(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.FAILED, unsaved.settle())
        vm.selectCategory(TestCategories.FITNESS.id)
        assertEquals(DraftFlush.STORED, unsaved.settle())
    }

    /** After a start the stored draft is open again. Until it was written once more nobody relies on it being the same. */
    @Test
    fun aRestoredEditorIsWrittenOnceMore() = runTest {
        val first = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        planner(first).type("Run")
        coordinator.flushDraft()
        first.cancel()
        runCurrent()
        assertFalse(coordinator.hasUnstoredText, "a planner that is gone has no editor")

        val vm = planner()
        assertEquals("Run", vm.uiState.editor?.fields?.title)
        assertTrue(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.STORED, unsaved.settle())
        // The same account's data came again: the stored draft was not touched, and the planner still knows it.
        epoch.advance(keepsViews = true)
        runCurrent()
        assertEquals(DraftFlush.UNCHANGED, unsaved.settle())
        advanceTimeBy(1_000)
        assertEquals("Run", drafts.stored?.title)
    }

    /** A planner that ends during the write leaves no answer, and text without an answer is not stored. */
    @Test
    fun aPlannerThatGoesDuringTheFlushLeavesNoAnswer() = runTest {
        for (ask in listOf(coordinator::flushDraft, unsaved::settle)) {
            val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            planner(scope).type("Run")
            drafts.saveGate = CompletableDeferred()
            val flush = async { ask() }
            runCurrent()
            scope.cancel()
            runCurrent()
            assertEquals(DraftFlush.CANCELLED, flush.await())
            assertNull(drafts.stored)
        }
        assertEquals(DraftFlush.NOTHING, unsaved.settle(), "it has no text any more")
    }

    /** The draft that an earlier start has left behind. */
    private suspend fun TestScope.storeDraft(title: String) {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        planner(scope).type(title)
        coordinator.flushDraft()
        scope.cancel()
        runCurrent()
        assertEquals(title, drafts.stored?.title)
    }

    /** Account data comes while the planner is still reading the draft of the last start: it opens then, with no editor before. */
    @Test
    fun aDraftReadThatNewDataOvertakesIsReadAgain() = runTest {
        storeDraft("Run")
        val gate = CompletableDeferred<Unit>()
        drafts.loadGate = gate
        val vm = planner()
        assertNull(vm.uiState.editor)
        epoch.advance(keepsViews = false)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals("Run", vm.uiState.editor?.fields?.title)
        assertEquals("Run", drafts.stored?.title)
    }

    /** The read ends while a restore runs, and that restore replaces nothing: no acknowledgement follows, so its end loads the draft. */
    @Test
    fun aDraftReadThatARestoreWithoutAResultPutOffIsMadeUpFor() = runTest {
        storeDraft("Run")
        val loads = drafts.loadCalls
        val gate = CompletableDeferred<Unit>()
        drafts.loadGate = gate
        val vm = planner()
        val id = coordinator.begin()!!
        vm.showRestoreInProgress()
        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.editor, "nothing opens over the Backup screen")
        coordinator.release(id)
        runCurrent()
        assertEquals("Run", vm.uiState.editor?.fields?.title)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(loads + 2, drafts.loadCalls)
    }

    /** With a result to read, only the acknowledgement loads it, once. */
    @Test
    fun aDraftReadThatARestoreWithAResultPutOffIsLoadedOnce() = runTest {
        storeDraft("Run")
        val loads = drafts.loadCalls
        val gate = CompletableDeferred<Unit>()
        drafts.loadGate = gate
        val vm = planner()
        val id = coordinator.begin()!!
        vm.showRestoreInProgress()
        gate.complete(Unit)
        runCurrent()
        coordinator.finish(id, RestoreOutcome.Failed)
        runCurrent()
        assertNull(vm.uiState.editor)
        vm.onRestoreFinished(id)
        runCurrent()
        assertEquals("Run", vm.uiState.editor?.fields?.title)
        assertEquals(loads + 2, drafts.loadCalls)
    }
}
