package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.TaskPriority
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/** The details page's priority line (F001 F3): every value named, High and Low led by the rows' arrow. */
class DetailPriorityTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)

    @Test
    fun everyPriorityHasItsDetailsText() {
        assertEquals("High priority", PlannerText.priorityDetail(TaskPriority.HIGH))
        assertEquals("Medium priority", PlannerText.priorityDetail(TaskPriority.MEDIUM))
        assertEquals("Low priority", PlannerText.priorityDetail(TaskPriority.LOW))
    }

    @Test
    fun theDetailsMarkerIsTheRowArrowAndMediumHasNone() {
        assertEquals(PlannerIcons.ArrowUpward, priorityMarkerIcon(TaskPriority.HIGH))
        assertNull(priorityMarkerIcon(TaskPriority.MEDIUM))
        assertEquals(PlannerIcons.ArrowDownward, priorityMarkerIcon(TaskPriority.LOW))
    }

    @Test
    fun theDetailsStateCarriesEachPriority() = runTest {
        val week = week("2026-12-07")
        tasks.seed(
            *TaskPriority.entries.map { testTask(it.id, title = "Task ${it.id}", category = TestCategories.WORK_TASKS, weekStart = week, priority = it) }
                .toTypedArray(),
        )
        val vm = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        runCurrent()
        TaskPriority.entries.forEach { priority ->
            vm.openTask(vm.shownTasks().single { it.id.value == priority.id })
            val shown = assertNotNull(vm.uiState.detail).task
            assertEquals(priority, assertNotNull(shown).priority)
            assertEquals(priority.id, shown.id.value, "the details show the opened task")
            vm.closeDetail()
        }
    }
}
