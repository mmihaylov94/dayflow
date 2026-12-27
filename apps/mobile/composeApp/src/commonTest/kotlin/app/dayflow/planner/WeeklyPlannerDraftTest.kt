package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.lists.ListId
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope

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
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
    }

    /** A ViewModel in its own [scope], so cancelling the scope stands for the process being killed. */
    private fun TestScope.process(drafts: FakeEditorDraftStore, scope: CoroutineScope = childScope()) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope)

    private fun TestScope.childScope() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private val shopping = testTask("c", title = "Shopping", weekStart = thisWeek)

    private fun seedShopping() =
        tasks.seedChecklistTask(shopping, listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))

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
        category: CategoryId = TestCategories.FITNESS.id,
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
        vm.startNewTask(TestCategories.FITNESS.id)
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
        vm.startNewTask(TestCategories.FITNESS.id)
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
        vm.startNewTask(TestCategories.FITNESS.id)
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
        vm.startNewTask(TestCategories.FITNESS.id)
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
        vm.startNewTask(TestCategories.FITNESS.id)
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
    fun anEditDraftWhoseTaskIsGoneIsKeptAndOffered() = runTest {
        val drafts = FakeEditorDraftStore(draft(targetTaskId = TaskId("gone")))
        val vm = viewModel(drafts)
        settle()

        assertTrue(vm.editor.showsDeletedPrompt)
        assertEquals("Half typed", vm.editor.fields.title)
        assertEquals(TaskId("gone"), drafts.stored?.targetTaskId)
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
            draft(targetTaskId = otherTask.id, title = "Other", category = otherTask.categoryId, weekStart = thisWeek.next()),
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

    // F001 FU2: a draft of an existing checklist task while its checklist is pending or failed. The edits of the available
    // fields are written and recovered; the unloaded checklist is never treated as empty, so no stored item is lost.

    private val stockedAt = Instant.parse("2026-12-08T10:00:00Z")

    /** A checklist task with an order that is not the id order, two ticked items (one by completion) and two open ones. */
    private val stock = testTask("s", title = "Groceries", weekStart = thisWeek)

    private fun seedStock(): List<ChecklistItem> {
        tasks.seedChecklistTask(
            stock,
            listOf(
                testChecklistItem("m5", "Milk"),
                testChecklistItem("b2", "Bread", checkedAt = stockedAt),
                testChecklistItem("e7", "Eggs"),
                testChecklistItem("a1", "Apples", checkedAt = stockedAt, checkedByCompletion = true),
            ),
        )
        return tasks.checklistOf(stock.id)
    }

    private val stockIds = listOf("m5", "b2", "e7", "a1")

    private fun WeeklyPlannerViewModel.openStock() = startEditing(stock.copy(contentMode = TaskContentMode.CHECKLIST))

    private fun WeeklyPlannerViewModel.assertStoredRowsAndTicks() {
        assertTrue(editor.isChecklistLoaded, "the checklist has loaded")
        assertEquals(stockIds, editor.fields.subtasks.map { it.id.value }, "the stored items, in their order, with their ids")
        assertEquals(listOf("Milk", "Bread", "Eggs", "Apples"), editor.fields.subtasks.map { it.title })
        assertEquals(listOf(false, true, false, true), stockIds.map { editor.isItemChecked(ChecklistItemId(it)) })
    }

    @Test
    fun aTitleChangeWhileTheChecklistIsLoadingIsWrittenAfterTheDebounce() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        vm.updateTitle("Weekly shop")
        settle()

        assertFalse(vm.editor.isChecklistLoaded, "still loading")
        assertEquals("Weekly shop", drafts.stored?.title, "the title change is written although the items are unknown")
    }

    @Test
    fun aTitleChangeWhileTheChecklistIsLoadingIsWrittenByAFlush() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        vm.updateTitle("Weekly shop")
        vm.flushDraft()
        runCurrent()

        assertFalse(vm.editor.isChecklistLoaded, "still loading")
        assertEquals("Weekly shop", drafts.stored?.title, "the stop flush writes the title at once")
    }

    @Test
    fun aRestartWhileTheChecklistWasLoadingRestoresTheTitleThenTheStoredItemsAndSaveKeepsThem() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = process(drafts, first)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        vm.updateTitle("Weekly shop")
        vm.flushDraft()
        settle()
        first.cancel() // The process dies with the checklist still unknown.

        val restarted = process(drafts)
        settle()
        assertNotNull(restarted.uiState.editor, "the draft was written, so the editor is restored")
        assertEquals("Weekly shop", restarted.editor.fields.title)
        assertFalse(restarted.editor.isChecklistLoaded, "the load is still pending after the restart")
        assertEquals(0, tasks.editCalls)

        tasks.checklistLoadGate?.complete(Unit)
        settle()
        assertEquals("Weekly shop", restarted.editor.fields.title, "the load keeps the restored title")
        restarted.assertStoredRowsAndTicks()

        restarted.save()
        settle()

        assertNull(restarted.uiState.editor, "saved")
        assertEquals("Weekly shop", tasks.tasks.single { it.id == stock.id }.title)
        assertEquals(original, tasks.checklistOf(stock.id), "ids, titles, order and every ticked state are unchanged")
        assertNull(drafts.stored, "a saved editor leaves no draft")
    }

    @Test
    fun aTitleChangeAfterTheChecklistFailedToLoadIsRecoveredAfterARestartAndSaveKeepsTheItems() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = process(drafts, first)
        runCurrent()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.openStock()
        settle()
        assertTrue(vm.editor.checklistLoadFailed)
        vm.updateTitle("Weekly shop")
        vm.flushDraft()
        settle()
        assertEquals("Weekly shop", drafts.stored?.title, "the title change is written although the items failed to load")
        first.cancel()

        val restarted = process(drafts)
        settle()
        assertNotNull(restarted.uiState.editor, "the editor is restored")
        assertEquals("Weekly shop", restarted.editor.fields.title)
        restarted.assertStoredRowsAndTicks()
        assertEquals(original, tasks.checklistOf(stock.id), "nothing stored changed")
        assertEquals(0, tasks.editCalls)

        restarted.save()
        settle()
        assertEquals("Weekly shop", tasks.tasks.single { it.id == stock.id }.title)
        assertEquals(original, tasks.checklistOf(stock.id))
    }

    @Test
    fun retryAfterAFailedLoadLoadsTheItemsAndTheNextDraftCarriesThem() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.openStock()
        settle()
        vm.updateTitle("Weekly shop")
        settle()
        assertTrue(vm.editor.checklistLoadFailed)

        vm.retryChecklist()
        settle()

        assertFalse(vm.editor.checklistLoadFailed)
        vm.assertStoredRowsAndTicks()
        val written = assertNotNull(drafts.stored, "a complete draft is written after the load")
        assertEquals("Weekly shop", written.title)
        assertEquals(stockIds, written.items.map { it.id.value }, "the draft carries the stored items in their order")
        assertEquals(original, tasks.checklistOf(stock.id))
    }

    @Test
    fun saveWhileTheChecklistIsLoadingPerformsNoWrite() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        vm.updateTitle("Weekly shop")
        vm.save()
        settle()

        assertEquals(0, tasks.editCalls, "Save waits while loading")
        assertEquals("Weekly shop", vm.editor.fields.title, "the editor and the edit stay")
        assertEquals(original, tasks.checklistOf(stock.id))
        assertEquals("Groceries", tasks.tasks.single { it.id == stock.id }.title)
    }

    @Test
    fun saveAfterAFailedLoadPerformsNoWrite() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.openStock()
        settle()
        vm.updateTitle("Weekly shop")
        vm.save()
        settle()

        assertTrue(vm.editor.checklistLoadFailed)
        assertEquals(0, tasks.editCalls, "Save writes nothing after a failed load")
        assertEquals(original, tasks.checklistOf(stock.id))
        assertEquals("Groceries", tasks.tasks.single { it.id == stock.id }.title)
    }

    @Test
    fun discardWhileTheChecklistIsLoadingClearsTheDraftAndLeavesTheTaskAndItemsIntact() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        vm.updateTitle("Weekly shop")
        vm.flushDraft()
        settle()
        assertEquals("Weekly shop", drafts.stored?.title, "there is a draft to discard")

        vm.requestCloseEditor()
        vm.confirmDiscard()
        settle()

        assertNull(vm.uiState.editor)
        assertNull(drafts.stored, "Discard clears the draft")
        assertEquals("Groceries", tasks.tasks.single { it.id == stock.id }.title)
        assertEquals(original, tasks.checklistOf(stock.id))
        assertEquals(0, tasks.editCalls)
    }

    @Test
    fun discardAfterAFailedLoadClearsTheDraftAndLeavesTheTaskAndItemsIntact() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.openStock()
        settle()
        vm.updateTitle("Weekly shop")
        vm.flushDraft()
        settle()
        assertEquals("Weekly shop", drafts.stored?.title, "there is a draft to discard")

        vm.requestCloseEditor()
        vm.confirmDiscard()
        settle()

        assertNull(vm.uiState.editor)
        assertNull(drafts.stored)
        assertEquals("Groceries", tasks.tasks.single { it.id == stock.id }.title)
        assertEquals(original, tasks.checklistOf(stock.id))
        assertEquals(0, tasks.editCalls)
    }

    // F001 FU2, finishing pass: the Notes | Subtasks choice while the checklist is unknown, and a pending draft whose load
    // fails again after a restart.

    @Test
    fun theContentModeCannotBeChangedWhileTheChecklistIsLoadingAndWorksAfterTheLoad() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        settle()
        assertFalse(vm.editor.isChecklistLoaded)
        assertEquals(TaskContentMode.CHECKLIST, vm.editor.fields.contentMode)
        val written = drafts.saveCalls
        val stored = drafts.stored

        vm.selectContentMode(TaskContentMode.NOTES)
        settle()

        assertEquals(TaskContentMode.CHECKLIST, vm.editor.fields.contentMode, "ignored while the checklist is loading")
        assertFalse(vm.editor.hasUnsavedChanges)
        assertEquals(written, drafts.saveCalls, "no draft change")
        assertEquals(stored, drafts.stored)

        tasks.checklistLoadGate?.complete(Unit)
        settle()
        assertTrue(vm.editor.isChecklistLoaded)
        vm.selectContentMode(TaskContentMode.NOTES)
        assertEquals(TaskContentMode.NOTES, vm.editor.fields.contentMode, "works after a successful load")
        settle()
        assertEquals(TaskContentMode.NOTES, drafts.stored?.contentMode)
    }

    @Test
    fun theContentModeCannotBeChangedAfterAFailedLoadAndWorksAfterARetry() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.openStock()
        settle()
        assertTrue(vm.editor.checklistLoadFailed)
        val written = drafts.saveCalls
        val stored = drafts.stored

        vm.selectContentMode(TaskContentMode.NOTES)
        settle()

        assertEquals(TaskContentMode.CHECKLIST, vm.editor.fields.contentMode, "ignored after a failed load")
        assertFalse(vm.editor.hasUnsavedChanges)
        assertEquals(written, drafts.saveCalls, "no draft change")
        assertEquals(stored, drafts.stored)

        vm.retryChecklist()
        settle()
        assertTrue(vm.editor.isChecklistLoaded)
        vm.selectContentMode(TaskContentMode.NOTES)
        assertEquals(TaskContentMode.NOTES, vm.editor.fields.contentMode, "works after a successful retry")
    }

    @Test
    fun aPendingDraftWhoseLoadFailsAgainStaysPendingAndARetryRestoresTheStoredItems() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = process(drafts, first)
        runCurrent()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        vm.updateTitle("Weekly shop")
        vm.flushDraft()
        settle()
        assertEquals(true, drafts.stored?.checklistPending, "the draft was written pending")
        first.cancel()

        tasks.checklistLoadGate = null
        tasks.checklistLoadFailures.add(RuntimeException("disk")) // The restored editor's load fails.
        val restarted = process(drafts)
        settle()

        assertNotNull(restarted.uiState.editor, "restored")
        assertEquals("Weekly shop", restarted.editor.fields.title, "the title is kept")
        assertTrue(restarted.editor.checklistLoadFailed)
        assertFalse(restarted.editor.isChecklistLoaded)
        assertEquals(true, drafts.stored?.checklistPending, "still pending, never an empty checklist")
        assertEquals(emptyList(), drafts.stored?.items)
        assertEquals("Weekly shop", drafts.stored?.title)

        restarted.save()
        settle()
        assertEquals(0, tasks.editCalls, "Save stays held")
        assertEquals("Weekly shop", restarted.editor.fields.title)
        assertEquals(original, tasks.checklistOf(stock.id))

        restarted.retryChecklist()
        settle()
        assertFalse(restarted.editor.checklistLoadFailed)
        assertEquals("Weekly shop", restarted.editor.fields.title)
        restarted.assertStoredRowsAndTicks()
        assertEquals(false, drafts.stored?.checklistPending, "a complete draft follows the load")
        assertEquals(stockIds, drafts.stored?.items?.map { it.id.value })

        restarted.save()
        settle()
        assertNull(restarted.uiState.editor, "saved")
        assertEquals("Weekly shop", tasks.tasks.single { it.id == stock.id }.title)
        assertEquals(original, tasks.checklistOf(stock.id), "ids, titles, order and ticked states are unchanged")
    }

    // Re-review R4: a stored checklist update after the load (a tick) does not push back a pending draft write

    @Test
    fun aTickAfterTheChecklistLoadedDoesNotDelayThePendingDraftWrite() = runTest {
        seedShopping()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        vm.startEditing(shopping.copy(contentMode = TaskContentMode.CHECKLIST))
        settle()
        assertTrue(vm.editor.isChecklistLoaded)
        val written = drafts.saveCalls

        vm.updateTitle("Weekly shop")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds - 100)
        tasks.setChecklistItemChecked(ChecklistItemId("x1"), checked = true)
        runCurrent()
        assertTrue(vm.editor.isItemChecked(ChecklistItemId("x1")), "the tick reached the editor")
        advanceTimeBy(101)
        runCurrent()

        assertEquals(written + 1, drafts.saveCalls, "written one debounce after the title change")
        assertEquals("Weekly shop", drafts.stored?.title)
    }

    @Test
    fun aTickDuringAStopFlushLetsTheFlushFinish() = runTest {
        seedShopping()
        val drafts = FakeEditorDraftStore()
        val vm = process(drafts)
        runCurrent()
        vm.startEditing(shopping.copy(contentMode = TaskContentMode.CHECKLIST))
        settle()
        vm.updateTitle("Weekly shop")
        drafts.saveGate = CompletableDeferred()
        vm.flushDraft()
        runCurrent()
        val flushes = drafts.saveCalls

        tasks.setChecklistItemChecked(ChecklistItemId("x1"), checked = true)
        runCurrent()
        drafts.saveGate?.complete(Unit)
        runCurrent() // No time passes: the flush is not cancelled and rescheduled.

        assertEquals("Weekly shop", drafts.stored?.title, "the flush wrote at once")
        assertEquals(flushes, drafts.saveCalls, "no second write")
    }

    // Review m4: dropping a stale draft leaves an editor opened meanwhile alone

    @Test
    fun aStaleDraftFoundAfterAnEditorOpenedKeepsThatEditorsPendingWrite() = runTest {
        val drafts = FakeEditorDraftStore(draft(newTaskId = weekTask.id))
        drafts.loadGate = CompletableDeferred()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")

        drafts.loadGate?.complete(Unit)
        runCurrent()
        settle()

        assertEquals("Run", drafts.stored?.title, "the editor's debounced write was not cancelled")
        assertEquals(0, drafts.clearCalls)
    }

    @Test
    fun aStaleDraftFoundAfterAnEditorWroteKeepsThatDraft() = runTest {
        val drafts = FakeEditorDraftStore(draft(newTaskId = weekTask.id))
        // Held after the draft was read: a held load would read the editor's own draft.
        tasks.getTaskGate = CompletableDeferred()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        vm.flushDraft()
        runCurrent()
        assertEquals(1, drafts.saveCalls)

        tasks.getTaskGate?.complete(Unit)
        settle()

        assertEquals("Run", drafts.stored?.title)
        assertEquals(1, drafts.saveCalls, "the last written draft is still known, so nothing is rewritten")
        assertEquals(0, drafts.clearCalls)
    }

    @Test
    fun theDraftOfAGoneTaskIsNotOfferedOverAnOpenEditor() = runTest {
        val drafts = FakeEditorDraftStore(draft(targetTaskId = TaskId("gone")))
        drafts.loadGate = CompletableDeferred()
        val vm = viewModel(drafts)
        runCurrent()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")

        drafts.loadGate?.complete(Unit)
        settle()

        assertFalse(vm.editor.showsDeletedPrompt)
        assertEquals("Run", vm.editor.fields.title)
        assertEquals("Run", drafts.stored?.title)
    }

    @Test
    fun anEditorOpenedWhileAStaleDraftIsBeingDroppedWritesAfterTheDrop() = runTest {
        val drafts = FakeEditorDraftStore(draft(newTaskId = weekTask.id))
        drafts.clearGate = CompletableDeferred()
        val vm = viewModel(drafts)
        runCurrent()
        assertEquals(1, drafts.clearCalls, "the stale draft is being dropped")

        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        settle()
        drafts.clearGate?.complete(Unit)
        settle()

        assertEquals("Run", drafts.stored?.title, "the editor's write waited for the drop")
    }
}
