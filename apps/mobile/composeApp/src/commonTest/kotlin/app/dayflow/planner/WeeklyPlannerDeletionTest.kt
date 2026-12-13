package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Deleting a task from the editor and from the weekly list (plan revision 003, plans/003-final.md section 5): confirmation, one request per delete,
 * the editor and list staying usable or locked while a delete runs, and the failure and retry paths.
 */
class WeeklyPlannerDeletionTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val task = testTask("a", title = "Buy milk", weekStart = thisWeek, notes = "Two litres")
    private val other = testTask("b", title = "Call venue", category = TestCategories.EVENTS, weekStart = thisWeek)

    /** A view model over the fake seeded with [task] and any [extra] tasks. */
    private fun TestScope.loadedViewModel(vararg extra: Task): WeeklyPlannerViewModel {
        tasks.seed(task, *extra)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private fun WeeklyPlannerViewModel.shown(id: String = task.id.value) = shownTasks().single { it.id.value == id }

    private fun WeeklyPlannerViewModel.isListed(id: String = task.id.value) = shownTasks().any { it.id.value == id }

    private fun WeeklyPlannerViewModel.startEditingTask() = startEditing(shown())

    /** Opens the delete confirmation in the editor and confirms it. */
    private fun WeeklyPlannerViewModel.deleteFromEditor() {
        requestDeleteFromEditor()
        confirmEditorDelete()
    }

    /** Opens the list's delete confirmation for [id] and confirms it. */
    private fun WeeklyPlannerViewModel.deleteFromList(id: String = task.id.value) {
        requestDelete(shown(id))
        confirmDelete()
    }

    private fun gatedDelete(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { tasks.deleteGate = it }

    // Editor path

    @Test
    fun onlyAnExistingTaskCanBeDeletedFromTheEditor() = runTest {
        val vm = loadedViewModel()

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertFalse(vm.editor.canDelete)
        vm.requestDeleteFromEditor()
        assertFalse(vm.editor.isConfirmingDelete)
        vm.confirmEditorDelete()
        runCurrent()
        assertFalse(vm.editor.isDeleting)
        assertEquals(0, tasks.deleteCalls)
        vm.requestCloseEditor()

        vm.startEditingTask()
        assertTrue(vm.editor.canDelete)
        assertFalse(vm.editor.isConfirmingDelete)
        assertFalse(vm.editor.isDeleting)
        assertFalse(vm.editor.deleteFailed)
    }

    @Test
    fun dismissingTheEditorConfirmationKeepsEditsAndTask() = runTest {
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")
        vm.updateNotes("Edited notes")
        vm.moveEditorToNextWeek()
        val fields = vm.editor.fields

        vm.requestDeleteFromEditor()
        assertTrue(vm.editor.isConfirmingDelete)
        vm.dismissEditorDelete()
        runCurrent()

        assertFalse(vm.editor.isConfirmingDelete)
        assertFalse(vm.editor.isDeleting)
        assertEquals(fields, vm.editor.fields)
        assertEquals("Edited title", vm.editor.fields.title)
        assertEquals("Edited notes", vm.editor.fields.notes)
        assertEquals(thisWeek.next(), vm.editor.fields.week)
        assertEquals(0, tasks.deleteCalls)
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun confirmingDeletesTheOriginalTaskEvenWithABlankTitleAndMovedWeek() = runTest {
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("")
        vm.moveEditorToNextWeek()

        vm.deleteFromEditor()
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertEquals(listOf(task.id), tasks.deletedIds)
        assertEquals(0, tasks.editCalls)
        assertEquals(0, tasks.createCalls)
        assertTrue(tasks.tasks.isEmpty())
        assertNull(vm.uiState.editor)
    }

    @Test
    fun editorStaysOpenAndLockedWhileTheDeleteRuns() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")

        vm.deleteFromEditor()
        runCurrent()

        val deleting = vm.editor
        assertTrue(deleting.isDeleting)
        assertFalse(deleting.isConfirmingDelete)
        assertFalse(deleting.deleteFailed)
        assertEquals(1, tasks.deleteCalls)

        vm.requestCloseEditor()
        vm.confirmDiscard()
        vm.save()
        vm.updateTitle("Another title")
        vm.updateNotes("Another notes")
        vm.selectCategory(TestCategories.FITNESS.id)
        vm.moveEditorToNextWeek()
        vm.openEditorWeekPicker()
        vm.toggleMore()
        runCurrent()

        assertNull(vm.uiState.weekPicker)
        assertEquals(deleting, vm.editor, "the editor changes nothing while a delete is running")
        assertEquals(0, tasks.editCalls)
        assertEquals(listOf(task), tasks.tasks)

        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.editor)
    }

    @Test
    fun completedEditorDeleteClosesEditorAndRemovesTheTaskWithoutMovingTheWeek() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel(other)
        vm.startEditingTask()
        vm.moveEditorToNextWeek()
        vm.deleteFromEditor()
        runCurrent()
        assertTrue(vm.isListed())

        gate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertFalse(vm.isListed())
        assertEquals(listOf(other), vm.shownTasks())
        assertEquals(listOf(other), tasks.tasks)
        assertNull(vm.uiState.message)
        assertNull(vm.uiState.pendingReveal)
    }

    @Test
    fun repeatedConfirmsWhileTheDeleteRunsSendOneRequest() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.startEditingTask()

        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        vm.confirmEditorDelete()
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        runCurrent()
        vm.confirmEditorDelete()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertEquals(listOf(task.id), tasks.deletedIds)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun confirmingWithoutAskingFirstDoesNothing() = runTest {
        val vm = loadedViewModel()
        vm.startEditingTask()

        vm.confirmEditorDelete()
        runCurrent()

        assertEquals(0, tasks.deleteCalls)
        assertFalse(vm.editor.isDeleting)
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun failedEditorDeleteKeepsEditorEditsAndTaskThenRetryDeletes() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")
        vm.moveEditorToNextWeek()
        val fields = vm.editor.fields

        vm.deleteFromEditor()
        runCurrent()

        val failed = vm.editor
        assertTrue(failed.deleteFailed)
        assertFalse(failed.isDeleting)
        assertFalse(failed.isConfirmingDelete)
        assertEquals(fields, failed.fields)
        assertEquals(1, tasks.deleteCalls)
        assertEquals(listOf(task), tasks.tasks)
        assertTrue(vm.isListed())

        vm.retryEditorDelete()
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertEquals(listOf(task.id, task.id), tasks.deletedIds)
        assertNull(vm.uiState.editor)
        assertTrue(tasks.tasks.isEmpty())
        assertFalse(vm.isListed())
    }

    @Test
    fun retryDoesNothingUnlessADeleteFailed() = runTest {
        val vm = loadedViewModel()
        vm.startEditingTask()

        vm.retryEditorDelete()
        runCurrent()
        assertEquals(0, tasks.deleteCalls)
        assertFalse(vm.editor.isDeleting)

        vm.requestDeleteFromEditor()
        vm.retryEditorDelete()
        runCurrent()
        assertEquals(0, tasks.deleteCalls)
        assertTrue(vm.editor.isConfirmingDelete)
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun retryWhileTheRetryRunsSendsOneRequest() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.deleteFromEditor()
        runCurrent()
        assertTrue(vm.editor.deleteFailed)
        val gate = gatedDelete()

        vm.retryEditorDelete()
        vm.retryEditorDelete()
        runCurrent()
        vm.retryEditorDelete()
        gate.complete(Unit)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun deleteIsIgnoredWhileSaving() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")
        vm.save()
        runCurrent()
        assertTrue(vm.editor.isSaving)

        vm.requestDeleteFromEditor()
        assertFalse(vm.editor.isConfirmingDelete)
        vm.confirmEditorDelete()
        assertFalse(vm.editor.isDeleting)
        vm.retryEditorDelete()
        gate.complete(Unit)
        runCurrent()

        assertEquals(0, tasks.deleteCalls)
        assertEquals(1, tasks.editCalls)
        assertNull(vm.uiState.editor)
        assertEquals("Edited title", tasks.tasks.single().title)
    }

    @Test
    fun saveIsIgnoredWhileDeleting() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")
        vm.deleteFromEditor()
        runCurrent()

        vm.save()
        runCurrent()
        assertFalse(vm.editor.isSaving)
        assertEquals(0, tasks.editCalls)

        gate.complete(Unit)
        runCurrent()

        assertEquals(0, tasks.editCalls)
        assertEquals(1, tasks.deleteCalls)
        assertNull(vm.uiState.editor)
        assertTrue(tasks.tasks.isEmpty())
    }

    @Test
    fun taskAlreadyGoneClosesEditorWithoutAnError() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(testTask("ghost", title = "Old task", weekStart = thisWeek))

        vm.deleteFromEditor()
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun startingASaveClearsAFailedDeleteSoRetryCannotRunDuringIt() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")
        vm.deleteFromEditor()
        runCurrent()
        assertTrue(vm.editor.deleteFailed)
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }

        vm.save()
        assertTrue(vm.editor.isSaving)
        assertFalse(vm.editor.deleteFailed)
        vm.retryEditorDelete()
        runCurrent()
        assertEquals(1, tasks.deleteCalls)
        assertFalse(vm.editor.isDeleting)

        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertEquals(1, tasks.editCalls)
        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        assertEquals("Edited title", tasks.tasks.single().title)
    }

    @Test
    fun invalidSaveAfterAFailedDeleteLeavesTheFailureAndNeverStarts() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.deleteFromEditor()
        runCurrent()
        assertTrue(vm.editor.deleteFailed)
        vm.updateTitle("")

        vm.save()
        runCurrent()

        assertTrue(vm.editor.deleteFailed)
        assertFalse(vm.editor.isSaving)
        assertEquals(0, tasks.editCalls)
        assertEquals(listOf(task), tasks.tasks)
    }

    // List path

    @Test
    fun requestingDeleteAsksFirstAndLeavesTheTaskListed() = runTest {
        val vm = loadedViewModel()

        vm.requestDelete(vm.shown())
        runCurrent()

        assertEquals(DeleteConfirmation(task.id, "Buy milk"), vm.uiState.deleteConfirmation)
        assertEquals(0, tasks.deleteCalls)
        assertTrue(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertFalse(vm.uiState.isTaskPending(task.id))
        assertNull(vm.uiState.editor)
    }

    @Test
    fun dismissingTheListConfirmationKeepsTheTask() = runTest {
        val vm = loadedViewModel()
        vm.requestDelete(vm.shown())

        vm.dismissDelete()
        runCurrent()

        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(0, tasks.deleteCalls)
        assertTrue(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun confirmedDeleteKeepsTheTaskListedAndPendingUntilStorageConfirms() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel(other)
        vm.requestDelete(vm.shown())

        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(setOf(task.id), vm.uiState.pendingDeletion)
        assertTrue(vm.uiState.isTaskPending(task.id))
        assertFalse(vm.uiState.isTaskPending(other.id))
        assertTrue(vm.isListed())
        assertEquals(1, tasks.deleteCalls)
        assertEquals(listOf(task.id), tasks.deletedIds)

        gate.complete(Unit)
        runCurrent()

        assertFalse(vm.isListed())
        assertEquals(listOf(other), vm.shownTasks())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertFalse(vm.uiState.isTaskPending(task.id))
        assertNull(vm.uiState.message)
        assertEquals(listOf(other), tasks.tasks)
    }

    @Test
    fun repeatedRequestsAndConfirmsWhilePendingSendOneRequest() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.requestDelete(vm.shown())
        vm.confirmDelete()
        runCurrent()

        vm.requestDelete(vm.shown())
        assertNull(vm.uiState.deleteConfirmation, "no dialog for a task whose delete is pending")
        vm.confirmDelete()
        vm.confirmDelete()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertEquals(listOf(task.id), tasks.deletedIds)
        assertFalse(vm.isListed())
    }

    @Test
    fun confirmingTwiceSendsOneRequest() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.requestDelete(vm.shown())

        vm.confirmDelete()
        vm.confirmDelete()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
    }

    @Test
    fun requestingAnotherTaskWhileTheDialogIsShownKeepsTheFirstDialog() = runTest {
        val vm = loadedViewModel(other)
        vm.requestDelete(vm.shown())

        vm.requestDelete(vm.shown(other.id.value))

        assertEquals(DeleteConfirmation(task.id, "Buy milk"), vm.uiState.deleteConfirmation)
        vm.confirmDelete()
        runCurrent()
        assertEquals(listOf(task.id), tasks.deletedIds)
        assertEquals(listOf(other), tasks.tasks)
    }

    @Test
    fun failedListDeleteKeepsTheTaskAndRetryDeletesWithoutAskingAgain() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()

        vm.deleteFromList()
        runCurrent()

        val message = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
        assertEquals("Buy milk", message.title)
        assertEquals("Retry", PlannerText.messageAction(message))
        assertTrue(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(1, tasks.deleteCalls)
        assertEquals(listOf(task), tasks.tasks)

        vm.onMessageAction(message)
        assertNull(vm.uiState.message)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertEquals(listOf(task.id, task.id), tasks.deletedIds)
        assertNull(vm.uiState.deleteConfirmation, "retry does not ask again")
        assertNull(vm.uiState.message)
        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
    }

    @Test
    fun listDeleteIsIgnoredWhileTheEditorIsOpen() = runTest {
        val vm = loadedViewModel(other)
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.requestDelete(vm.shown())
        assertNull(vm.uiState.deleteConfirmation)
        vm.requestCloseEditor()

        vm.startEditing(vm.shown(other.id.value))
        vm.requestDelete(vm.shown())
        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(0, tasks.deleteCalls)
        assertEquals(listOf(task, other), tasks.tasks)
    }

    @Test
    fun taskWithAPendingDeleteCannotBeOpenedForEditing() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel(other)
        vm.deleteFromList()
        runCurrent()

        vm.startEditing(vm.shown())
        assertNull(vm.uiState.editor)

        vm.startEditing(vm.shown(other.id.value))
        assertEquals(EditorTarget.Existing(other.id), vm.editor.target)

        gate.complete(Unit)
        runCurrent()
        assertEquals(EditorTarget.Existing(other.id), vm.editor.target)
    }

    @Test
    fun deletingTheOnlyTaskShowsTheEmptyWeek() = runTest {
        val vm = loadedViewModel()
        val before = vm.uiState.plannerRows()
        assertFalse(PlannerRow.EmptyWeek in before)
        assertEquals(0 to 1, vm.workTasksHeader().let { it.completedCount to it.totalCount })

        vm.deleteFromList()
        runCurrent()

        val rows = vm.uiState.plannerRows()
        assertTrue(PlannerRow.EmptyWeek in rows)
        assertTrue(vm.loaded().isEmpty)
        val headers = rows.filterIsInstance<PlannerRow.Header>()
        assertEquals(TestCategories.all, headers.map { it.category })
        assertTrue(headers.all { it.completedCount == 0 && it.totalCount == 0 })
        assertEquals("0/0", PlannerText.countText(vm.workTasksHeader().completedCount, vm.workTasksHeader().totalCount))
        assertTrue(vm.workTasksHeader().isExpanded, "V2 section 3: every category starts expanded (AC-CS41)")
    }

    @Test
    fun deletingACompletedTaskUpdatesTheHeaderCounts() = runTest {
        val done = testTask("done", title = "Call bank", weekStart = thisWeek, completedAt = Instant.parse("2026-12-08T09:00:00Z"))
        val vm = loadedViewModel(done)
        assertEquals(1 to 2, vm.workTasksHeader().let { it.completedCount to it.totalCount })

        vm.deleteFromList(done.id.value)
        runCurrent()

        assertEquals(0 to 1, vm.workTasksHeader().let { it.completedCount to it.totalCount })
        assertEquals(listOf(task), vm.shownTasks())
    }

    @Test
    fun listDeleteLeavesTheWeekAndExpansionChoicesUnchanged() = runTest {
        val vm = loadedViewModel(other)
        vm.toggleCategory(TestCategories.FITNESS.id)
        vm.toggleCategory(TestCategories.EVENTS.id)
        runCurrent()
        val week = vm.uiState.selectedWeek
        val choices = vm.uiState.collapsedCategories
        assertTrue(choices.isNotEmpty())

        vm.requestDelete(vm.shown())
        assertEquals(week, vm.uiState.selectedWeek)
        assertEquals(choices, vm.uiState.collapsedCategories)
        vm.dismissDelete()
        assertEquals(choices, vm.uiState.collapsedCategories)

        vm.deleteFromList()
        runCurrent()
        vm.deleteFromList(other.id.value)
        runCurrent()

        assertTrue(vm.shownTasks().isEmpty())
        assertEquals(week, vm.uiState.selectedWeek)
        assertEquals(choices, vm.uiState.collapsedCategories)
        // V2 section 3: categories start expanded and the toggle above collapsed FITNESS (stored, AC-CS41).
        assertFalse(vm.uiState.isExpanded(TestCategories.FITNESS.id))
    }

    @Test
    fun editorDeleteLeavesTheWeekAndExpansionChoicesUnchanged() = runTest {
        val vm = loadedViewModel()
        vm.toggleCategory(TestCategories.FITNESS.id)
        val week = vm.uiState.selectedWeek
        val choices = vm.uiState.collapsedCategories

        vm.startEditingTask()
        vm.deleteFromEditor()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(week, vm.uiState.selectedWeek)
        assertEquals(choices, vm.uiState.collapsedCategories)
    }

    @Test
    fun failedDeleteMessageDoesNotRetryOnceAnEditorIsOpen() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel(other)
        vm.deleteFromList()
        runCurrent()
        val message = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)

        vm.startEditing(vm.shown(other.id.value))
        val editor = vm.editor
        vm.onMessageAction(message)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertTrue(vm.isListed())
        assertEquals(editor, vm.uiState.editor)
        assertEquals(listOf(task, other), tasks.tasks)
    }

    @Test
    fun failedDeleteMessageDoesNotRetryWhileTheTaskIsAlreadyBeingDeleted() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val staleMessage = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        val gate = gatedDelete()
        vm.deleteFromList()
        runCurrent()
        assertEquals(2, tasks.deleteCalls)
        assertTrue(vm.uiState.isTaskPending(task.id))

        vm.onMessageAction(staleMessage)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
    }

    @Test
    fun deletionRetryDuringAPendingCompletionDeletesNothingAndIsOfferedAgainWhenItFinishes() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val first = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(1, tasks.deleteCalls)
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        assertTrue(vm.uiState.isTaskPending(task.id))

        vm.onMessageAction(first)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertNull(vm.uiState.message)
        assertTrue(vm.isListed())
        assertFalse(vm.shown().isCompleted)

        gate.complete(Unit)
        runCurrent()

        assertTrue(vm.shown().isCompleted)
        assertEquals(1, tasks.completeCalls)
        assertEquals(1, tasks.deleteCalls)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        val again = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(task.id, again.taskId)
        assertEquals("Buy milk", again.title)
        assertNotEquals(first.id, again.id)
        assertEquals("Retry", PlannerText.messageAction(again))

        vm.onMessageAction(again)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertFalse(vm.isListed())
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
    }

    @Test
    fun deferredDeletionRetryIsOfferedOnlyOnce() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val first = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        vm.onMessageAction(first)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        val again = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        vm.onMessageShown(again)
        assertNull(vm.uiState.message)

        vm.setCompleted(vm.shown(), false)
        runCurrent()

        assertEquals(1, tasks.reopenCalls)
        assertEquals(1, tasks.completeCalls)
        assertEquals(1, tasks.deleteCalls)
        assertFalse(vm.shown().isCompleted)
        assertNull(vm.uiState.message, "a later completion does not offer the old Retry again")
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun deferredDeletionRetryIsNotOfferedAgainWhenTheTasksDeleteStartedMeanwhile() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val first = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(1, tasks.deleteCalls)
        val completionGate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        vm.onMessageAction(first)
        runCurrent()
        assertNull(vm.uiState.message)
        // The list's own delete is refused while the completion runs, so the editor is the only way to delete now.
        val deleteGate = gatedDelete()
        vm.startEditingTask()
        vm.deleteFromEditor()
        runCurrent()
        assertTrue(vm.editor.isDeleting)
        assertEquals(2, tasks.deleteCalls)

        completionGate.complete(Unit)
        runCurrent()

        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        assertEquals(1, tasks.completeCalls)
        assertNull(vm.uiState.message, "no Retry is offered for a task whose delete is running")
        assertEquals(2, tasks.deleteCalls)
        assertTrue(vm.isListed(), "the delete has not finished")

        deleteGate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.editor)
        assertFalse(vm.isListed())
        assertNull(vm.uiState.message)
        assertEquals(2, tasks.deleteCalls)
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
    }

    @Test
    fun deferredDeletionRetryIsNotOfferedAgainOnceTheTasksDeleteIsPendingUntilTheListDropsIt() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val first = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(1, tasks.deleteCalls)
        val completionGate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        // The failure is thrown before storage looks the task up, so it is not hidden by a TaskNotFound.
        tasks.changeFailures += IllegalStateException("disk full")
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        vm.onMessageAction(first)
        runCurrent()
        assertNull(vm.uiState.message)
        val deleteGate = gatedDelete()
        vm.startEditingTask()
        vm.deleteFromEditor()
        runCurrent()
        assertEquals(2, tasks.deleteCalls)
        tasks.holdEmissions = true

        // The editor delete finishes first: the editor closes and the task stays pending until the list drops it.
        deleteGate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.editor)
        assertTrue(vm.isListed(), "the list has not heard about the delete yet")
        assertEquals(setOf(task.id), vm.uiState.pendingDeletion)
        assertNull(vm.uiState.message)

        completionGate.complete(Unit)
        runCurrent()

        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        val message = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
        assertTrue(message.completed)
        assertEquals(1, tasks.completeCalls)
        assertEquals(2, tasks.deleteCalls)

        tasks.holdEmissions = false
        runCurrent()

        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertEquals(message, vm.uiState.message)
        assertEquals(2, tasks.deleteCalls)
    }

    @Test
    fun deferredDeletionRetryIsOfferedAgainAfterAFailedCompletion() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val first = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        tasks.changeFailures += IllegalStateException("disk full")
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        vm.onMessageAction(first)
        runCurrent()
        assertNull(vm.uiState.message)

        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(1, tasks.deleteCalls)
        assertFalse(vm.shown().isCompleted, "the failed completion changed nothing")
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
        val again = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(task.id, again.taskId)
        assertEquals("Buy milk", again.title)
        assertNotEquals(first.id, again.id)

        vm.onMessageAction(again)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertFalse(vm.isListed())
        assertNull(vm.uiState.message)
    }

    @Test
    fun deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        val first = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertEquals(1, tasks.deleteCalls)
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        vm.onMessageAction(first)
        runCurrent()
        tasks.deleteTask(task.id) // another writer removes it while the completion waits
        assertEquals(2, tasks.deleteCalls)

        gate.complete(Unit)
        runCurrent()

        val message = assertIs<PlannerMessage.TaskMissing>(vm.uiState.message)
        assertEquals("Buy milk", message.title)
        assertEquals(2, tasks.deleteCalls, "only the other writer's direct delete reached storage")
        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingCompletion.isEmpty())
    }

    @Test
    fun deletionRetryIsNotDeferredByAnotherTasksPendingCompletion() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel(other)
        vm.deleteFromList()
        runCurrent()
        val message = assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        vm.setCompleted(vm.shown(other.id.value), true)
        runCurrent()

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertFalse(vm.isListed())

        gate.complete(Unit)
        runCurrent()

        assertTrue(vm.shown(other.id.value).isCompleted)
        assertNull(vm.uiState.message)
        assertEquals(2, tasks.deleteCalls)
    }

    @Test
    fun pendingDeleteBlocksCompletionFromEveryEntryPoint() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        assertTrue(vm.uiState.isTaskPending(task.id))

        vm.setCompleted(vm.shown(), true)
        vm.toggleCompletionBySwipe(vm.shown())
        runCurrent()

        assertEquals(0, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.pendingCompletion.isEmpty())

        gate.complete(Unit)
        runCurrent()
        assertEquals(0, tasks.completeCalls)
        assertFalse(vm.isListed())
    }

    @Test
    fun completionRetryIsIgnoredWhileTheTasksDeleteIsPending() = runTest {
        tasks.changeFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        val message = assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(1, tasks.completeCalls)
        val gate = gatedDelete()
        vm.deleteFromList()
        runCurrent()

        vm.onMessageAction(message)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertEquals(1, tasks.deleteCalls)
        assertFalse(vm.isListed())
    }

    // Review repair round 1: F2 (pending until the list drops the task), F4 and F5

    @Test
    fun listDeleteStaysPendingAfterStorageConfirmsUntilTheListDropsTheTask() = runTest {
        val vm = loadedViewModel(other)
        tasks.holdEmissions = true

        vm.deleteFromList()
        runCurrent()

        assertTrue(tasks.tasks.none { it.id == task.id }, "storage has deleted the task")
        assertTrue(vm.isListed(), "the list has not heard about it yet")
        assertTrue(vm.uiState.isTaskPending(task.id))
        assertEquals(setOf(task.id), vm.uiState.pendingDeletion)
        assertNull(vm.uiState.message)

        val listed = vm.shown()
        vm.startEditing(listed)
        assertNull(vm.uiState.editor, "the row cannot be opened in the gap")
        vm.setCompleted(listed, true)
        vm.toggleCompletionBySwipe(listed)
        vm.requestDelete(listed)
        runCurrent()
        assertEquals(0, tasks.completeCalls)
        assertNull(vm.uiState.deleteConfirmation)
        assertNull(vm.uiState.message)
        assertEquals(1, tasks.deleteCalls)

        tasks.holdEmissions = false
        runCurrent()

        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertFalse(vm.uiState.isTaskPending(task.id))
        assertEquals(listOf(other), vm.shownTasks())
        assertEquals(1, tasks.deleteCalls)
    }

    @Test
    fun listDeleteOfATaskStorageAlreadyLostStaysPendingWhileTheListStillShowsIt() = runTest {
        val vm = loadedViewModel()
        tasks.holdEmissions = true
        tasks.deleteTask(task.id) // another writer removed it; the list has not heard yet
        assertTrue(vm.isListed())

        vm.deleteFromList()
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertTrue(vm.uiState.isTaskPending(task.id), "TaskNotFound is treated like a delete")
        assertNull(vm.uiState.message)

        tasks.holdEmissions = false
        runCurrent()

        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertNull(vm.uiState.message)
    }

    @Test
    fun listDeleteOfATaskTheListAlreadyLacksIsNotPendingAfterwards() = runTest {
        val vm = loadedViewModel()
        val ghost = testTask("ghost", title = "Old task", weekStart = thisWeek)

        vm.requestDelete(ghost)
        vm.confirmDelete()
        runCurrent()

        assertEquals(listOf(ghost.id), tasks.deletedIds)
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertFalse(vm.uiState.isTaskPending(ghost.id))
        assertNull(vm.uiState.message)
        assertTrue(vm.isListed(), "the other task is untouched")
    }

    @Test
    fun editorDeleteLeavesTheTaskPendingUntilTheListDropsIt() = runTest {
        val vm = loadedViewModel(other)
        tasks.holdEmissions = true
        vm.startEditingTask()

        vm.deleteFromEditor()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertTrue(vm.isListed())
        assertTrue(vm.uiState.isTaskPending(task.id))
        assertEquals(setOf(task.id), vm.uiState.pendingDeletion)
        vm.startEditing(vm.shown())
        assertNull(vm.uiState.editor, "the stale row cannot be reopened")
        vm.setCompleted(vm.shown(), true)
        vm.toggleCompletionBySwipe(vm.shown())
        runCurrent()
        assertEquals(0, tasks.completeCalls)
        assertNull(vm.uiState.message)

        tasks.holdEmissions = false
        runCurrent()

        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(1, tasks.deleteCalls)
    }

    @Test
    fun editorDeleteOfATaskTheListAlreadyLacksLeavesNothingPending() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(testTask("ghost", title = "Old task", weekStart = thisWeek))

        vm.deleteFromEditor()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertNull(vm.uiState.message)
    }

    @Test
    fun deleteStillInFlightStaysPendingWhenTheWeekChangesAndBack() = runTest {
        val gate = gatedDelete()
        val vm = loadedViewModel()
        vm.deleteFromList()
        runCurrent()
        assertTrue(vm.uiState.isTaskPending(task.id))

        vm.showNextWeek()
        runCurrent()
        assertTrue(vm.uiState.isTaskPending(task.id), "another week's list does not end an in-flight delete")
        vm.showPreviousWeek()
        runCurrent()
        assertTrue(vm.isListed())
        assertTrue(vm.uiState.isTaskPending(task.id))
        vm.requestDelete(vm.shown())
        assertNull(vm.uiState.deleteConfirmation)

        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.deleteCalls)
        assertFalse(vm.isListed())
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
    }

    @Test
    fun failedDeleteIsNoLongerPendingEvenWhileEmissionsAreHeld() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        tasks.holdEmissions = true

        vm.deleteFromList()
        runCurrent()

        assertIs<PlannerMessage.DeletionFailed>(vm.uiState.message)
        assertTrue(vm.uiState.pendingDeletion.isEmpty())
        assertFalse(vm.uiState.isTaskPending(task.id))
        assertTrue(vm.isListed())
    }

    @Test
    fun deleteRequestIsIgnoredWhileTheTasksCompletionIsPending() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }
        val vm = loadedViewModel()
        vm.setCompleted(vm.shown(), true)
        runCurrent()
        assertTrue(vm.uiState.isTaskPending(task.id))

        vm.requestDelete(vm.shown())
        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(0, tasks.deleteCalls)

        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.shown().isCompleted)
        assertNull(vm.uiState.message)

        vm.requestDelete(vm.shown())
        assertEquals(DeleteConfirmation(task.id, "Buy milk"), vm.uiState.deleteConfirmation)
    }

    @Test
    fun confirmingTheEditorDeleteDialogIsIgnoredWhileASaveIsRunning() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.updateTitle("Edited title")
        vm.requestDeleteFromEditor()
        vm.save()
        runCurrent()
        assertTrue(vm.editor.isConfirmingDelete)
        assertTrue(vm.editor.isSaving)

        vm.confirmEditorDelete()
        runCurrent()

        assertFalse(vm.editor.isDeleting)
        assertEquals(0, tasks.deleteCalls)

        gate.complete(Unit)
        runCurrent()

        assertEquals(0, tasks.deleteCalls)
        assertEquals(1, tasks.editCalls)
        assertEquals("Edited title", tasks.tasks.single().title)
    }

    @Test
    fun confirmingTheDialogReopenedAfterAFailureCannotStartASecondDeleteWhileTheRetryRuns() = runTest {
        tasks.deleteFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startEditingTask()
        vm.deleteFromEditor()
        runCurrent()
        assertTrue(vm.editor.deleteFailed)
        val gate = gatedDelete()
        vm.requestDeleteFromEditor()
        assertTrue(vm.editor.isConfirmingDelete)
        vm.retryEditorDelete()
        runCurrent()
        assertTrue(vm.editor.isDeleting)
        assertEquals(2, tasks.deleteCalls)

        vm.confirmEditorDelete()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(2, tasks.deleteCalls)
        assertNull(vm.uiState.editor)
    }

    private fun WeeklyPlannerViewModel.workTasksHeader(): PlannerRow.Header =
        uiState.plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category == TestCategories.WORK_TASKS }
}
