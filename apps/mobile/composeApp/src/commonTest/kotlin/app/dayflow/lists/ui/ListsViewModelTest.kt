package app.dayflow.lists.ui

import app.dayflow.lists.ListId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListTextError
import app.dayflow.lists.TripPhase
import app.dayflow.task.Category
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** [ListsViewModel] against [FakeListOperations] (AC-57 to AC-72). */
class ListsViewModelTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val tasks = FakeTaskOperations(clock)
    private val lists = FakeListOperations(clock, tasks)

    private fun TestScope.newViewModel(): ListsViewModel =
        ListsViewModel(lists, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }

    private fun TestScope.opened(kind: ListKind, vararg titles: String): Pair<ListsViewModel, ListId> {
        val id = lists.seedList("Dayflow features", kind, *titles)
        val vm = newViewModel()
        vm.openList(id)
        runCurrent()
        return vm to id
    }

    private val ListsViewModel.state get() = uiState
    private val ListsViewModel.items get() = assertNotNull(uiState.loadedDetail).items
    private val ListsViewModel.trip get() = assertNotNull(uiState.loadedDetail).trip

    // Overview

    @Test
    fun theOverviewShowsEveryListWithItsCount() = runTest {
        lists.seedList("Ideas", ListKind.LIST, "a", "b")
        lists.seedList("Groceries", ListKind.SHOPPING)

        val vm = newViewModel()

        val loaded = assertIs<ListsOverviewState.Loaded>(vm.state.lists)
        assertEquals(listOf("Ideas" to 2, "Groceries" to 0), loaded.lists.map { it.list.name to it.itemCount })
        assertEquals(ListsScreen.Overview, vm.state.screen)
    }

    @Test
    fun aFailedOverviewOffersRetry() = runTest {
        lists.failObserveLists = IllegalStateException("down")
        val vm = newViewModel()
        assertEquals(ListsOverviewState.Failed, vm.state.lists)

        lists.failObserveLists = null
        vm.retryLists()
        runCurrent()

        assertIs<ListsOverviewState.Loaded>(vm.state.lists)
    }

    @Test
    fun creatingAListTakesANameAndAKindAndOpensIt() = runTest {
        val vm = newViewModel()
        vm.openNewList()
        assertEquals(ListKind.LIST, assertNotNull(vm.state.newList).kind, "List is preselected")

        vm.updateNewListName("  Usual groceries ")
        vm.selectNewListKind(ListKind.SHOPPING)
        vm.createList()
        runCurrent()

        assertNull(vm.state.newList)
        val created = lists.storedLists.single()
        assertEquals("Usual groceries", created.name)
        assertEquals(ListKind.SHOPPING, created.kind)
        assertEquals(ListsScreen.Detail(created.id), vm.state.screen)
    }

    @Test
    fun aBlankNameStaysInTheDialogWithItsErrorAndWritesNothing() = runTest {
        val vm = newViewModel()
        vm.openNewList()
        vm.updateNewListName("   ")

        vm.createList()
        runCurrent()

        val dialog = assertNotNull(vm.state.newList)
        assertEquals(EntryProblem.Rejected(ListTextError.Blank), dialog.problem)
        assertEquals("   ", dialog.name, "the text is kept")
        assertEquals(emptyList(), lists.calls)

        vm.updateNewListName("Ok")
        assertNull(assertNotNull(vm.state.newList).problem, "the rejection clears as the user types")
    }

    @Test
    fun aTooLongNameIsRejectedInline() = runTest {
        val vm = newViewModel()
        vm.openNewList()
        vm.updateNewListName("x".repeat(201))

        vm.createList()

        assertEquals(EntryProblem.Rejected(ListTextError.TooLong(201, 200)), assertNotNull(vm.state.newList).problem)
        assertEquals(emptyList(), lists.calls)
    }

    @Test
    fun tappingCreateTwiceCreatesOneList() = runTest {
        val gate = lists.gate("createList")
        val vm = newViewModel()
        vm.openNewList()
        vm.updateNewListName("Ideas")

        vm.createList()
        vm.createList()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, lists.calls.count { it == "createList" })
        assertEquals(1, lists.storedLists.size)
    }

    @Test
    fun aStorageFailureKeepsTheDialogAndSaveTriesAgain() = runTest {
        lists.failNext("createList", IllegalStateException("down"))
        val vm = newViewModel()
        vm.openNewList()
        vm.updateNewListName("Ideas")

        vm.createList()
        runCurrent()
        assertEquals(EntryProblem.Failed, assertNotNull(vm.state.newList).problem)
        assertFalse(assertNotNull(vm.state.newList).isSaving)

        vm.createList()
        runCurrent()
        assertNull(vm.state.newList)
        assertEquals(1, lists.storedLists.size)
    }

    @Test
    fun renamingAndDeletingAListWorkFromTheOverview() = runTest {
        lists.seedList("Old", ListKind.CHECKLIST, "Passport")
        val vm = newViewModel()
        val summary = assertIs<ListsOverviewState.Loaded>(vm.state.lists).lists.single()

        vm.requestRename(summary)
        vm.updateRenameName("Packing")
        vm.saveRename()
        runCurrent()
        assertNull(vm.state.rename)
        assertEquals("Packing", lists.storedLists.single().name)

        vm.requestDeleteList(summary)
        assertEquals(DeleteListConfirmation(summary.list.id, "Old", hasTrip = false, kind = ListKind.CHECKLIST), vm.state.deleteListConfirm)
        vm.confirmDeleteList()
        runCurrent()
        assertEquals(emptyList(), lists.storedLists)
        assertEquals(ListsOverviewState.Loaded(emptyList()), vm.state.lists)
    }

    @Test
    fun deletingAListWithATripSaysTheTripIsDiscarded() = runTest {
        val (vm, id) = opened(ListKind.SHOPPING, "Bread")
        vm.startTrip()
        runCurrent()
        vm.back()
        val summary = assertIs<ListsOverviewState.Loaded>(vm.state.lists).lists.single()
        assertEquals(TripPhase.PREPARING, summary.tripPhase)

        vm.requestDeleteList(summary)

        assertTrue(assertNotNull(vm.state.deleteListConfirm).hasTrip)
        assertEquals(id, summary.list.id)
    }

    @Test
    fun theDeleteQuestionCarriesTheListsKind() = runTest {
        lists.seedList("Ideas", ListKind.LIST)
        lists.seedList("Groceries", ListKind.SHOPPING)
        val vm = newViewModel()
        val overview = assertIs<ListsOverviewState.Loaded>(vm.state.lists).lists

        overview.forEach { summary ->
            vm.requestDeleteList(summary)

            assertEquals(summary.list.kind, assertNotNull(vm.state.deleteListConfirm).kind, summary.list.name)
            vm.dismissDeleteList()
        }
    }

    // Items (AC-59, AC-61)

    @Test
    fun quickAddAppendsAnItemAndClearsTheField() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One")

        vm.updateQuickAdd("  Two ")
        vm.submitQuickAdd()
        runCurrent()

        assertEquals(listOf("One", "Two"), vm.items.map { it.title })
        assertEquals("", vm.state.quickAdd.text)
        assertFalse(vm.state.quickAdd.isSaving)
    }

    @Test
    fun rapidAddTapsCreateOneItem() = runTest {
        val (vm, _) = opened(ListKind.LIST)
        val gate = lists.gate("addItem")

        vm.updateQuickAdd("Idea")
        vm.submitQuickAdd()
        vm.submitQuickAdd()
        vm.submitQuickAdd()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, lists.calls.count { it == "addItem" })
        assertEquals(listOf("Idea"), vm.items.map { it.title })
    }

    @Test
    fun anInvalidTitleIsRejectedInlineAndTheTextIsKept() = runTest {
        val (vm, _) = opened(ListKind.LIST)

        vm.updateQuickAdd("  ")
        vm.submitQuickAdd()
        runCurrent()

        assertEquals(EntryProblem.Rejected(ListTextError.Blank), vm.state.quickAdd.problem)
        assertEquals("  ", vm.state.quickAdd.text)
        assertTrue("addItem" !in lists.calls)
    }

    @Test
    fun aFailedAddOffersRetryAndKeepsTheText() = runTest {
        val (vm, _) = opened(ListKind.LIST)
        lists.failNext("addItem", IllegalStateException("down"))
        vm.updateQuickAdd("Idea")

        vm.submitQuickAdd()
        runCurrent()

        val message = assertIs<ListsMessage.WriteFailed>(vm.state.message)
        assertEquals("Retry", ListsText.messageAction(message))
        assertEquals("Idea", vm.state.quickAdd.text)
        assertEquals(emptyList(), vm.items)

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(listOf("Idea"), vm.items.map { it.title })
        assertNull(vm.state.message)
    }

    @Test
    fun checkingAnItemMovesItToDoneAndUncheckingBringsItBack() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One", "Two")

        vm.toggleChecked(vm.items[0])
        runCurrent()
        assertEquals(listOf(true, false), vm.items.map { it.isChecked })
        assertEquals(ListItemRow.DoneHeader(1, false), listDetailRows(vm.items, ListKind.LIST, vm.state.isDoneExpanded).last())

        vm.toggleChecked(vm.items[0])
        runCurrent()
        assertEquals(listOf(false, false), vm.items.map { it.isChecked })
    }

    @Test
    fun aDoubleTapOnACheckboxWritesOnce() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One")
        val gate = lists.gate("setItemChecked")
        val shown = vm.items.single()

        vm.toggleChecked(shown)
        vm.toggleChecked(shown)
        runCurrent()
        assertTrue(vm.state.isPending(shown.id), "the row is off while its write is in flight")
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, lists.calls.count { it == "setItemChecked" })
        assertFalse(vm.state.isPending(shown.id))
        assertTrue(vm.items.single().isChecked)
    }

    @Test
    fun aFailedPreconditionIsDroppedWithoutAMessageAndFreesTheRow() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One", "Two")
        val first = vm.items[0]
        lists.failNext("moveItem", IllegalArgumentException("stale index"))

        vm.moveItem(first, 1)
        runCurrent()

        assertNull(vm.state.message, "a precondition failure is not offered as a retryable write failure")
        assertFalse(vm.state.isPending(first.id), "the row is usable again")
        vm.moveItem(first, 1)
        runCurrent()
        assertEquals(listOf("Two", "One"), vm.items.map { it.title }, "the next move is not blocked")
    }

    @Test
    fun aFailedPreconditionOfAnyRowWriteIsDroppedWithoutAMessage() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One")
        val item = vm.items.single()
        lists.failNext("setItemChecked", IllegalArgumentException("precondition"))
        lists.failNext("deleteItem", IllegalArgumentException("precondition"))

        vm.toggleChecked(item)
        runCurrent()
        assertNull(vm.state.message)
        assertFalse(vm.state.isPending(item.id))

        vm.requestDeleteItem(item)
        vm.confirmDeleteItem()
        runCurrent()
        assertNull(vm.state.message)
        assertFalse(vm.state.isPending(item.id))
    }

    @Test
    fun anyOtherFailureOfAMoveStillOffersRetry() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One", "Two")
        val first = vm.items[0]
        lists.failNext("moveItem", IllegalStateException("down"))

        vm.moveItem(first, 1)
        runCurrent()

        val message = assertIs<ListsMessage.WriteFailed>(vm.state.message)
        assertEquals("Retry", ListsText.messageAction(message))
        assertFalse(vm.state.isPending(first.id))
        vm.onMessageAction(message)
        runCurrent()
        assertEquals(listOf("Two", "One"), vm.items.map { it.title })
    }

    @Test
    fun aShoppingListHasNoCheckOff() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread")

        vm.toggleChecked(vm.items.single())
        runCurrent()

        assertTrue("setItemChecked" !in lists.calls)
    }

    @Test
    fun editingAnItemSavesTheNewTitleOrShowsTheRejection() = runTest {
        val (vm, _) = opened(ListKind.LIST, "One")

        vm.requestEditItem(vm.items.single())
        vm.updateItemEditTitle(" ")
        vm.saveItemEdit()
        assertEquals(EntryProblem.Rejected(ListTextError.Blank), assertNotNull(vm.state.itemEdit).problem)

        vm.updateItemEditTitle("Uno")
        vm.saveItemEdit()
        runCurrent()

        assertNull(vm.state.itemEdit)
        assertEquals(listOf("Uno"), vm.items.map { it.title })
    }

    @Test
    fun moveUpAndDownReorderTheItems() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A", "B", "C")

        vm.moveItem(vm.items[0], 1)
        runCurrent()

        assertEquals(listOf("B", "A", "C"), vm.items.map { it.title })
    }

    @Test
    fun deletingAnItemAsksFirstAndNamesALinkedTask() = runTest {
        val (vm, listId) = opened(ListKind.LIST, "A", "B")
        val linkedId = vm.items[1].id
        lists.scheduleItem(linkedId, Category.RANDOM, thisWeek)
        runCurrent()

        vm.requestDeleteItem(vm.items[0])
        assertEquals(false, assertNotNull(vm.state.deleteItemConfirm).isLinked)
        vm.dismissDeleteItem()
        vm.requestDeleteItem(vm.items[1])
        assertEquals(true, assertNotNull(vm.state.deleteItemConfirm).isLinked)
        vm.confirmDeleteItem()
        runCurrent()

        assertEquals(listOf("A"), vm.items.map { it.title })
        assertEquals(1, tasks.tasks.size, "the task stays")
        assertEquals(listOf("A"), lists.itemsOf(listId).map { it.title })
    }

    // Schedule as task (AC-62, AC-63)

    @Test
    fun scheduleAsTaskGoesCategoryThenWeekAndCreatesOneTask() = runTest {
        val (vm, _) = opened(ListKind.LIST, "Write roadmap", "Other idea")

        vm.requestSchedule(vm.items[0])
        assertIs<ScheduleFlow.ChooseCategory>(vm.state.schedule)
        vm.chooseScheduleCategory(Category.WORK_TASKS)
        val chooser = assertIs<ScheduleFlow.ChooseWeek>(vm.state.schedule)
        assertEquals(thisWeek, chooser.week, "starts on the current week")
        vm.moveScheduleToNextWeek()
        vm.confirmSchedule()
        runCurrent()

        assertNull(vm.state.schedule)
        val task = tasks.tasks.single()
        assertEquals("Write roadmap", task.title)
        assertEquals(Category.WORK_TASKS, task.category)
        assertEquals(thisWeek.next(), task.weekStart)
        val message = assertIs<ListsMessage.Scheduled>(vm.state.message)
        assertEquals(task.id, message.taskId)
        assertEquals(thisWeek.next(), message.week)
        assertEquals("Show", ListsText.messageAction(message))
        assertEquals(task.id, vm.items[0].link?.taskId)
        assertNull(vm.items[1].link)
        assertNull(vm.state.openTaskRequest)
    }

    @Test
    fun aCheckedItemCanBeScheduledToo() = runTest {
        val (vm, _) = opened(ListKind.LIST, "Done idea")
        vm.toggleChecked(vm.items.single())
        runCurrent()

        vm.requestSchedule(vm.items.single())

        assertIs<ScheduleFlow.ChooseCategory>(vm.state.schedule)
    }

    @Test
    fun aLinkedItemOffersNoScheduleFlow() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        lists.scheduleItem(vm.items.single().id, Category.RANDOM, thisWeek)
        runCurrent()

        vm.requestSchedule(vm.items.single())

        assertNull(vm.state.schedule)
    }

    @Test
    fun confirmingTwiceSchedulesOnce() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        val gate = lists.gate("scheduleItem")
        vm.requestSchedule(vm.items.single())
        vm.chooseScheduleCategory(Category.RANDOM)

        vm.confirmSchedule()
        vm.confirmSchedule()
        runCurrent()
        assertTrue(assertIs<ScheduleFlow.ChooseWeek>(vm.state.schedule).isBusy)
        vm.dismissSchedule()
        assertNotNull(vm.state.schedule, "a busy flow cannot be dismissed")
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, lists.scheduleRequests.size)
        assertEquals(1, tasks.tasks.size)
        assertNull(vm.state.schedule)
    }

    @Test
    fun confirmingWhileTheItemHasAnotherWriteInFlightLeavesTheSheetUsable() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        val item = vm.items.single()
        val gate = lists.gate("setItemChecked")
        vm.requestSchedule(item)
        vm.chooseScheduleCategory(Category.RANDOM)
        vm.toggleChecked(item)
        runCurrent()
        assertTrue(vm.state.isPending(item.id), "the check-off write is in flight")

        vm.confirmSchedule()
        runCurrent()

        assertFalse(assertIs<ScheduleFlow.ChooseWeek>(vm.state.schedule).isBusy, "the sheet is not stuck busy")
        assertEquals(emptyList(), lists.scheduleRequests)
        gate.complete(Unit)
        runCurrent()
        vm.confirmSchedule()
        runCurrent()

        assertEquals(1, lists.scheduleRequests.size, "once the other write ends, the same sheet schedules")
        assertEquals(1, tasks.tasks.size)
        assertNull(vm.state.schedule)
    }

    @Test
    fun cancellingTheCategorySheetSchedulesNothing() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        vm.requestSchedule(vm.items.single())

        vm.dismissSchedule()

        assertNull(vm.state.schedule)
        assertEquals(emptyList(), lists.scheduleRequests)
    }

    @Test
    fun anAlreadyScheduledItemClosesTheFlowAndAsksToOpenTheExistingTask() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        vm.requestSchedule(vm.items.single())
        vm.chooseScheduleCategory(Category.FITNESS)
        // A stale screen: another caller scheduled the item after the sheet opened.
        val existing = assertIs<app.dayflow.lists.ItemScheduled>(lists.scheduleItem(vm.items.single().id, Category.WORK_TASKS, thisWeek)).task
        runCurrent()

        vm.confirmSchedule()
        runCurrent()

        assertNull(vm.state.schedule)
        val request = assertNotNull(vm.state.openTaskRequest)
        assertEquals(existing.id, request.taskId)
        assertNull(vm.state.message, "no 'Scheduled in' message for a task that already existed")
        assertEquals(1, tasks.tasks.size, "no second task")

        vm.acknowledgeOpenTaskRequest(request.id + 1)
        assertNotNull(vm.state.openTaskRequest, "only the current request id clears it")
        vm.acknowledgeOpenTaskRequest(request.id)
        assertNull(vm.state.openTaskRequest)
    }

    @Test
    fun theOpenTaskRequestIsDroppedWhenTheFlowWasLeftBeforeTheAnswer() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        vm.requestSchedule(vm.items.single())
        vm.chooseScheduleCategory(Category.FITNESS)
        lists.scheduleItem(vm.items.single().id, Category.WORK_TASKS, thisWeek)
        runCurrent()
        val gate = lists.gate("scheduleItem")
        vm.confirmSchedule()
        runCurrent()

        vm.reset()
        gate.complete(Unit)
        runCurrent()

        assertNull(vm.state.openTaskRequest, "this flow is no longer the open one")
        assertNull(vm.state.schedule)
        assertEquals(ListsScreen.Overview, vm.state.screen)
    }

    @Test
    fun schedulingAnItemThatWasDeletedMeanwhileSaysSo() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        val id = vm.items.single().id
        vm.requestSchedule(vm.items.single())
        vm.chooseScheduleCategory(Category.RANDOM)
        lists.deleteItem(id)
        runCurrent()

        vm.confirmSchedule()
        runCurrent()

        assertNull(vm.state.schedule)
        assertEquals("This item no longer exists.", ListsText.messageText(assertNotNull(vm.state.message)))
        assertEquals(0, tasks.tasks.size)
    }

    @Test
    fun aFailedScheduleOffersRetryWhichSchedulesTheItem() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        lists.failNext("scheduleItem", IllegalStateException("down"))
        vm.requestSchedule(vm.items.single())
        vm.chooseScheduleCategory(Category.RANDOM)
        vm.confirmSchedule()
        runCurrent()

        val message = assertIs<ListsMessage.WriteFailed>(vm.state.message)
        assertEquals(0, tasks.tasks.size)

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(1, tasks.tasks.size)
        assertIs<ListsMessage.Scheduled>(vm.state.message)
    }

    // reset() (plan 003 disposition 10)

    private fun ListsViewModel.assertTransientStateCleared() {
        val s = uiState
        assertEquals(ListsScreen.Overview, s.screen)
        assertNull(s.newList)
        assertNull(s.rename)
        assertNull(s.deleteListConfirm)
        assertNull(s.itemEdit)
        assertNull(s.deleteItemConfirm)
        assertNull(s.finishTripConfirm)
        assertNull(s.schedule)
        assertEquals("", s.quickAdd.text)
        assertEquals("", s.extra.text)
        assertEquals(emptySet(), s.importSelection)
        assertNull(s.openTaskRequest)
        assertEquals(ListDetailState.Loading, s.detail)
        assertIs<ListsOverviewState.Loaded>(s.lists, "the overview stays observed")
    }

    @Test
    fun resetClosesTheScheduleFlowAndTheQuickAddAndReturnsToTheOverview() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        vm.updateQuickAdd("half typed")
        vm.requestSchedule(vm.items.single())
        vm.chooseScheduleCategory(Category.RANDOM)

        vm.reset()

        vm.assertTransientStateCleared()
    }

    @Test
    fun resetClosesEveryDialog() = runTest {
        lists.seedList("Ideas", ListKind.LIST, "A")
        val vm = newViewModel()
        val summary = assertIs<ListsOverviewState.Loaded>(vm.state.lists).lists.single()

        vm.openNewList()
        vm.reset()
        vm.assertTransientStateCleared()

        vm.requestRename(summary)
        vm.reset()
        vm.assertTransientStateCleared()

        vm.requestDeleteList(summary)
        vm.reset()
        vm.assertTransientStateCleared()

        vm.openList(summary.list.id)
        runCurrent()
        vm.requestEditItem(vm.items.single())
        vm.reset()
        vm.assertTransientStateCleared()

        vm.openList(summary.list.id)
        runCurrent()
        vm.requestDeleteItem(vm.items.single())
        vm.reset()
        vm.assertTransientStateCleared()
    }

    @Test
    fun resetClearsTheFinishQuestionAndTheExtraText() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread")
        vm.startTrip()
        runCurrent()
        vm.startShopping()
        runCurrent()
        vm.updateExtra("Coffee")
        vm.requestFinishTrip()
        assertNotNull(vm.state.finishTripConfirm)

        vm.reset()

        vm.assertTransientStateCleared()
    }

    @Test
    fun resetClearsTheImportSelectionAndLeavesTheImportScreen() = runTest {
        tasks.seed(testTask("t", title = "Bread", weekStart = thisWeek))
        val (vm, _) = opened(ListKind.LIST)
        vm.openImport()
        runCurrent()
        vm.toggleImportSelection(tasks.tasks.single())
        assertEquals(1, vm.state.importSelection.size)

        vm.reset()

        vm.assertTransientStateCleared()
    }

    @Test
    fun resetKeepsTheDataAndAListReopensWithItsItemsAndATripResumes() = runTest {
        val (vm, id) = opened(ListKind.SHOPPING, "Bread", "Eggs")
        vm.startTrip()
        runCurrent()

        vm.reset()
        vm.openList(id)
        runCurrent()

        assertEquals(listOf("Bread", "Eggs"), vm.items.map { it.title })
        assertEquals(TripPhase.PREPARING, vm.trip?.phase, "the trip comes from storage")
    }

    @Test
    fun aWriteInFlightAcrossResetOnlyPostsAMessage() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")
        val gate = lists.gate("setItemChecked")
        vm.toggleChecked(vm.items.single())
        runCurrent()

        vm.reset()
        gate.complete(Unit)
        runCurrent()

        assertEquals(ListsScreen.Overview, vm.state.screen)
        assertNull(vm.state.schedule)
        assertEquals(emptySet(), vm.state.pending)
    }

    // Navigation

    @Test
    fun backGoesFromImportToDetailToOverviewAndThenDoesNothing() = runTest {
        val (vm, id) = opened(ListKind.LIST, "A")
        vm.openImport()
        runCurrent()
        assertEquals(ListsScreen.Import(id), vm.state.screen)

        vm.back()
        assertEquals(ListsScreen.Detail(id), vm.state.screen)
        vm.back()
        assertEquals(ListsScreen.Overview, vm.state.screen)
        vm.back()
        assertEquals(ListsScreen.Overview, vm.state.screen)
    }

    @Test
    fun aMissingListShowsAMissingDetail() = runTest {
        val (vm, id) = opened(ListKind.LIST, "A")

        lists.deleteList(id)
        runCurrent()

        assertEquals(ListDetailState.Missing, vm.state.detail)
    }

    @Test
    fun aFailedDetailOffersRetry() = runTest {
        lists.failObserveList = IllegalStateException("down")
        val (vm, _) = opened(ListKind.LIST, "A")
        assertEquals(ListDetailState.Failed, vm.state.detail)

        lists.failObserveList = null
        vm.retryDetail()
        runCurrent()

        assertIs<ListDetailState.Loaded>(vm.state.detail)
    }

    // Import (AC-71)

    @Test
    fun importShowsEveryTaskNothingSelectedAndAddsTheSelectionOnce() = runTest {
        tasks.seed(
            testTask("a", title = "Bread", weekStart = thisWeek),
            testTask("b", title = "Eggs", weekStart = null, completedAt = Instant.parse("2026-12-08T10:00:00Z")),
            testTask("c", title = "Milk", weekStart = thisWeek.previous()),
        )
        val (vm, id) = opened(ListKind.LIST, "Eggs")
        vm.openImport()
        runCurrent()

        val candidates = assertIs<ImportCandidatesState.Loaded>(vm.state.importCandidates).tasks
        assertEquals(setOf("Bread", "Eggs", "Milk"), candidates.map { it.title }.toSet())
        assertEquals(emptySet(), vm.state.importSelection)
        vm.confirmImport()
        assertTrue("addFromTasks" !in lists.calls, "nothing selected, nothing to add")

        candidates.filter { it.title != "Milk" }.forEach { vm.toggleImportSelection(it) }
        val gate = lists.gate("addFromTasks")
        vm.confirmImport()
        vm.confirmImport()
        runCurrent()
        assertTrue(vm.state.isImporting)
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, lists.importRequests.size)
        assertEquals(ListsScreen.Detail(id), vm.state.screen)
        assertEquals(listOf("Eggs", "Bread"), vm.items.map { it.title })
        val message = assertIs<ListsMessage.Imported>(vm.state.message)
        assertEquals(1 to 1, message.added to message.skippedDuplicates)
        assertEquals("Added 1 item, 1 already on the list", ListsText.messageText(message))
        assertEquals(emptySet(), vm.state.importSelection)
        assertEquals(3, tasks.tasks.size, "importing changes no task")
    }

    @Test
    fun aSelectionCanBeToggledOff() = runTest {
        tasks.seed(testTask("a", title = "Bread", weekStart = thisWeek))
        val (vm, _) = opened(ListKind.LIST)
        vm.openImport()
        runCurrent()
        val task = tasks.tasks.single()

        vm.toggleImportSelection(task)
        vm.toggleImportSelection(task)

        assertEquals(emptySet(), vm.state.importSelection)
    }

    @Test
    fun importIsNotOfferedWhileATripIsActive() = runTest {
        val (vm, _) = opened(ListKind.CHECKLIST, "Passport")
        vm.startTrip()
        runCurrent()

        vm.openImport()

        assertIs<ListsScreen.Detail>(vm.state.screen)
    }

    // Trips (AC-66 to AC-70)

    @Test
    fun aTripGoesFromPreparationToShoppingToFinishAndRestoresTheList() = runTest {
        val (vm, id) = opened(ListKind.SHOPPING, "Bread", "Eggs", "Yogurt")

        vm.startTrip()
        runCurrent()
        val prepared = assertNotNull(vm.trip)
        assertEquals(TripPhase.PREPARING, prepared.phase)
        assertTrue(prepared.items.none { it.skipped })

        vm.toggleSkipped(prepared.items[2])
        runCurrent()
        assertTrue(assertNotNull(vm.trip).items[2].skipped)

        vm.updateExtra("Coffee")
        vm.submitExtra()
        runCurrent()
        assertEquals(listOf("Bread", "Eggs", "Yogurt", "Coffee"), assertNotNull(vm.trip).items.map { it.title })
        assertEquals("", vm.state.extra.text)

        vm.startShopping()
        runCurrent()
        assertEquals(TripPhase.IN_PROGRESS, assertNotNull(vm.trip).phase)
        vm.toggleBought(assertNotNull(vm.trip).items[0])
        runCurrent()
        assertTrue(assertNotNull(vm.trip).items[0].isBought)

        // Two chosen rows are still unbought (Eggs and Coffee), so Finish asks first.
        vm.requestFinishTrip()
        val confirm = assertNotNull(vm.state.finishTripConfirm)
        assertEquals(2, confirm.unboughtCount)
        assertEquals("2 items not bought.", ListsText.unboughtMessage(confirm.kind, confirm.unboughtCount))
        vm.confirmFinishTrip()
        runCurrent()

        assertNull(vm.trip)
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), vm.items.map { it.title })
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), lists.itemsOf(id).map { it.title })
    }

    @Test
    fun finishingWithEverythingBoughtDoesNotAsk() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread")
        vm.startTrip()
        runCurrent()
        vm.startShopping()
        runCurrent()
        vm.toggleBought(assertNotNull(vm.trip).items.single())
        runCurrent()

        vm.requestFinishTrip()
        runCurrent()

        assertNull(vm.state.finishTripConfirm)
        assertNull(vm.trip)
    }

    @Test
    fun aSkippedRowCannotBeBoughtAndBoughtMarksSurviveChangeItems() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread", "Yogurt")
        vm.startTrip()
        runCurrent()
        vm.toggleSkipped(assertNotNull(vm.trip).items[1])
        runCurrent()
        vm.startShopping()
        runCurrent()

        vm.toggleBought(assertNotNull(vm.trip).items[1])
        runCurrent()
        assertTrue("setTripItemBought" !in lists.calls, "a skipped row is never offered for buying")
        vm.toggleBought(assertNotNull(vm.trip).items[0])
        runCurrent()
        vm.changeItems()
        runCurrent()

        assertEquals(TripPhase.PREPARING, assertNotNull(vm.trip).phase)
        assertTrue(assertNotNull(vm.trip).items[0].isBought)
    }

    @Test
    fun skippingABoughtRowDuringPreparationClearsItsMark() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread")
        vm.startTrip()
        runCurrent()
        vm.startShopping()
        runCurrent()
        vm.toggleBought(assertNotNull(vm.trip).items.single())
        runCurrent()
        vm.changeItems()
        runCurrent()

        vm.toggleSkipped(assertNotNull(vm.trip).items.single())
        runCurrent()

        val row = assertNotNull(vm.trip).items.single()
        assertTrue(row.skipped)
        assertFalse(row.isBought)
    }

    @Test
    fun anExtraCanBeRemovedButAUsualItemCannot() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread")
        vm.startTrip()
        runCurrent()
        vm.updateExtra("Coffee")
        vm.submitExtra()
        runCurrent()
        val trip = assertNotNull(vm.trip)

        vm.removeExtra(trip.items[0])
        runCurrent()
        assertEquals(2, assertNotNull(vm.trip).items.size)
        vm.removeExtra(trip.items[1])
        runCurrent()

        assertEquals(listOf("Bread"), assertNotNull(vm.trip).items.map { it.title })
    }

    @Test
    fun rapidExtraTapsAddOneExtraAndABlankOneIsRejected() = runTest {
        val (vm, _) = opened(ListKind.CHECKLIST, "Passport")
        vm.startTrip()
        runCurrent()
        vm.updateExtra("  ")
        vm.submitExtra()
        assertEquals(EntryProblem.Rejected(ListTextError.Blank), vm.state.extra.problem)

        val gate = lists.gate("addTripExtra")
        vm.updateExtra("Umbrella")
        vm.submitExtra()
        vm.submitExtra()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, lists.calls.count { it == "addTripExtra" })
        assertEquals(listOf("Passport", "Umbrella"), assertNotNull(vm.trip).items.map { it.title })
    }

    @Test
    fun theReusableItemsAreLockedInTheUiDuringATrip() = runTest {
        val (vm, _) = opened(ListKind.SHOPPING, "Bread")
        vm.startTrip()
        runCurrent()
        val calls = lists.calls.size

        vm.updateQuickAdd("Milk")
        vm.submitQuickAdd()
        vm.requestEditItem(vm.items.single())
        vm.requestDeleteItem(vm.items.single())
        vm.moveItem(vm.items.single(), 0)
        runCurrent()

        assertNull(vm.state.itemEdit)
        assertNull(vm.state.deleteItemConfirm)
        assertEquals(calls, lists.calls.size, "no item write was attempted")
    }

    @Test
    fun startingATwiceInARowStartsOneTripAndAListWithATripOpensOnIt() = runTest {
        val (vm, id) = opened(ListKind.SHOPPING, "Bread")
        val gate = lists.gate("startTrip")

        vm.startTrip()
        vm.startTrip()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, lists.calls.count { it == "startTrip" })

        vm.reset()
        vm.openList(id)
        runCurrent()
        assertNotNull(vm.trip, "the list opens straight on its trip")
    }

    @Test
    fun aListHasNoTripToStart() = runTest {
        val (vm, _) = opened(ListKind.LIST, "A")

        vm.startTrip()
        runCurrent()

        assertTrue("startTrip" !in lists.calls)
    }
}
