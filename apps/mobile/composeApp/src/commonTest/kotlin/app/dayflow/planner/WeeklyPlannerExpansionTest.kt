package app.dayflow.planner

import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.task.Category
import app.dayflow.task.TaskInputError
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
import kotlinx.datetime.TimeZone

/**
 * Collapsible categories and Show completed (V2 section 3, AC-CS34 to AC-CS42 and AC-CS14), superseding the per-week,
 * session-only expansion of plan 002 criteria 3.2 to 3.10: every category starts expanded, a toggle is one stored
 * choice for every week ([FakePlannerPreferences]), a save never changes expansion, and a failed write reverts with
 * "Couldn't save this setting.".
 */
class WeeklyPlannerExpansionTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val preferences = FakePlannerPreferences()
    private val categories = FakeCategoryOperations()

    private fun TestScope.newViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), categories, preferences, backgroundScope)
            .also { runCurrent() }

    private fun WeeklyPlannerViewModel.isShownExpanded(category: Category): Boolean {
        val shown = uiState.plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category == category }.isExpanded
        assertEquals(shown, uiState.isExpanded(category.id), "row model and toggle disagree for $category")
        return shown
    }

    @Test
    fun everyCategoryStartsExpandedWhetherEmptyOrNot() = runTest {
        tasks.seed(testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()

        for (category in TestCategories.all) assertTrue(vm.isShownExpanded(category), "$category")
        assertTrue(vm.uiState.collapsedCategories.isEmpty())
    }

    @Test
    fun toggleIsStoredAndAppliesToEveryWeek() = runTest {
        tasks.seed(testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()

        vm.toggleCategory(TestCategories.WORK_TASKS.id)
        assertFalse(vm.isShownExpanded(TestCategories.WORK_TASKS), "shown at once, before the write lands")
        runCurrent()

        assertEquals(listOf(TestCategories.WORK_TASKS.id to true), preferences.collapseWrites)
        assertEquals(setOf(TestCategories.WORK_TASKS.id), preferences.collapsedCategories)
        vm.showNextWeek()
        runCurrent()
        assertFalse(vm.isShownExpanded(TestCategories.WORK_TASKS), "the stored choice applies to every week")

        vm.toggleCategory(TestCategories.WORK_TASKS.id)
        runCurrent()
        assertTrue(vm.isShownExpanded(TestCategories.WORK_TASKS))
        assertEquals(TestCategories.WORK_TASKS.id to false, preferences.collapseWrites.last())
        assertTrue(preferences.collapsedCategories.isEmpty())
    }

    @Test
    fun storedCollapseIsReadOnStart() = runTest {
        preferences.setCategoryCollapsed(TestCategories.FITNESS.id, true)
        val vm = newViewModel()

        assertFalse(vm.isShownExpanded(TestCategories.FITNESS))
        assertTrue(vm.isShownExpanded(TestCategories.WORK_TASKS))
    }

    @Test
    fun failedCollapseWriteRevertsAndSaysSo() = runTest {
        val vm = newViewModel()
        preferences.writeFailures += IllegalStateException("disk full")

        vm.toggleCategory(TestCategories.EVENTS.id)
        runCurrent()

        assertTrue(vm.isShownExpanded(TestCategories.EVENTS), "reverted to the stored state")
        val message = assertIs<PlannerMessage.SettingNotSaved>(vm.uiState.message)
        assertEquals(PlannerText.SETTING_NOT_SAVED, PlannerText.messageText(message, app.dayflow.testing.EnglishWeekRangeFormat))
        assertNull(PlannerText.messageAction(message))
    }

    @Test
    fun saveIntoACollapsedCategoryKeepsItCollapsedAndOffersShow() = runTest {
        val vm = newViewModel()
        vm.toggleCategory(TestCategories.SHOPPING.id)
        runCurrent()
        val writes = preferences.collapseWrites.size

        vm.startNewTask(TestCategories.SHOPPING.id)
        vm.updateTitle("Buy tickets")
        vm.save()
        runCurrent()

        val saved = tasks.tasks.single()
        assertFalse(vm.isShownExpanded(TestCategories.SHOPPING), "a save never changes expansion (AC-CS42)")
        assertEquals(writes, preferences.collapseWrites.size)
        assertNull(vm.uiState.pendingReveal)
        val message = assertIs<PlannerMessage.SavedToCategory>(vm.uiState.message)
        assertEquals(saved.id, message.taskId)
        assertEquals("Saved to ${TestCategories.SHOPPING.name}.", PlannerText.messageText(message, app.dayflow.testing.EnglishWeekRangeFormat))
        assertEquals(PlannerText.SHOW, PlannerText.messageAction(message))

        vm.onMessageAction(message)
        runCurrent()

        assertTrue(vm.isShownExpanded(TestCategories.SHOPPING), "Show expands, as a stored choice")
        assertEquals(TestCategories.SHOPPING.id to false, preferences.collapseWrites.last())
        assertEquals(saved.id, assertNotNull(vm.uiState.pendingReveal).taskId)
    }

    @Test
    fun saveIntoAnExpandedCategoryRevealsWithoutWriting() = runTest {
        val vm = newViewModel()

        vm.startNewTask(TestCategories.EVENTS.id)
        vm.updateTitle("Party")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.message)
        assertEquals(tasks.tasks.single().id, assertNotNull(vm.uiState.pendingReveal).taskId)
        assertTrue(preferences.collapseWrites.isEmpty())
    }

    @Test
    fun showCompletedToggleIsStoredAndHidesCompletedRows() = runTest {
        val done = testTask("d", category = TestCategories.WORK_TASKS, weekStart = thisWeek, completedAt = Instant.parse("2026-12-08T09:00:00Z"))
        tasks.seed(done)
        val vm = newViewModel()
        assertTrue(vm.uiState.showCompleted)
        assertNotNull(vm.uiState.plannerRows().rowIndexOf(done.id))

        vm.toggleShowCompleted()
        runCurrent()

        assertFalse(vm.uiState.showCompleted)
        assertEquals(listOf(false), preferences.showCompletedWrites)
        assertNull(vm.uiState.plannerRows().rowIndexOf(done.id))
    }

    @Test
    fun failedShowCompletedWriteReverts() = runTest {
        val vm = newViewModel()
        preferences.writeFailures += IllegalStateException("disk full")

        vm.toggleShowCompleted()
        runCurrent()

        assertTrue(vm.uiState.showCompleted)
        assertIs<PlannerMessage.SettingNotSaved>(vm.uiState.message)
    }

    @Test
    fun editorClearsAnUnknownCategoryWithItsError() = runTest {
        val gone = testTask("g", category = TestCategories.RANDOM, weekStart = thisWeek)
        tasks.seed(gone)
        val vm = newViewModel()
        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        vm.startEditing(gone)
        runCurrent()

        val editor = assertNotNull(vm.uiState.editor)
        assertNull(editor.fields.category)
        assertTrue(editor.errors.any { it is TaskInputError.CategoryUnknown })

        vm.selectCategory(TestCategories.WORK_TASKS.id)
        assertTrue(assertNotNull(vm.uiState.editor).errors.none { it is TaskInputError.CategoryUnknown })
    }
}
