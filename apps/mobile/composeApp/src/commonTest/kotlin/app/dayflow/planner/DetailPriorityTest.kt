package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.TaskPriority
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.theme.DarkDayflowColors
import app.dayflow.theme.DayflowColors
import app.dayflow.theme.LightDayflowColors
import app.dayflow.theme.dayflowColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The details page's priority line (F001 F3) and the shared priority glyph (post-v2 smoke fixes AC2.1, AC2.2, AC2.6):
 * every value named, High and Low led by the rows' glyph in the rows' colour.
 */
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
    fun theMarkerIsTheWarningTriangleOrTheDoubleChevronAndMediumHasNone() {
        assertEquals(PlannerIcons.PriorityHigh, priorityMarkerIcon(TaskPriority.HIGH))
        assertNull(priorityMarkerIcon(TaskPriority.MEDIUM))
        assertEquals(PlannerIcons.PriorityLow, priorityMarkerIcon(TaskPriority.LOW))
        assertEquals(18f, PriorityMarkerSize.value, "AC2.8: an 18 to 20 dp marker")
    }

    @Test
    fun theMarkerColoursAreThePrototypeAmberAndBlueInEachTheme() {
        assertEquals(Color(0xFF8F4E00), priorityTint(TaskPriority.HIGH, LightDayflowColors))
        assertEquals(Color(0xFF2D5FA6), priorityTint(TaskPriority.LOW, LightDayflowColors))
        assertEquals(Color(0xFFFFB95C), priorityTint(TaskPriority.HIGH, DarkDayflowColors))
        assertEquals(Color(0xFF9FC5FF), priorityTint(TaskPriority.LOW, DarkDayflowColors))
        assertEquals(Color.Unspecified, priorityTint(TaskPriority.MEDIUM, LightDayflowColors))
    }

    @Test
    fun theMarkerColoursMeetNonTextContrastOnTheRowSurfaces() {
        listOf(LightDayflowColors, DarkDayflowColors).forEach { colors ->
            val scheme = dayflowColorScheme(colors)
            // The rows, the details page and the sheets sit on the surface; the swipe reveal on surfaceVariant.
            listOf(scheme.surface, scheme.surfaceVariant).forEach { surface ->
                listOf(TaskPriority.HIGH, TaskPriority.LOW).forEach { priority ->
                    val ratio = contrast(priorityTint(priority, colors), surface)
                    assertTrue(ratio >= 3f, "$priority on $surface is $ratio:1, below 3:1")
                }
            }
        }
    }

    @Test
    fun theHeaderTrashMeetsContrastOnThePlumHeaderInEachTheme() {
        listOf(LightDayflowColors, DarkDayflowColors).forEach { colors: DayflowColors ->
            assertEquals(Color(0xFFFFB4AB), colors.headerDelete)
            val ratio = contrast(colors.headerDelete, colors.header)
            assertTrue(ratio >= 4.5f, "the header trash is $ratio:1 on ${colors.header}")
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return maxOf(la, lb) / minOf(la, lb)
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
