package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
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
import kotlinx.datetime.LocalDate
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
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), backgroundScope).also { runCurrent() }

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

        vm.startNewTask(Category.FITNESS)
        assertFalse(vm.editor.moreExpanded, "every editor starts collapsed")
    }

    @Test
    fun aDeadlineOutsideTheWeekOpensMoreAndFocusesTheDueDate() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(Category.WORK_TASKS)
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
        vm.startNewTask(Category.WORK_TASKS)

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.TITLE, vm.editor.focusRequest?.field)
        assertFalse(vm.editor.moreExpanded)
    }

    @Test
    fun aTitleErrorWithAnErrorInsideMoreFocusesTitleAndStillOpensMore() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(Category.WORK_TASKS)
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
        vm.startNewTask(Category.WORK_TASKS)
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
}
