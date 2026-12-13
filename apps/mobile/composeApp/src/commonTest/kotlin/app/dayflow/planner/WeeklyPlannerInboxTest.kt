package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.testing.EnglishWeekRangeFormat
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
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** The Inbox on the planner's side (AC-34 to AC-38): capture, scheduling, deadlines, repeat and "Move to Inbox". */
class WeeklyPlannerInboxTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val today = LocalDate.parse("2026-12-09")
    private val thisWeek = week("2026-12-07")
    private val lastWeek = thisWeek.previous()
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private fun WeeklyPlannerViewModel.inboxTasks(): List<Task> = uiState.inbox.loadedTasks

    // AC-34: the Add fast path is unchanged

    @Test
    fun addTaskFromTheWeekStillOpensAnEditorInTheViewedWeekWithAWeek() = runTest {
        val vm = loadedViewModel()

        vm.openCategoryChooser()
        vm.chooseCategory(TestCategories.EVENTS.id)

        assertEquals(EditorFields("", TestCategories.EVENTS.id, "", thisWeek), vm.editor.fields)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    // AC-35: capture in the Inbox

    @Test
    fun addToInboxOpensAnEditorWithNoWeekAndKeepsNotesAndDeadline() = runTest {
        val vm = loadedViewModel()
        vm.selectTab(PlannerTab.Inbox)

        vm.openCategoryChooser()
        vm.chooseCategory(TestCategories.PERSONAL_DEVELOPMENT.id)

        assertEquals(EditorTarget.New, vm.editor.target)
        assertNull(vm.editor.fields.week)
        assertEquals(TestCategories.PERSONAL_DEVELOPMENT.id, vm.editor.fields.category)

        vm.updateTitle("Renew passport")
        vm.updateNotes("Bring two photos")
        vm.setDueTomorrow()
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        val stored = tasks.tasks.single()
        assertNull(stored.weekStart)
        assertEquals("Bring two photos", stored.notes)
        assertEquals(today.plus(1, DateTimeUnit.DAY), stored.dueDate)
        assertEquals(listOf(stored), vm.inboxTasks())
        assertTrue(vm.shownTasks().isEmpty(), "an Inbox task is in no week")
        assertNull(vm.uiState.message, "capturing inside the Inbox needs no Saved to Inbox message")
    }

    @Test
    fun savingToTheInboxFromTheWeekOffersSavedToInboxWithShow() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.SHOPPING.id)
        vm.updateTitle("Buy a gift")

        vm.moveEditorToInbox()
        assertNull(vm.editor.fields.week)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        val stored = tasks.tasks.single()
        val message = assertIs<PlannerMessage.SavedToInbox>(vm.uiState.message)
        assertEquals(stored.id, message.taskId)
        assertEquals("Saved to Backlog.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals("Show", PlannerText.messageAction(message))
        assertEquals(PlannerDestination.Week, vm.uiState.destination)

        vm.onMessageAction(message)

        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertNull(vm.uiState.message)
    }

    @Test
    fun theInboxListsUnfinishedBeforeCompletedAndItsCountsFollow() = runTest {
        tasks.seed(
            testTask("a", weekStart = null),
            testTask("b", weekStart = null, completedAt = Instant.parse("2026-12-08T10:00:00Z")),
            testTask("c", weekStart = thisWeek),
        )
        val vm = loadedViewModel()

        assertEquals(setOf("a", "b"), vm.inboxTasks().map { it.id.value }.toSet())
        val rows = inboxRows(vm.inboxTasks(), vm.uiState.isInboxCompletedExpanded)
        assertEquals(listOf("inbox-a", "inbox-completed"), rows.map { it.key })

        vm.toggleInboxCompletedExpanded()

        assertEquals(
            listOf("inbox-a", "inbox-completed", "inbox-b"),
            inboxRows(vm.inboxTasks(), vm.uiState.isInboxCompletedExpanded).map { it.key },
        )
    }

    // AC-36: Schedule keeps the task

    @Test
    fun scheduleOpensTheChooserOnTheCurrentWeekAndMovesTheSameTask() = runTest {
        val inboxTask = testTask(
            "a",
            weekStart = null,
            notes = "Two photos",
            dueDate = LocalDate.parse("2026-12-02"),
            category = TestCategories.PERSONAL_DEVELOPMENT,
        )
        tasks.seed(inboxTask)
        val vm = loadedViewModel()
        vm.selectTab(PlannerTab.Inbox)

        vm.openScheduleChooser(inboxTask)
        assertEquals(WeekChooserState(setOf(inboxTask.id), thisWeek), vm.uiState.weekChooser)
        vm.moveChooserToPreviousWeek()
        vm.confirmMove()
        runCurrent()

        assertEquals(1, tasks.moveCalls)
        assertEquals(listOf<Pair<Set<app.dayflow.task.TaskId>, app.dayflow.task.WeekStart?>>(setOf(inboxTask.id) to lastWeek), tasks.moveRequests)
        val moved = tasks.tasks.single()
        assertEquals(inboxTask.id, moved.id)
        assertEquals(lastWeek, moved.weekStart)
        assertEquals("Two photos", moved.notes)
        assertEquals(LocalDate.parse("2026-12-02"), moved.dueDate)
        assertEquals(TestCategories.PERSONAL_DEVELOPMENT.id, moved.categoryId)
        assertNull(vm.uiState.weekChooser)
        assertTrue(vm.inboxTasks().isEmpty())
        assertEquals(1, assertIs<PlannerMessage.MovedTasks>(vm.uiState.message).count)
    }

    @Test
    fun scheduleFromTheEditorAssignsTheCurrentWeekAndSavesIt() = runTest {
        val inboxTask = testTask("a", weekStart = null, notes = "n", dueDate = LocalDate.parse("2026-12-20"))
        tasks.seed(inboxTask)
        val vm = loadedViewModel()
        vm.selectTab(PlannerTab.Inbox)
        vm.startEditing(inboxTask)
        assertNull(vm.editor.fields.week)

        vm.scheduleEditorWeekWithPicker()

        assertEquals(thisWeek, vm.editor.fields.week)
        assertNull(vm.uiState.weekPicker)
        vm.moveEditorToNextWeek()
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(inboxTask.id, stored.id)
        assertEquals(thisWeek.next(), stored.weekStart)
        assertEquals("n", stored.notes)
        assertEquals(LocalDate.parse("2026-12-20"), stored.dueDate)
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(thisWeek.next(), message.week)
    }

    // AC-37: deadlines of Inbox tasks

    @Test
    fun aDueInboxTaskIsInDueTodayAndOverdueButInNoCategoryCount() = runTest {
        val dueToday = testTask("t", weekStart = null, dueDate = today, title = "Planned today inbox")
        val overdue = testTask("o", weekStart = null, dueDate = today.minus(2, DateTimeUnit.DAY))
        val later = testTask("l", weekStart = null, dueDate = today.plus(3, DateTimeUnit.DAY))
        tasks.seed(dueToday, overdue, later, testTask("w", weekStart = thisWeek))
        val vm = loadedViewModel()

        val overview = assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview)
        assertEquals(listOf(dueToday), overview.dueToday)
        assertEquals(listOf(overdue), overview.overdue)
        val rows = vm.uiState.plannerRows()
        assertTrue(rows.any { it is PlannerRow.DueItem && it.task.id == dueToday.id && it.section == DueSection.TODAY })
        assertEquals(1, vm.loaded().groups.sumOf { it.totalCount }, "only the week's own task is counted in a category")
        assertTrue(rows.none { it is PlannerRow.TaskItem && it.task.weekStart == null })
    }

    @Test
    fun anInboxTaskDueTodayCanBeCompletedFromTheOverview() = runTest {
        val inboxTask = testTask("t", weekStart = null, dueDate = today)
        tasks.seed(inboxTask)
        val vm = loadedViewModel()
        assertEquals(listOf(inboxTask), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday)

        vm.setCompleted(inboxTask, true)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertNotNull(tasks.tasks.single().completedAt)
        assertEquals(emptyList(), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday)
        assertEquals(setOf(inboxTask.id), vm.inboxTasks().filter { it.isCompleted }.map { it.id }.toSet())
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun theOverviewIsShownOnlyOnTheCurrentWeekEvenForInboxTasks() = runTest {
        tasks.seed(testTask("t", weekStart = null, dueDate = today))
        val vm = loadedViewModel()
        assertTrue(vm.uiState.plannerRows().any { it is PlannerRow.DueTodayHeader })

        vm.showNextWeek()
        runCurrent()

        assertTrue(vm.uiState.plannerRows().none { it is PlannerRow.DueTodayHeader })
    }

    // AC-38: repeat and "Move to Inbox"

    @Test
    fun aRepeatOnAnInboxTaskNeedsAWeekAndSavesOnceOneIsChosen() = runTest {
        // Slice B2 (D-67): choosing a repeat no longer asks for a first due date or assigns its week; Save asks for a
        // week instead (RepeatNeedsWeek, focusing Week inside More), and the deadline stays optional.
        val inboxTask = testTask("a", weekStart = null)
        tasks.seed(inboxTask)
        val vm = loadedViewModel()
        vm.startEditing(inboxTask)

        vm.selectRepeat(RepeatRule.WEEKLY)
        assertNull(vm.editor.datePicker)
        assertNull(vm.editor.fields.week)
        assertNull(vm.editor.fields.dueDate)

        vm.save()
        runCurrent()
        assertTrue(app.dayflow.task.TaskInputError.RepeatNeedsWeek in vm.editor.errors)
        assertEquals(app.dayflow.task.TaskInputField.WEEK, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.moreExpanded)
        assertEquals(0, tasks.editCalls)

        vm.openEditorWeekPicker()
        vm.selectPickerWeek(week("2026-12-21"))
        vm.confirmWeekPicker()
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(week("2026-12-21"), stored.weekStart)
        assertEquals(RepeatRule.WEEKLY, stored.occurrence?.rule)
        assertNull(stored.dueDate)
    }

    @Test
    fun choosingARepeatOnAnInboxTaskWithADueDateLeavesItWithoutAWeekUntilOneIsChosen() = runTest {
        // Slice B2: the week is no longer taken from the due date; Save asks for one (RepeatNeedsWeek).
        val inboxTask = testTask("a", weekStart = null, dueDate = LocalDate.parse("2026-12-30"))
        tasks.seed(inboxTask)
        val vm = loadedViewModel()
        vm.startEditing(inboxTask)

        vm.selectRepeat(RepeatRule.DAILY)

        assertNull(vm.editor.datePicker)
        assertEquals(RepeatRule.DAILY, vm.editor.fields.repeat)
        assertNull(vm.editor.fields.week)
        vm.save()
        runCurrent()
        assertEquals(app.dayflow.task.TaskInputField.WEEK, vm.editor.focusRequest?.field)
        assertEquals(0, tasks.editCalls)
    }

    @Test
    fun aRepeatOnATaskThatAlreadyHasAWeekKeepsThatWeek() = runTest {
        val weekTask = testTask("a", weekStart = lastWeek, dueDate = LocalDate.parse("2026-12-30"))
        tasks.seed(weekTask)
        val vm = loadedViewModel()
        vm.startEditing(weekTask)

        vm.selectRepeat(RepeatRule.DAILY)

        assertEquals(lastWeek, vm.editor.fields.week)
    }

    @Test
    fun moveToInboxIsOfferedForAPlainWeekTaskAndRemovesTheWeek() = runTest {
        val weekTask = testTask("a", weekStart = thisWeek)
        tasks.seed(weekTask)
        val vm = loadedViewModel()
        vm.startEditing(weekTask)
        assertTrue(vm.editor.canMoveToInbox)

        vm.moveEditorToInbox()

        assertNull(vm.editor.fields.week)
        assertTrue(vm.editor.hasUnsavedChanges)
        assertFalse(vm.editor.canMoveToInbox, "an Inbox task has nothing to move out of")
    }

    @Test
    fun moveToInboxIsUnavailableWhileARepeatIsSet() = runTest {
        val weekTask = testTask("a", weekStart = thisWeek, dueDate = today)
        tasks.seed(weekTask)
        val vm = loadedViewModel()
        vm.startEditing(weekTask)
        vm.selectRepeat(RepeatRule.DAILY)
        assertFalse(vm.editor.canMoveToInbox)
        val before = vm.editor

        vm.moveEditorToInbox()

        assertEquals(before, vm.editor)
        assertEquals(thisWeek, vm.editor.fields.week)
    }

    @Test
    fun moveToInboxIsUnavailableForATaskOfASeriesEvenAfterItStopped() = runTest {
        val running = Occurrence(SeriesId("s1"), today, RepeatRule.DAILY, null)
        val stopped = Occurrence(SeriesId("s2"), today, RepeatRule.WEEKLY, today)
        val a = testTask("a", weekStart = thisWeek, dueDate = today, occurrence = running)
        val b = testTask("b", weekStart = thisWeek, dueDate = today, occurrence = stopped)
        tasks.seed(a, b)
        val vm = loadedViewModel()

        for (task in listOf(a, b)) {
            vm.startEditing(task)
            assertFalse(vm.editor.canMoveToInbox, task.id.value)
            val before = vm.editor
            vm.moveEditorToInbox()
            assertEquals(before, vm.editor)
            vm.requestCloseEditor()
        }
        assertEquals(0, tasks.editCalls)
    }

    @Test
    fun deletingAnInboxTaskFromItsEditorLeavesTheInboxEmpty() = runTest {
        val inboxTask = testTask("a", weekStart = null)
        tasks.seed(inboxTask)
        val vm = loadedViewModel()
        vm.selectTab(PlannerTab.Inbox)
        vm.startEditing(inboxTask)

        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete(ChangeScope.THIS_OCCURRENCE)
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(emptyList(), vm.inboxTasks())
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
    }
}
