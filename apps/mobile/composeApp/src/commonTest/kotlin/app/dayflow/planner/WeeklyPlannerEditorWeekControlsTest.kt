package app.dayflow.planner

import app.dayflow.task.Category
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
import kotlinx.datetime.TimeZone

/** The editor's compact week row: "Change" reveals inline previous/next week buttons (plan 002 criterion 2.3, U-03). */
class WeeklyPlannerEditorWeekControlsTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    @Test
    fun weekControlsStartClosedInEveryNewEditor() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        tasks.seed(task)
        val vm = loadedViewModel()

        vm.startNewTask(Category.WORK_TASKS)
        assertFalse(vm.editor.isWeekControlsOpen)
        vm.showWeekControls()
        assertTrue(vm.editor.isWeekControlsOpen)
        vm.requestCloseEditor()

        vm.startEditing(task)
        assertFalse(vm.editor.isWeekControlsOpen, "after a cancelled new-task editor")
        vm.showWeekControls()
        vm.updateTitle("Changed")
        vm.requestCloseEditor()
        vm.confirmDiscard()

        vm.openCategoryChooser()
        vm.chooseCategory(Category.FITNESS)
        assertFalse(vm.editor.isWeekControlsOpen, "after a discarded edit")
        vm.showWeekControls()
        vm.updateTitle("Run 5k")
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)

        vm.startNewTask(Category.SHOPPING)
        assertFalse(vm.editor.isWeekControlsOpen, "after a successful save")
    }

    @Test
    fun changeIsNotAnUnsavedChange() = runTest {
        val task = testTask("a", weekStart = thisWeek)
        tasks.seed(task)
        val vm = loadedViewModel()

        vm.startNewTask(Category.EVENTS)
        val fields = vm.editor.fields
        vm.showWeekControls()
        assertEquals(fields, vm.editor.fields)
        assertFalse(vm.editor.hasUnsavedChanges)
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor, "closes at once, with no discard prompt")

        vm.startEditing(task)
        vm.showWeekControls()
        assertFalse(vm.editor.hasUnsavedChanges)
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)
    }

    @Test
    fun arrowsMoveTheEditorWeekOneWeekPerTap() = runTest {
        val yearEnd = week("2026-12-28")
        val task = testTask("a", weekStart = yearEnd)
        val vm = loadedViewModel()
        vm.startEditing(task)
        vm.showWeekControls()

        vm.moveEditorToNextWeek()
        assertEquals(week("2027-01-04"), vm.editor.fields.week)
        assertTrue(vm.editor.hasUnsavedChanges)

        vm.moveEditorToPreviousWeek()
        assertEquals(yearEnd, vm.editor.fields.week)
        assertFalse(vm.editor.hasUnsavedChanges, "back on the original week")

        vm.moveEditorToPreviousWeek()
        assertEquals(week("2026-12-21"), vm.editor.fields.week)

        assertTrue(vm.editor.isWeekControlsOpen, "the controls stay open while moving")
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the viewed week does not follow the editor")
    }

    @Test
    fun changeAndArrowsAreIgnoredWhileSaving() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startNewTask(Category.WORK_TASKS)
        vm.updateTitle("Plan sprint")
        vm.save()

        vm.showWeekControls()
        vm.moveEditorToNextWeek()

        assertTrue(vm.editor.isSaving)
        assertFalse(vm.editor.isWeekControlsOpen)
        assertEquals(thisWeek, vm.editor.fields.week)
        gate.complete(Unit)
        runCurrent()
        assertEquals(thisWeek, tasks.tasks.single().weekStart)
    }
}
