package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeEditorDraftStore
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

/**
 * The V2 editor (section 1): Priority, the planned time, the shortcuts, the repeat end with its scope and validation, and
 * the draft write and v9 restore (AC 02b, 03, 08, 10, 19, 27; B3, B8, B12, B16, B17). Runs against the fakes, which
 * mirror the storage contract; integrated ordering and limits are A's tests.
 */
class WeeklyPlannerV2EditorTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun date(text: String) = LocalDate.parse(text)

    private fun TestScope.viewModel(drafts: FakeEditorDraftStore = FakeEditorDraftStore()) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private fun WeeklyPlannerViewModel.shown(id: String): Task = shownTasks().first { it.id.value == id }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    /** A Daily occurrence on Wednesday 9 December whose chain ends after [count] slots (Wed, Thu, Fri for 3). */
    private fun counted(id: String = "rec", count: Int = 3, priority: TaskPriority = TaskPriority.MEDIUM, time: LocalTime? = null): Task {
        val until = date("2026-12-09").let { LocalDate.fromEpochDays(it.toEpochDays() + count - 1) }
        return testTask(
            id,
            weekStart = thisWeek,
            dueDate = date("2026-12-09"),
            occurrence = Occurrence(
                SeriesId("series-c"),
                date("2026-12-09"),
                RepeatRule.DAILY,
                until,
                end = RepeatEnd.AfterCount(count),
                endDate = until,
            ),
            priority = priority,
            plannedTime = time,
        )
    }

    // AC 10: priority

    @Test
    fun aNewTaskIsMediumAndSavesTheChosenPriority() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertEquals(TaskPriority.MEDIUM, vm.editor.fields.priority)
        vm.updateTitle("Report")
        vm.selectPriority(TaskPriority.HIGH)
        vm.save()
        runCurrent()

        assertEquals(TaskPriority.HIGH, tasks.savedDrafts.single().priority)
        assertEquals(TaskPriority.HIGH, assertNotNull(tasks.getTask(tasks.createIds.single())).priority)
    }

    @Test
    fun aPriorityOrTimeChangeOnAnOccurrenceAsksBothScopes() = runTest {
        tasks.seed(counted())
        val vm = viewModel()
        runCurrent()
        val changes = listOf<(WeeklyPlannerViewModel) -> Unit>(
            { it.selectPriority(TaskPriority.LOW) },
            {
                it.openPlannedTimePicker()
                it.pickPlannedTime(LocalTime(17, 0))
            },
        )
        changes.forEach { change ->
            vm.startEditing(vm.shown("rec"))
            change(vm)
            vm.save()
            assertEquals(ScopePrompt(allowThisOccurrence = true), vm.editor.scopePrompt)
            vm.dismissScopePrompt()
            vm.confirmDiscard()
        }
        assertEquals(0, tasks.editCalls)
    }

    // AC 03 / B3: planned day and time

    @Test
    fun aTimeNeedsADayAndClearingTheDayClearsIt() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.openPlannedTimePicker()
        assertFalse(vm.editor.isPickingPlannedTime, "no time row without a day")
        vm.pickPlannedTime(LocalTime(9, 30))
        assertNull(vm.editor.fields.plannedTime)

        vm.setDueToday()
        vm.openPlannedTimePicker()
        assertTrue(vm.editor.isPickingPlannedTime)
        vm.pickPlannedTime(LocalTime(9, 30, 45))
        assertFalse(vm.editor.isPickingPlannedTime)
        assertEquals(LocalTime(9, 30), vm.editor.fields.plannedTime, "minute precision")

        vm.removePlannedTime()
        assertNull(vm.editor.fields.plannedTime)
        assertEquals(date("2026-12-09"), vm.editor.fields.dueDate, "Remove time keeps the day")

        vm.openPlannedTimePicker()
        vm.pickPlannedTime(LocalTime(14, 0))
        vm.clearDueDate()
        assertNull(vm.editor.fields.dueDate)
        assertNull(vm.editor.fields.plannedTime, "clearing the day clears the time")
    }

    @Test
    fun aDayWithATimeIsSavedAndCancellingThePickerKeepsTheTime() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Call")
        vm.setDueTomorrow()
        vm.openPlannedTimePicker()
        vm.pickPlannedTime(LocalTime(9, 0))
        vm.openPlannedTimePicker()
        vm.dismissPlannedTimePicker()
        assertEquals(LocalTime(9, 0), vm.editor.fields.plannedTime)
        vm.save()
        runCurrent()

        val saved = tasks.savedDrafts.single()
        assertEquals(date("2026-12-10"), saved.dueDate)
        assertEquals(LocalTime(9, 0), saved.plannedTime)
        assertEquals(LocalTime(9, 0), assertNotNull(tasks.getTask(tasks.createIds.single())).plannedTime)
    }

    // AC 08 / B8: shortcuts follow the editor's week and today

    @Test
    fun onSundayTomorrowIsNotAShortcutOfTheCurrentWeek() = runTest {
        clock.now = Instant.parse("2026-12-13T09:00:00Z")
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertEquals(thisWeek, vm.editor.fields.week)
        vm.setDueTomorrow()
        assertNull(vm.editor.fields.dueDate, "Tomorrow (Monday) is hidden on Sunday")
        vm.setDueToday()
        assertEquals(date("2026-12-13"), vm.editor.fields.dueDate)
    }

    @Test
    fun anotherWeekHasNoShortcutsAndABacklogTaskHasBoth() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.showNextWeek()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.setDueToday()
        vm.setDueTomorrow()
        assertNull(vm.editor.fields.dueDate, "no shortcut outside the current week")
        assertEquals(emptySet(), plannedDayShortcuts(vm.editor.fields.week, vm.uiState.today))

        vm.moveEditorToInbox()
        vm.setDueTomorrow()
        assertEquals(date("2026-12-10"), vm.editor.fields.dueDate, "a Backlog task has both shortcuts")
    }

    // B9 / B12: the repeat end

    @Test
    fun onDateWithoutADateOpensTheCalendarAndOnlyAPickedDateSelectsIt() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectRepeatEnd(RepeatEndKind.UNTIL)
        assertNull(vm.editor.datePicker, "ignored without a repeat")

        vm.selectRepeat(RepeatRule.DAILY)
        vm.selectRepeatEnd(RepeatEndKind.UNTIL)
        assertEquals(DatePickerPurpose.RepeatEnd, vm.editor.datePicker)
        assertEquals(RepeatEndKind.NEVER, vm.editor.fields.repeatEndKind)
        vm.dismissDatePicker()
        assertEquals(RepeatEndKind.NEVER, vm.editor.fields.repeatEndKind, "cancel leaves the end unchanged")

        vm.selectRepeatEnd(RepeatEndKind.UNTIL)
        vm.pickDate(date("2026-12-20"))
        assertEquals(RepeatEndKind.UNTIL, vm.editor.fields.repeatEndKind)
        assertEquals(date("2026-12-20"), vm.editor.fields.repeatUntil)
        assertNull(vm.editor.fields.dueDate, "the end date is not the planned day")

        vm.selectRepeatEnd(RepeatEndKind.NEVER)
        vm.selectRepeatEnd(RepeatEndKind.UNTIL)
        assertNull(vm.editor.datePicker, "a kept date is reselected without the calendar")
        assertEquals(RepeatEndKind.UNTIL, vm.editor.fields.repeatEndKind)
    }

    @Test
    fun theEndCalendarOpensOnTheSeriesFirstSlot() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectRepeat(RepeatRule.DAILY)
        // A new Daily series planned Friday 11 December starts on that slot (U2).
        vm.openDuePicker()
        vm.pickDate(date("2026-12-11"))
        assertEquals(date("2026-12-11"), repeatEndPickerStart(vm.editor, vm.uiState.today))
        vm.selectRepeatEnd(RepeatEndKind.UNTIL)
        vm.pickDate(date("2026-12-31"))
        assertEquals(date("2026-12-31"), repeatEndPickerStart(vm.editor, vm.uiState.today), "then the chosen date")
    }

    @Test
    fun anEndChangeOnAnOccurrenceOffersOnlyThisAndFollowing() = runTest {
        tasks.seed(counted())
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("rec"))
        assertEquals(RepeatEndKind.COUNT, vm.editor.fields.repeatEndKind)
        assertEquals("3", vm.editor.fields.repeatCountText)

        vm.updateRepeatCount("5")
        vm.save()
        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor.scopePrompt)
        vm.chooseSaveScope(ChangeScope.THIS_OCCURRENCE)
        assertNotNull(vm.editor.scopePrompt, "This occurrence is not offered")
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING), tasks.editScopes)
        assertEquals(RepeatEnd.AfterCount(5), tasks.savedDrafts.single().repeatEnd)
    }

    @Test
    fun theCountMustBeOneTo999AndKeepsAllDigits() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Stretch")
        vm.selectRepeat(RepeatRule.DAILY)
        vm.selectRepeatEnd(RepeatEndKind.COUNT)
        vm.toggleMore() // closes More, so the refused Save has to open it
        vm.updateRepeatCount("1234")
        assertEquals("1234", vm.editor.fields.repeatCountText, "every digit is kept, never shortened (F001 F1)")
        vm.updateRepeatCount("1a2b34")
        assertEquals("1234", vm.editor.fields.repeatCountText, "letters refuse the edit whole (D028)")

        listOf("1234", "", "0").forEach { text ->
            vm.updateRepeatCount(text)
            vm.save()
            assertEquals(0, tasks.createCalls, "\"$text\" is refused")
            assertIs<TaskInputError.RepeatCountOutOfRange>(vm.editor.errorFor(TaskInputField.REPEAT_END))
            assertEquals(TaskInputField.REPEAT_END, vm.editor.focusRequest?.field)
            assertTrue(vm.editor.moreExpanded, "the end controls are inside More")
            assertEquals(
                "Enter a number from 1 to 999.",
                PlannerText.inputErrorMessage(
                    assertNotNull(vm.editor.errorFor(TaskInputField.REPEAT_END)),
                    EnglishWeekRangeFormat,
                    EnglishTaskDateFormat,
                ),
            )
        }

        vm.updateRepeatCount("4")
        vm.save()
        runCurrent()
        assertEquals(RepeatEnd.AfterCount(4), tasks.savedDrafts.single().repeatEnd)
        val occurrence = assertNotNull(assertNotNull(tasks.getTask(tasks.createIds.single())).occurrence)
        assertEquals(RepeatEnd.AfterCount(4), occurrence.end)
    }

    @Test
    fun anEndBeforeTheFirstSlotIsShownFromTheRejection() = runTest {
        val vm = viewModel()
        runCurrent()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Run")
        vm.selectRepeat(RepeatRule.DAILY)
        vm.openDuePicker()
        vm.pickDate(date("2026-12-11"))
        vm.selectRepeatEnd(RepeatEndKind.UNTIL)
        vm.pickDate(date("2026-12-10"))
        vm.save()
        runCurrent()

        assertEquals(TaskInputError.RepeatEndBeforeFirst(date("2026-12-11")), vm.editor.errorFor(TaskInputField.REPEAT_END))
        assertEquals(1, tasks.createCalls)
        assertNull(tasks.getTask(tasks.createIds.single()), "nothing is written")
    }

    // AC 27 / B16: the last slot of a limited series

    @Test
    fun theLastOccurrenceOfALimitedSeriesOpensWithRepeatNoneAndAsksNothing() = runTest {
        val last = testTask(
            "last",
            weekStart = thisWeek,
            dueDate = date("2026-12-11"),
            occurrence = Occurrence(
                SeriesId("series-l"),
                date("2026-12-11"),
                RepeatRule.DAILY,
                date("2026-12-11"),
                end = RepeatEnd.AfterCount(1),
                endDate = date("2026-12-11"),
            ),
        )
        tasks.seed(last)
        val vm = viewModel()
        runCurrent()
        vm.startEditing(vm.shown("last"))
        assertNull(vm.editor.fields.repeat)
        assertEquals(RepeatEndKind.NEVER, vm.editor.fields.repeatEndKind)
        vm.updateTitle("Last one")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor, "no scope question")
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
        assertEquals(RepeatEnd.Never, tasks.savedDrafts.single().repeatEnd)
    }

    // AC 19: the draft keeps priority, time and end

    @Test
    fun theDraftAlwaysWritesPriorityAndEndKindAndKeepsTimeAndCount() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        settle()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Draft")
        settle()
        val plain = assertNotNull(drafts.stored)
        assertEquals(TaskPriority.MEDIUM, plain.priority)
        assertEquals(RepeatEndKind.NEVER, plain.repeatEndKind, "never null, so null only means a v9 draft")

        vm.selectPriority(TaskPriority.HIGH)
        vm.setDueToday()
        vm.openPlannedTimePicker()
        vm.pickPlannedTime(LocalTime(7, 15))
        vm.selectRepeat(RepeatRule.DAILY)
        vm.selectRepeatEnd(RepeatEndKind.COUNT)
        vm.updateRepeatCount("12")
        settle()
        val full = assertNotNull(drafts.stored)
        assertEquals(TaskPriority.HIGH, full.priority)
        assertEquals(LocalTime(7, 15), full.plannedTime)
        assertEquals(RepeatEndKind.COUNT, full.repeatEndKind)
        assertEquals(12L, full.repeatCount)

        // A process restart restores all of it.
        val restored = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(full), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        settle()
        val fields = assertNotNull(restored.uiState.editor).fields
        assertEquals(TaskPriority.HIGH, fields.priority)
        assertEquals(LocalTime(7, 15), fields.plannedTime)
        assertEquals(RepeatEndKind.COUNT, fields.repeatEndKind)
        assertEquals("12", fields.repeatCountText)
    }

    // AC 02b / B17: restoring v9 drafts

    private fun v9Draft(target: TaskId?, weekStart: WeekStart? = thisWeek, due: LocalDate? = null, repeat: RepeatRule? = null) =
        EditorDraft(
            targetTaskId = target,
            newTaskId = if (target == null) TaskId("new-1") else null,
            editorReturn = EditorReturn.WEEK,
            detailReturn = null,
            listId = null,
            tab = EditorDraftTab.WEEK,
            viewedWeek = thisWeek,
            title = "Legacy",
            category = TestCategories.WORK_TASKS.id,
            notes = "",
            contentMode = app.dayflow.task.TaskContentMode.NOTES,
            weekStart = weekStart,
            dueDate = due,
            repeatRule = repeat,
            weekdays = emptySet(),
            reminderAt = null,
            moreExpanded = false,
            initialCategory = TestCategories.WORK_TASKS.id,
            initialWeekStart = weekStart,
            updatedAt = Instant.parse("2026-12-09T08:00:00Z"),
            items = emptyList(),
        )

    @Test
    fun aV9EditDraftOfALimitedOccurrenceInheritsAndSavesUnchanged() = runTest {
        val stored = counted("rec", priority = TaskPriority.HIGH, time = LocalTime(9, 0)).copy(title = "Legacy")
        tasks.seed(stored)
        val legacy = v9Draft(stored.id, due = stored.dueDate, repeat = RepeatRule.DAILY)
        assertNull(legacy.priority)
        assertNull(legacy.repeatEndKind)
        val vm = viewModel(FakeEditorDraftStore(legacy))
        settle()

        val fields = vm.editor.fields
        assertEquals(TaskPriority.HIGH, fields.priority, "the stored task's priority")
        assertEquals(LocalTime(9, 0), fields.plannedTime, "the stored task's time")
        assertEquals(RepeatEndKind.COUNT, fields.repeatEndKind, "the stored occurrence's end")
        assertEquals("3", fields.repeatCountText)
        assertEquals(fields.comparable(), vm.editor.initial.comparable(), "no unsaved change")

        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor, "no scope question: nothing series-wide changed")
        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
        assertEquals(RepeatEnd.AfterCount(3), tasks.savedDrafts.single().repeatEnd)
        assertEquals(stored.occurrence, assertNotNull(tasks.getTask(stored.id)).occurrence, "neither split nor a changed end")
    }

    @Test
    fun aV9NewTaskDraftRestoresAsMediumWithNoTimeAndNeverEnds() = runTest {
        val vm = viewModel(FakeEditorDraftStore(v9Draft(null, due = date("2026-12-10"), repeat = RepeatRule.DAILY)))
        settle()
        val fields = vm.editor.fields
        assertEquals(TaskPriority.MEDIUM, fields.priority)
        assertNull(fields.plannedTime)
        assertEquals(RepeatEndKind.NEVER, fields.repeatEndKind)
        assertEquals(RepeatEnd.Never, fields.repeatEnd)
    }
}
