package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.yearMonth

/**
 * The editor's Week inside More (AC-TF6, slice B2): Change (or Schedule) opens the week picker in editor mode on the
 * draft's week; "Use week" sets only the draft's week; Move to Inbox removes it. Replaces the inline previous/next week
 * arrows of plan 002 criterion 2.3 (U-03).
 */
class WeeklyPlannerEditorWeekPickerTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    @Test
    fun pickerOpensOnTheDraftWeekInEditorMode() = runTest {
        val yearEnd = week("2026-12-28")
        val task = testTask("a", weekStart = yearEnd)
        val vm = loadedViewModel()
        vm.startEditing(task)

        vm.openEditorWeekPicker()

        val picker = assertNotNull(vm.uiState.weekPicker)
        assertEquals(WeekPickerPurpose.Editor, picker.purpose)
        assertEquals(yearEnd, picker.selected)
        assertEquals(yearEnd.date.yearMonth, picker.month)
    }

    @Test
    fun anInboxTaskPickerOpensOnTheCurrentWeek() = runTest {
        val task = testTask("a", weekStart = null)
        val vm = loadedViewModel()
        vm.startEditing(task)

        vm.openEditorWeekPicker()

        assertEquals(thisWeek, assertNotNull(vm.uiState.weekPicker).selected)
        vm.confirmWeekPicker()
        assertEquals(thisWeek, vm.editor.fields.week)
        assertTrue(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun useWeekSetsOnlyTheDraftWeek() = runTest {
        val due = LocalDate.parse("2026-12-10")
        val task = testTask("a", weekStart = thisWeek, dueDate = due)
        val vm = loadedViewModel()
        vm.startEditing(task)

        vm.openEditorWeekPicker()
        vm.selectPickerWeek(week("2027-01-04"))
        vm.confirmWeekPicker()

        assertNull(vm.uiState.weekPicker)
        assertEquals(week("2027-01-04"), vm.editor.fields.week)
        assertEquals(due, vm.editor.fields.dueDate, "the due date stays")
        assertNotNull(vm.editor.deadlineConflict, "the deadline outside the new week shows its notice")
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the viewed week does not follow the editor")

        vm.moveEditorToPreviousWeek()
        vm.moveEditorToPreviousWeek()
        vm.moveEditorToPreviousWeek()
        vm.moveEditorToPreviousWeek()
        assertEquals(thisWeek, vm.editor.fields.week)
        assertFalse(vm.editor.hasUnsavedChanges, "back on the original week")
    }

    @Test
    fun openingOrDismissingThePickerIsNotAnUnsavedChange() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        tasks.seed(task)
        val vm = loadedViewModel()

        vm.startNewTask(TestCategories.EVENTS.id)
        val fields = vm.editor.fields
        vm.openEditorWeekPicker()
        vm.selectPickerWeek(week("2026-12-21"))
        vm.dismissWeekPicker()
        assertEquals(fields, vm.editor.fields)
        assertFalse(vm.editor.hasUnsavedChanges)

        vm.requestCloseEditor()
        assertNull(vm.uiState.editor, "closes at once, with no discard prompt")

        vm.startEditing(task)
        vm.openEditorWeekPicker()
        vm.requestCloseEditor()
        assertNull(vm.uiState.weekPicker, "Back closes the picker first")
        assertNotNull(vm.uiState.editor, "and keeps the editor")
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)
    }

    @Test
    fun moveToInboxClosesThePickerAndRemovesTheWeek() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        val vm = loadedViewModel()
        vm.startEditing(task)
        assertTrue(vm.editor.canMoveToInbox)

        vm.openEditorWeekPicker()
        vm.moveEditorToInbox()

        assertNull(vm.uiState.weekPicker)
        assertNull(vm.editor.fields.week)
    }

    @Test
    fun thePickerIsIgnoredWhileSaving() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Plan sprint")
        vm.save()

        vm.openEditorWeekPicker()

        assertTrue(vm.editor.isSaving)
        assertNull(vm.uiState.weekPicker)
        assertEquals(thisWeek, vm.editor.fields.week)
        gate.complete(Unit)
        runCurrent()
        assertEquals(thisWeek, tasks.tasks.single().weekStart)
    }
}
