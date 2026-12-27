package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Reordering subtasks in the editor (AC-TA30 to AC-TA35): `moveSubtask` keeps ids, checks and template sources, Save
 * writes the order, Cancel drops it, the draft restores it, and Undo of a removal keeps the index recorded at removal
 * time in both orders, also after a restore.
 */
class WeeklyPlannerSubtaskReorderTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")

    private fun TestScope.vm(drafts: FakeEditorDraftStore = FakeEditorDraftStore(), scope: CoroutineScope = backgroundScope) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope).also { runCurrent() }

    private fun TestScope.childScope() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private fun WeeklyPlannerViewModel.rows() = editor.fields.subtasks.map { it.title }

    private fun id(title: String) = ChecklistItemId("id-$title")

    /** A stored checklist task with Passport (ticked, from a template), Charger and Adapter. */
    private fun seed(completedAt: Instant? = null): Task {
        val task = testTask("p", title = "Pack", category = TestCategories.WORK_TASKS, weekStart = thisWeek, completedAt = completedAt)
        tasks.seedChecklistTask(
            task,
            listOf(
                testChecklistItem("id-Passport", "Passport", checkedAt = ticked, checkedByCompletion = completedAt != null, sourceListId = "trip", sourceItemId = "p"),
                testChecklistItem("id-Charger", "Charger", sourceListId = "trip", sourceItemId = "c"),
                testChecklistItem("id-Adapter", "Adapter"),
            ),
        )
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun TestScope.editing(): WeeklyPlannerViewModel {
        val task = seed()
        val vm = vm()
        vm.startEditing(task)
        runCurrent()
        return vm
    }

    /** A new task with the rows [titles], ids `id-<title>`. */
    private fun TestScope.newTask(drafts: FakeEditorDraftStore = FakeEditorDraftStore(), scope: CoroutineScope = backgroundScope, vararg titles: String): WeeklyPlannerViewModel {
        val vm = vm(drafts, scope)
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("List")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        titles.forEach { vm.updateSubtask(vm.editor.trailingSubtaskId, it) }
        return vm
    }

    // What moving keeps (AC-TA32)

    @Test
    fun movingKeepsIdsTitlesTemplateSourcesAndStoredChecks() = runTest {
        val vm = editing()
        val before = vm.editor.fields.subtasks.associateBy { it.id }

        vm.moveSubtask(id("Passport"), 2)

        assertEquals(listOf("Charger", "Adapter", "Passport"), vm.rows())
        vm.editor.fields.subtasks.forEach { assertEquals(before[it.id], it, "the row itself is untouched") }
        assertTrue(vm.editor.isItemChecked(id("Passport")), "the stored tick still shows on the moved row")
        assertFalse(vm.editor.isItemChecked(id("Charger")))
        assertEquals("trip", vm.editor.fields.subtasks.last().sourceListId)
        assertTrue(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun theTargetIsClampedAndNoOpMovesAreNotChanges() = runTest {
        val vm = editing()

        vm.moveSubtask(id("Passport"), -1)
        vm.moveSubtask(id("Adapter"), 9)
        vm.moveSubtask(id("Charger"), 1)

        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.rows())
        assertFalse(vm.editor.hasUnsavedChanges, "moving the first row up, the last down or a row onto itself changes nothing")

        vm.moveSubtask(id("Passport"), 99)
        assertEquals(listOf("Charger", "Adapter", "Passport"), vm.rows(), "a far target lands on the last row")
        vm.moveSubtask(id("Passport"), 0)
        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.rows())
        assertFalse(vm.editor.hasUnsavedChanges, "moving back restores the saved order")
    }

    @Test
    fun theTrailingRowAndAnUnknownIdAreIgnored() = runTest {
        val vm = editing()
        val trailing = vm.editor.trailingSubtaskId

        vm.moveSubtask(trailing, 0)
        vm.moveSubtask(ChecklistItemId("nope"), 0)

        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.rows())
        assertFalse(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun movingIsIgnoredWhileSavingAndWhileTheChecklistIsLoading() = runTest {
        val task = seed()
        val vm = vm()
        tasks.checklistLoadGate = CompletableDeferred()
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.isChecklistLoaded)

        vm.moveSubtask(id("Passport"), 1)
        assertEquals(emptyList(), vm.rows(), "rows are unknown while loading; nothing moves")

        tasks.checklistLoadGate?.complete(Unit)
        runCurrent()
        tasks.saveGate = CompletableDeferred()
        vm.updateTitle("Pack more")
        vm.save()
        runCurrent()
        assertTrue(vm.editor.isSaving)

        vm.moveSubtask(id("Passport"), 2)

        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.rows())
        tasks.saveGate?.complete(Unit)
        runCurrent()
    }

    // Save and Cancel (AC-TA33)

    @Test
    fun saveWritesTheNewPositionsAndNoTick() = runTest {
        val task = seed()
        val vm = vm()
        vm.startEditing(task)
        runCurrent()
        val before = tasks.checklistOf(task.id)

        vm.moveSubtask(id("Adapter"), 0)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        val after = tasks.checklistOf(task.id)
        assertEquals(listOf("Adapter", "Passport", "Charger"), after.map { it.title })
        assertEquals(listOf(0, 1, 2), after.map { it.position })
        assertEquals(before.associate { it.id to it.checkedAt }, after.associate { it.id to it.checkedAt }, "ids and ticks are unchanged")
        assertEquals(before.associate { it.id to it.sourceListId }, after.associate { it.id to it.sourceListId })
        assertEquals(0, tasks.tickCalls)
        assertEquals(0, tasks.completeCalls)
    }

    @Test
    fun cancelAndDiscardThrowAwayTheReorder() = runTest {
        val task = seed()
        val vm = vm()
        vm.startEditing(task)
        runCurrent()
        vm.moveSubtask(id("Passport"), 2)

        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.editCalls)
        assertEquals(listOf("Passport", "Charger", "Adapter"), tasks.checklistOf(task.id).map { it.title })
        vm.startEditing(task)
        runCurrent()
        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.rows(), "a new editor starts from the stored order")
    }

    @Test
    fun reorderingACompletedTaskKeepsItCompleted() = runTest {
        val done = Instant.parse("2026-12-08T11:00:00Z")
        val task = seed(completedAt = done)
        val vm = vm()
        vm.startEditing(task)
        runCurrent()

        vm.moveSubtask(id("Adapter"), 0)
        vm.save()
        runCurrent()

        assertEquals(done, tasks.tasks.single { it.id == task.id }.completedAt)
        assertEquals(listOf("Adapter", "Passport", "Charger"), tasks.checklistOf(task.id).map { it.title })
    }

    // The draft (AC-TA33, AC-TF58, AC-TF59)

    @Test
    fun theDraftStoresTheOrderAndARestartRestoresIt() = runTest {
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = newTask(drafts, first, "Passport", "Charger", "Adapter")
        val ids = vm.editor.fields.subtasks.associate { it.title to it.id }
        vm.moveSubtask(ids.getValue("Adapter"), 0)
        vm.flushDraft()
        settle()
        assertEquals(listOf("Adapter", "Passport", "Charger"), drafts.stored?.items?.map { it.title })
        first.cancel()

        val restarted = vm(drafts)
        settle()

        assertEquals(listOf("Adapter", "Passport", "Charger"), restarted.rows())
        assertEquals(listOf(ids.getValue("Adapter"), ids.getValue("Passport"), ids.getValue("Charger")), restarted.editor.fields.subtasks.map { it.id })
    }

    // Undo index in both orders (AC-TA34, m5)

    private fun TestScope.fourRows(drafts: FakeEditorDraftStore = FakeEditorDraftStore(), scope: CoroutineScope = backgroundScope) =
        newTask(drafts, scope, "a", "b", "c", "d")

    private fun WeeklyPlannerViewModel.idOf(title: String) = editor.fields.subtasks.first { it.title == title }.id

    @Test
    fun reorderThenRemoveThenUndoRestoresAtTheRecordedIndex() = runTest {
        val vm = fourRows()
        vm.moveSubtask(vm.idOf("d"), 0)
        assertEquals(listOf("d", "a", "b", "c"), vm.rows())

        vm.removeSubtask(vm.idOf("b"))
        assertEquals(listOf("d", "a", "c"), vm.rows())
        vm.undoSubtaskRemoval()

        assertEquals(listOf("d", "a", "b", "c"), vm.rows())
    }

    @Test
    fun removeThenReorderThenUndoKeepsTheIndexRecordedAtRemoval() = runTest {
        val vm = fourRows()
        vm.removeSubtask(vm.idOf("b"))
        assertEquals(listOf("a", "c", "d"), vm.rows())

        vm.moveSubtask(vm.idOf("d"), 0)
        assertEquals(listOf("d", "a", "c"), vm.rows())
        vm.undoSubtaskRemoval()

        assertEquals(listOf("d", "b", "a", "c"), vm.rows(), "the reorder does not change the recorded index 1")
    }

    @Test
    fun repeatedUndoRestoresInReverseOrderAtTheRecordedIndexes() = runTest {
        val vm = fourRows()
        vm.removeSubtask(vm.idOf("d")) // recorded index 3
        vm.removeSubtask(vm.idOf("c"))
        vm.removeSubtask(vm.idOf("b"))
        assertEquals(listOf("a"), vm.rows())

        vm.undoSubtaskRemoval()
        assertEquals(listOf("a", "b"), vm.rows(), "recorded index 1")
        vm.undoSubtaskRemoval()
        assertEquals(listOf("a", "b", "c"), vm.rows(), "recorded index 2")
        vm.undoSubtaskRemoval()
        assertEquals(listOf("a", "b", "c", "d"), vm.rows())
    }

    @Test
    fun bothOrdersStillHoldAfterADraftRestore() = runTest {
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = fourRows(drafts, first)
        val ids = vm.editor.fields.subtasks.associate { it.title to it.id }
        vm.moveSubtask(ids.getValue("d"), 0) // d a b c
        vm.removeSubtask(ids.getValue("b")) // d a c, recorded index 2
        vm.flushDraft()
        settle()
        first.cancel()

        val mid = childScope()
        val restarted = vm(drafts, mid)
        settle()
        assertEquals(listOf("d", "a", "c"), restarted.rows())
        assertEquals(1, restarted.editor.removedSubtasks.size)
        restarted.undoSubtaskRemoval()
        assertEquals(listOf("d", "a", "b", "c"), restarted.rows(), "reorder, remove, restart, Undo")

        restarted.removeSubtask(ids.getValue("a")) // d b c, recorded index 1
        restarted.moveSubtask(ids.getValue("c"), 0) // c d b
        restarted.flushDraft()
        settle()
        mid.cancel()
        val second = vm(drafts)
        settle()
        assertEquals(listOf("c", "d", "b"), second.rows())
        second.undoSubtaskRemoval()
        assertEquals(listOf("c", "a", "d", "b"), second.rows(), "remove, reorder, restart, Undo at the recorded index")
    }

    // Which row was moved (F001-1): the save tells storage, so only that row is written

    private fun WeeklyPlannerViewModel.moved() = editor.toDraft().movedItems.map { it.value.removePrefix("id-") }

    @Test
    fun theSaveNamesTheMovedRowNotTheOneThatMadeRoom() = runTest {
        val task = seed()
        val vm = vm()
        for ((title, to) in listOf("Charger" to 0, "Charger" to 1, "Passport" to 1)) {
            vm.startEditing(task)
            runCurrent()
            vm.moveSubtask(id(title), to)
            vm.save()
            runCurrent()
            assertNull(vm.uiState.editor)
            assertEquals(listOf(id(title)), tasks.savedDrafts.last().movedItems)
            assertEquals(title, tasks.checklistOf(task.id)[to].title)
        }
    }

    @Test
    fun aNoOpAMoveBackAndANewRowAreNoMoves() = runTest {
        val vm = editing()
        vm.moveSubtask(id("Charger"), 1)
        assertEquals(emptyList(), vm.moved())
        vm.moveSubtask(id("Charger"), 0)
        vm.moveSubtask(id("Charger"), 1)
        assertEquals(emptyList(), vm.moved())
        val new = vm.editor.trailingSubtaskId
        vm.updateSubtask(new, "Socks")
        vm.moveSubtask(new, 0)
        assertEquals(listOf("Socks", "Passport", "Charger", "Adapter"), vm.rows())
        assertEquals(emptyList(), vm.moved())
        vm.selectContentMode(TaskContentMode.NOTES)
        assertEquals(emptyList(), vm.editor.toDraft().movedItems)
    }

    @Test
    fun anUndoInAnotherPlaceIsAMoveOfThatRow() = runTest {
        val vm = editing()
        vm.removeSubtask(id("Charger"))
        vm.undoSubtaskRemoval()
        assertEquals(emptyList(), vm.moved())

        vm.removeSubtask(id("Charger")) // recorded index 1
        vm.moveSubtask(id("Adapter"), 0)
        assertEquals(listOf("Adapter"), vm.moved())
        vm.undoSubtaskRemoval()
        assertEquals(listOf("Adapter", "Charger", "Passport"), vm.rows())
        assertEquals(listOf("Adapter", "Charger"), vm.moved())
    }

    /** D022-3: Passport passed Charger; moving it about while Charger was removed must not make Charger the moved row. */
    @Test
    fun undoOfARowThatWasPassedKeepsTheRowThatPassedIt() = runTest {
        val vm = editing()
        vm.moveSubtask(id("Passport"), 1)
        vm.removeSubtask(id("Charger"))
        vm.moveSubtask(id("Passport"), 1)
        vm.moveSubtask(id("Passport"), 0)
        vm.undoSubtaskRemoval()
        assertEquals(listOf("Charger", "Passport", "Adapter"), vm.rows())
        vm.save()
        runCurrent()
        assertEquals(listOf(id("Passport")), tasks.savedDrafts.last().movedItems)
    }

    @Test
    fun aMoveBackAfterADraftRecoveryIsNoMove() = runTest {
        val task = seed()
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = vm(drafts, first)
        vm.startEditing(task)
        runCurrent()
        vm.moveSubtask(id("Charger"), 0)
        settle()
        first.cancel()

        val mid = childScope()
        val restarted = vm(drafts, mid)
        settle()
        restarted.moveSubtask(id("Charger"), 1)
        settle()
        mid.cancel()

        val last = vm(drafts)
        settle()
        assertEquals(listOf("Passport", "Charger", "Adapter"), last.rows())
        assertFalse(last.editor.hasUnsavedChanges)
        assertEquals(emptyList(), last.moved())
    }

    @Test
    fun aRestoredDraftAndAFailedSaveKeepTheMovedRow() = runTest {
        val task = seed()
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = vm(drafts, first)
        vm.startEditing(task)
        runCurrent()
        vm.moveSubtask(id("Charger"), 0)
        settle()
        assertEquals(listOf(id("Charger")), drafts.stored?.movedItems)
        first.cancel()

        val restarted = vm(drafts)
        settle()
        assertEquals(listOf("Charger"), restarted.moved())
        tasks.saveFailures.add(RuntimeException("disk"))
        restarted.save()
        runCurrent()
        assertEquals(SaveFailure.STORAGE_ERROR, restarted.editor.failure)
        restarted.save()
        runCurrent()
        assertNull(restarted.uiState.editor)
        assertEquals(listOf(listOf(id("Charger")), listOf(id("Charger"))), tasks.savedDrafts.takeLast(2).map { it.movedItems })
    }

    @Test
    fun aMovedRowKeepsItsStoredTickWhenARemovedStoredRowComesBack() = runTest {
        val vm = editing()
        vm.removeSubtask(id("Passport"))
        vm.moveSubtask(id("Adapter"), 0)

        vm.undoSubtaskRemoval()

        assertEquals(listOf("Passport", "Adapter", "Charger"), vm.rows(), "recorded index 0")
        assertTrue(vm.editor.isItemChecked(id("Passport")), "a restored stored item shows its stored tick")
    }
}
