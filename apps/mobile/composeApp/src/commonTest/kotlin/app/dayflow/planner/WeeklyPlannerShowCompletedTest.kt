package app.dayflow.planner

import app.dayflow.task.CompletionFilter
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * Show completed at ViewModel level (V2 section 3, AC-CS34 to AC-CS39 and AC-CS53): one stored preference, on by default,
 * that hides completed rows in Weekly's groups and the Backlog only; counts, the due overview, History and Review are
 * unchanged, and it writes no task data.
 */
class WeeklyPlannerShowCompletedTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val preferences = FakePlannerPreferences()
    private val done = Instant.parse("2026-12-08T09:00:00Z")

    private fun TestScope.newViewModel() = WeeklyPlannerViewModel(
        tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), preferences, backgroundScope,
    ).also { runCurrent() }

    private fun WeeklyPlannerViewModel.rows() = uiState.plannerRows()

    private fun WeeklyPlannerViewModel.isRowShown(id: String) = rows().rowIndexOf(app.dayflow.task.TaskId(id)) != null

    private fun WeeklyPlannerViewModel.header(category: app.dayflow.task.Category) =
        rows().filterIsInstance<PlannerRow.Header>().single { it.category == category }

    private fun WeeklyPlannerViewModel.backlogRows(expanded: Boolean = true) =
        inboxRows(uiState.inbox.loadedTasks, isCompletedExpanded = expanded, showCompleted = uiState.showCompleted)

    private fun stored(id: String) = tasks.tasks.single { it.id.value == id }

    private fun checklist(id: String, vararg open: Boolean, week: app.dayflow.task.WeekStart? = thisWeek, completed: Boolean = false): Task {
        val task = testTask(id, title = "Task $id", weekStart = week, completedAt = done.takeIf { completed })
        tasks.seedChecklistTask(task, open.mapIndexed { i, isOpen -> testChecklistItem("$id-$i", "Item $i", checkedAt = done.takeIf { !isOpen }) })
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun seedMixedWeek() {
        tasks.seed(
            testTask("open", category = TestCategories.WORK_TASKS, weekStart = thisWeek),
            testTask("fin", category = TestCategories.WORK_TASKS, weekStart = thisWeek, completedAt = done),
            testTask("only-fin", category = TestCategories.FITNESS, weekStart = thisWeek, completedAt = done),
        )
    }

    @Test
    fun showCompletedIsOnByDefaultAndCompletedRowsShow() = runTest {
        seedMixedWeek()
        val vm = newViewModel()

        assertTrue(vm.uiState.showCompleted)
        assertTrue(vm.isRowShown("open") && vm.isRowShown("fin") && vm.isRowShown("only-fin"))
    }

    @Test
    fun turningItOffHidesCompletedRowsInWeeklyButKeepsTheHeaderCounts() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        val workBefore = vm.header(TestCategories.WORK_TASKS)
        val fitnessBefore = vm.header(TestCategories.FITNESS)

        vm.toggleShowCompleted()
        runCurrent()

        assertFalse(vm.uiState.showCompleted)
        assertTrue(vm.isRowShown("open"))
        assertFalse(vm.isRowShown("fin"))
        assertFalse(vm.isRowShown("only-fin"))
        assertEquals(workBefore, vm.header(TestCategories.WORK_TASKS), "1 of 2 completed, as before")
        assertEquals(fitnessBefore, vm.header(TestCategories.FITNESS))
        assertEquals(1 to 2, vm.header(TestCategories.WORK_TASKS).let { it.completedCount to it.totalCount })
        assertEquals(1 to 1, vm.header(TestCategories.FITNESS).let { it.completedCount to it.totalCount })
    }

    @Test
    fun turningItBackOnShowsTheRowsAgain() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        vm.toggleShowCompleted()
        runCurrent()

        assertTrue(vm.isRowShown("fin") && vm.isRowShown("only-fin"))
        assertEquals(listOf(false, true), preferences.showCompletedWrites)
    }

    @Test
    fun theBacklogHidesItsWholeCompletedSectionAndTheChoiceIsShared() = runTest {
        tasks.seed(
            testTask("p1", weekStart = null),
            testTask("p2", weekStart = null, completedAt = done),
        )
        val vm = newViewModel()
        vm.selectTab(PlannerTab.Inbox)
        runCurrent()
        assertTrue(vm.backlogRows().any { it is InboxRow.CompletedHeader })

        vm.toggleShowCompleted()
        runCurrent()

        val rows = vm.backlogRows()
        assertTrue(rows.none { it is InboxRow.CompletedHeader }, "the whole Completed (N) section is hidden")
        assertEquals(listOf("p1"), rows.filterIsInstance<InboxRow.Item>().map { it.task.id.value })
        vm.selectTab(PlannerTab.Week)
        runCurrent()
        assertFalse(vm.uiState.showCompleted, "the same preference on Weekly")
    }

    @Test
    fun theDueOverviewIsUnchanged() = runTest {
        tasks.seed(
            testTask("today", weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-09")),
            testTask("late", weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-08")),
            testTask("fin", weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-09"), completedAt = done),
        )
        val vm = newViewModel()
        val before = vm.uiState.dueOverview
        val rowsBefore = vm.rows().filter { it is PlannerRow.DueItem || it is PlannerRow.DueTodayHeader }

        vm.toggleShowCompleted()
        runCurrent()

        assertEquals(before, vm.uiState.dueOverview)
        assertEquals(rowsBefore, vm.rows().filter { it is PlannerRow.DueItem || it is PlannerRow.DueTodayHeader })
        assertEquals(listOf("today"), assertIs<DueOverviewState.Loaded>(before).dueToday.map { it.id.value })
    }

    @Test
    fun theHistoryStillListsEveryCompletedTask() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        vm.openHistory()
        runCurrent()

        val entries = assertIs<HistoryState.Loaded>(vm.uiState.history).entries
        assertEquals(setOf("fin", "only-fin"), entries.map { it.task.id.value }.toSet())
    }

    @Test
    fun aCompletedParentWithOpenSubtasksIsHiddenAndStillCounted() = runTest {
        checklist("parent", true, true, completed = true)
        val vm = newViewModel()
        assertTrue(vm.isRowShown("parent"))

        vm.toggleShowCompleted()
        runCurrent()

        assertFalse(vm.isRowShown("parent"), "a completed task is hidden whatever its subtasks (AC-CS53)")
        assertEquals(1 to 1, vm.header(TestCategories.WORK_TASKS).let { it.completedCount to it.totalCount })
    }

    @Test
    fun completingWhileHiddenByTheCheckboxHidesTheRowAndRaisesTheCount() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        vm.setCompleted(vm.shownTasks().single { it.id.value == "open" }, true)
        runCurrent()

        assertNotNull(stored("open").completedAt)
        assertFalse(vm.isRowShown("open"))
        assertEquals(2 to 2, vm.header(TestCategories.WORK_TASKS).let { it.completedCount to it.totalCount })
    }

    @Test
    fun completingWhileHiddenBySwipeBehavesTheSame() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        vm.toggleCompletionBySwipe(vm.shownTasks().single { it.id.value == "open" })
        runCurrent()

        assertNotNull(stored("open").completedAt)
        assertFalse(vm.isRowShown("open"))
    }

    @Test
    fun completingWhileHiddenThroughTheOpenSubtasksDialogHidesTheRowForEitherChoice() = runTest {
        checklist("all", false, true)
        checklist("keep", false, true)
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        for ((id, choice) in listOf("all" to OpenSubtaskChoice.COMPLETE_ALL, "keep" to OpenSubtaskChoice.KEEP_OPEN)) {
            vm.setCompleted(vm.shownTasks().single { it.id.value == id }, true)
            runCurrent()
            assertEquals(id, assertNotNull(vm.uiState.subtaskChoice).taskId.value)
            vm.chooseOpenSubtasks(choice)
            runCurrent()
            assertNotNull(stored(id).completedAt, id)
            assertFalse(vm.isRowShown(id), "$id is hidden once completed")
        }
        assertEquals(listOf<OpenSubtaskChoice?>(null, OpenSubtaskChoice.COMPLETE_ALL, null, OpenSubtaskChoice.KEEP_OPEN), tasks.completeChoices)
    }

    @Test
    fun completingTheBacklogTaskWhileHiddenMovesItOutOfSight() = runTest {
        tasks.seed(testTask("p1", weekStart = null), testTask("p2", weekStart = null))
        val vm = newViewModel()
        vm.selectTab(PlannerTab.Inbox)
        vm.toggleShowCompleted()
        runCurrent()

        vm.setCompleted(vm.uiState.inbox.loadedTasks.single { it.id.value == "p1" }, true)
        runCurrent()

        assertEquals(listOf("p2"), vm.backlogRows().filterIsInstance<InboxRow.Item>().map { it.task.id.value })
        assertTrue(vm.backlogRows().none { it is InboxRow.CompletedHeader })
    }

    @Test
    fun reopeningFromHistoryWhileHiddenShowsTheRowAgainInItsWeek() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()
        vm.openHistory()
        runCurrent()
        val entry = assertIs<HistoryState.Loaded>(vm.uiState.history).entries.single { it.task.id.value == "fin" }

        vm.setCompleted(entry.task, false)
        runCurrent()
        vm.navigateBack()
        runCurrent()

        assertNull(stored("fin").completedAt)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertTrue(vm.isRowShown("fin"), "an unfinished row shows whatever the preference")
    }

    @Test
    fun togglingWritesNoTaskRows() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        val before = tasks.tasks

        vm.toggleShowCompleted()
        runCurrent()
        vm.toggleShowCompleted()
        runCurrent()

        assertEquals(before, tasks.tasks)
        assertEquals(0, tasks.completeCalls + tasks.reopenCalls + tasks.editCalls + tasks.createCalls + tasks.deleteCalls + tasks.moveCalls)
    }

    @Test
    fun theStoredPreferenceIsReadOnStart() = runTest {
        preferences.setShowCompleted(false)
        seedMixedWeek()

        val vm = newViewModel()

        assertFalse(vm.uiState.showCompleted)
        assertFalse(vm.isRowShown("fin"))
    }

    @Test
    fun searchStatusFollowsThePreferenceAndAnExplicitChoiceLeavesItUnchanged() = runTest {
        seedMixedWeek()
        val search = FakeTaskSearch(tasks)
        val searchVm = TaskSearchViewModel(search, FakeCategoryOperations(), preferences, backgroundScope).also { runCurrent() }
        val plannerVm = newViewModel()

        searchVm.updateText("task")
        advanceTimeBy(SEARCH_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(CompletionFilter.ALL, search.queries.last().status)

        plannerVm.toggleShowCompleted()
        runCurrent()
        assertEquals(CompletionFilter.INCOMPLETE, search.queries.last().status, "Search follows the shared preference")
        assertEquals(
            setOf("open"),
            assertIs<SearchResultsState.Loaded>(searchVm.uiState.results).tasks.map { it.id.value }.toSet(),
        )

        searchVm.selectStatus(CompletionFilter.COMPLETED)
        runCurrent()
        assertEquals(CompletionFilter.COMPLETED, search.queries.last().status)
        assertFalse(preferences.showCompleted, "the explicit status never writes the preference")
        assertEquals(listOf(false), preferences.showCompletedWrites)

        searchVm.clearFilters()
        runCurrent()
        assertEquals(CompletionFilter.INCOMPLETE, search.queries.last().status, "Clear all follows the preference again")
    }

    @Test
    fun completingWhileHiddenOnWeeklyRecordsTheCompletedAnnouncement() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion)

        vm.setCompleted(vm.shownTasks().single { it.id.value == "open" }, true)
        runCurrent()

        val announcement = assertNotNull(vm.uiState.hiddenCompletion)
        assertEquals(PlannerText.completedHidden("Task open"), announcement.text)
        assertTrue(announcement.text.endsWith(" completed"))
        vm.acknowledgeHiddenCompletion(announcement.id + 1)
        assertEquals(announcement, vm.uiState.hiddenCompletion, "a stale id clears nothing")
        vm.acknowledgeHiddenCompletion(announcement.id)
        assertNull(vm.uiState.hiddenCompletion)
    }

    @Test
    fun theSwipePathRecordsTheAnnouncementToo() = runTest {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        vm.toggleCompletionBySwipe(vm.shownTasks().single { it.id.value == "open" })
        runCurrent()

        assertNotNull(vm.uiState.hiddenCompletion)
    }

    @Test
    fun completingWhileHiddenOnTheBacklogRecordsTheAnnouncement() = runTest {
        tasks.seed(testTask("p1", weekStart = null), testTask("p2", weekStart = null))
        val vm = newViewModel()
        vm.selectTab(PlannerTab.Inbox)
        vm.toggleShowCompleted()
        runCurrent()

        vm.setCompleted(vm.uiState.inbox.loadedTasks.single { it.id.value == "p1" }, true)
        runCurrent()

        assertEquals(PlannerText.completedHidden("Task p1"), assertNotNull(vm.uiState.hiddenCompletion).text)
    }

    @Test
    fun theOpenSubtasksDialogPathRecordsItOnlyAfterTheChoiceIsStored() = runTest {
        checklist("all", false, true)
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()

        vm.setCompleted(vm.shownTasks().single { it.id.value == "all" }, true)
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)
        assertNull(vm.uiState.hiddenCompletion, "nothing is stored while the dialog waits")

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()

        assertNotNull(vm.uiState.hiddenCompletion)
    }

    @Test
    fun noAnnouncementWhenShowCompletedIsOnOrForAReopen() = runTest {
        seedMixedWeek()
        val vm = newViewModel()

        vm.setCompleted(vm.shownTasks().single { it.id.value == "open" }, true)
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion, "Show completed is on: the row stays, nothing to announce")

        vm.toggleShowCompleted()
        runCurrent()
        vm.setCompleted(stored("open"), false)
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion, "a reopen is never announced")
    }

    // Repair round 2, N2: a pending "{title} completed" belongs to the list that was left.

    private fun TestScope.completedWhileHidden(): WeeklyPlannerViewModel {
        seedMixedWeek()
        val vm = newViewModel()
        vm.toggleShowCompleted()
        runCurrent()
        vm.setCompleted(vm.shownTasks().single { it.id.value == "open" }, true)
        runCurrent()
        assertNotNull(vm.uiState.hiddenCompletion)
        return vm
    }

    @Test
    fun switchingTheDestinationClearsAPendingAnnouncement() = runTest {
        val vm = completedWhileHidden()

        vm.selectTab(PlannerTab.Inbox)
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion)

        vm.selectTab(PlannerTab.Week)
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion, "returning to Weekly shows no stale announcement")
    }

    @Test
    fun openingTheHistoryOrProfileClearsItAndTheBacklogReturnShowsNone() = runTest {
        val vm = completedWhileHidden()

        vm.selectTab(PlannerTab.Profile)
        vm.openHistory()
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion)

        vm.selectTab(PlannerTab.Inbox)
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion, "the Backlog shows none either")
    }

    @Test
    fun openingTheDetailsClearsAPendingAnnouncement() = runTest {
        val vm = completedWhileHidden()

        vm.openTaskInPlace(app.dayflow.task.TaskId("only-fin"))
        runCurrent()

        assertNotNull(vm.uiState.detail)
        assertNull(vm.uiState.hiddenCompletion)
        vm.navigateBack()
        runCurrent()
        assertNull(vm.uiState.hiddenCompletion, "Back to the list does not bring it back")
    }

    @Test
    fun openingTheEditorClearsAPendingAnnouncement() = runTest {
        val vm = completedWhileHidden()

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        runCurrent()

        assertNotNull(vm.uiState.editor)
        assertNull(vm.uiState.hiddenCompletion)
    }

    @Test
    fun selectingTheSameDestinationAgainKeepsThePendingAnnouncement() = runTest {
        val vm = completedWhileHidden()
        val announcement = vm.uiState.hiddenCompletion

        vm.selectTab(PlannerTab.Week)
        runCurrent()

        assertEquals(announcement, vm.uiState.hiddenCompletion, "no real destination change, so it stays")
    }
}
