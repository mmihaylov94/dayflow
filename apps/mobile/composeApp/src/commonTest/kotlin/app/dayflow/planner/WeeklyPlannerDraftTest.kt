package app.dayflow.planner

import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.lists.ListId
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The recoverable editor draft (plan revision 003 section D; AC-TF23a–c), on the test dispatcher's virtual time: one
 * debounced write [DRAFT_DEBOUNCE] after the last change, an immediate flush on stop, Save, discard and clear cancelling
 * and joining the pending write first, restore with its return context and drop rules, and reminder taps waiting for the
 * restore.
 */
class WeeklyPlannerDraftTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val weekTask = testTask("w", title = "Water plants", weekStart = thisWeek, notes = "Back garden")
    private val otherTask = testTask("o", title = "Other", weekStart = thisWeek.next())

    private fun TestScope.viewModel(drafts: FakeEditorDraftStore): WeeklyPlannerViewModel {
        tasks.seed(weekTask, otherTask)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, backgroundScope)
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    /**
     * Runs every pending write, clear and restore, past one debounce. (advanceUntilIdle would skip them: the ViewModel
     * runs in backgroundScope.)
     */
    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.detail: TaskDetailState get() = assertNotNull(uiState.detail)

    private fun draft(
        targetTaskId: TaskId? = null,
        newTaskId: TaskId? = if (targetTaskId == null) TaskId("new-1") else null,
        editorReturn: EditorReturn = EditorReturn.WEEK,
        detailReturn: EditorReturn? = null,
        listId: ListId? = null,
        tab: EditorDraftTab = EditorDraftTab.WEEK,
        viewedWeek: WeekStart = thisWeek,
        title: String = "Half typed",
        category: Category = Category.FITNESS,
        notes: String = "",
        weekStart: WeekStart? = thisWeek,
        contentMode: TaskContentMode = TaskContentMode.NOTES,
        moreExpanded: Boolean = false,
        items: List<ChecklistDraftItem> = emptyList(),
    ) = EditorDraft(
        targetTaskId = targetTaskId,
        newTaskId = newTaskId,
        editorReturn = editorReturn,
        detailReturn = detailReturn,
        listId = listId,
        tab = tab,
        viewedWeek = viewedWeek,
        title = title,
        category = category,
        notes = notes,
        contentMode = contentMode,
        weekStart = weekStart,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = moreExpanded,
        initialCategory = category,
        initialWeekStart = weekStart,
        updatedAt = Instant.parse("2026-12-09T08:00:00Z"),
        items = items,
    )

    // Writing (section D, points 1-3)

    @Test
    fun theDraftIsWrittenOnceAfterTheDebounce() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(Category.FITNESS)
        vm.updateTitle("R")
        advanceTimeBy(200)
        vm.updateTitle("Run")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds - 1)
        runCurrent()
        assertEquals(0, drafts.saveCalls, "each change restarts the debounce")

        advanceTimeBy(2)
        runCurrent()

        assertEquals(1, drafts.saveCalls)
        val stored = assertNotNull(drafts.stored)
        assertEquals("Run", stored.title)
        assertEquals(vm.editor.newTaskId, stored.newTaskId)
        assertNull(stored.targetTaskId)
        assertEquals(EditorReturn.WEEK, stored.editorReturn)
        assertEquals(EditorDraftTab.WEEK, stored.tab)
        assertEquals(thisWeek, stored.viewedWeek)
    }

    @Test
    fun flushDraftWritesAtOnceAndTheDebouncedWriteThenAddsNothing() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(Category.FITNESS)
        vm.updateTitle("Run")

        vm.flushDraft()
        runCurrent()
        assertEquals("Run", drafts.stored?.title)
        assertEquals(1, drafts.saveCalls)

        settle()
        assertEquals(1, drafts.saveCalls, "unchanged content is not written again")
    }

    @Test
    fun saveCancelsThePendingWriteAndClearsTheDraftAfterTheTaskIsStored() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(Category.FITNESS)
        vm.updateTitle("Run")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertNotNull(drafts.stored)
        vm.updateTitle("Run 5k")

        vm.save()
        settle()

        assertNull(vm.uiState.editor)
        assertNull(drafts.stored, "AC-TF23a: no write lands after the clear")
        assertEquals(1, drafts.saveCalls, "the pending write was cancelled")
        assertEquals("Run 5k", tasks.tasks.single { it.title.startsWith("Run") }.title)
    }

    @Test
    fun aDraftWriteStalledInStorageIsCancelledBySave() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(Category.FITNESS)
        vm.updateTitle("Run")
        drafts.saveGate = CompletableDeferred()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(1, drafts.saveCalls)

        vm.save()
        settle()

        assertNull(vm.uiState.editor)
        assertNull(drafts.stored)
        assertEquals(1, drafts.clearCalls)
    }

    @Test
    fun aFailedSaveKeepsTheDraft() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(Category.FITNESS)
        vm.updateTitle("Run")
        vm.flushDraft()
        runCurrent()
        tasks.saveFailures.add(RuntimeException("disk"))

        vm.save()
        settle()

        assertEquals(SaveFailure.STORAGE_ERROR, vm.editor.failure)
        assertEquals("Run", drafts.stored?.title)
        assertEquals(0, drafts.clearCalls)
    }

    @Test
    fun discardAndBackClearTheDraftAfterThePendingWrite() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startEditing(weekTask)
        vm.updateTitle("Changed")
        vm.flushDraft()
        runCurrent()
        vm.updateTitle("Changed again")

        vm.requestCloseEditor()
        vm.confirmDiscard()
        settle()

        assertNull(drafts.stored)
        assertEquals(1, drafts.saveCalls)

        vm.startEditing(weekTask)
        settle()
        assertNotNull(drafts.stored, "an open editor is written even unchanged")
        vm.requestCloseEditor()
        settle()
        assertNull(drafts.stored, "Back with no changes clears it too")
    }

    @Test
    fun theDraftRecordsTheDetailsPageAndItsOrigin() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.selectTab(PlannerTab.Profile)
        vm.openHistory()
        vm.openTask(weekTask)
        vm.editFromDetail()
        vm.toggleMore()
        settle()

        val stored = assertNotNull(drafts.stored)
        assertEquals(weekTask.id, stored.targetTaskId)
        assertNull(stored.newTaskId)
        assertEquals(EditorReturn.DETAIL, stored.editorReturn)
        assertEquals(EditorReturn.HISTORY, stored.detailReturn)
        assertEquals(EditorDraftTab.PROFILE, stored.tab)
        assertTrue(stored.moreExpanded)
    }

    @Test
    fun theDraftRecordsAnOpenList() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.openLists()
        vm.onOpenListChanged(ListId("trip"))
        vm.openTaskInPlace(weekTask.id)
        runCurrent()
        vm.editFromDetail()
        settle()

        val stored = assertNotNull(drafts.stored)
        assertEquals(EditorReturn.LIST_DETAIL, stored.detailReturn)
        assertEquals(ListId("trip"), stored.listId)
    }

    // Restoring (section D, point 4; AC-TF23b)

    @Test
    fun aNewTaskDraftRestoresWithItsIdAndFocusesTitle() = runTest {
        val drafts = FakeEditorDraftStore(draft(viewedWeek = thisWeek.next(), weekStart = thisWeek.next(), moreExpanded = true))
        val vm = viewModel(drafts)
        runCurrent()

        assertEquals(EditorTarget.New, vm.editor.target)
        assertEquals("Half typed", vm.editor.fields.title)
        assertEquals(TaskId("new-1"), vm.editor.newTaskId)
        assertTrue(vm.editor.isRestored)
        assertTrue(vm.editor.requestsTitleFocus)
        assertTrue(vm.editor.moreExpanded)
        assertTrue(vm.editor.hasUnsavedChanges)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)

        vm.save()
        settle()
        assertTrue(tasks.tasks.any { it.id == TaskId("new-1") }, "Save uses the draft's pre-generated id")
        assertNull(drafts.stored)
    }

    @Test
    fun aNewTaskDraftWhoseTaskWasAlreadySavedIsDropped() = runTest {
        tasks.seed(testTask("new-1", title = "Half typed", weekStart = thisWeek))
        val drafts = FakeEditorDraftStore(draft())
        val vm = viewModel(drafts)
        settle()

        assertNull(vm.uiState.editor)
        assertNull(drafts.stored)
    }

    @Test
    fun anEditDraftRestoresOverItsOriginWithTheStoredBaseline() = runTest {
        val drafts = FakeEditorDraftStore(
            draft(targetTaskId = weekTask.id, editorReturn = EditorReturn.INBOX, tab = EditorDraftTab.INBOX, title = "Water"),
        )
        val vm = viewModel(drafts)
        runCurrent()

        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertEquals("Water", vm.editor.fields.title)
        assertEquals("Water plants", vm.editor.initial.title, "the baseline is the stored task")
        assertTrue(vm.editor.hasUnsavedChanges)
        assertFalse(vm.editor.requestsTitleFocus, "an edit opens with no focus")
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
    }

    @Test
    fun anEditDraftWhoseTaskIsGoneIsDropped() = runTest {
        val drafts = FakeEditorDraftStore(draft(targetTaskId = TaskId("gone")))
        val vm = viewModel(drafts)
        settle()

        assertNull(vm.uiState.editor)
        assertNull(drafts.stored)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun aDraftFromTheDetailsPageRestoresThePageUnderTheEditorAndItsOrigin() = runTest {
        val drafts = FakeEditorDraftStore(
            draft(
                targetTaskId = weekTask.id,
                editorReturn = EditorReturn.DETAIL,
                detailReturn = EditorReturn.HISTORY,
                tab = EditorDraftTab.PROFILE,
            ),
        )
        val vm = viewModel(drafts)
        runCurrent()

        assertEquals(PlannerDestination.History, vm.uiState.destination)
        assertEquals(weekTask.id, vm.detail.taskId)
        assertTrue(vm.editor.fromDetail)

        vm.requestCloseEditor()
        vm.confirmDiscard()
        assertEquals(weekTask.id, vm.detail.taskId, "Cancel returns to the details page")
        vm.closeDetail()
        assertEquals(PlannerDestination.History, vm.uiState.destination)
        vm.navigateBack()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination, "the tab is restored behind the history")
    }

    @Test
    fun aDetailsDraftWithoutAnOriginFallsBackToItsTab() = runTest {
        val drafts = FakeEditorDraftStore(
            draft(targetTaskId = weekTask.id, editorReturn = EditorReturn.DETAIL, detailReturn = null, tab = EditorDraftTab.INBOX),
        )
        val vm = viewModel(drafts)
        runCurrent()

        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertTrue(vm.editor.fromDetail)
    }

    @Test
    fun aListDetailDraftAsksListsToOpenTheList() = runTest {
        val drafts = FakeEditorDraftStore(
            draft(editorReturn = EditorReturn.LIST_DETAIL, listId = ListId("trip"), tab = EditorDraftTab.PROFILE),
        )
        val vm = viewModel(drafts)
        runCurrent()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        val request = assertNotNull(vm.uiState.listOpenRequest)
        assertEquals(ListId("trip"), request.listId)
        vm.acknowledgeListOpenRequest(request.id)
        assertNull(vm.uiState.listOpenRequest)
        assertNotNull(vm.uiState.editor)
    }

    @Test
    fun aRestoredEditKeepsItsOwnSubtasksOverTheStoredChecklist() = runTest {
        val task = testTask("c", weekStart = thisWeek)
        tasks.seedChecklistTask(task, listOf(testChecklistItem("x1", "Bread")))
        val drafts = FakeEditorDraftStore(
            draft(
                targetTaskId = task.id,
                contentMode = TaskContentMode.CHECKLIST,
                items = listOf(ChecklistDraftItem(ChecklistItemId("x1"), "Sourdough"), ChecklistDraftItem(ChecklistItemId("n1"), "Milk")),
            ),
        )
        val vm = viewModel(drafts)
        settle()

        assertTrue(vm.editor.isChecklistLoaded)
        assertEquals(listOf("Sourdough", "Milk"), vm.editor.fields.subtasks.map { it.title })
    }

    @Test
    fun anUnreadableDraftIsKeptAndTheAppStartsNormally() = runTest {
        val drafts = FakeEditorDraftStore(draft())
        drafts.loadFailures.add(RuntimeException("disk"))
        val vm = viewModel(drafts)
        settle()

        assertNull(vm.uiState.editor)
        assertNotNull(drafts.stored, "kept for the next start")
        vm.openTaskFromReminder(weekTask.id)
        runCurrent()
        assertEquals(weekTask.id, vm.detail.taskId, "draftReady completes after a failed read")
    }

    // Reminder taps (AC-TF23c, D-64)

    @Test
    fun aReminderTapWaitsForTheRestoreAndThenAsksBeforeDiscardingTheRestoredEditor() = runTest {
        val drafts = FakeEditorDraftStore(
            draft(targetTaskId = otherTask.id, title = "Other", category = otherTask.category, weekStart = thisWeek.next()),
        )
        drafts.loadGate = CompletableDeferred()
        val vm = viewModel(drafts)
        runCurrent()

        vm.openTaskFromReminder(weekTask.id)
        runCurrent()
        assertNull(vm.uiState.detail, "nothing opens before the draft is restored")
        assertNull(vm.uiState.editor)

        drafts.loadGate?.complete(Unit)
        runCurrent()

        assertEquals(EditorTarget.Existing(otherTask.id), vm.editor.target)
        assertFalse(vm.editor.hasUnsavedChanges, "the restored values equal the stored task")
        assertTrue(vm.editor.isConfirmingDiscard, "a restored editor asks even without changes")
        assertNull(vm.uiState.detail)

        vm.confirmDiscard()
        settle()
        assertNull(vm.uiState.editor)
        assertEquals(weekTask.id, vm.detail.taskId)
        assertNull(drafts.stored)
    }

    @Test
    fun keepEditingAfterAReminderTapKeepsTheRestoredDraft() = runTest {
        val drafts = FakeEditorDraftStore(draft(targetTaskId = otherTask.id, title = "Changed"))
        val vm = viewModel(drafts)
        runCurrent()

        vm.openTaskFromReminder(weekTask.id)
        runCurrent()
        vm.dismissDiscardPrompt()
        settle()

        assertEquals("Changed", vm.editor.fields.title)
        assertNull(vm.uiState.detail)
        assertEquals("Changed", drafts.stored?.title)
    }

    @Test
    fun aCleanEditorClosesAndClearsItsDraftOnAReminderTap() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startEditing(otherTask)
        settle()
        assertNotNull(drafts.stored)

        vm.openTaskFromReminder(weekTask.id)
        settle()

        assertNull(vm.uiState.editor)
        assertEquals(weekTask.id, vm.detail.taskId)
        assertNull(drafts.stored)
    }
}
