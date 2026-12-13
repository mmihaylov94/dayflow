package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.TemplateItem
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Occurrence
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import app.dayflow.testing.today
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * The planner, picker and subtask shortcuts at the ViewModel (AC-TF45 to AC-TF61 minus the pure gesture rules, which
 * `PlannerGesturesTest` covers, and the pointer behaviour, which `PlannerShortcutsAcceptanceTest` proves on a device):
 *
 * - the Weekly tab and its derived flag, and `swipeToWeek` with its guards (AC-TF45, AC-TF49, AC-TF54);
 * - the compact chooser's week steps that apply only on confirmation (AC-TF53);
 * - the details page's tick announcement (AC-TF55);
 * - removing a subtask in the editor, Undo, focus requests, Save and Discard (AC-TF56 to AC-TF59);
 * - the removal list in the recoverable draft, across a killed process, and a stored checklist that emits again.
 */
class WeeklyPlannerShortcutsTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.vm(vararg seeded: Task, drafts: FakeEditorDraftStore = FakeEditorDraftStore()): WeeklyPlannerViewModel {
        tasks.seed(*seeded)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    /** A ViewModel in its own [scope], so cancelling the scope stands for the process being killed. */
    private fun TestScope.process(drafts: FakeEditorDraftStore, scope: CoroutineScope = childScope()) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope)

    private fun TestScope.childScope() =
        CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    /** Runs every pending write and restore, past one draft debounce (the ViewModel runs in backgroundScope). */
    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail: TaskDetailState get() = assertNotNull(uiState.detail)

    private fun id(value: String) = ChecklistItemId(value)

    private val WeeklyPlannerViewModel.rows: List<String> get() = editor.fields.subtasks.map { it.id.value }

    private fun WeeklyPlannerViewModel.addSubtask(text: String) = updateSubtask(editor.trailingSubtaskId, text)

    // The Weekly tab (AC-TF49)

    @Test
    fun theWeeklyTabFlagIsOnlyOnForAWeekOtherThanTheCurrentOne() = runTest {
        val vm = vm()
        assertFalse(vm.uiState.weeklyTabReturnsToCurrentWeek, "the current week")

        vm.showNextWeek()
        runCurrent()
        assertTrue(vm.uiState.weeklyTabReturnsToCurrentWeek, "another week")

        vm.showPreviousWeek()
        vm.showPreviousWeek()
        runCurrent()
        assertTrue(vm.uiState.weeklyTabReturnsToCurrentWeek, "a past week too")

        vm.showCurrentWeek()
        runCurrent()
        assertFalse(vm.uiState.weeklyTabReturnsToCurrentWeek)
    }

    @Test
    fun theFlagIsOffAwayFromWeeklyAndReturningFromAnotherTabKeepsTheViewedWeek() = runTest {
        val vm = vm()
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek

        vm.selectTab(PlannerTab.Inbox)
        assertFalse(vm.uiState.weeklyTabReturnsToCurrentWeek, "the Weekly tab is not the active tab on the Inbox")
        vm.selectTab(PlannerTab.Week)

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(viewed, vm.uiState.selectedWeek, "AC-79: coming back from the Inbox does not reset the week")
        assertTrue(vm.uiState.weeklyTabReturnsToCurrentWeek)

        vm.selectTab(PlannerTab.Profile)
        assertFalse(vm.uiState.weeklyTabReturnsToCurrentWeek)
        vm.selectTab(PlannerTab.Week)
        assertEquals(viewed, vm.uiState.selectedWeek, "nor does coming back from Profile")
    }

    @Test
    fun tappingTheActiveWeeklyTabOnAnotherWeekShowsTheCurrentWeek() = runTest {
        val vm = vm(testTask("w", weekStart = thisWeek))
        vm.showNextWeek()
        vm.showNextWeek()
        runCurrent()

        vm.selectTab(PlannerTab.Week)
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(thisWeek, vm.uiState.content.week)
        assertIs<WeekContent.Loaded>(vm.uiState.content)
        assertFalse(vm.uiState.weeklyTabReturnsToCurrentWeek)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(thisWeek, tasks.observedWeeks.last())
    }

    @Test
    fun tappingTheActiveWeeklyTabOnThePastReturnsToTheCurrentWeek() = runTest {
        val vm = vm()
        vm.showPreviousWeek()
        runCurrent()

        vm.selectTab(PlannerTab.Week)
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun tappingTheActiveWeeklyTabOnTheCurrentWeekDoesNothing() = runTest {
        val vm = vm(testTask("w", weekStart = thisWeek))
        runCurrent()
        val observed = tasks.observedWeeks.toList()
        val before = vm.uiState

        vm.selectTab(PlannerTab.Week)
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(before.destination, vm.uiState.destination)
        assertEquals(before.content, vm.uiState.content)
        assertEquals(observed, tasks.observedWeeks.toList(), "no week was observed again")
        assertNull(vm.uiState.message)
    }

    @Test
    fun theWeeklyTabIsIgnoredWithAnEditorTheDetailsPageOrADialogOpen() = runTest {
        val task = testTask("w", weekStart = thisWeek.next())
        val vm = vm(task)
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectTab(PlannerTab.Week)
        assertEquals(viewed, vm.uiState.selectedWeek, "an open editor")
        assertNotNull(vm.uiState.editor)
        vm.requestCloseEditor()

        vm.openTask(task)
        vm.selectTab(PlannerTab.Week)
        assertEquals(viewed, vm.uiState.selectedWeek, "the details page")
        assertNotNull(vm.uiState.detail)
        vm.closeDetail()

        vm.requestDelete(task)
        vm.selectTab(PlannerTab.Week)
        assertEquals(viewed, vm.uiState.selectedWeek, "the delete dialog")
        assertNotNull(vm.uiState.deleteConfirmation)
        vm.dismissDelete()

        vm.selectTab(PlannerTab.Week)
        runCurrent()
        assertEquals(thisWeek, vm.uiState.selectedWeek, "with nothing open it works again")
    }

    // swipeToWeek (AC-TF45, AC-TF54)

    @Test
    fun aSwipeLeftShowsTheNextWeekAndASwipeRightThePreviousOneExactlyOneWeekEach() = runTest {
        val vm = vm()

        vm.swipeToWeek(next = true)
        runCurrent()
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek, "one call, one week")
        assertEquals(thisWeek.next(), vm.uiState.content.week)

        vm.swipeToWeek(next = false)
        vm.swipeToWeek(next = false)
        runCurrent()
        assertEquals(thisWeek.previous(), vm.uiState.selectedWeek)
        assertEquals(thisWeek.previous(), tasks.observedWeeks.last())
    }

    @Test
    fun aSwipeLoadsTheNewWeeksTasksAndKeepsTheTabAndDestination() = runTest {
        val nextTask = testTask("n", weekStart = thisWeek.next())
        val vm = vm(nextTask)

        vm.swipeToWeek(next = true)
        runCurrent()

        val content = assertIs<WeekContent.Loaded>(vm.uiState.content)
        assertEquals(listOf(nextTask.id), content.groups.flatMap { it.tasks }.map { it.id })
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertTrue(vm.uiState.weeklyTabReturnsToCurrentWeek, "the tab now offers the way back")
    }

    @Test
    fun swipingIsIgnoredAwayFromWeekly() = runTest {
        val vm = vm()
        listOf(PlannerTab.Inbox, PlannerTab.Profile).forEach { tab ->
            vm.selectTab(tab)
            val observed = tasks.observedWeeks.toList()

            vm.swipeToWeek(next = true)
            vm.swipeToWeek(next = false)
            runCurrent()

            assertEquals(thisWeek, vm.uiState.selectedWeek, "$tab")
            assertEquals(observed, tasks.observedWeeks.toList(), "$tab")
        }
        vm.openReview()
        vm.swipeToWeek(next = true)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the review")
        vm.openHistory()
        vm.swipeToWeek(next = true)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the history")
        vm.navigateBack()
        vm.openLists()
        vm.swipeToWeek(next = false)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "Lists")
    }

    @Test
    fun swipingIsIgnoredWithAnEditorTheDetailsPageThePickerOrADialogOpen() = runTest {
        val task = testTask("w", weekStart = thisWeek)
        val vm = vm(task)
        val observed = tasks.observedWeeks.toList()

        fun assertUnmoved(what: String) {
            vm.swipeToWeek(next = true)
            vm.swipeToWeek(next = false)
            assertEquals(thisWeek, vm.uiState.selectedWeek, what)
            assertEquals(observed, tasks.observedWeeks.toList(), what)
        }

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertUnmoved("the editor")
        vm.requestCloseEditor()

        vm.openTask(task)
        assertUnmoved("the details page")
        vm.closeDetail()

        vm.openWeekPicker()
        assertNotNull(vm.uiState.weekPicker)
        assertUnmoved("the week picker")
        vm.dismissWeekPicker()

        vm.requestDelete(task)
        assertUnmoved("the delete dialog")
        vm.dismissDelete()

        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen)
        assertUnmoved("the category sheet")
        vm.dismissCategoryChooser()

        vm.swipeToWeek(next = true)
        runCurrent()
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek, "with everything closed it works")
    }

    @Test
    fun swipingIsIgnoredWhileAWeekChooserStaysOpenForARunningMove() = runTest {
        val inboxTask = testTask("i", weekStart = null)
        val vm = vm(inboxTask)
        vm.selectTab(PlannerTab.Inbox)
        vm.openScheduleChooser(inboxTask)
        tasks.moveGate = CompletableDeferred()
        vm.confirmMove()
        runCurrent()
        assertEquals(true, vm.uiState.weekChooser?.isMoving)
        vm.selectTab(PlannerTab.Week) // a running move keeps its chooser while the tab changes
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNotNull(vm.uiState.weekChooser)
        val observed = tasks.observedWeeks.toList()

        vm.swipeToWeek(next = true)
        vm.swipeToWeek(next = false)

        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(observed, tasks.observedWeeks.toList())

        tasks.moveGate?.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.weekChooser, "the move finished")
        vm.swipeToWeek(next = true)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek, "swiping works once the chooser is gone")
    }

    @Test
    fun theWeekPickerAndItsSelectionAreNotChangedBySwipesBehindIt() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.showPickerNextMonth()
        val picker = assertNotNull(vm.uiState.weekPicker)

        vm.swipeToWeek(next = true)

        assertEquals(picker, vm.uiState.weekPicker)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    // The week picker's month swipes (AC-TF51) reach the ViewModel as the month arrows' functions

    @Test
    fun oneMonthStepMovesOneMonthAndKeepsTheSelectedWeekUntilShowWeek() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        val opened = assertNotNull(vm.uiState.weekPicker)

        vm.showPickerNextMonth()
        assertEquals(opened.month.plus(1, DateTimeUnit.MONTH), assertNotNull(vm.uiState.weekPicker).month)
        assertEquals(thisWeek, assertNotNull(vm.uiState.weekPicker).selected, "browsing never selects")
        vm.showPickerPreviousMonth()
        vm.showPickerPreviousMonth()
        assertEquals(opened.month.minus(1, DateTimeUnit.MONTH), assertNotNull(vm.uiState.weekPicker).month)
        assertEquals(thisWeek, assertNotNull(vm.uiState.weekPicker).selected)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the planner behind never moves")

        vm.dismissWeekPicker()
        assertEquals(thisWeek, vm.uiState.selectedWeek, "Cancel keeps the week")
    }

    // The compact chooser's week steps apply only on confirmation (AC-TF53)

    @Test
    fun theChooserStepsOneWeekAtATimeAndMovesNothingUntilConfirmed() = runTest {
        val inboxTask = testTask("i", weekStart = null)
        val vm = vm(inboxTask)
        vm.selectTab(PlannerTab.Inbox)
        vm.openScheduleChooser(inboxTask)
        assertEquals(thisWeek, assertNotNull(vm.uiState.weekChooser).week)

        vm.moveChooserToNextWeek()
        assertEquals(thisWeek.next(), assertNotNull(vm.uiState.weekChooser).week, "one step is one week")
        vm.moveChooserToPreviousWeek()
        vm.moveChooserToPreviousWeek()
        assertEquals(thisWeek.previous(), assertNotNull(vm.uiState.weekChooser).week)
        vm.moveChooserToNextWeek()
        vm.moveChooserToNextWeek()
        vm.moveChooserToNextWeek()
        assertEquals(thisWeek.next().next(), assertNotNull(vm.uiState.weekChooser).week)

        assertEquals(0, tasks.moveCalls, "nothing is written by browsing")
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the planner behind never changes week")
        assertNull(tasks.tasks.single().weekStart)

        vm.confirmMove()
        runCurrent()

        assertEquals(
            listOf<Pair<Set<TaskId>, WeekStart?>>(setOf(inboxTask.id) to thisWeek.next().next()),
            tasks.moveRequests,
        )
        assertEquals(thisWeek.next().next(), tasks.tasks.single().weekStart)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "Show is a separate action")
    }

    @Test
    fun cancellingTheChooserAfterSwipesMovesNothing() = runTest {
        val inboxTask = testTask("i", weekStart = null)
        val vm = vm(inboxTask)
        vm.selectTab(PlannerTab.Inbox)
        vm.openScheduleChooser(inboxTask)
        vm.moveChooserToNextWeek()
        vm.moveChooserToNextWeek()

        vm.dismissWeekChooser()
        runCurrent()

        assertNull(vm.uiState.weekChooser)
        assertEquals(0, tasks.moveCalls)
        assertNull(tasks.tasks.single().weekStart)
    }

    @Test
    fun chooserStepsAreIgnoredWhileTheMoveRuns() = runTest {
        val inboxTask = testTask("i", weekStart = null)
        val vm = vm(inboxTask)
        vm.selectTab(PlannerTab.Inbox)
        vm.openScheduleChooser(inboxTask)
        vm.moveChooserToNextWeek()
        tasks.moveGate = CompletableDeferred()
        vm.confirmMove()
        runCurrent()

        vm.moveChooserToNextWeek()
        vm.moveChooserToPreviousWeek()
        vm.selectChooserWeek(thisWeek.previous())

        assertEquals(thisWeek.next(), assertNotNull(vm.uiState.weekChooser).week, "the running move keeps its week")
        tasks.moveGate?.complete(Unit)
        runCurrent()
        assertEquals(listOf<Pair<Set<TaskId>, WeekStart?>>(setOf(inboxTask.id) to thisWeek.next()), tasks.moveRequests)
    }

    // The tick announcement on the details page (AC-TF55)

    private val ticked = Instant.parse("2026-12-08T10:00:00Z")

    private fun checklistTask(items: List<ChecklistItem>, completedAt: Instant? = null): Task {
        val task = testTask("c", title = "Pack bag", weekStart = thisWeek, completedAt = completedAt)
        tasks.seedChecklistTask(task, items)
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private val WeeklyPlannerViewModel.announcement: TickAnnouncement get() = assertNotNull(detail.tickAnnouncement)

    @Test
    fun aTickThatLeavesTheParentAsItWasAnnouncesOnlyTheItem() = runTest {
        val vm = vm()
        vm.openTask(checklistTask(listOf(testChecklistItem("x1", "Passport"), testChecklistItem("x2", "Charger"))))
        runCurrent()
        assertNull(vm.detail.tickAnnouncement)

        vm.setChecklistItemChecked(id("x1"), true)
        runCurrent()

        val announcement = vm.announcement
        assertEquals("Passport", announcement.title)
        assertTrue(announcement.checked)
        assertNull(announcement.parentCompleted, "the parent did not change")
    }

    @Test
    fun theLastTickAnnouncesThatTheParentCompleted() = runTest {
        val vm = vm()
        vm.openTask(
            checklistTask(listOf(testChecklistItem("x1", "Passport"), testChecklistItem("x2", "Charger", checkedAt = ticked))),
        )
        runCurrent()

        vm.setChecklistItemChecked(id("x1"), true)
        runCurrent()

        val announcement = vm.announcement
        assertEquals("Passport", announcement.title)
        assertTrue(announcement.checked)
        assertEquals(true, announcement.parentCompleted)
        assertNotNull(vm.detail.task?.completedAt, "the parent is completed by storage")
    }

    @Test
    fun untickingAnItemOfACompletedTaskAnnouncesThatTheParentReopened() = runTest {
        val vm = vm()
        vm.openTask(
            checklistTask(
                listOf(testChecklistItem("x1", "Passport", checkedAt = ticked), testChecklistItem("x2", "Charger", checkedAt = ticked)),
                completedAt = ticked,
            ),
        )
        runCurrent()

        vm.setChecklistItemChecked(id("x2"), false)
        runCurrent()

        val announcement = vm.announcement
        assertEquals("Charger", announcement.title)
        assertFalse(announcement.checked)
        assertEquals(false, announcement.parentCompleted)
        assertNull(vm.detail.task?.completedAt)
    }

    @Test
    fun untickingAnItemOfAnUnfinishedTaskLeavesTheParentUnchanged() = runTest {
        val vm = vm()
        vm.openTask(
            checklistTask(listOf(testChecklistItem("x1", "Passport", checkedAt = ticked), testChecklistItem("x2", "Charger"))),
        )
        runCurrent()

        vm.setChecklistItemChecked(id("x1"), false)
        runCurrent()

        assertFalse(vm.announcement.checked)
        assertNull(vm.announcement.parentCompleted)
    }

    @Test
    fun eachAnnouncementHasItsOwnIdAndOnlyTheMatchingIdClearsIt() = runTest {
        val vm = vm()
        vm.openTask(checklistTask(listOf(testChecklistItem("x1", "Passport"), testChecklistItem("x2", "Charger"), testChecklistItem("x3", "Cable"))))
        runCurrent()

        vm.setChecklistItemChecked(id("x1"), true)
        runCurrent()
        val first = vm.announcement
        vm.setChecklistItemChecked(id("x2"), true)
        runCurrent()
        val second = vm.announcement

        assertNotEquals(first.id, second.id, "two ticks are two announcements")
        assertEquals("Charger", second.title)

        vm.acknowledgeTickAnnouncement(first.id)
        assertEquals(second, vm.detail.tickAnnouncement, "a stale id leaves the current announcement")
        vm.acknowledgeTickAnnouncement(second.id)
        assertNull(vm.detail.tickAnnouncement)
    }

    @Test
    fun aFailedTickAnnouncesNothingAndASecondTickOnAPendingItemIsIgnored() = runTest {
        val vm = vm()
        vm.openTask(checklistTask(listOf(testChecklistItem("x1", "Passport"), testChecklistItem("x2", "Charger"))))
        runCurrent()
        tasks.tickFailures.add(RuntimeException("disk"))

        vm.setChecklistItemChecked(id("x1"), true)
        runCurrent()

        assertNull(vm.detail.tickAnnouncement, "nothing was stored, so nothing is announced")
        assertIs<PlannerMessage.ChecklistTickFailed>(vm.uiState.message)

        tasks.tickGate = CompletableDeferred()
        vm.setChecklistItemChecked(id("x2"), true)
        runCurrent()
        val calls = tasks.tickCalls
        vm.setChecklistItemChecked(id("x2"), false) // a swipe or tap on a row with a pending tick
        runCurrent()
        assertEquals(calls, tasks.tickCalls, "the pending item ignores the second request")
        assertNull(vm.detail.tickAnnouncement, "nothing is announced before storage answers")

        tasks.tickGate?.complete(Unit)
        runCurrent()
        assertEquals("Charger", vm.announcement.title)
        assertTrue(vm.announcement.checked)
    }

    // Removing a subtask in the editor (AC-TF56 to AC-TF58)

    private val stock = testTask("s", title = "Groceries", weekStart = thisWeek)

    private fun seedStock(): List<ChecklistItem> {
        tasks.seedChecklistTask(
            stock,
            listOf(
                testChecklistItem("m5", "Milk"),
                testChecklistItem("b2", "Bread", checkedAt = ticked),
                testChecklistItem("e7", "Eggs"),
                testChecklistItem("a1", "Apples", checkedAt = ticked),
            ),
        )
        return tasks.checklistOf(stock.id)
    }

    private val stockIds = listOf("m5", "b2", "e7", "a1")

    private fun WeeklyPlannerViewModel.openStock() = startEditing(stock.copy(contentMode = TaskContentMode.CHECKLIST))

    /** The stock editor, open and loaded. */
    private fun TestScope.openedStock(drafts: FakeEditorDraftStore = FakeEditorDraftStore()): WeeklyPlannerViewModel {
        seedStock()
        val vm = vm(drafts = drafts)
        vm.openStock()
        settle()
        assertTrue(vm.editor.isChecklistLoaded)
        assertEquals(stockIds, vm.rows)
        return vm
    }

    private fun removed(id: String, title: String, index: Int, sourceListId: String? = null, sourceItemId: String? = null) =
        RemovedSubtask(ChecklistDraftItem(ChecklistItemId(id), title, sourceListId, sourceItemId), index)

    @Test
    fun removingASubtaskTakesOnlyThatRowOutOfTheEditorsListAndRecordsItsPosition() = runTest {
        val vm = openedStock()
        val original = tasks.checklistOf(stock.id)

        vm.removeSubtask(id("e7"))

        assertEquals(listOf("m5", "b2", "a1"), vm.rows)
        assertEquals(listOf(removed("e7", "Eggs", 2)), vm.editor.removedSubtasks)
        assertTrue(vm.editor.showsSubtaskUndo)
        assertTrue(vm.editor.hasUnsavedChanges)
        assertEquals(0, tasks.editCalls, "removing writes nothing")
        assertEquals(original, tasks.checklistOf(stock.id), "the saved checklist is untouched")
        assertEquals(TaskContentMode.CHECKLIST, vm.editor.fields.contentMode)
    }

    @Test
    fun theLatestRemovalIsLastAndEachKeepsItsOwnIndex() = runTest {
        val vm = openedStock()

        vm.removeSubtask(id("e7"))
        vm.removeSubtask(id("m5"))
        vm.removeSubtask(id("a1"))

        assertEquals(listOf("b2"), vm.rows)
        assertEquals(
            listOf(removed("e7", "Eggs", 2), removed("m5", "Milk", 0), removed("a1", "Apples", 1)),
            vm.editor.removedSubtasks,
            "the last entry is the latest removal; the index is the position when it was removed",
        )
    }

    @Test
    fun removeIsIgnoredForTheTrailingFieldAndForAnUnknownId() = runTest {
        val vm = openedStock()
        val trailing = vm.editor.trailingSubtaskId

        vm.removeSubtask(trailing)
        vm.removeSubtask(id("nope"))

        assertEquals(stockIds, vm.rows)
        assertEquals(emptyList(), vm.editor.removedSubtasks)
        assertFalse(vm.editor.showsSubtaskUndo)
        assertEquals(trailing, vm.editor.trailingSubtaskId)
        assertNull(vm.editor.subtaskFocusRequest)
    }

    @Test
    fun removeAndUndoAreIgnoredWhileTheChecklistIsLoadingOrFailedToLoad() = runTest {
        seedStock()
        val vm = vm()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        settle()
        assertFalse(vm.editor.isChecklistLoaded)

        vm.removeSubtask(id("m5"))
        vm.undoSubtaskRemoval()
        assertEquals(emptyList(), vm.editor.removedSubtasks, "loading")
        assertEquals(0, vm.editor.fields.subtasks.size, "the rows are unknown while loading")
        assertFalse(vm.editor.showsSubtaskUndo)

        vm.requestCloseEditor()
        vm.confirmDiscard()
        tasks.checklistLoadGate = null
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.openStock()
        settle()
        assertTrue(vm.editor.checklistLoadFailed)

        vm.removeSubtask(id("m5"))
        assertEquals(emptyList(), vm.editor.removedSubtasks, "failed to load")
        assertFalse(vm.editor.showsSubtaskUndo)
    }

    @Test
    fun removeAndUndoAreIgnoredWhileTheEditorIsSaving() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("e7"))
        tasks.saveGate = CompletableDeferred()
        vm.save()
        runCurrent()
        assertTrue(vm.editor.isSaving)

        vm.removeSubtask(id("m5"))
        vm.undoSubtaskRemoval()

        assertEquals(listOf("m5", "b2", "a1"), vm.rows)
        assertEquals(listOf(removed("e7", "Eggs", 2)), vm.editor.removedSubtasks)
        tasks.saveGate?.complete(Unit)
        settle()
    }

    @Test
    fun theUndoBarShowsOnlyForSubtasksModeAfterTheChecklistLoaded() = runTest {
        val vm = openedStock()
        assertFalse(vm.editor.showsSubtaskUndo, "nothing was removed")

        vm.removeSubtask(id("b2"))
        assertTrue(vm.editor.showsSubtaskUndo)

        vm.selectContentMode(TaskContentMode.NOTES)
        assertFalse(vm.editor.showsSubtaskUndo, "the bar belongs to the Subtasks mode")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        assertTrue(vm.editor.showsSubtaskUndo)

        vm.undoSubtaskRemoval()
        assertFalse(vm.editor.showsSubtaskUndo, "nothing is left to undo")
    }

    @Test
    fun undoPutsTheLatestRemovalBackAtItsPositionWithItsIdAndCheckedState() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2")) // a checked stored item at index 1

        vm.undoSubtaskRemoval()

        assertEquals(stockIds, vm.rows)
        assertEquals("Bread", vm.editor.fields.subtasks[1].title)
        assertTrue(vm.editor.isItemChecked(id("b2")), "the checked state is the stored item's")
        assertTrue(vm.editor.isStoredItem(id("b2")))
        assertEquals(emptyList(), vm.editor.removedSubtasks)
        assertFalse(vm.editor.showsSubtaskUndo)
        assertFalse(vm.editor.hasUnsavedChanges, "back to the opened state")
    }

    @Test
    fun repeatedUndoRestoresEarlierRemovalsInReverseOrderEachAtItsOwnIndex() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("e7"))
        vm.removeSubtask(id("m5"))
        vm.removeSubtask(id("a1"))
        assertEquals(listOf("b2"), vm.rows)

        vm.undoSubtaskRemoval()
        assertEquals(listOf("b2", "a1"), vm.rows, "the latest, Apples, first")
        vm.undoSubtaskRemoval()
        assertEquals(listOf("m5", "b2", "a1"), vm.rows)
        vm.undoSubtaskRemoval()
        assertEquals(stockIds, vm.rows)
        assertFalse(vm.editor.showsSubtaskUndo)

        vm.undoSubtaskRemoval() // nothing left: ignored
        assertEquals(stockIds, vm.rows)
        assertFalse(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun undoKeepsTheTemplateSourceAndTheIdOfTheRemovedRow() = runTest {
        val tripList = ListId("trip")
        tasks.setTemplates(
            listOf(
                ChecklistTemplate(
                    tripList,
                    "Trip",
                    listOf(TemplateItem(ListItemId("p"), "Passport"), TemplateItem(ListItemId("c"), "Charger"), TemplateItem(ListItemId("a"), "Adapter")),
                ),
            ),
        )
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.openTemplatePicker()
        vm.confirmTemplatePicker()
        val before = vm.editor.fields.subtasks
        assertEquals(listOf("Passport", "Charger", "Adapter"), before.map { it.title })
        val charger = before[1]
        assertEquals("c", charger.sourceItemId)

        vm.removeSubtask(charger.id)
        assertEquals(listOf(RemovedSubtask(charger, 1)), vm.editor.removedSubtasks)
        vm.undoSubtaskRemoval()

        assertEquals(before, vm.editor.fields.subtasks, "same id, title and template source at the same index")
    }

    @Test
    fun undoCoercesAnIndexBeyondTheCurrentRowsToTheEnd() = runTest {
        val drafts = FakeEditorDraftStore(
            draft(
                targetTaskId = null,
                items = listOf(ChecklistDraftItem(id("x1"), "Only")),
                removedItems = listOf(RemovedSubtask(ChecklistDraftItem(id("x9"), "Far"), 9)),
            ),
        )
        val vm = process(drafts)
        settle()
        assertEquals(listOf("x1"), vm.rows)

        vm.undoSubtaskRemoval()

        assertEquals(listOf("x1", "x9"), vm.rows, "limited to the number of rows")
    }

    @Test
    fun aRemovedBlankRowComesBackBlankWithTheSameId() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Milk")
        val milk = vm.editor.fields.subtasks.single().id
        vm.updateSubtask(milk, "") // a cleared row stays until Save

        vm.removeSubtask(milk)
        assertEquals(emptyList(), vm.editor.fields.subtasks)
        vm.undoSubtaskRemoval()

        assertEquals(listOf(milk), vm.editor.fields.subtasks.map { it.id })
        assertEquals("", vm.editor.fields.subtasks.single().title)
        // The request carries the stored (blank) title; the screen speaks it through PlannerText.subtaskRestored.
        val restored = assertNotNull(vm.editor.subtaskFocusRequest?.restoredTitle)
        assertEquals("", restored)
        assertEquals("Subtask 1 restored", PlannerText.subtaskRestored(restored, 1), "a blank title is spoken as 'Subtask n'")
    }

    // Focus after removal and Undo (AC-TF57, AC-TF58)

    private val WeeklyPlannerViewModel.focus: SubtaskFocusRequest get() = assertNotNull(editor.subtaskFocusRequest)

    @Test
    fun afterARemovalFocusGoesToTheNextRowsTrashButton() = runTest {
        val vm = openedStock()

        vm.removeSubtask(id("b2"))

        assertEquals(SubtaskFocusTarget.RemoveButton(id("e7")), vm.focus.target)
        assertNull(vm.focus.restoredTitle)
    }

    @Test
    fun afterRemovingTheLastRowFocusGoesToThePreviousRowsTrashButton() = runTest {
        val vm = openedStock()

        vm.removeSubtask(id("a1"))

        assertEquals(SubtaskFocusTarget.RemoveButton(id("e7")), vm.focus.target)
    }

    @Test
    fun afterRemovingTheOnlyRowFocusGoesToUndo() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Milk")
        val milk = vm.editor.fields.subtasks.single().id

        vm.removeSubtask(milk)

        assertEquals(SubtaskFocusTarget.Undo, vm.focus.target)
    }

    @Test
    fun afterUndoFocusGoesToTheRestoredRowsTrashButtonWithItsSpokenName() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))

        vm.undoSubtaskRemoval()

        assertEquals(SubtaskFocusTarget.RemoveButton(id("b2")), vm.focus.target)
        assertEquals("Bread", vm.focus.restoredTitle)
    }

    @Test
    fun everyFocusRequestHasItsOwnIdAndOnlyTheMatchingIdClearsIt() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("m5"))
        val first = vm.focus
        vm.removeSubtask(id("b2"))
        val second = vm.focus

        assertNotEquals(first.id, second.id)
        vm.acknowledgeSubtaskFocus(first.id)
        assertEquals(second, vm.editor.subtaskFocusRequest, "a stale id leaves the request")
        vm.acknowledgeSubtaskFocus(second.id)
        assertNull(vm.editor.subtaskFocusRequest)
    }

    @Test
    fun aFocusRequestIsNotAnUnsavedChange() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = openedStock(drafts)
        vm.removeSubtask(id("b2"))
        vm.undoSubtaskRemoval()
        assertNotNull(vm.editor.subtaskFocusRequest)

        assertFalse(vm.editor.hasUnsavedChanges)
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)
    }

    // Cancel, Save and Discard (AC-TF58, AC-TF59)

    @Test
    fun cancelAfterRemovingAndUndoingClosesWithoutAsking() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.undoSubtaskRemoval()

        vm.requestCloseEditor()

        assertNull(vm.uiState.editor)
    }

    @Test
    fun cancelAfterARemovalAsksAndDiscardLeavesTheSavedChecklistUnchanged() = runTest {
        val drafts = FakeEditorDraftStore()
        val original = seedStock()
        val vm = vm(drafts = drafts)
        vm.openStock()
        settle()
        vm.removeSubtask(id("b2"))
        vm.removeSubtask(id("m5"))
        settle()
        assertNotNull(drafts.stored)

        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard, "removals are unsaved changes")
        assertEquals(2, vm.editor.removedSubtasks.size)
        vm.confirmDiscard()
        settle()

        assertNull(vm.uiState.editor)
        assertEquals(original, tasks.checklistOf(stock.id), "ids, titles, order and ticks are unchanged")
        assertEquals(0, tasks.editCalls)
        assertNull(drafts.stored, "Discard clears the draft with its removals")
    }

    @Test
    fun saveCommitsTheRemovalsAndKeepsEverythingElse() = runTest {
        val drafts = FakeEditorDraftStore()
        seedStock()
        val vm = vm(drafts = drafts)
        vm.openStock()
        settle()
        vm.removeSubtask(id("b2")) // a checked item
        vm.removeSubtask(id("e7"))
        settle()

        vm.save()
        settle()

        assertNull(vm.uiState.editor, "saved")
        val stored = tasks.checklistOf(stock.id)
        assertEquals(listOf("m5", "a1"), stored.map { it.id.value })
        assertEquals(listOf("Milk", "Apples"), stored.map { it.title })
        assertEquals(
            listOf(Triple("m5", "Milk", false), Triple("a1", "Apples", true)),
            stored.map { Triple(it.id.value, it.title, it.isChecked) },
            "the kept items keep their ticks",
        )
        assertEquals(listOf("m5", "a1"), tasks.savedDrafts.last().checklist.map { it.id.value })
        assertNull(drafts.stored)
    }

    @Test
    fun savingARecurringTasksRemovalStillAsksWhichOccurrencesChange() = runTest {
        val recurring = testTask(
            "r",
            title = "Water plants",
            weekStart = thisWeek,
            dueDate = LocalDate(2026, 12, 9),
            occurrence = Occurrence(SeriesId("series-x"), LocalDate(2026, 12, 9), RepeatRule.WEEKLY, null),
        )
        tasks.seedChecklistTask(recurring, listOf(testChecklistItem("r1", "Fill can"), testChecklistItem("r2", "Pour")))
        val vm = vm()
        vm.startEditing(recurring.copy(contentMode = TaskContentMode.CHECKLIST))
        settle()
        vm.removeSubtask(id("r1"))

        vm.save()
        settle()

        assertEquals(ScopePrompt(allowThisOccurrence = true), vm.editor.scopePrompt, "a removal is a change to the series' content")
        assertEquals(0, tasks.editCalls)
        assertEquals(listOf("r1", "r2"), tasks.checklistOf(recurring.id).map { it.id.value })

        vm.chooseSaveScope(ChangeScope.THIS_OCCURRENCE)
        settle()

        assertNull(vm.uiState.editor)
        assertEquals(listOf("r2"), tasks.checklistOf(recurring.id).map { it.id.value })
    }

    @Test
    fun aFailedSaveKeepsTheRemovalsAndTheRowsAndUndoStillWorks() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.removeSubtask(id("e7"))
        tasks.saveFailures.add(RuntimeException("disk"))

        vm.save()
        settle()

        assertEquals(SaveFailure.STORAGE_ERROR, vm.editor.failure)
        assertEquals(listOf("m5", "a1"), vm.rows)
        assertEquals(listOf(removed("b2", "Bread", 1), removed("e7", "Eggs", 1)), vm.editor.removedSubtasks)
        assertTrue(vm.editor.showsSubtaskUndo)
        assertEquals(stockIds, tasks.checklistOf(stock.id).map { it.id.value }, "nothing was stored")

        vm.undoSubtaskRemoval()
        assertEquals(listOf("m5", "e7", "a1"), vm.rows)
        vm.save()
        settle()
        assertNull(vm.uiState.editor)
        assertEquals(listOf("m5", "e7", "a1"), tasks.checklistOf(stock.id).map { it.id.value }, "the retry stores the current rows")
    }

    // Every way of closing the editor clears the list (AC-TF59)

    private fun WeeklyPlannerViewModel.assertAFreshEditorHasNoRemovals(what: String) {
        startNewTask(TestCategories.WORK_TASKS.id)
        assertEquals(emptyList(), editor.removedSubtasks, what)
        assertFalse(editor.showsSubtaskUndo, what)
        assertNull(editor.subtaskFocusRequest, what)
    }

    @Test
    fun savingClearsTheRemovals() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.save()
        settle()
        assertNull(vm.uiState.editor)

        vm.assertAFreshEditorHasNoRemovals("after Save")
    }

    @Test
    fun discardingClearsTheRemovalsAndTheNextEditorOfTheSameTaskStartsClean() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.requestCloseEditor()
        vm.confirmDiscard()
        assertNull(vm.uiState.editor)

        vm.openStock()
        settle()

        assertEquals(emptyList(), vm.editor.removedSubtasks)
        assertFalse(vm.editor.showsSubtaskUndo)
        assertEquals(stockIds, vm.rows, "the saved checklist is shown again in full")
    }

    @Test
    fun backWithNoChangesClearsTheRemovals() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.undoSubtaskRemoval()
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)

        vm.assertAFreshEditorHasNoRemovals("after Back")
    }

    @Test
    fun deletingTheTaskFromTheEditorClearsTheRemovals() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        settle()
        assertNull(vm.uiState.editor)

        vm.assertAFreshEditorHasNoRemovals("after Delete")
    }

    @Test
    fun aReminderTapKeepsTheRemovalsWhileEditingContinuesAndClearsThemOnceDiscarded() = runTest {
        val other = testTask("o", title = "Other", weekStart = thisWeek)
        tasks.seed(other)
        val vm = openedStock()
        vm.removeSubtask(id("b2"))

        vm.openTaskFromReminder(other.id)
        runCurrent()
        assertTrue(vm.editor.isConfirmingDiscard)
        vm.dismissDiscardPrompt()
        assertEquals(listOf(removed("b2", "Bread", 1)), vm.editor.removedSubtasks, "Keep editing keeps the removal")
        assertTrue(vm.editor.showsSubtaskUndo)

        vm.openTaskFromReminder(other.id)
        runCurrent()
        vm.confirmDiscard()
        settle()
        assertNull(vm.uiState.editor)
        assertEquals(other.id, vm.detail.taskId)

        vm.editFromDetail()
        assertEquals(emptyList(), vm.editor.removedSubtasks)
        assertEquals(EditorTarget.Existing(other.id), vm.editor.target)
    }

    @Test
    fun anEditorOnAnotherTaskNeverSeesTheRemovalsOfAnEarlierOne() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("m5"))
        vm.requestCloseEditor()
        vm.confirmDiscard()
        val second = testTask("two", title = "Second", weekStart = thisWeek)
        tasks.seedChecklistTask(second, listOf(testChecklistItem("s1", "One"), testChecklistItem("s2", "Two")))

        vm.startEditing(second.copy(contentMode = TaskContentMode.CHECKLIST))
        settle()

        assertEquals(listOf("s1", "s2"), vm.rows)
        assertEquals(emptyList(), vm.editor.removedSubtasks)
    }

    // The removal list in the recoverable draft (AC-TF59)

    private fun draft(
        targetTaskId: TaskId? = stock.id,
        newTaskId: TaskId? = if (targetTaskId == null) TaskId("new-1") else null,
        items: List<ChecklistDraftItem> = emptyList(),
        removedItems: List<RemovedSubtask> = emptyList(),
        contentMode: TaskContentMode = TaskContentMode.CHECKLIST,
        checklistPending: Boolean = false,
    ) = EditorDraft(
        targetTaskId = targetTaskId,
        newTaskId = newTaskId,
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = thisWeek,
        title = "Groceries",
        category = TestCategories.WORK_TASKS.id,
        notes = "",
        contentMode = contentMode,
        weekStart = thisWeek,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = TestCategories.WORK_TASKS.id,
        initialWeekStart = thisWeek,
        updatedAt = Instant.parse("2026-12-09T08:00:00Z"),
        items = items,
        checklistPending = checklistPending,
        removedItems = removedItems,
    )

    @Test
    fun theDraftCarriesTheRemovalsInStackOrderAndTheRemainingRows() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = openedStock(drafts)

        vm.removeSubtask(id("e7"))
        vm.removeSubtask(id("m5"))
        settle()

        val stored = assertNotNull(drafts.stored, "a removal schedules a draft write")
        assertEquals(listOf(removed("e7", "Eggs", 2), removed("m5", "Milk", 0)), stored.removedItems)
        assertEquals(listOf("b2", "a1"), stored.items.map { it.id.value })
        assertFalse(stored.checklistPending)

        vm.undoSubtaskRemoval()
        settle()
        assertEquals(listOf(removed("e7", "Eggs", 2)), assertNotNull(drafts.stored).removedItems, "Undo updates the draft")
        assertEquals(listOf("m5", "b2", "a1"), drafts.stored?.items?.map { it.id.value })
    }

    @Test
    fun aFlushWritesTheRemovalsAtOnce() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = openedStock(drafts)
        vm.removeSubtask(id("b2"))

        vm.flushDraft()
        runCurrent()

        assertEquals(listOf(removed("b2", "Bread", 1)), drafts.stored?.removedItems)
    }

    @Test
    fun aDraftWhoseChecklistIsStillLoadingStoresNoRemovalsAndTheEditorCannotRemove() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        val vm = vm(drafts = drafts)
        tasks.checklistLoadGate = CompletableDeferred()
        vm.openStock()
        settle()

        vm.removeSubtask(id("m5"))
        vm.flushDraft()
        runCurrent()

        assertEquals(true, drafts.stored?.checklistPending, "the draft is written pending")
        assertEquals(emptyList(), drafts.stored?.removedItems)
        assertEquals(emptyList(), drafts.stored?.items)
        assertEquals(emptyList(), vm.editor.removedSubtasks)
    }

    @Test
    fun aPendingDraftCannotHoldRemovals() {
        assertFailsWith<IllegalArgumentException> {
            draft(checklistPending = true, removedItems = listOf(removed("e7", "Eggs", 2)))
        }
        draft(checklistPending = true) // a pending draft with none is fine
        draft(removedItems = listOf(removed("e7", "Eggs", 2))) // so is a complete one
    }

    /** The first process: Milk, Bread and Eggs removed in that order is not needed; Bread then Eggs is. */
    private fun TestScope.removeBreadAndEggsThenKill(drafts: FakeEditorDraftStore) {
        val first = childScope()
        val vm = process(drafts, first)
        runCurrent()
        vm.openStock()
        settle()
        vm.removeSubtask(id("b2"))
        vm.removeSubtask(id("e7"))
        vm.flushDraft()
        settle()
        assertEquals(listOf(removed("b2", "Bread", 1), removed("e7", "Eggs", 1)), drafts.stored?.removedItems)
        first.cancel() // the process dies
    }

    @Test
    fun undoAfterTheProcessWasKilledRestoresPositionIdAndCheckedState() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        removeBreadAndEggsThenKill(drafts)

        val restarted = process(drafts)
        settle()

        assertTrue(restarted.editor.isRestored)
        assertTrue(restarted.editor.isChecklistLoaded)
        assertEquals(listOf("m5", "a1"), restarted.rows)
        assertEquals(listOf(removed("b2", "Bread", 1), removed("e7", "Eggs", 1)), restarted.editor.removedSubtasks)
        assertTrue(restarted.editor.showsSubtaskUndo)
        assertTrue(restarted.editor.isItemChecked(id("b2")), "the removed Bread is still ticked in storage")

        restarted.undoSubtaskRemoval()
        assertEquals(listOf("m5", "e7", "a1"), restarted.rows)
        restarted.undoSubtaskRemoval()
        assertEquals(stockIds, restarted.rows)
        assertEquals("Bread", restarted.editor.fields.subtasks[1].title)
        assertTrue(restarted.editor.isItemChecked(id("b2")), "checked state after recovery")
        assertTrue(restarted.editor.isStoredItem(id("b2")))
        assertFalse(restarted.editor.isItemChecked(id("e7")))
        assertFalse(restarted.editor.hasUnsavedChanges, "back to how it was opened")

        restarted.requestCloseEditor()
        assertNull(restarted.uiState.editor, "Cancel closes without asking")
    }

    @Test
    fun saveAfterRecoveryCommitsTheRemovals() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        removeBreadAndEggsThenKill(drafts)
        val restarted = process(drafts)
        settle()

        restarted.save()
        settle()

        assertNull(restarted.uiState.editor)
        assertEquals(
            listOf(Triple("m5", "Milk", false), Triple("a1", "Apples", true)),
            tasks.checklistOf(stock.id).map { Triple(it.id.value, it.title, it.isChecked) },
        )
        assertNull(drafts.stored)
    }

    @Test
    fun discardAfterRecoveryLeavesTheSavedChecklistUnchanged() = runTest {
        val original = seedStock()
        val drafts = FakeEditorDraftStore()
        removeBreadAndEggsThenKill(drafts)
        val restarted = process(drafts)
        settle()

        restarted.requestCloseEditor()
        assertTrue(restarted.editor.isConfirmingDiscard)
        restarted.confirmDiscard()
        settle()

        assertNull(restarted.uiState.editor)
        assertEquals(original, tasks.checklistOf(stock.id), "ids, titles, order and ticks are unchanged")
        assertEquals(0, tasks.editCalls)
        assertNull(drafts.stored)
        restarted.assertAFreshEditorHasNoRemovals("after Discard of a recovered editor")
    }

    @Test
    fun aRowDeletedElsewhereComesBackAsANewUncheckedItemAfterRecovery() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        removeBreadAndEggsThenKill(drafts)
        // Meanwhile Bread is deleted from the stored checklist elsewhere.
        tasks.editTask(
            stock.id,
            TaskDraft(
                title = "Groceries",
                categoryId = TestCategories.WORK_TASKS.id,
                notes = null,
                weekStart = thisWeek,
                contentMode = TaskContentMode.CHECKLIST,
                checklist = listOf(
                    ChecklistDraftItem(id("m5"), "Milk"),
                    ChecklistDraftItem(id("e7"), "Eggs"),
                    ChecklistDraftItem(id("a1"), "Apples"),
                ),
            ),
            ChangeScope.THIS_OCCURRENCE,
            clock.today(),
        )
        val restarted = process(drafts)
        settle()

        restarted.undoSubtaskRemoval()
        restarted.undoSubtaskRemoval()

        assertEquals(listOf("m5", "b2", "e7", "a1"), restarted.rows, "the id and position come back")
        assertFalse(restarted.editor.isStoredItem(id("b2")), "it is no longer a stored item")
        assertFalse(restarted.editor.isItemChecked(id("b2")), "so it is a new unchecked item")

        restarted.save()
        settle()
        val stored = tasks.checklistOf(stock.id)
        assertEquals(listOf("m5", "b2", "e7", "a1"), stored.map { it.id.value })
        assertFalse(stored.first { it.id.value == "b2" }.isChecked)
    }

    @Test
    fun aRecoveredDraftWhoseChecklistIsStillLoadingKeepsItsRemovalsHiddenAndSafe() = runTest {
        seedStock()
        val drafts = FakeEditorDraftStore()
        removeBreadAndEggsThenKill(drafts)
        val written = assertNotNull(drafts.stored).removedItems
        tasks.checklistLoadGate = CompletableDeferred()
        val restarted = process(drafts)
        settle()

        assertFalse(restarted.editor.isChecklistLoaded)
        assertEquals(written, restarted.editor.removedSubtasks, "the restored list is not dropped while loading")
        assertFalse(restarted.editor.showsSubtaskUndo, "the bar waits for the load")
        restarted.removeSubtask(id("m5"))
        restarted.undoSubtaskRemoval()
        assertEquals(listOf("m5", "a1"), restarted.rows, "removal and Undo are ignored until the checklist has loaded")
        assertEquals(written, restarted.editor.removedSubtasks)

        restarted.flushDraft()
        runCurrent()
        assertEquals(written, drafts.stored?.removedItems, "a draft written meanwhile keeps the removals")
        assertEquals(false, drafts.stored?.checklistPending)

        tasks.checklistLoadGate?.complete(Unit)
        settle()
        assertTrue(restarted.editor.isChecklistLoaded)
        assertTrue(restarted.editor.showsSubtaskUndo)
        restarted.undoSubtaskRemoval()
        assertEquals(listOf("m5", "e7", "a1"), restarted.rows)
    }

    @Test
    fun aNewTasksRemovedSubtaskSurvivesTheProcessBeingKilled() = runTest {
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = process(drafts, first)
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Passport")
        vm.addSubtask("Charger")
        vm.addSubtask("Adapter")
        val (passport, charger, adapter) = vm.editor.fields.subtasks
        vm.removeSubtask(charger.id)
        vm.flushDraft()
        settle()
        first.cancel()

        val restarted = process(drafts)
        settle()

        assertEquals(listOf(passport.id, adapter.id), restarted.editor.fields.subtasks.map { it.id })
        assertEquals(listOf(RemovedSubtask(charger, 1)), restarted.editor.removedSubtasks)
        assertTrue(restarted.editor.showsSubtaskUndo)
        restarted.undoSubtaskRemoval()
        assertEquals(listOf(passport, charger, adapter), restarted.editor.fields.subtasks)

        restarted.save()
        settle()
        val created = tasks.tasks.single()
        assertEquals(listOf(passport.id, charger.id, adapter.id), tasks.checklistOf(created.id).map { it.id })
        assertNull(drafts.stored)
    }

    // A stored checklist that emits again while removals are pending (AC-TF59, observeChecklist)

    @Test
    fun aStoredChecklistEmittingAgainKeepsTheRemovalsTheRowsAndUndo() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))
        vm.removeSubtask(id("e7"))
        val removals = vm.editor.removedSubtasks

        // A tick elsewhere (the details page, another device in time) makes the stored checklist emit again.
        tasks.setChecklistItemChecked(id("m5"), true)
        runCurrent()

        assertTrue(vm.editor.isItemChecked(id("m5")), "the emission reached the editor")
        assertEquals(listOf("m5", "a1"), vm.rows, "removed rows do not come back")
        assertEquals(removals, vm.editor.removedSubtasks, "and the list is not cleared")
        assertTrue(vm.editor.showsSubtaskUndo)
        assertTrue(vm.editor.hasUnsavedChanges)

        vm.undoSubtaskRemoval()
        vm.undoSubtaskRemoval()
        assertEquals(stockIds, vm.rows)
    }

    @Test
    fun theCheckedStateOfARemovedStoredItemFollowsStorageNotTheRemoval() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("e7"))
        assertFalse(vm.editor.isItemChecked(id("e7")))

        tasks.setChecklistItemChecked(id("e7"), true) // ticked elsewhere while it was removed here
        runCurrent()
        vm.undoSubtaskRemoval()

        assertEquals(stockIds, vm.rows)
        assertTrue(vm.editor.isItemChecked(id("e7")), "Undo shows what storage holds")
    }

    @Test
    fun aStoredItemDeletedElsewhereWhileRemovedComesBackAsAnUncheckedNewRow() = runTest {
        val vm = openedStock()
        vm.removeSubtask(id("b2"))

        tasks.editTask(
            stock.id,
            TaskDraft(
                title = "Groceries",
                categoryId = TestCategories.WORK_TASKS.id,
                notes = null,
                weekStart = thisWeek,
                contentMode = TaskContentMode.CHECKLIST,
                checklist = listOf(ChecklistDraftItem(id("m5"), "Milk"), ChecklistDraftItem(id("e7"), "Eggs"), ChecklistDraftItem(id("a1"), "Apples")),
            ),
            ChangeScope.THIS_OCCURRENCE,
            clock.today(),
        )
        runCurrent()
        assertEquals(listOf(removed("b2", "Bread", 1)), vm.editor.removedSubtasks)

        vm.undoSubtaskRemoval()

        assertEquals(stockIds, vm.rows)
        assertFalse(vm.editor.isStoredItem(id("b2")))
        assertFalse(vm.editor.isItemChecked(id("b2")))
    }
}
