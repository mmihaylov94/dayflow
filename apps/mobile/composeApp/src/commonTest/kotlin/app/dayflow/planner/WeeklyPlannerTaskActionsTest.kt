package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Occurrence
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskPriority
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

/**
 * The task menu's Clone and Delete and the details page's subtask Clone, Delete and Undo (AC-TA1 to AC-TA21), at
 * ViewModel level against the fake: nothing is written until Save, guards, pending state, Retry, Undo and the draft.
 */
class WeeklyPlannerTaskActionsTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")
    private val doneAt = Instant.parse("2026-12-08T11:00:00Z")

    private fun TestScope.vm(drafts: FakeEditorDraftStore = FakeEditorDraftStore(), scope: CoroutineScope = backgroundScope) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope).also { runCurrent() }

    private fun TestScope.childScope() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail get() = assertNotNull(uiState.detail)

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private fun notes(id: String = "n") = testTask(
        id,
        title = "Water plants",
        category = TestCategories.FITNESS,
        weekStart = thisWeek,
        notes = "Back garden",
        dueDate = LocalDate.parse("2026-12-10"),
        priority = TaskPriority.HIGH,
        plannedTime = LocalTime(18, 30),
    )

    private val pack = testTask("p", title = "Pack", weekStart = thisWeek)

    private fun seedPack(completedAt: Instant? = null, ticks: Int = 0): Task {
        val task = pack.copy(completedAt = completedAt, updatedAt = completedAt ?: pack.updatedAt)
        val items = listOf("Passport", "Charger", "Adapter").mapIndexed { i, title ->
            testChecklistItem("x${i + 1}", title, checkedAt = ticked.takeIf { i < ticks })
        }
        tasks.seedChecklistTask(task, items)
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun titles(id: String = "p") = tasks.checklistOf(app.dayflow.task.TaskId(id)).map { it.title }

    // Task Clone (AC-TA8 to AC-TA13)

    @Test
    fun cloneOpensAnUnsavedNewTaskEditorWithTheCopiedValuesAndWritesNothing() = runTest {
        val task = notes()
        tasks.seed(task)
        val vm = vm()

        vm.cloneTask(task)
        runCurrent()

        val editor = vm.editor
        assertEquals(EditorTarget.New, editor.target)
        assertNotNull(editor.newTaskId)
        assertNotEquals(task.id, editor.newTaskId)
        assertEquals("Water plants", editor.fields.title)
        assertEquals(TestCategories.FITNESS.id, editor.fields.category)
        assertEquals("Back garden", editor.fields.notes)
        assertEquals(thisWeek, editor.fields.week)
        assertEquals(LocalDate.parse("2026-12-10"), editor.fields.dueDate)
        assertEquals(LocalTime(18, 30), editor.fields.plannedTime)
        assertEquals(TaskPriority.HIGH, editor.fields.priority)
        assertTrue(editor.requestsTitleFocus)
        assertNull(editor.conversion)
        assertEquals(0, tasks.createCalls)
        assertEquals(0, tasks.editCalls)
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun cancelOnAnUntouchedCloneClosesWithoutAskingAndCreatesNothing() = runTest {
        val task = notes()
        tasks.seed(task)
        val drafts = FakeEditorDraftStore()
        val vm = vm(drafts)
        vm.cloneTask(task)
        runCurrent()
        assertFalse(vm.editor.hasUnsavedChanges, "the cloned values are the baseline")

        vm.requestCloseEditor()
        settle()

        assertNull(vm.uiState.editor)
        assertFalse(vm.uiState.editor?.isConfirmingDiscard == true)
        assertEquals(0, tasks.createCalls)
        assertEquals(listOf(task), tasks.tasks)
        assertNull(drafts.stored)
    }

    @Test
    fun discardingAnEditedCloneLeavesTheOriginalAndCreatesNothing() = runTest {
        val task = notes()
        tasks.seed(task)
        val vm = vm()
        vm.cloneTask(task)
        runCurrent()
        vm.updateTitle("Water plants again")

        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.createCalls)
        assertEquals(listOf(task), tasks.tasks)
    }

    @Test
    fun savingAClonedChecklistTaskCreatesAnIndependentTaskWithNewUncheckedItems() = runTest {
        val source = seedPack(ticks = 2)
        val sourceIds = tasks.checklistOf(source.id).map { it.id }
        val vm = vm()

        vm.cloneTask(source)
        runCurrent()
        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.editor.fields.subtasks.map { it.title })
        assertTrue(vm.editor.fields.subtasks.none { it.id in sourceIds }, "every subtask has a new id")
        assertTrue(vm.editor.fields.subtasks.all { it.sourceListId == null && it.sourceItemId == null })
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        val created = tasks.tasks.single { it.id == newId }
        assertEquals("Pack", created.title)
        assertNull(created.completedAt)
        assertNull(created.occurrence)
        assertEquals(listOf("Passport", "Charger", "Adapter"), tasks.checklistOf(newId).map { it.title })
        assertTrue(tasks.checklistOf(newId).none { it.isChecked }, "every copied item is unchecked")
        assertEquals(sourceIds, tasks.checklistOf(source.id).map { it.id }, "the source checklist is untouched")
        assertEquals(2, tasks.checklistOf(source.id).count { it.isChecked })
    }

    @Test
    fun aClonedRecurringOccurrenceSavesAsAnIndependentTaskWithNoRepeat() = runTest {
        val occurrence = testTask(
            "rec",
            title = "Stretch",
            weekStart = thisWeek,
            dueDate = LocalDate.parse("2026-12-11"),
            occurrence = Occurrence(SeriesId("series-rec"), LocalDate.parse("2026-12-11"), RepeatRule.WEEKLY, null),
        )
        tasks.seed(occurrence)
        val vm = vm()

        vm.cloneTask(occurrence)
        runCurrent()
        assertNull(vm.editor.fields.repeat)
        assertNull(vm.editor.occurrence)
        assertFalse(vm.editor.isRecurring)
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.save()
        runCurrent()

        assertNull(tasks.savedDrafts.single().repeat)
        assertNull(tasks.tasks.single { it.id == newId }.occurrence)
        assertEquals(occurrence, tasks.tasks.single { it.id == occurrence.id }, "the original is unchanged")
    }

    @Test
    fun aCloneEditorIsAnOrdinaryNewTaskDraftAndSurvivesARestart() = runTest {
        val task = notes()
        tasks.seed(task)
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = vm(drafts, first)
        vm.cloneTask(task)
        runCurrent()
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.updateTitle("Water the roses")
        vm.flushDraft()
        settle()
        assertEquals(newId, drafts.stored?.newTaskId)
        assertNull(drafts.stored?.conversion)
        first.cancel()

        val restarted = vm(drafts)
        settle()

        assertEquals("Water the roses", restarted.editor.fields.title)
        assertEquals(newId, restarted.editor.newTaskId)
        assertTrue(restarted.editor.isRestored)
        restarted.save()
        settle()
        assertEquals(1, tasks.createIds.count { it == newId })
        assertNull(drafts.stored)
    }

    @Test
    fun cancelOnARestoredCloneAsksAndDiscardingLeavesTheOriginalAndCreatesNothing() = runTest {
        val task = notes()
        tasks.seed(task)
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = vm(drafts, first)
        vm.cloneTask(task)
        runCurrent()
        vm.updateTitle("Water the roses")
        vm.flushDraft()
        settle()
        first.cancel()
        val restarted = vm(drafts)
        settle()
        assertTrue(restarted.editor.isRestored)

        restarted.requestCloseEditor()
        runCurrent()

        assertTrue(restarted.editor.isConfirmingDiscard, "a restored editor asks before closing")
        restarted.confirmDiscard()
        settle()
        assertNull(restarted.uiState.editor)
        assertEquals(0, tasks.createCalls)
        assertEquals(listOf(task), tasks.tasks)
        assertNull(drafts.stored, "the discarded draft is cleared")
    }

    @Test
    fun cancelOnARestoredCloneDraftWithNoFurtherEditsStillAsks() = runTest {
        val task = notes()
        tasks.seed(task)
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = vm(drafts, first)
        vm.cloneTask(task)
        runCurrent()
        vm.flushDraft()
        settle()
        first.cancel()
        val restarted = vm(drafts)
        settle()
        assertTrue(restarted.editor.isRestored)

        restarted.requestCloseEditor()
        runCurrent()

        assertTrue(restarted.editor.isConfirmingDiscard)
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun aRestoredCloneDraftWhoseNewTaskAlreadyExistsIsDropped() = runTest {
        val task = notes()
        tasks.seed(task)
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = vm(drafts, first)
        vm.cloneTask(task)
        runCurrent()
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.updateTitle("Water the roses")
        vm.flushDraft()
        settle()
        first.cancel()
        // The save committed but the process died before the draft was cleared.
        tasks.seed(testTask(newId.value, title = "Water the roses", weekStart = thisWeek))

        val restarted = vm(drafts)
        settle()

        assertNull(restarted.uiState.editor)
        assertNull(drafts.stored, "the stale draft is cleared")
    }

    @Test
    fun cloneIsIgnoredWhileAnotherThingOwnsTheScreen() = runTest {
        val task = notes()
        val other = notes("o").copy(title = "Other")
        tasks.seed(task, other)
        val vm = vm()

        vm.openTask(other)
        vm.cloneTask(task)
        runCurrent()
        assertNull(vm.uiState.editor, "details page open")
        vm.closeDetail()

        vm.requestDelete(other)
        vm.cloneTask(task)
        runCurrent()
        assertNull(vm.uiState.editor, "delete confirmation showing")
        vm.dismissDelete()

        vm.startNewTask(TestCategories.RANDOM.id)
        vm.cloneTask(task)
        runCurrent()
        assertEquals("", vm.editor.fields.title, "an open editor is not replaced")
    }

    @Test
    fun cloneIsIgnoredWhileTheTaskHasACompletionPendingOrTheOpenSubtasksPromptShows() = runTest {
        val task = notes()
        tasks.seed(task)
        val vm = vm()
        tasks.changeGate = CompletableDeferred()
        vm.setCompleted(task, true)
        runCurrent()
        assertTrue(task.id in vm.uiState.pendingCompletion)

        vm.cloneTask(task)
        runCurrent()

        assertNull(vm.uiState.editor)
        tasks.changeGate?.complete(Unit)
        runCurrent()

        val packed = seedPack()
        val vm2 = vm()
        vm2.setCompleted(packed, true)
        runCurrent()
        assertNotNull(vm2.uiState.subtaskChoice)

        vm2.cloneTask(task)
        runCurrent()

        assertNull(vm2.uiState.editor)
    }

    @Test
    fun aFailedChecklistReadForCloneOffersRetryAndOpensNothingUntilItWorks() = runTest {
        val source = seedPack()
        val vm = vm()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))

        vm.cloneTask(source)
        runCurrent()

        val message = assertIs<PlannerMessage.CloneFailed>(vm.uiState.message)
        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.createCalls)

        vm.onMessageAction(message)
        runCurrent()

        assertEquals("Pack", vm.editor.fields.title)
        assertEquals(3, vm.editor.fields.subtasks.size)
    }

    @Test
    fun cloningATaskThatIsGoneReportsItMissing() = runTest {
        val vm = vm()

        vm.cloneTask(notes("ghost"))
        runCurrent()

        assertIs<PlannerMessage.TaskMissing>(vm.uiState.message)
        assertNull(vm.uiState.editor)
    }

    // Task Delete from the menu (AC-TA2)

    @Test
    fun theMenuDeleteAsksThroughTheExistingConfirmationAndDeletesOnConfirm() = runTest {
        val task = notes()
        tasks.seed(task)
        val vm = vm()

        vm.requestDelete(task)

        assertEquals(DeleteConfirmation(task.id, "Water plants", isRecurring = false), vm.uiState.deleteConfirmation)
        assertEquals(0, tasks.deleteCalls)
        vm.confirmDelete()
        runCurrent()
        assertEquals(listOf(task.id), tasks.deletedIds)
    }

    @Test
    fun theMenuDeleteOfARecurringOccurrenceOffersTheSeriesScopeChoice() = runTest {
        val occurrence = testTask(
            "rec",
            weekStart = thisWeek,
            dueDate = LocalDate.parse("2026-12-11"),
            occurrence = Occurrence(SeriesId("series-rec"), LocalDate.parse("2026-12-11"), RepeatRule.WEEKLY, null),
        )
        tasks.seed(occurrence)
        val vm = vm()

        vm.requestDelete(occurrence)
        assertTrue(assertNotNull(vm.uiState.deleteConfirmation).isRecurring)
        vm.confirmDelete(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_AND_FOLLOWING), tasks.deleteScopes)
    }

    @Test
    fun theMenuDeleteIsIgnoredWhileAnEditorIsOpenAPromptShowsOrTheTaskIsPending() = runTest {
        val task = notes()
        tasks.seed(task)
        val packed = seedPack()
        val vm = vm()

        vm.startNewTask(TestCategories.RANDOM.id)
        vm.requestDelete(task)
        assertNull(vm.uiState.deleteConfirmation, "an editor is open")
        vm.requestCloseEditor()

        vm.setCompleted(packed, true)
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)
        vm.requestDelete(task)
        assertNull(vm.uiState.deleteConfirmation, "the completion prompt is showing")
        vm.cancelOpenSubtasks()

        tasks.changeGate = CompletableDeferred()
        vm.setCompleted(task, true)
        runCurrent()
        vm.requestDelete(task)
        assertNull(vm.uiState.deleteConfirmation, "the task's completion is pending")
        tasks.changeGate?.complete(Unit)
        runCurrent()
    }

    // Subtask Clone (AC-TA15, AC-TA19, AC-TA20)

    private fun TestScope.openedPack(completedAt: Instant? = null, ticks: Int = 0): Pair<WeeklyPlannerViewModel, Task> {
        val task = seedPack(completedAt, ticks)
        val vm = vm()
        vm.openTask(task)
        runCurrent()
        return vm to task
    }

    @Test
    fun cloningASubtaskInsertsAnUncheckedCopyRightAfterItWithANewId() = runTest {
        val (vm, task) = openedPack(ticks = 1)
        val source = vm.detail.items.first()

        vm.cloneSubtask(source.id)
        runCurrent()

        assertEquals(listOf("Passport", "Passport", "Charger", "Adapter"), vm.detail.items.map { it.title })
        val copy = vm.detail.items[1]
        assertNotEquals(source.id, copy.id)
        assertFalse(copy.isChecked)
        assertFalse(copy.checkedByCompletion)
        assertNull(copy.sourceListId)
        assertTrue(vm.detail.items[0].isChecked, "the source keeps its tick")
        assertEquals(listOf(0, 1, 2, 3), vm.detail.items.map { it.position })
        assertTrue(vm.detail.pendingSubtaskActions.isEmpty())
        assertEquals(1, tasks.cloneItemRequests.size)
        assertEquals(source.id, tasks.cloneItemRequests.single().first)
        assertNull(tasks.tasks.single { it.id == task.id }.completedAt)
    }

    @Test
    fun cloningASubtaskOfACompletedTaskKeepsItCompletedWithTheCopyOpen() = runTest {
        val (vm, task) = openedPack(completedAt = doneAt, ticks = 3)

        vm.cloneSubtask(vm.detail.items[2].id)
        runCurrent()

        assertEquals(4, vm.detail.items.size)
        assertFalse(vm.detail.items[3].isChecked)
        val stored = tasks.tasks.single { it.id == task.id }
        assertEquals(doneAt, stored.completedAt, "AC-TA19: adding never reopens a completed parent")
        assertEquals(0, tasks.reopenCalls)
    }

    @Test
    fun aSecondTapOnASubtaskWhileItsActionIsPendingDoesNothing() = runTest {
        val (vm, _) = openedPack()
        val id = vm.detail.items.first().id
        tasks.subtaskActionGate = CompletableDeferred()

        vm.cloneSubtask(id)
        runCurrent()
        assertEquals(setOf(id), vm.detail.pendingSubtaskActions)
        vm.cloneSubtask(id)
        vm.deleteSubtask(id)
        vm.convertSubtask(id)
        vm.setChecklistItemChecked(id, true)
        runCurrent()

        assertEquals(1, tasks.cloneItemRequests.size)
        assertEquals(0, tasks.deleteItemRequests.size)
        assertNull(vm.uiState.editor, "no conversion editor while the item's action is pending")
        assertEquals(0, tasks.tickCalls)
        tasks.subtaskActionGate?.complete(Unit)
        runCurrent()
        assertTrue(vm.detail.pendingSubtaskActions.isEmpty())
        assertEquals(4, vm.detail.items.size)
    }

    @Test
    fun aFailedCloneOffersRetryWhichClonesOnceMore() = runTest {
        val (vm, _) = openedPack()
        val id = vm.detail.items.first().id
        tasks.subtaskActionFailures.add(RuntimeException("disk"))

        vm.cloneSubtask(id)
        runCurrent()

        val message = assertIs<PlannerMessage.SubtaskActionFailed>(vm.uiState.message)
        assertEquals(SubtaskAction.CLONE, message.action)
        assertEquals(id, message.itemId)
        assertEquals(3, vm.detail.items.size)
        assertTrue(vm.detail.pendingSubtaskActions.isEmpty(), "the row is usable again")

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(listOf("Passport", "Passport", "Charger", "Adapter"), vm.detail.items.map { it.title })
        assertNull(vm.uiState.message)
    }

    @Test
    fun aSubtaskActionIsIgnoredWhileTheEditorIsOpenOnTheTask() = runTest {
        val (vm, _) = openedPack()
        val id = vm.detail.items.first().id
        vm.editFromDetail()
        runCurrent()

        vm.cloneSubtask(id)
        vm.deleteSubtask(id)
        vm.convertSubtask(id)
        runCurrent()

        assertEquals(0, tasks.cloneItemRequests.size + tasks.deleteItemRequests.size)
        assertNull(vm.editor.conversion)
    }

    // Subtask Delete and Undo (AC-TA16 to AC-TA18)

    @Test
    fun deletingASubtaskRemovesItAtOnceAndOffersUndoWhichRestoresItInPlace() = runTest {
        val (vm, task) = openedPack(ticks = 2)
        val charger = vm.detail.items[1]

        vm.deleteSubtask(charger.id)
        runCurrent()

        assertEquals(listOf("Passport", "Adapter"), vm.detail.items.map { it.title })
        val deleted = assertNotNull(vm.detail.deletedSubtask)
        assertEquals(charger.id, deleted.item.id)
        assertEquals(task.id, deleted.taskId)

        vm.undoSubtaskDelete()
        runCurrent()

        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.detail.items.map { it.title })
        val restored = vm.detail.items[1]
        assertEquals(charger.id, restored.id)
        assertEquals(charger.checkedAt, restored.checkedAt, "the tick comes back")
        assertNull(vm.detail.deletedSubtask, "the bar hides once storage answers")
    }

    /** The answer of the storage decides, not an ID, which synchronization may change before or after it (F001-A7). */
    @Test
    fun anUndoIsAnnouncedOnceWhetherTheItemWasPutBackOrFound() = runTest {
        for (isFound in listOf(false, true)) {
            val (vm, _) = openedPack()
            vm.deleteSubtask(vm.detail.items[1].id)
            runCurrent()
            assertNull(vm.detail.restoreAnnouncement)
            // The delete was taken back, for example by an answer of the server, before Undo was tapped.
            if (isFound) tasks.restoreChecklistItem(vm.detail.deletedSubtask!!)
            tasks.subtaskActionFailures.add(RuntimeException("disk"))
            vm.undoSubtaskDelete()
            runCurrent()
            assertNull(vm.detail.restoreAnnouncement, "it failed, and has a message")
            vm.undoSubtaskDelete()
            runCurrent()
            assertEquals(listOf("Passport", "Charger", "Adapter"), vm.detail.items.map { it.title })
            val spoken = assertNotNull(vm.detail.restoreAnnouncement)
            assertEquals("Charger" to 2, spoken.title to spoken.number)
            assertNull(vm.detail.deletedSubtask)
            vm.acknowledgeRestoreAnnouncement(spoken.id + 1)
            assertEquals(spoken, vm.detail.restoreAnnouncement, "a stale id leaves it")
            vm.acknowledgeRestoreAnnouncement(spoken.id)
            assertNull(vm.detail.restoreAnnouncement)
            vm.closeDetail()
        }
    }

    @Test
    fun deletingEveryRemainingOpenItemOrLeavingOnlyCheckedOnesNeverCompletesTheParent() = runTest {
        val (vm, task) = openedPack(ticks = 2)

        vm.deleteSubtask(vm.detail.items[2].id) // Adapter, the only open item
        runCurrent()

        assertTrue(vm.detail.items.all { it.isChecked })
        assertNull(tasks.tasks.single { it.id == task.id }.completedAt, "AC-TA18: removal never completes")
        assertEquals(0, tasks.completeCalls)
        assertNull(vm.detail.task?.completedAt)
    }

    @Test
    fun onlyTheLatestDeleteCanBeUndone() = runTest {
        val (vm, _) = openedPack()
        val first = vm.detail.items[0].id
        val second = vm.detail.items[1].id

        vm.deleteSubtask(first)
        runCurrent()
        vm.deleteSubtask(second)
        runCurrent()
        vm.undoSubtaskDelete()
        runCurrent()

        assertEquals(listOf("Charger", "Adapter"), vm.detail.items.map { it.title }, "only the second delete was undone")
        assertNull(vm.detail.deletedSubtask)
        vm.undoSubtaskDelete()
        runCurrent()
        assertEquals(1, tasks.restoreRequests.size, "nothing left to undo")
    }

    @Test
    fun dismissingTheBarKeepsTheDeleteAndClosingDetailsDropsIt() = runTest {
        val (vm, task) = openedPack()
        vm.deleteSubtask(vm.detail.items[0].id)
        runCurrent()

        vm.dismissSubtaskDeleteUndo()
        assertNull(vm.detail.deletedSubtask)
        assertEquals(listOf("Charger", "Adapter"), titles())

        vm.deleteSubtask(vm.detail.items[0].id)
        runCurrent()
        assertNotNull(vm.detail.deletedSubtask)
        vm.closeDetail()
        vm.openTask(task)
        runCurrent()

        assertNull(vm.detail.deletedSubtask, "Undo is held in memory for this page only")
        assertEquals(listOf("Adapter"), vm.detail.items.map { it.title })
    }

    @Test
    fun aFailedDeleteOffersRetryAndAFailedUndoKeepsTheBar() = runTest {
        val (vm, _) = openedPack()
        val id = vm.detail.items[0].id
        tasks.subtaskActionFailures.add(RuntimeException("disk"))

        vm.deleteSubtask(id)
        runCurrent()
        val failed = assertIs<PlannerMessage.SubtaskActionFailed>(vm.uiState.message)
        assertEquals(SubtaskAction.DELETE, failed.action)
        assertEquals(3, vm.detail.items.size)
        vm.onMessageAction(failed)
        runCurrent()
        assertEquals(2, vm.detail.items.size)
        val deleted = assertNotNull(vm.detail.deletedSubtask)

        tasks.subtaskActionFailures.add(RuntimeException("disk"))
        vm.undoSubtaskDelete()
        runCurrent()

        val undoFailed = assertIs<PlannerMessage.SubtaskActionFailed>(vm.uiState.message)
        assertEquals(SubtaskAction.RESTORE, undoFailed.action)
        assertEquals(deleted, vm.detail.deletedSubtask, "the bar stays so Undo can be retried")
        vm.onMessageAction(undoFailed)
        runCurrent()
        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.detail.items.map { it.title })
        assertNull(vm.detail.deletedSubtask)
    }

    @Test
    fun aSubtaskActionFailureMessageGoesWhenTheDetailsPageCloses() = runTest {
        val (vm, _) = openedPack()
        tasks.subtaskActionFailures.add(RuntimeException("disk"))
        vm.cloneSubtask(vm.detail.items[0].id)
        runCurrent()
        assertIs<PlannerMessage.SubtaskActionFailed>(vm.uiState.message)

        vm.closeDetail()

        assertNull(vm.uiState.message)
    }

    @Test
    fun anUndoAfterTheCompletionChangedKeepsTheTickButNotTheFlag() = runTest {
        val (vm, task) = openedPack()
        vm.setCompleted(task, true)
        runCurrent()
        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()
        val flagged = vm.detail.items[0]
        assertTrue(flagged.checkedByCompletion)

        vm.deleteSubtask(flagged.id)
        runCurrent()
        vm.setChecklistItemChecked(vm.detail.items[0].id, false) // reopens the task
        runCurrent()
        vm.undoSubtaskDelete()
        runCurrent()

        val back = vm.detail.items.single { it.id == flagged.id }
        assertTrue(back.isChecked)
        assertFalse(back.checkedByCompletion, "M3: a different completion state restores the item unflagged")
    }

    @Test
    fun subtaskActionsWriteNoTaskFieldAndNoTemplateData() = runTest {
        val (vm, task) = openedPack(completedAt = doneAt, ticks = 3)
        val before = tasks.tasks.single { it.id == task.id }

        vm.cloneSubtask(vm.detail.items[0].id)
        runCurrent()
        vm.deleteSubtask(vm.detail.items[1].id)
        runCurrent()
        vm.undoSubtaskDelete()
        runCurrent()

        val after = tasks.tasks.single { it.id == task.id }
        assertEquals(before.title, after.title)
        assertEquals(before.completedAt, after.completedAt)
        assertEquals(0, tasks.editCalls)
        assertEquals(0, tasks.createCalls)
        assertEquals(ChecklistItemId("x1"), vm.detail.items[0].id)
    }
}
