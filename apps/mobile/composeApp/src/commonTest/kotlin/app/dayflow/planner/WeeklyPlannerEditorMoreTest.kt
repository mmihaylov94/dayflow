package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskInputField
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

/**
 * The editor's More section (AC-TF16, AC-TF17; slice B2): collapsed by default and not an unsaved change; a refused
 * Save with an error inside More opens it and focuses the first refused control; errors outside More leave it alone.
 */
class WeeklyPlannerEditorMoreTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    @Test
    fun moreStartsCollapsedAndTogglingItIsNotAnUnsavedChange() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        assertFalse(vm.editor.moreExpanded)

        vm.toggleMore()
        assertTrue(vm.editor.moreExpanded)
        assertFalse(vm.editor.hasUnsavedChanges)
        vm.toggleMore()
        assertFalse(vm.editor.moreExpanded)
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor, "closes at once")

        vm.startNewTask(TestCategories.FITNESS.id)
        assertFalse(vm.editor.moreExpanded, "every editor starts collapsed")
    }

    @Test
    fun aDeadlineOutsideTheWeekOpensMoreAndFocusesTheDueDate() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Plan")
        vm.setDueToday()
        vm.moveEditorToNextWeek()
        assertFalse(vm.editor.moreExpanded)

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.DUE_DATE, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.moreExpanded)
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun aTitleErrorAloneLeavesMoreCollapsed() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.TITLE, vm.editor.focusRequest?.field)
        assertFalse(vm.editor.moreExpanded)
    }

    @Test
    fun aTitleErrorWithAnErrorInsideMoreFocusesTitleAndStillOpensMore() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.selectWeeklySchedule(chooseDays = true)

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.TITLE, vm.editor.focusRequest?.field, "the first refused field, in form order")
        assertTrue(vm.editor.moreExpanded, "the weekday error inside More is shown too")
    }

    @Test
    fun anUndatedRepeatsReminderOutsideTheOccurrenceWindowIsRefusedBeforeWriting() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Stretch")
        vm.selectRepeat(RepeatRule.DAILY)
        vm.openReminderPicker()
        vm.pickDate(LocalDate.parse("2026-12-20"))
        vm.pickReminderTime(LocalTime(9, 0))
        vm.toggleMore()
        vm.toggleMore()
        assertFalse(vm.editor.moreExpanded)

        vm.save()
        runCurrent()

        assertEquals(ReminderError.OUTSIDE_OCCURRENCE_WINDOW, vm.editor.reminderError)
        assertEquals(TaskInputField.REMINDER, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.moreExpanded)
        assertEquals(0, tasks.createCalls)

        vm.removeReminder()
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertNull(tasks.tasks.single().dueDate, "a repeat needs a week, not a deadline")
    }

    /**
     * Mon 30 Nov's undated Daily row, moved earlier to the week of 7 Dec with "This occurrence": a split keeps it on
     * 30 Nov ([app.dayflow.task.splitPlacement]), so its reminder window is measured from 30 Nov, not from the first slot
     * of the week it shows in.
     */
    private fun movedDailyRow() = testTask(
        "moved",
        title = "Stretch",
        weekStart = thisWeek,
        occurrence = Occurrence(SeriesId("series-moved"), LocalDate.parse("2026-11-30"), RepeatRule.DAILY, null),
    )

    private fun TestScope.saveReminderForFollowing(vm: WeeklyPlannerViewModel, task: Task, on: String) {
        vm.startEditing(task)
        vm.openReminderPicker()
        vm.pickDate(LocalDate.parse(on))
        vm.pickReminderTime(LocalTime(9, 0))
        vm.save()
        assertNotNull(vm.editor.scopePrompt, "a repeating row asks which occurrences change")
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
    }

    @Test
    fun aSplitReminderOutsideTheMovedRowsOwnDayIsRefusedAsAReminderErrorNotAStorageError() = runTest {
        val task = movedDailyRow()
        tasks.seed(task)
        val vm = loadedViewModel()

        saveReminderForFollowing(vm, task, on = "2026-12-11")

        // Fri 11 Dec is 11 days after 30 Nov. Measured from Mon 7 Dec it fitted, and storage then refused the save.
        assertEquals(ReminderError.OUTSIDE_OCCURRENCE_WINDOW, vm.editor.reminderError)
        assertNull(vm.editor.failure, "no storage error")
        assertEquals(TaskInputField.REMINDER, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.moreExpanded)
        assertEquals(0, tasks.editCalls, "nothing is written")
        assertNull(tasks.tasks.single().reminderAt)
    }

    @Test
    fun aSplitReminderWithinTheMovedRowsOwnDayIsSaved() = runTest {
        clock.now = Instant.parse("2026-11-24T09:00:00Z")
        val task = movedDailyRow()
        tasks.seed(task)
        val vm = loadedViewModel()

        saveReminderForFollowing(vm, task, on = "2026-11-25")

        // Wed 25 Nov is 5 days before 30 Nov; measured from Mon 7 Dec (12 days) it used to be refused.
        assertNull(vm.uiState.editor, "saved")
        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING), tasks.editScopes)
        assertEquals(LocalDateTime.parse("2026-11-25T09:00"), tasks.tasks.single().reminderAt)
    }

    // F001 FU1: an explicitly picked reminder is kept as entered on a "This and following" split that moves the row; an
    // inherited one moves with the occurrence. Fri 11 Dec's undated Daily row changed to Tue and Thu goes to Tue 15 Dec in
    // the week of 14 Dec (no Tue/Thu slot is left in its own week).

    private fun fridayRow(reminder: LocalDateTime? = null) = testTask(
        "friday",
        title = "Stretch",
        weekStart = thisWeek,
        occurrence = Occurrence(SeriesId("series-friday"), LocalDate.parse("2026-12-11"), RepeatRule.DAILY, null),
        reminderAt = reminder,
    )

    /** Opens [task] and changes it to Weekly, Choose days, Tuesday and Thursday; nothing else. */
    private fun TestScope.openAsTueThu(task: Task): WeeklyPlannerViewModel {
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.selectWeeklySchedule(chooseDays = true)
        val days = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)
        (vm.editor.fields.weekdays xor days).forEach(vm::toggleRepeatWeekday)
        assertEquals(days, vm.editor.fields.weekdays)
        return vm
    }

    private fun WeeklyPlannerViewModel.pickReminder(on: String) {
        openReminderPicker()
        pickDate(LocalDate.parse(on))
        pickReminderTime(LocalTime(9, 0))
    }

    private fun TestScope.saveFollowing(vm: WeeklyPlannerViewModel) {
        vm.save()
        assertNotNull(vm.editor.scopePrompt, "a repeating row asks which occurrences change")
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
    }

    @Test
    fun anExplicitlyPickedReminderOnTheRowsNewDayIsSavedAsEntered() = runTest {
        val task = fridayRow()
        val vm = openAsTueThu(task)
        vm.pickReminder("2026-12-15")

        saveFollowing(vm)

        assertNull(vm.uiState.editor, "saved, not refused as outside the occurrence window")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(week("2026-12-14"), saved.weekStart)
        assertEquals(LocalDateTime.parse("2026-12-15T09:00"), saved.reminderAt)
    }

    @Test
    fun anExplicitReminderThatReplacesADifferentStoredOneIsSavedAsEntered() = runTest {
        val task = fridayRow(reminder = LocalDateTime.parse("2026-12-10T18:00"))
        val vm = openAsTueThu(task)
        vm.pickReminder("2026-12-15")

        saveFollowing(vm)

        assertNull(vm.uiState.editor, "saved")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(LocalDateTime.parse("2026-12-15T09:00"), saved.reminderAt)
    }

    @Test
    fun anExplicitlyPickedReminderOnTheOldDayStaysThereInsteadOfMovingAWeek() = runTest {
        val task = fridayRow()
        val vm = openAsTueThu(task)
        vm.pickReminder("2026-12-11")

        saveFollowing(vm)

        assertNull(vm.uiState.editor, "saved")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(LocalDateTime.parse("2026-12-11T09:00"), saved.reminderAt, "as entered, not moved to Fri 18 Dec")
    }

    @Test
    fun anExplicitReminderOutsideTheWindowMeasuredFromTheNewDayIsStillRefusedWithNothingWritten() = runTest {
        val task = fridayRow()
        val vm = openAsTueThu(task)
        vm.pickReminder("2026-12-23") // 8 days after Tue 15 Dec.

        saveFollowing(vm)

        assertEquals(ReminderError.OUTSIDE_OCCURRENCE_WINDOW, vm.editor.reminderError)
        assertNull(vm.editor.failure, "a reminder error, not a storage error")
        assertEquals(TaskInputField.REMINDER, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.moreExpanded)
        assertEquals(0, tasks.editCalls, "nothing is written")
        assertNull(tasks.tasks.single { it.id == task.id }.reminderAt)
    }

    @Test
    fun anInheritedReminderMovesWithTheUndatedRowToItsNewDay() = runTest {
        val task = fridayRow(reminder = LocalDateTime.parse("2026-12-11T09:00"))
        val vm = openAsTueThu(task)

        saveFollowing(vm)

        assertNull(vm.uiState.editor, "saved")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(week("2026-12-14"), saved.weekStart)
        assertEquals(LocalDateTime.parse("2026-12-15T09:00"), saved.reminderAt, "9:00 on the row's day, not Fri 18 Dec")
    }

    @Test
    fun aReminderWhoseTimeAloneChangedMovesWithTheRowAtTheNewTime() = runTest {
        // Review repair R3: the stored date with a new time is an inherited date, so it moves to the row's new day.
        val task = fridayRow(reminder = LocalDateTime.parse("2026-12-11T09:00"))
        val vm = openAsTueThu(task)
        vm.openReminderPicker()
        vm.pickDate(LocalDate.parse("2026-12-11"))
        vm.pickReminderTime(LocalTime(10, 0))
        assertEquals(LocalDateTime.parse("2026-12-11T10:00"), vm.editor.fields.reminderAt, "only the time changed")

        saveFollowing(vm)

        assertNull(vm.uiState.editor, "saved, not refused")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(week("2026-12-14"), saved.weekStart)
        assertEquals(LocalDateTime.parse("2026-12-15T10:00"), saved.reminderAt, "10:00 on the row's new day, not Fri 11")
    }

    // F001 FU1, adding a repeat: an undated one-off in an earlier week that gets a Daily repeat starts its series at the first
    // slot on or after today, k weeks later, and an unchanged reminder moves k weeks with the row. The editor checks it after
    // the move, as storage does, so it no longer refuses a reminder that storage would accept.

    private fun oneOffInAnEarlierWeek(reminder: String) = testTask(
        "earlier",
        title = "Stretch",
        weekStart = week("2026-11-30"), // The clock is Wed 9 Dec: the series starts Wed 9 Dec, k = 1.
        reminderAt = LocalDateTime.parse(reminder),
    )

    @Test
    fun anUnchangedReminderOfAnUndatedOneOffIsCheckedAfterTheMoveWhenARepeatIsAdded() = runTest {
        // Mon 30 Nov 09:00 is 9 days before Wed 9 Dec (outside the window if checked unmoved), but moved to Mon 7 Dec it
        // is 2 days before.
        val task = oneOffInAnEarlierWeek("2026-11-30T09:00")
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        vm.selectRepeat(RepeatRule.DAILY)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor, "saved")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-09"), saved.occurrence?.occurrenceDate)
        assertEquals(week("2026-12-07"), saved.weekStart)
        assertEquals(LocalDateTime.parse("2026-12-07T09:00"), saved.reminderAt, "moved one week with the row")
    }

    @Test
    fun anUnchangedReminderStillOutsideTheWindowAfterTheMoveIsRefusedAsAReminderError() = runTest {
        // Mon 23 Nov 09:00 moves to Mon 30 Nov, 9 days before Wed 9 Dec.
        val task = oneOffInAnEarlierWeek("2026-11-23T09:00")
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        vm.selectRepeat(RepeatRule.DAILY)

        vm.save()
        runCurrent()

        assertEquals(ReminderError.OUTSIDE_OCCURRENCE_WINDOW, vm.editor.reminderError)
        assertNull(vm.editor.failure, "a reminder error, not a storage error")
        assertEquals(0, tasks.editCalls, "nothing is written")
    }

    // F002 G1: a "This and following" split of a dated row measures an explicit reminder from the deadline the row has after
    // the split. Fri 11 Dec's dated Daily row (due Fri 11 Dec) changed to Tue and Thu goes to Tue 15 Dec (week of 14 Dec)
    // and its deadline to Fri 18 Dec (clock Wed 9 Dec 2026).

    private fun datedFridayRow() = testTask(
        "dated-friday",
        title = "Stretch",
        weekStart = thisWeek,
        dueDate = LocalDate.parse("2026-12-11"),
        occurrence = Occurrence(SeriesId("series-dated"), LocalDate.parse("2026-12-11"), RepeatRule.DAILY, null),
    )

    private fun TestScope.datedSplit(reminder: String?): Pair<WeeklyPlannerViewModel, Task> {
        val task = datedFridayRow()
        val vm = openAsTueThu(task)
        reminder?.let { vm.pickReminder(it.substringBefore("T")) }
        saveFollowing(vm)
        return vm to task
    }

    private fun TestScope.assertDatedSplitSaved(reminder: String?) {
        val (vm, task) = datedSplit(reminder)

        assertNull(vm.uiState.editor, "saved")
        val saved = tasks.tasks.single { it.id == task.id }
        assertEquals(LocalDate.parse("2026-12-15"), saved.occurrence?.occurrenceDate)
        assertEquals(week("2026-12-14"), saved.weekStart)
        assertEquals(LocalDate.parse("2026-12-18"), saved.dueDate)
        assertEquals(reminder?.let(LocalDateTime::parse), saved.reminderAt, "as entered")
        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING), tasks.editScopes)
        assertEquals(reminder?.let(LocalDateTime::parse), tasks.savedDrafts.single().reminderAt, "editTask got the entered reminder")
    }

    private fun TestScope.assertDatedSplitRefused(reminder: String) {
        val (vm, task) = datedSplit(reminder)

        assertEquals(ReminderError.OUTSIDE_WINDOW, vm.editor.reminderError, "the due-date window error: the split is dated")
        assertNull(vm.editor.failure, "a reminder error, not a storage error")
        assertEquals(TaskInputField.REMINDER, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.moreExpanded)
        assertEquals(0, tasks.editCalls, "nothing is written")
        assertEquals(task, tasks.tasks.single { it.id == task.id })
    }

    @Test
    fun aDatedSplitWithoutAReminderSavesOnTuesdayWithTheMovedDeadline() = runTest { assertDatedSplitSaved(null) }

    @Test
    fun aDatedSplitReminderOnTheMovedDeadlineIsSavedAsEntered() = runTest { assertDatedSplitSaved("2026-12-18T09:00") }

    @Test
    fun aDatedSplitReminderSixDaysAfterTheMovedDeadlineIsSavedAsEntered() = runTest { assertDatedSplitSaved("2026-12-24T09:00") }

    @Test
    fun aDatedSplitReminderSevenDaysBeforeTheMovedDeadlineIsRefusedWithTheDueDateError() = runTest {
        assertDatedSplitRefused("2026-12-11T09:00")
    }

    @Test
    fun aDatedSplitReminderSevenDaysAfterTheMovedDeadlineIsRefusedWithTheDueDateError() = runTest {
        assertDatedSplitRefused("2026-12-25T09:00")
    }

    private infix fun <T> Set<T>.xor(other: Set<T>): Set<T> = (this - other) + (other - this)
}
