package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.DayOfWeek
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputError

/** The repeat, scope and deadline parts of the editor and the delete dialogs (R1, R3, R4, AC-20, AC-26, AC-28, AC-29). */
class WeeklyPlannerRecurrenceTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.viewModel() = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)

    private fun date(text: String) = LocalDate.parse(text)

    private fun occurrence(on: String, rule: RepeatRule = RepeatRule.WEEKLY, until: String? = null) =
        Occurrence(SeriesId("series-x"), date(on), rule, until?.let(::date))

    /** A weekly occurrence due Wednesday 9 December that repeats after itself. */
    private fun recurring(id: String = "rec") =
        testTask(id, weekStart = thisWeek, dueDate = date("2026-12-09"), occurrence = occurrence("2026-12-09"))

    /** The same occurrence of a series stopped at it, so it no longer repeats (F-5, C-7). */
    private fun stopped(id: String = "stopped") =
        testTask(id, weekStart = thisWeek, dueDate = date("2026-12-09"), occurrence = occurrence("2026-12-09", until = "2026-12-09"))

    private fun WeeklyPlannerViewModel.shown(id: String): Task = shownTasks().first { it.id.value == id }

    private fun WeeklyPlannerViewModel.editor() = assertNotNull(uiState.editor)

    // Opening the editor on a task

    @Test
    fun anOccurrenceOpensWithItsRuleAndAStoppedOneOpensWithRepeatNone() = runTest {
        tasks.seed(recurring(), stopped())
        val vm = viewModel()
        runCurrent()

        vm.startEditing(vm.shown("rec"))
        assertEquals(RepeatRule.WEEKLY, vm.editor().fields.repeat)
        assertEquals(RepeatRule.WEEKLY, vm.editor().initial.repeat)
        assertTrue(vm.editor().isRecurring)
        assertEquals(date("2026-12-09"), vm.editor().fields.dueDate)
        vm.requestCloseEditor()

        vm.startEditing(vm.shown("stopped"))
        assertNull(vm.editor().fields.repeat)
        assertFalse(vm.editor().isRecurring)
        assertEquals(date("2026-12-09"), vm.editor().fields.dueDate)
    }

    @Test
    fun aStoppedOccurrenceSavesWithoutAScopeQuestion() = runTest {
        tasks.seed(stopped())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("stopped"))
        vm.updateTitle("Renamed")
        vm.updateNotes("Some notes")
        vm.setDueTomorrow()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
        assertEquals(1, tasks.editCalls)
    }

    // The scope question

    @Test
    fun aTaskThatNeverRepeatedSavesWithoutAQuestion() = runTest {
        tasks.seed(testTask("plain", weekStart = thisWeek))
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("plain"))
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
    }

    @Test
    fun changingContentOfAnOccurrenceAsksAndRecordsTheChosenScope() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        listOf(ChangeScope.THIS_OCCURRENCE, ChangeScope.THIS_AND_FOLLOWING).forEach { scope ->
            vm.startEditing(vm.shown("rec"))
            vm.updateTitle("Renamed for $scope")
            val callsBefore = tasks.editCalls

            vm.save()
            assertEquals(ScopePrompt(allowThisOccurrence = true), vm.editor().scopePrompt)
            assertEquals(callsBefore, tasks.editCalls, "nothing is saved before the answer")
            vm.chooseSaveScope(scope)
            runCurrent()

            assertNull(vm.uiState.editor)
            assertEquals(scope, tasks.editScopes.last())
        }
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE, ChangeScope.THIS_AND_FOLLOWING), tasks.editScopes)
        assertEquals(2, tasks.editCalls)
    }

    @Test
    fun everyContentFieldOfAnOccurrenceAsksBeforeSaving() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        val changes = listOf<(WeeklyPlannerViewModel) -> Unit>(
            { it.updateTitle("Other") },
            { it.selectCategory(TestCategories.EVENTS.id) },
            { it.updateNotes("Notes") },
            { it.setDueTomorrow() },
        )
        changes.forEach { change ->
            vm.startEditing(vm.shown("rec"))
            change(vm)
            vm.save()
            assertNotNull(vm.editor().scopePrompt)
            vm.dismissScopePrompt()
            vm.confirmDiscard()
        }
        assertEquals(0, tasks.editCalls)
    }

    @Test
    fun aWeekOnlyChangeOfADatedOccurrenceIsBlockedBecauseItsDeadlineWouldLeaveTheWeek() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        assertNotNull(vm.uiState.editor, "the editor stays open")
        assertEquals(0, tasks.editCalls, "nothing is written")
    }

    @Test
    fun saveWithNothingChangedOrOnlyWhitespaceAddedAsksNothing() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        vm.updateTitle(vm.editor().fields.title + "  ")
        vm.updateNotes("   ")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
    }

    @Test
    fun changingTheRepeatOffersOnlyThisAndFollowingAndIgnoresThisOccurrence() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        vm.selectRepeat(null)

        vm.save()
        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor().scopePrompt)
        vm.chooseSaveScope(ChangeScope.THIS_OCCURRENCE)
        runCurrent()
        assertNotNull(vm.editor().scopePrompt)
        assertEquals(0, tasks.editCalls)

        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING), tasks.editScopes)
        assertEquals(null, tasks.savedDrafts.single().repeat)
    }

    @Test
    fun aRepeatChangeAlongsideContentChangesStillOffersOnlyThisAndFollowing() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        vm.updateTitle("Other")
        vm.selectRepeat(RepeatRule.DAILY)

        vm.save()

        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor().scopePrompt)
    }

    @Test
    fun dismissingTheQuestionSavesNothingAndKeepsEveryEdit() = runTest {
        tasks.seed(recurring())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        vm.updateTitle("Kept edit")
        vm.save()

        vm.dismissScopePrompt()
        runCurrent()

        assertNull(vm.editor().scopePrompt)
        assertEquals("Kept edit", vm.editor().fields.title)
        assertEquals(0, tasks.editCalls)
        assertFalse(vm.editor().isSaving)
    }

    @Test
    fun aNewTaskNeverAsksEvenWithARepeat() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Run")
        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.openDuePicker()
        vm.pickDate(date("2026-12-12"))

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(1, tasks.createCalls)
        assertEquals(emptyList(), tasks.editScopes)
        val draft = tasks.savedDrafts.single()
        assertEquals(RepeatSchedule(RepeatRule.WEEKLY), draft.repeat)
        assertEquals(date("2026-12-12"), draft.dueDate)
    }

    // Deleting

    @Test
    fun deletingAnOccurrenceFromTheListOffersBothScopesAndPassesTheChosenOne() = runTest {
        tasks.seed(recurring("a"), recurring("b"))
        val vm = viewModel()
        runCurrent()

        vm.requestDelete(vm.shown("a"))
        assertEquals(true, vm.uiState.deleteConfirmation?.isRecurring)
        vm.confirmDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        vm.requestDelete(vm.shown("b"))
        vm.confirmDelete()
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING, ChangeScope.THIS_OCCURRENCE), tasks.deleteScopes)
    }

    @Test
    fun aTaskThatDoesNotRepeatDeletesWithThisOccurrenceWhateverIsPassed() = runTest {
        tasks.seed(testTask("plain", weekStart = thisWeek), stopped())
        val vm = viewModel()
        runCurrent()

        vm.requestDelete(vm.shown("plain"))
        assertEquals(false, vm.uiState.deleteConfirmation?.isRecurring)
        vm.confirmDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        vm.requestDelete(vm.shown("stopped"))
        assertEquals(false, vm.uiState.deleteConfirmation?.isRecurring)
        vm.confirmDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE, ChangeScope.THIS_OCCURRENCE), tasks.deleteScopes)
    }

    @Test
    fun deletingFromTheEditorUsesTheScopeOnlyForARepeatingTask() = runTest {
        tasks.seed(recurring("rec"), testTask("plain", weekStart = thisWeek))
        val vm = viewModel()
        runCurrent()

        vm.startEditing(vm.shown("rec"))
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertNull(vm.uiState.editor)

        vm.startEditing(vm.shown("plain"))
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING, ChangeScope.THIS_OCCURRENCE), tasks.deleteScopes)
    }

    @Test
    fun aFailedScopedDeleteIsRetriedWithTheSameScope() = runTest {
        tasks.seed(recurring())
        tasks.deleteFailures += IllegalStateException("disk")
        val vm = viewModel()
        runCurrent()
        vm.requestDelete(vm.shown("rec"))
        vm.confirmDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        val message = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(ChangeScope.THIS_AND_FOLLOWING, message.scope)
        vm.onMessageAction(message)
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING, ChangeScope.THIS_AND_FOLLOWING), tasks.deleteScopes)
        assertEquals(emptyList(), tasks.tasks)
    }

    @Test
    fun aFailedEditorDeleteIsRetriedWithTheSameScope() = runTest {
        tasks.seed(recurring())
        tasks.deleteFailures += IllegalStateException("disk")
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertTrue(vm.editor().deleteFailed)

        vm.retryEditorDelete()
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING, ChangeScope.THIS_AND_FOLLOWING), tasks.deleteScopes)
        assertNull(vm.uiState.editor)
    }

    // Due date and repeat in the editor (D1, D2, R1, AC-20, AC-26)

    @Test
    fun todayAndTomorrowSetTheDueDateInsideTheWeekAndLeaveTheWeekAlone() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.setDueToday()
        assertEquals(date("2026-12-09"), vm.editor().fields.dueDate)
        vm.setDueTomorrow()
        assertEquals(date("2026-12-10"), vm.editor().fields.dueDate)
        assertEquals(thisWeek, vm.editor().fields.week)
    }

    @Test
    fun todayAndTomorrowDoNothingWhenTheEditorsWeekExcludesThem() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.moveEditorToNextWeek()

        vm.setDueToday()
        vm.setDueTomorrow()

        assertNull(vm.editor().fields.dueDate)
        assertEquals(nextWeek, vm.editor().fields.week)
    }

    @Test
    fun movingTheWeekKeepsTheDueDateAndClearingTheDueDateKeepsTheWeek() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.setDueToday()

        vm.moveEditorToNextWeek()
        vm.moveEditorToNextWeek()
        assertEquals(date("2026-12-09"), vm.editor().fields.dueDate)
        vm.clearDueDate()

        assertNull(vm.editor().fields.dueDate)
        assertEquals(nextWeek.next(), vm.editor().fields.week)
    }

    @Test
    fun aWeekOnlyTaskStaysQuickToCreate() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Plan")

        vm.save()
        runCurrent()

        val draft = tasks.savedDrafts.single()
        assertNull(draft.dueDate)
        assertNull(draft.repeat)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun pickDateOpensThePickerAndTheConfirmedDateBecomesTheDueDate() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.openDuePicker()
        assertEquals(DatePickerPurpose.Due, vm.editor().datePicker)
        vm.dismissDatePicker()
        assertNull(vm.editor().datePicker)
        assertNull(vm.editor().fields.dueDate)

        vm.openDuePicker()
        vm.pickDate(date("2027-01-03"))

        assertNull(vm.editor().datePicker)
        assertEquals(date("2027-01-03"), vm.editor().fields.dueDate)
        assertTrue(vm.editor().hasUnsavedChanges)
    }

    @Test
    fun choosingARepeatWithoutADueDateSetsOnlyTheRepeat() = runTest {
        // Slice B2 (D-67): a repeat needs a week, not a deadline, so no first-date picker opens.
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.selectRepeat(RepeatRule.WEEKLY)

        assertNull(vm.editor().datePicker)
        assertEquals(RepeatRule.WEEKLY, vm.editor().fields.repeat)
        assertNull(vm.editor().fields.dueDate)
        assertTrue(vm.editor().hasUnsavedChanges)
        vm.selectRepeat(null)
        assertFalse(vm.editor().hasUnsavedChanges)
    }

    @Test
    fun weeklyOffersOncePerWeekOrChosenDays() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectRepeat(RepeatRule.WEEKLY)

        vm.selectWeeklySchedule(chooseDays = true)
        assertEquals(RepeatRule.WEEKDAYS, vm.editor().fields.repeat)
        assertNull(vm.editor().fields.schedule, "no day chosen yet")
        vm.toggleRepeatWeekday(DayOfWeek.MONDAY)
        vm.toggleRepeatWeekday(DayOfWeek.FRIDAY)
        vm.toggleRepeatWeekday(DayOfWeek.WEDNESDAY)
        vm.toggleRepeatWeekday(DayOfWeek.FRIDAY)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), vm.editor().fields.weekdays)
        assertEquals(RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)), vm.editor().fields.schedule)

        vm.selectRepeat(RepeatRule.DAILY)
        vm.selectRepeat(RepeatRule.WEEKLY)
        assertEquals(RepeatRule.WEEKLY, vm.editor().fields.repeat, "Daily then Weekly starts at Once per week")
        vm.selectWeeklySchedule(chooseDays = true)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), vm.editor().fields.weekdays, "the chosen days are kept")
        vm.selectWeeklySchedule(chooseDays = false)
        assertEquals(RepeatSchedule(RepeatRule.WEEKLY), vm.editor().fields.schedule)
    }

    @Test
    fun chooseDaysWithNoDaySelectedIsRefusedOnSave() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Stretch")
        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.selectWeeklySchedule(chooseDays = true)

        vm.save()
        runCurrent()

        assertTrue(TaskInputError.NoWeekdays in vm.editor().errors)
        assertEquals(TaskInputField.WEEKDAYS, vm.editor().focusRequest?.field)
        assertTrue(vm.editor().moreExpanded, "the refused field inside More is shown")
        assertTrue(tasks.tasks.isEmpty())

        vm.toggleRepeatWeekday(DayOfWeek.TUESDAY)
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(setOf(DayOfWeek.TUESDAY), tasks.tasks.single().occurrence?.weekdays)
    }

    @Test
    fun choosingARepeatWithADueDateAppliesItAtOnce() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.setDueToday()

        vm.selectRepeat(RepeatRule.WEEKLY)

        assertEquals(RepeatRule.WEEKLY, vm.editor().fields.repeat)
        assertNull(vm.editor().datePicker)
        vm.selectRepeat(null)
        assertNull(vm.editor().fields.repeat)
        assertEquals(date("2026-12-09"), vm.editor().fields.dueDate)
    }

    @Test
    fun clearWorksWhileARepeatIsSet() = runTest {
        // Slice B2 (D-67): a repeat needs a week, not a deadline, so Clear is no longer blocked by a repeat.
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.setDueToday()
        vm.selectRepeat(RepeatRule.WEEKLY)

        vm.clearDueDate()
        assertNull(vm.editor().fields.dueDate)
        assertEquals(RepeatRule.WEEKLY, vm.editor().fields.repeat)
    }

    @Test
    fun theDueAndRepeatActionsAreIgnoredWhileSaving() = runTest {
        tasks.saveGate = CompletableDeferred<Unit>()
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Plan")
        vm.save()
        runCurrent()
        assertTrue(vm.editor().isSaving)

        vm.setDueToday()
        vm.selectRepeat(RepeatRule.DAILY)
        vm.openDuePicker()

        assertNull(vm.editor().fields.dueDate)
        assertNull(vm.editor().fields.repeat)
        assertNull(vm.editor().datePicker)
    }

    // "Saved to…" (F-8)

    @Test
    fun editingFromTheOverviewWithoutChangingTheWeekClosesQuietlyAndKeepsTheBrowsedWeek() = runTest {
        tasks.seed(testTask("cross", weekStart = nextWeek, dueDate = date("2026-12-09")))
        val vm = viewModel()
        runCurrent()
        val overviewTask = (vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.single()

        vm.startEditing(overviewTask)
        vm.updateTitle("Renamed from overview")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        assertNull(vm.uiState.pendingReveal)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals("Renamed from overview", tasks.tasks.single().title)
        assertEquals(nextWeek, tasks.tasks.single().weekStart)
    }

    @Test
    fun movingAnOverviewTaskToAnotherWeekOffersSavedTo() = runTest {
        tasks.seed(testTask("cross", weekStart = nextWeek, dueDate = date("2026-12-09")))
        val vm = viewModel()
        runCurrent()
        vm.startEditing((vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.single())
        vm.clearDueDate() // the deadline would leave the new week, so the user clears it
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(nextWeek.next(), message.week)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun movingAnOverviewTaskIntoTheBrowsedWeekRevealsItWithNoMessage() = runTest {
        tasks.seed(testTask("cross", weekStart = nextWeek, dueDate = date("2026-12-09"), category = TestCategories.FITNESS))
        val vm = viewModel()
        runCurrent()
        vm.startEditing((vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.single())
        vm.moveEditorToPreviousWeek()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.message)
        assertNull(vm.uiState.editor)
        assertEquals("cross", vm.uiState.pendingReveal?.taskId?.value)
        assertTrue(vm.uiState.isExpanded(TestCategories.FITNESS.id))
        assertEquals(listOf("cross"), vm.shownTasks().map { it.id.value })
    }

    @Test
    fun aNewTaskSavedToAnotherWeekOffersSavedTo() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Later")
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(nextWeek, message.week)
    }

    @Test
    fun editingATaskInTheBrowsedWeekRevealsItAsBefore() = runTest {
        tasks.seed(testTask("t", weekStart = thisWeek))
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("t"))
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.message)
        assertEquals("t", vm.uiState.pendingReveal?.taskId?.value)
    }

    @Test
    fun changingOnlyTheDueDateFromTheOverviewClosesQuietly() = runTest {
        tasks.seed(testTask("t", weekStart = thisWeek, dueDate = date("2026-12-09")))
        val vm = viewModel()
        runCurrent()
        vm.startEditing((vm.uiState.dueOverview as DueOverviewState.Loaded).dueToday.single())
        vm.setDueTomorrow()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.message)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(date("2026-12-10"), tasks.tasks.single().dueDate)
    }

    // Re-enabling a repeat on a row whose chain still runs elsewhere (prompt 002 item 1)

    /** A stopped occurrence, as the Dec 8 row of a chain whose later piece is still active (`chainActiveAfter`). */
    private fun strayOccurrence(id: String = "stray") = testTask(
        id,
        weekStart = thisWeek,
        dueDate = date("2026-12-09"),
        occurrence = Occurrence(SeriesId("series-x"), date("2026-12-09"), RepeatRule.DAILY, date("2026-12-08"), chainActiveAfter = true),
    )

    @Test
    fun reEnablingARepeatOnAStrayRowAsksBeforeReplacingTheFollowingOccurrences() = runTest {
        tasks.seed(strayOccurrence())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("stray"))
        assertNull(vm.editor().fields.repeat)
        assertFalse(vm.editor().isRecurring)

        vm.selectRepeat(RepeatRule.DAILY)
        vm.save()

        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor().scopePrompt)
        assertEquals(0, tasks.editCalls)
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING), tasks.editScopes)
        assertEquals(RepeatSchedule(RepeatRule.DAILY), tasks.savedDrafts.single().repeat)
    }

    @Test
    fun aStrayRowEditedWithoutARepeatSavesWithoutAQuestion() = runTest {
        tasks.seed(strayOccurrence())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("stray"))
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
    }

    @Test
    fun reEnablingARepeatOnAStoppedRowWithNoActivePieceAsksNothing() = runTest {
        tasks.seed(stopped())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("stopped"))

        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
    }
}
