package app.dayflow.backup

import app.dayflow.data.DataEpochCounter
import app.dayflow.goals.GoalKind
import app.dayflow.goals.ui.GoalDetailState
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.lists.ListKind
import app.dayflow.lists.ui.ListDetailState
import app.dayflow.lists.ui.ListsOverviewState
import app.dayflow.lists.ui.ListsScreen
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.planner.CategoriesViewModel
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * What the goal, list and category forms answer to whoever is about to replace the planner's data (F1-M1). Every way into a
 * form has its way out: whatever counts as changed can be saved or discarded, and then nothing is held back any more.
 */
class OpenFormTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val lists = FakeListOperations(clock, tasks)
    private val categories = FakeCategoryOperations()
    private val epoch = DataEpochCounter()
    private val coordinator = RestoreCoordinator(epoch.value, clock)
    private val unsaved = UnsavedWork(epoch, coordinator) { 5.seconds }

    private fun TestScope.goals() = GoalsViewModel(goals, scope, epoch.value, coordinator).also { runCurrent() }
    private fun TestScope.lists() = ListsViewModel(lists, clock, { TimeZone.UTC }, categories, scope, epoch.value, coordinator).also { runCurrent() }
    private fun TestScope.categories() = CategoriesViewModel(categories, scope, epoch.value, coordinator).also { runCurrent() }
    private val TestScope.scope: CoroutineScope get() = backgroundScope

    private suspend fun assertHeld(what: String) {
        assertTrue(coordinator.hasUnstoredText, what)
        assertEquals(DraftFlush.FAILED, unsaved.settle(), what)
        assertTrue(coordinator.hasUnstoredText, "$what: asking changes nothing")
    }

    private suspend fun assertFree(what: String) {
        assertFalse(coordinator.hasUnstoredText, what)
        assertEquals(DraftFlush.NOTHING, unsaved.settle(), what)
    }

    @Test
    fun aGoalForm() = runTest {
        goals.seed(testGoal("g1", name = "Run", kind = GoalKind.NUMERIC, target = "50"))
        val vm = goals()
        assertFree("closed")
        vm.startNewGoal()
        assertFree("untouched")
        vm.selectKind(GoalKind.entries.first { it != vm.uiState.form?.kind })
        assertHeld("another kind")
        vm.requestCloseForm()
        assertHeld("the question is open")
        vm.confirmDiscard()
        assertFree("discarded")

        vm.openGoal(goals.stored.single().id)
        runCurrent()
        assertIs<GoalDetailState.Loaded>(vm.uiState.detail)
        vm.editOpenGoal()
        assertFree("the stored values")
        vm.updateName("Run far")
        assertHeld("a new name")
        vm.updateName("Run")
        assertFree("put back")
        vm.updateName("Run far")
        vm.saveForm()
        runCurrent()
        assertFree("saved")
        assertEquals("Run far", goals.stored.single().name)
    }

    /** A save that is on its way is waited for, and only when it fails the form counts again. */
    @Test
    fun aFormThatIsBeingSavedIsWaitedFor() = runTest {
        val vm = categories()
        vm.startCreate()
        vm.updateName("Garden")
        val gate = CompletableDeferred<Unit>()
        categories.writeGate = gate
        categories.writeFailures += IllegalStateException("disk full")
        vm.save()
        runCurrent()
        assertTrue(vm.uiState.editor?.isSaving == true)
        assertEquals(DraftFlush.TIMED_OUT, unsaved.settle())
        gate.complete(Unit)
        runCurrent()
        assertHeld("the save failed")
        assertEquals("Garden", vm.uiState.editor?.name)
        vm.save()
        runCurrent()
        assertFree("saved")
    }

    @Test
    fun aCategoryForm() = runTest {
        val vm = categories()
        vm.startRename(TestCategories.FITNESS.id)
        assertFree("untouched")
        vm.updateName("Gym")
        assertHeld("a new name")
        vm.requestCloseEditor()
        vm.confirmDiscard()
        assertFree("discarded")
        vm.startRename(TestCategories.FITNESS.id)
        vm.updateName("Gym")
        vm.requestDeleteEdited()
        runCurrent()
        assertHeld("the delete is only a question")
        vm.confirmDelete()
        assertFalse(coordinator.hasUnstoredText, "its text was given up with the category")
        runCurrent()
        assertFree("deleted")
    }

    @Test
    fun theDialogsOfLists() = runTest {
        val list = lists.seedList("Shopping", ListKind.LIST, "Milk")
        val vm = lists()
        vm.openNewList()
        assertFree("an empty dialog")
        vm.selectNewListKind(ListKind.entries.first { it != ListKind.LIST })
        assertHeld("another kind")
        vm.dismissNewList()
        assertFree("dismissed")

        val summary = assertIs<ListsOverviewState.Loaded>(vm.uiState.lists).lists.single()
        vm.requestRename(summary)
        assertFree("the stored name")
        vm.updateRenameName("Groceries")
        assertHeld("a new name")
        vm.saveRename()
        runCurrent()
        assertFree("renamed")

        vm.openList(list)
        runCurrent()
        vm.requestEditItem(assertIs<ListDetailState.Loaded>(vm.uiState.detail).detail.items.single())
        assertFree("the stored title")
        vm.updateItemEditTitle("Oat milk")
        assertHeld("a new title")
        vm.dismissItemEdit()
        assertFree("dismissed")
    }

    /** The two places of Lists that are no dialogs: leaving their screen discards them. */
    @Test
    fun theQuickAddFieldAndTheImport() = runTest {
        val list = lists.seedList("Shopping", ListKind.LIST)
        tasks.seed(testTask("t1", title = "Bread", weekStart = null))
        val vm = lists()
        vm.openList(list)
        runCurrent()
        vm.updateQuickAdd("Eggs")
        assertHeld("text for a new item")
        vm.submitQuickAdd()
        runCurrent()
        assertFree("added")
        vm.updateQuickAdd("Butter")
        vm.back()
        assertFree("the list is closed")

        vm.openList(list)
        runCurrent()
        vm.openImport()
        runCurrent()
        assertFree("nothing selected")
        vm.toggleImportSelection(tasks.tasks.single())
        assertHeld("a selection")
        vm.back()
        assertFree("back")
        vm.openImport()
        runCurrent()
        vm.toggleImportSelection(tasks.tasks.single())
        vm.confirmImport()
        runCurrent()
        assertFree("imported")
        assertIs<ListsScreen.Detail>(vm.uiState.screen)
        assertEquals(listOf("Eggs", "Bread"), lists.itemsOf(list).map { it.title })
    }
}
