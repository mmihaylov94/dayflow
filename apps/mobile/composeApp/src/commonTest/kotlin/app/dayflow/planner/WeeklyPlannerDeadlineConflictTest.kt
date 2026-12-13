package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskInputError
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.testing.today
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
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/**
 * The week-bounded deadline through the planner (plan 003 section 9): the editor's inline conflict and blocked Save
 * (AC-95, AC-97), Today and Tomorrow (AC-96), the Inbox Schedule dialog (AC-98), the review's bulk dialog (AC-99) and
 * the reminder line (AC-109). Today is Wed 9 Dec 2026; the current week starts Mon 7 Dec.
 */
class WeeklyPlannerDeadlineConflictTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val lastWeek = thisWeek.previous()
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)

    private fun date(text: String) = LocalDate.parse(text)

    private fun TestScope.vm(vararg seeded: Task): WeeklyPlannerViewModel {
        tasks.seed(*seeded)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)
    private val WeeklyPlannerViewModel.chooser get() = assertNotNull(uiState.weekChooser)

    private fun stored(id: String): Task = tasks.tasks.single { it.id.value == id }

    private fun pickDue(vm: WeeklyPlannerViewModel, day: String) {
        vm.openDuePicker()
        vm.pickDate(date(day))
    }

    // AC-95 and AC-97: the editor

    @Test
    fun aDeadlineInTheNextWeekShowsTheInlineConflictAndBlocksSaveUntilFixed() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pay rent")
        pickDue(vm, "2026-12-14")

        assertEquals(DeadlineConflictNotice(date("2026-12-14"), thisWeek, isGrandfathered = false), vm.editor.deadlineConflict)
        vm.save()
        runCurrent()
        assertEquals(0, tasks.createCalls, "nothing is written")
        assertTrue(vm.editor.errors.any { it is TaskInputError.DueOutsideWeek })

        vm.moveEditorToNextWeek()
        assertNull(vm.editor.deadlineConflict)
        vm.save()
        runCurrent()

        assertEquals(nextWeek, tasks.tasks.single().weekStart)
        assertEquals(date("2026-12-14"), tasks.tasks.single().dueDate)
    }

    @Test
    fun theThirtyNovemberWeekWithMondaySeventhDecemberIsAConflict() = runTest {
        val vm = vm()
        vm.showPreviousWeek()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Boundary")

        pickDue(vm, "2026-12-07")
        assertNotNull(vm.editor.deadlineConflict, "Mon 7 Dec belongs to the week of 7 Dec, not 30 Nov")
        vm.save()
        runCurrent()
        assertEquals(0, tasks.createCalls)

        vm.moveEditorToNextWeek()
        assertNull(vm.editor.deadlineConflict)
        pickDue(vm, "2026-12-06")
        vm.moveEditorToPreviousWeek()
        assertNull(vm.editor.deadlineConflict, "Sun 6 Dec belongs to the week of 30 Nov")
    }

    @Test
    fun aTaskWithNoDeadlineOrNoWeekNeverShowsAConflict() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertNull(vm.editor.deadlineConflict)
        pickDue(vm, "2026-12-10")
        vm.moveEditorToInbox()
        assertNull(vm.editor.deadlineConflict, "the Inbox has no week")
    }

    @Test
    fun movingTheWeekAwayFromTheDeadlineThenDiscardingLeavesTheStoredTaskUnchanged() = runTest {
        val task = testTask("t", weekStart = thisWeek, dueDate = date("2026-12-10"))
        val vm = vm(task)
        vm.startEditing(task)

        vm.moveEditorToNextWeek()
        assertEquals(DeadlineConflictNotice(date("2026-12-10"), nextWeek, false), vm.editor.deadlineConflict)
        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.editCalls)
        assertEquals(task, tasks.tasks.single())
    }

    @Test
    fun aGrandfatheredMismatchIsShownButDoesNotBlockSave() = runTest {
        val legacy = testTask("legacy", weekStart = nextWeek, dueDate = date("2026-12-09"))
        val vm = vm(legacy)
        vm.startEditing(legacy)
        assertEquals(DeadlineConflictNotice(date("2026-12-09"), nextWeek, isGrandfathered = true), vm.editor.deadlineConflict)

        vm.updateTitle("Renamed")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("Renamed", stored("legacy").title)
        assertEquals(date("2026-12-09"), stored("legacy").dueDate)
    }

    @Test
    fun savingAGrandfatheredTaskDeletedElsewhereSaysItNoLongerExistsNotDueOutsideTheWeek() = runTest {
        val legacy = testTask("legacy", weekStart = nextWeek, dueDate = date("2026-12-09"))
        val vm = vm(legacy)
        vm.startEditing(legacy)
        runCurrent()
        tasks.deleteTask(legacy.id)
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertEquals(SaveFailure.TASK_MISSING, vm.editor.failure)
        assertEquals(emptyList(), vm.editor.rejectedErrors, "no Due date error from the repository")
        assertEquals(1, tasks.editCalls, "the editor did ask the store")
        assertEquals("Renamed", vm.editor.fields.title)
    }

    // AC-96: Today and Tomorrow

    @Test
    fun todayAndTomorrowAreOfferedOnlyInsideTheEditorsWeek() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.setDueToday()
        assertEquals(date("2026-12-09"), vm.editor.fields.dueDate)
        vm.setDueTomorrow()
        assertEquals(date("2026-12-10"), vm.editor.fields.dueDate)
        vm.clearDueDate()

        vm.moveEditorToPreviousWeek()
        vm.setDueToday()
        vm.setDueTomorrow()

        assertNull(vm.editor.fields.dueDate, "last week excludes both")
    }

    @Test
    fun onASundayTomorrowIsOutsideTheWeekAndDoesNothing() = runTest {
        clock.now = Instant.parse("2026-12-13T09:00:00Z")
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.setDueTomorrow()
        assertNull(vm.editor.fields.dueDate, "Mon 14 Dec is in the next week")
        vm.setDueToday()

        assertEquals(date("2026-12-13"), vm.editor.fields.dueDate)
    }

    @Test
    fun anInboxTaskCanTakeTodayOrTomorrowBecauseItHasNoWeek() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Inbox)
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.setDueTomorrow()

        assertEquals(date("2026-12-10"), vm.editor.fields.dueDate)
    }

    // AC-98: scheduling one Inbox task

    private val inbox = testTask(
        "inbox",
        weekStart = null,
        dueDate = date("2026-12-20"),
        reminderAt = LocalDateTime.parse("2026-12-19T09:00"),
        category = TestCategories.PERSONAL_DEVELOPMENT,
    )

    private fun TestScope.scheduleIntoThisWeek(): WeeklyPlannerViewModel {
        val vm = vm(inbox)
        vm.selectTab(PlannerTab.Inbox)
        vm.openScheduleChooser(inbox)
        vm.confirmMove()
        runCurrent()
        return vm
    }

    @Test
    fun schedulingIntoAWeekThatExcludesTheDeadlineOpensTheSingleTaskDialogAndWritesNothing() = runTest {
        val vm = scheduleIntoThisWeek()

        val conflict = assertNotNull(vm.chooser.conflict)
        assertFalse(conflict.isBulk)
        assertEquals(listOf(inbox), conflict.tasks)
        assertTrue(conflict.canClear)
        assertTrue(conflict.hasReminder, "AC-109: the dialog adds the reminder line")
        assertFalse(vm.chooser.isMoving)
        assertEquals(inbox, tasks.tasks.single())
    }

    @Test
    fun chooseDateMovesTheTaskWithItsDeadlineAndTheReminderFollows() = runTest {
        val vm = scheduleIntoThisWeek()

        vm.chooseConflictDate()
        assertTrue(vm.chooser.isPickingDate)
        vm.pickConflictDate(date("2026-12-20")) // outside the chooser's week: ignored
        assertEquals(inbox, tasks.tasks.single())
        vm.pickConflictDate(date("2026-12-10"))
        runCurrent()

        val moved = tasks.tasks.single()
        assertEquals(thisWeek, moved.weekStart)
        assertEquals(date("2026-12-10"), moved.dueDate)
        assertEquals(LocalDateTime.parse("2026-12-09T09:00"), moved.reminderAt, "AC-109: shifted by the deadline's move")
        assertNull(vm.uiState.weekChooser)
        assertIs<PlannerMessage.MovedTasks>(vm.uiState.message)
    }

    @Test
    fun clearDeadlineSchedulesTheTaskWithoutOneAndKeepsItsReminder() = runTest {
        val vm = scheduleIntoThisWeek()

        vm.clearConflictDeadlines()
        runCurrent()

        val moved = tasks.tasks.single()
        assertEquals(thisWeek, moved.weekStart)
        assertNull(moved.dueDate)
        assertEquals(inbox.reminderAt, moved.reminderAt)
    }

    @Test
    fun cancelReturnsToTheChooserAndWritesNothing() = runTest {
        val vm = scheduleIntoThisWeek()

        vm.chooseConflictDate()
        vm.dismissConflictDatePicker()
        assertFalse(vm.chooser.isPickingDate)
        vm.cancelConflict()

        assertNull(vm.chooser.conflict)
        assertEquals(inbox, tasks.tasks.single())
        vm.moveChooserToNextWeek()
        vm.confirmMove()
        runCurrent()
        assertNull(vm.uiState.weekChooser, "the deadline 20 Dec fits the week of 14 Dec, so it moves")
        assertEquals(nextWeek, tasks.tasks.single().weekStart)
    }

    @Test
    fun aDeadlineThatFitsTheChosenWeekSchedulesWithoutAnyDialog() = runTest {
        val fits = testTask("fits", weekStart = null, dueDate = date("2026-12-10"))
        val vm = vm(fits)
        vm.openScheduleChooser(fits)

        vm.confirmMove()
        runCurrent()

        assertNull(vm.uiState.weekChooser)
        assertEquals(thisWeek, tasks.tasks.single().weekStart)
        assertEquals(date("2026-12-10"), tasks.tasks.single().dueDate)
    }

    // AC-99: moving the review's selection

    private val a = testTask("a", weekStart = lastWeek, dueDate = date("2026-12-02"))
    private val b = testTask("b", weekStart = lastWeek, dueDate = date("2026-12-03"))
    private val series = testTask(
        "s",
        weekStart = lastWeek,
        dueDate = date("2026-12-04"),
        occurrence = Occurrence(SeriesId("series-x"), date("2026-12-04"), RepeatRule.WEEKLY, date("2026-12-04")),
    )

    private fun TestScope.moveReviewSelection(vararg selected: Task, others: List<Task> = emptyList()): WeeklyPlannerViewModel {
        val vm = vm(*(selected.toList() + others).toTypedArray())
        vm.openReview()
        selected.forEach { vm.toggleReviewSelection(it) }
        vm.openMoveChooser()
        vm.confirmMove()
        runCurrent()
        return vm
    }

    @Test
    fun aBulkConflictOffersTheSameWeekdayAndEveryDeadlineMovesToItsWeekday() = runTest {
        val vm = moveReviewSelection(a, b)

        val conflict = assertNotNull(vm.chooser.conflict)
        assertTrue(conflict.isBulk)
        assertEquals(setOf("a", "b"), conflict.tasks.map { it.id.value }.toSet())
        assertTrue(conflict.canClear)
        vm.useSameWeekdayForConflicts()
        runCurrent()

        assertEquals(date("2026-12-09"), stored("a").dueDate, "Wed to Wed")
        assertEquals(date("2026-12-10"), stored("b").dueDate, "Thu to Thu")
        assertEquals(setOf(thisWeek), tasks.tasks.map { it.weekStart }.toSet())
        assertEquals(2, assertIs<PlannerMessage.MovedTasks>(vm.uiState.message).count)
    }

    @Test
    fun aSeriesTaskInTheSelectionRemovesClearAndTheDialogCannotClearIt() = runTest {
        val vm = moveReviewSelection(a, series)

        val conflict = assertNotNull(vm.chooser.conflict)
        assertFalse(conflict.canClear, "an occurrence needs a date")
        vm.clearConflictDeadlines()
        runCurrent()

        assertNotNull(vm.uiState.weekChooser?.conflict, "Clear is not available, so nothing was submitted")
        assertEquals(lastWeek, stored("a").weekStart)
        assertEquals(date("2026-12-02"), stored("a").dueDate)
    }

    @Test
    fun clearDeadlinesInABulkMoveClearsEveryConflictingDeadline() = runTest {
        val vm = moveReviewSelection(a, b)

        vm.clearConflictDeadlines()
        runCurrent()

        assertNull(stored("a").dueDate)
        assertNull(stored("b").dueDate)
        assertEquals(setOf(thisWeek), tasks.tasks.map { it.weekStart }.toSet())
    }

    @Test
    fun onlyTheTasksWhoseDeadlineFitsMoveWithoutBeingListedInTheDialog() = runTest {
        val fits = testTask("fits", weekStart = lastWeek, dueDate = date("2026-12-10"))
        val vm = moveReviewSelection(a, fits)

        val conflict = assertNotNull(vm.chooser.conflict)

        assertEquals(listOf("a"), conflict.tasks.map { it.id.value })
        assertEquals(lastWeek, stored("fits").weekStart, "nothing moves until every conflict is resolved")
    }

    @Test
    fun cancellingTheBulkDialogWritesNothingAndTheSelectionSurvives() = runTest {
        val vm = moveReviewSelection(a, b)

        vm.cancelConflict()

        assertNull(vm.chooser.conflict)
        assertEquals(setOf(a.id, b.id), vm.uiState.reviewSelection)
        assertEquals(listOf(a, b), tasks.tasks.sortedBy { it.id.value })
    }

    @Test
    fun theSingleTaskDialogsChooseDateIsNotOfferedForABulkConflict() = runTest {
        val vm = moveReviewSelection(a, b)

        vm.chooseConflictDate()

        assertFalse(vm.chooser.isPickingDate)
    }

    // Review finding 2: the choices of an earlier round stay in the request, and the repository applies each of them

    @Test
    fun aChoiceFromRoundOneIsAppliedInRoundTwoToATaskThatNowFits() = runTest {
        val e = testTask("e", weekStart = lastWeek, dueDate = date("2026-12-03"))
        val g = testTask("g", weekStart = lastWeek, dueDate = null)
        val vm = moveReviewSelection(a, e, g)
        assertEquals(setOf("a", "e"), vm.chooser.conflict?.tasks?.map { it.id.value }?.toSet(), "g has no deadline and fits")
        tasks.moveGate = kotlinx.coroutines.CompletableDeferred()

        vm.useSameWeekdayForConflicts() // round 1: a to Wed 9 Dec and e to Thu 10 Dec, held at the gate
        runCurrent()
        // Meanwhile elsewhere: a loses its deadline (so it now fits) and g gets one outside the destination week.
        assertIs<app.dayflow.task.TaskUpdated>(tasks.editTask(a.id, draftFor(a, due = null), today = clock.today()))
        assertIs<app.dayflow.task.TaskUpdated>(tasks.editTask(g.id, draftFor(g, due = date("2026-12-01")), today = clock.today()))
        tasks.moveGate?.complete(Unit)
        runCurrent()

        assertEquals(listOf("g"), vm.chooser.conflict?.tasks?.map { it.id.value }, "round 2 lists only the new conflict")
        assertEquals(listOf(lastWeek), tasks.tasks.map { it.weekStart }.distinct(), "nothing moved yet")
        vm.clearConflictDeadlines() // round 2: g is cleared; a and e keep their round 1 choices
        runCurrent()

        assertEquals(setOf(thisWeek), tasks.tasks.map { it.weekStart }.toSet())
        assertEquals(date("2026-12-09"), stored("a").dueDate, "the repository applies a's earlier choice although a fits")
        assertEquals(date("2026-12-10"), stored("e").dueDate)
        assertNull(stored("g").dueDate)
        assertEquals(3, assertIs<PlannerMessage.MovedTasks>(vm.uiState.message).count)
    }

    private fun draftFor(task: Task, due: LocalDate?) =
        app.dayflow.task.TaskDraft(task.title, task.categoryId, null, task.weekStart, due)
}
