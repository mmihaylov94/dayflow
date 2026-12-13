package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.TaskDraft
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/** Category-first creation: the Add task chooser and the header plus buttons (plan 002 criteria 1.2–1.5). */
class WeeklyPlannerCreationTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    /** What each header shows right now: expanded or collapsed. */
    private fun WeeklyPlannerViewModel.shownExpansion(): Map<Category, Boolean> =
        uiState.plannerRows().filterIsInstance<PlannerRow.Header>().associate { it.category to it.isExpanded }

    // 1.2 Opening the chooser

    @Test
    fun addTaskOpensChooserWithoutOpeningEditorOrCallingRepository() = runTest {
        val vm = loadedViewModel()
        val content = vm.uiState.content

        vm.openCategoryChooser()
        runCurrent()

        assertTrue(vm.uiState.isCategoryChooserOpen)
        assertNull(vm.uiState.editor)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertSame(content, vm.uiState.content)
        assertEquals(0, tasks.createCalls)

        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen)
        assertNull(vm.uiState.editor)
    }

    // 1.3 Choosing a category

    @Test
    fun choosingCategoryOpensCleanEditorForItInViewedWeekAndClosesChooser() = runTest {
        val vm = loadedViewModel()
        vm.openCategoryChooser()

        vm.chooseCategory(TestCategories.EVENTS.id)

        assertFalse(vm.uiState.isCategoryChooserOpen)
        val editor = vm.editor
        assertEquals(EditorTarget.New, editor.target)
        assertEquals(EditorFields("", TestCategories.EVENTS.id, "", thisWeek), editor.fields)
        assertEquals(editor.fields, editor.initial)
        assertFalse(editor.hasUnsavedChanges)
        assertFalse(editor.showValidation)
        assertFalse(editor.isSaving)
        assertNull(editor.failure)
        assertNull(editor.focusRequest)
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun choosingCategoryOnNextWeekOpensEditorInNextWeekAndSavesThere() = runTest {
        val vm = loadedViewModel()
        vm.showNextWeek()
        runCurrent()
        vm.openCategoryChooser()

        vm.chooseCategory(TestCategories.SHOPPING.id)

        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertEquals(EditorFields("", TestCategories.SHOPPING.id, "", thisWeek.next()), vm.editor.fields)
        assertFalse(vm.editor.hasUnsavedChanges)

        vm.updateTitle("Buy tickets")
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(TestCategories.SHOPPING.id, stored.categoryId)
        assertEquals(thisWeek.next(), stored.weekStart)
        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message, "a save into the viewed week needs no Saved to… message")
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(listOf(stored), vm.shownTasks())
    }

    @Test
    fun changingANewTasksCategoryInTheEditorIsAnUnsavedChangeAndIsStored() = runTest {
        val vm = loadedViewModel()
        vm.openCategoryChooser()
        vm.chooseCategory(TestCategories.EVENTS.id)

        vm.selectCategory(TestCategories.FITNESS.id)

        assertEquals(TestCategories.FITNESS.id, vm.editor.fields.category)
        assertEquals(TestCategories.EVENTS.id, vm.editor.initial.category)
        assertTrue(vm.editor.hasUnsavedChanges, "the category alone is an unsaved change")

        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
        assertEquals(TestCategories.FITNESS.id, vm.editor.fields.category)

        vm.dismissDiscardPrompt()
        vm.updateTitle("Run 5k")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(TaskDraft("Run 5k", TestCategories.FITNESS.id, "", thisWeek)), tasks.savedDrafts)
        val stored = tasks.tasks.single()
        assertEquals(TestCategories.FITNESS.id, stored.categoryId)
        assertEquals(thisWeek, stored.weekStart)
        assertEquals(listOf(stored), vm.loaded().groups.single { it.category == TestCategories.FITNESS }.tasks)
        assertTrue(vm.loaded().groups.single { it.category == TestCategories.EVENTS }.tasks.isEmpty())
    }

    @Test
    fun everyCategoryCanBeChosen() = runTest {
        val vm = loadedViewModel()

        for (category in TestCategories.all) {
            vm.openCategoryChooser()
            vm.chooseCategory(category.id)

            assertFalse(vm.uiState.isCategoryChooserOpen)
            assertEquals(category.id, vm.editor.fields.category)
            assertFalse(vm.editor.hasUnsavedChanges)
            vm.requestCloseEditor()
            assertNull(vm.uiState.editor)
        }
        assertEquals(0, tasks.createCalls)
    }

    // 1.4 Dismissing, and opening while an editor is open

    @Test
    fun dismissingChooserOpensNoEditorAndCreatesNothing() = runTest {
        val vm = loadedViewModel()
        val content = vm.uiState.content
        vm.openCategoryChooser()

        vm.dismissCategoryChooser()
        runCurrent()

        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.createCalls)
        assertTrue(tasks.tasks.isEmpty())
        assertSame(content, vm.uiState.content)

        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen, "the chooser opens again after a dismissal")
    }

    @Test
    fun chooserDoesNotOpenWhileAnEditorIsOpen() = runTest {
        val existing = testTask("a", weekStart = thisWeek)
        tasks.seed(existing)
        val vm = loadedViewModel()

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Unsaved")
        val newEditor = vm.editor
        vm.openCategoryChooser()
        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertSame(newEditor, vm.uiState.editor)
        vm.requestCloseEditor()
        vm.confirmDiscard()

        vm.startEditing(existing)
        val editEditor = vm.editor
        vm.openCategoryChooser()
        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertSame(editEditor, vm.uiState.editor)
        vm.requestCloseEditor()

        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen, "the chooser opens once the editor is closed")
    }

    // 1.5 Header plus

    @Test
    fun headerPlusOpensEditorForItsCategoryWithoutChangingAnyExpansion() = runTest {
        tasks.seed(
            testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek),
            testTask("s", category = TestCategories.SHOPPING, weekStart = thisWeek),
        )
        val vm = loadedViewModel()
        vm.toggleCategory(TestCategories.WORK_TASKS.id) // populated, collapsed (stored, V2 section 3)
        vm.toggleCategory(TestCategories.FITNESS.id) // empty, collapsed
        runCurrent()
        // SHOPPING: populated, expanded. EVENTS: empty, expanded (every category starts expanded, AC-CS41).
        val shown = vm.shownExpansion()
        val recorded = vm.uiState.collapsedCategories
        assertEquals(false, shown[TestCategories.WORK_TASKS])
        assertEquals(false, shown[TestCategories.FITNESS])
        assertEquals(true, shown[TestCategories.SHOPPING])
        assertEquals(true, shown[TestCategories.EVENTS])

        for (category in listOf(TestCategories.WORK_TASKS, TestCategories.FITNESS, TestCategories.SHOPPING, TestCategories.EVENTS)) {
            val recordedBefore = vm.uiState.recordedExpansion(category.id)

            vm.startNewTask(category.id)

            assertEquals(EditorTarget.New, vm.editor.target)
            assertEquals(EditorFields("", category.id, "", thisWeek), vm.editor.fields)
            assertEquals(recordedBefore, vm.uiState.recordedExpansion(category.id))
            assertEquals(shown, vm.shownExpansion())
            assertEquals(recorded, vm.uiState.collapsedCategories)

            vm.requestCloseEditor()
            assertNull(vm.uiState.editor)
            assertEquals(shown, vm.shownExpansion())
            assertEquals(recorded, vm.uiState.collapsedCategories)
        }
    }

    @Test
    fun chooserPathAlsoLeavesExpansionUnchanged() = runTest {
        tasks.seed(testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek))
        val vm = loadedViewModel()
        vm.toggleCategory(TestCategories.WORK_TASKS.id)
        runCurrent()
        val shown = vm.shownExpansion()
        val recorded = vm.uiState.collapsedCategories

        vm.openCategoryChooser()
        vm.chooseCategory(TestCategories.WORK_TASKS.id)
        assertEquals(shown, vm.shownExpansion())
        assertEquals(recorded, vm.uiState.collapsedCategories)

        vm.requestCloseEditor()
        assertEquals(shown, vm.shownExpansion())
        assertEquals(recorded, vm.uiState.collapsedCategories)
    }
}
