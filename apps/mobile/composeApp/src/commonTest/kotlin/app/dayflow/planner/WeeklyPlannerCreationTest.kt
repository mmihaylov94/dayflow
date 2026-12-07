package app.dayflow.planner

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
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), backgroundScope).also { runCurrent() }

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

        vm.chooseCategory(Category.EVENTS)

        assertFalse(vm.uiState.isCategoryChooserOpen)
        val editor = vm.editor
        assertEquals(EditorTarget.New, editor.target)
        assertEquals(EditorFields("", Category.EVENTS, "", thisWeek), editor.fields)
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

        vm.chooseCategory(Category.SHOPPING)

        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertEquals(EditorFields("", Category.SHOPPING, "", thisWeek.next()), vm.editor.fields)
        assertFalse(vm.editor.hasUnsavedChanges)

        vm.updateTitle("Buy tickets")
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(Category.SHOPPING, stored.category)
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
        vm.chooseCategory(Category.EVENTS)

        vm.selectCategory(Category.FITNESS)

        assertEquals(Category.FITNESS, vm.editor.fields.category)
        assertEquals(Category.EVENTS, vm.editor.initial.category)
        assertTrue(vm.editor.hasUnsavedChanges, "the category alone is an unsaved change")

        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
        assertEquals(Category.FITNESS, vm.editor.fields.category)

        vm.dismissDiscardPrompt()
        vm.updateTitle("Run 5k")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(TaskDraft("Run 5k", Category.FITNESS.id, "", thisWeek)), tasks.savedDrafts)
        val stored = tasks.tasks.single()
        assertEquals(Category.FITNESS, stored.category)
        assertEquals(thisWeek, stored.weekStart)
        assertEquals(listOf(stored), vm.loaded().groups.single { it.category == Category.FITNESS }.tasks)
        assertTrue(vm.loaded().groups.single { it.category == Category.EVENTS }.tasks.isEmpty())
    }

    @Test
    fun everyCategoryCanBeChosen() = runTest {
        val vm = loadedViewModel()

        for (category in Category.entries) {
            vm.openCategoryChooser()
            vm.chooseCategory(category)

            assertFalse(vm.uiState.isCategoryChooserOpen)
            assertEquals(category, vm.editor.fields.category)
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

        vm.startNewTask(Category.WORK_TASKS)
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
            testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek),
            testTask("s", category = Category.SHOPPING, weekStart = thisWeek),
        )
        val vm = loadedViewModel()
        vm.toggleCategory(Category.WORK_TASKS) // populated, manually collapsed
        vm.toggleCategory(Category.FITNESS) // empty, manually expanded
        // SHOPPING: populated, default expanded. EVENTS: empty, default collapsed.
        val shown = vm.shownExpansion()
        val recorded = vm.uiState.expansionChoices
        assertEquals(false, shown[Category.WORK_TASKS])
        assertEquals(true, shown[Category.FITNESS])
        assertEquals(true, shown[Category.SHOPPING])
        assertEquals(false, shown[Category.EVENTS])

        for (category in listOf(Category.WORK_TASKS, Category.FITNESS, Category.SHOPPING, Category.EVENTS)) {
            val recordedBefore = vm.uiState.recordedExpansion(category)

            vm.startNewTask(category)

            assertEquals(EditorTarget.New, vm.editor.target)
            assertEquals(EditorFields("", category, "", thisWeek), vm.editor.fields)
            assertEquals(recordedBefore, vm.uiState.recordedExpansion(category))
            assertEquals(shown, vm.shownExpansion())
            assertEquals(recorded, vm.uiState.expansionChoices)

            vm.requestCloseEditor()
            assertNull(vm.uiState.editor)
            assertEquals(shown, vm.shownExpansion())
            assertEquals(recorded, vm.uiState.expansionChoices)
        }
    }

    @Test
    fun chooserPathAlsoLeavesExpansionUnchanged() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val vm = loadedViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        val shown = vm.shownExpansion()
        val recorded = vm.uiState.expansionChoices

        vm.openCategoryChooser()
        vm.chooseCategory(Category.WORK_TASKS)
        assertEquals(shown, vm.shownExpansion())
        assertEquals(recorded, vm.uiState.expansionChoices)

        vm.requestCloseEditor()
        assertEquals(shown, vm.shownExpansion())
        assertEquals(recorded, vm.uiState.expansionChoices)
    }
}
