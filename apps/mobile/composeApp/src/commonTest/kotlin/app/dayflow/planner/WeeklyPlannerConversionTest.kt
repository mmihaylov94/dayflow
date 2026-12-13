package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.EditorReturn
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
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
 * "Convert to task" at ViewModel level (AC-TA22 to AC-TA29): the prefilled editor, success, Cancel, validation and
 * storage failures with Retry, a repeated Save, a source or parent that is gone, and the recoverable draft before and
 * after the commit.
 */
class WeeklyPlannerConversionTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")
    private val doneAt = Instant.parse("2026-12-08T11:00:00Z")
    private val parentId = TaskId("p")

    private fun TestScope.vm(drafts: FakeEditorDraftStore = FakeEditorDraftStore(), scope: CoroutineScope = backgroundScope) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope).also { runCurrent() }

    private fun TestScope.childScope() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail get() = assertNotNull(uiState.detail)

    /** The parent "Pack" with Passport (checked), Charger and Adapter. */
    private fun seedParent(week: app.dayflow.task.WeekStart? = thisWeek, completedAt: Instant? = null, ticks: Int = 1): Task {
        val task = testTask(
            "p",
            title = "Pack",
            category = TestCategories.FITNESS,
            weekStart = week,
            priority = TaskPriority.HIGH,
            completedAt = completedAt,
        )
        tasks.seedChecklistTask(
            task,
            listOf("Passport", "Charger", "Adapter").mapIndexed { i, title ->
                testChecklistItem("x${i + 1}", title, checkedAt = ticked.takeIf { i < ticks })
            },
        )
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun TestScope.opened(parent: Task = seedParent(), drafts: FakeEditorDraftStore = FakeEditorDraftStore(), scope: CoroutineScope = backgroundScope): WeeklyPlannerViewModel {
        val vm = vm(drafts, scope)
        vm.openTask(parent)
        runCurrent()
        return vm
    }

    private fun itemTitles() = tasks.checklistOf(parentId).map { it.title }

    private val charger = ChecklistItemId("x2")

    // Opening (AC-TA22, AC-TA28)

    @Test
    fun convertOpensANewTaskEditorPrefilledFromTheSubtaskAndItsParent() = runTest {
        val vm = opened()

        vm.convertSubtask(charger)

        val editor = vm.editor
        assertEquals(EditorTarget.New, editor.target)
        assertEquals(ConversionSource(charger, parentId), editor.conversion)
        assertEquals("Charger", editor.fields.title)
        assertEquals(TestCategories.FITNESS.id, editor.fields.category)
        assertEquals(thisWeek, editor.fields.week)
        assertEquals(TaskPriority.HIGH, editor.fields.priority)
        assertEquals("", editor.fields.notes)
        assertEquals(TaskContentMode.NOTES, editor.fields.contentMode)
        assertNull(editor.fields.dueDate)
        assertNull(editor.fields.plannedTime)
        assertNull(editor.fields.reminderAt)
        assertNull(editor.fields.repeat)
        assertTrue(editor.fromDetail)
        assertNotNull(editor.newTaskId)
        assertFalse(editor.hasUnsavedChanges, "the prefilled values are the baseline")
        assertEquals(0, tasks.convertCalls)
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles())
    }

    @Test
    fun aBacklogParentConvertsToABacklogTask() = runTest {
        val vm = opened(seedParent(week = null))

        vm.convertSubtask(charger)

        assertNull(vm.editor.fields.week)
        assertEquals(ConversionSource(charger, parentId), vm.editor.conversion)
    }

    @Test
    fun convertIsOnlyOfferedOnTheDetailsPage() = runTest {
        seedParent()
        val vm = vm()

        vm.convertSubtask(charger)
        assertNull(vm.uiState.editor)

        vm.openTask(tasks.tasks.single())
        runCurrent()
        vm.convertSubtask(ChecklistItemId("no-such-item"))
        assertNull(vm.uiState.editor, "an unknown subtask opens nothing")
    }

    @Test
    fun convertIsIgnoredWhileTheEditorIsOpen() = runTest {
        val vm = opened()
        vm.editFromDetail()
        runCurrent()

        vm.convertSubtask(charger)

        assertEquals(EditorTarget.Existing(parentId), vm.editor.target)
        assertNull(vm.editor.conversion)
    }

    // Success (AC-TA23, AC-TA29, AC-TA18)

    @Test
    fun saveCreatesTheTaskRemovesTheSubtaskAndReturnsToTheParentsPage() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.updateTitle("Buy a charger")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(parentId, vm.detail.taskId, "back on the parent's page")
        assertEquals(listOf(ConversionSource(charger, parentId) to newId), tasks.convertRequests)
        assertEquals("Buy a charger", tasks.tasks.single { it.id == newId }.title)
        assertEquals(listOf("Passport", "Adapter"), vm.detail.items.map { it.title }, "the page updates at once")
        assertEquals(listOf(0, 1), vm.detail.items.map { it.position })
        assertNull(vm.uiState.message, "the new task is in the parent's week: nothing to show")
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun aNewTaskInAnotherWeekOrTheBacklogOffersShow() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        vm.moveEditorToInbox()

        vm.save()
        runCurrent()

        assertIs<PlannerMessage.SavedToInbox>(vm.uiState.message)
        assertEquals(parentId, vm.detail.taskId)
        assertNull(tasks.tasks.single { it.title == "Charger" }.weekStart)
    }

    @Test
    fun removingTheLastOpenSubtaskNeverCompletesTheParent() = runTest {
        val vm = opened(seedParent(ticks = 2))
        vm.convertSubtask(ChecklistItemId("x3")) // Adapter is the only open item

        vm.save()
        runCurrent()

        assertTrue(vm.detail.items.all { it.isChecked })
        assertNull(tasks.tasks.single { it.id == parentId }.completedAt, "AC-TA18")
        assertEquals(0, tasks.completeCalls)
    }

    @Test
    fun aCompletedParentStaysCompleted() = runTest {
        val vm = opened(seedParent(completedAt = doneAt, ticks = 1))
        vm.convertSubtask(charger)

        vm.save()
        runCurrent()

        assertEquals(doneAt, tasks.tasks.single { it.id == parentId }.completedAt)
        assertEquals(listOf("Passport", "Adapter"), itemTitles())
    }

    // Cancel (AC-TA24)

    @Test
    fun cancelOnAnUntouchedConversionClosesWithoutAskingAndKeepsTheSubtask() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = opened(drafts = drafts)
        vm.convertSubtask(charger)

        vm.requestCloseEditor()
        settle()

        assertNull(vm.uiState.editor)
        assertEquals(parentId, vm.detail.taskId)
        assertEquals(0, tasks.convertCalls)
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles())
        assertNull(drafts.stored)
    }

    @Test
    fun discardingAnEditedConversionKeepsTheSubtaskAndCreatesNoTask() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        vm.updateTitle("Something else")

        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.convertCalls)
        assertEquals(1, tasks.tasks.size)
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles())
    }

    // Failures and Retry (AC-TA24, AC-TA25)

    @Test
    fun aBlankTitleIsRefusedBeforeStorageAndKeepsTheConversion() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        vm.updateTitle("  ")

        vm.save()
        runCurrent()

        assertEquals(0, tasks.convertCalls)
        assertEquals(ConversionSource(charger, parentId), vm.editor.conversion)
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles())
    }

    @Test
    fun aRejectionFromStorageKeepsTheEditorTheConversionAndTheSubtask() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        tasks.scriptedRejections.add(TaskInputRejected(listOf(TaskInputError.TitleTooLong(300, 200))))

        vm.save()
        runCurrent()

        assertEquals(1, tasks.convertCalls)
        assertEquals(ConversionSource(charger, parentId), vm.editor.conversion)
        assertFalse(vm.editor.isSaving)
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles())
        assertEquals(1, tasks.tasks.size)
    }

    @Test
    fun aStorageFailureKeepsTheEditorAndRetryConvertsWithTheSameTaskId() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        val newId = checkNotNull(vm.editor.newTaskId)
        tasks.saveFailures.add(RuntimeException("disk"))

        vm.save()
        runCurrent()

        assertEquals(SaveFailure.STORAGE_ERROR, vm.editor.failure)
        assertEquals(ConversionSource(charger, parentId), vm.editor.conversion)
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles())
        assertEquals(1, tasks.tasks.size)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf(newId, newId), tasks.convertRequests.map { it.second }, "the retry reuses the pre-generated id")
        assertEquals(1, tasks.tasks.count { it.title == "Charger" }, "exactly one task")
        assertEquals(listOf("Passport", "Adapter"), itemTitles())
    }

    @Test
    fun aSecondSaveWhileTheFirstIsInFlightCreatesOneTask() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        tasks.saveGate = CompletableDeferred()

        vm.save()
        runCurrent()
        assertTrue(vm.editor.isSaving)
        vm.save()
        runCurrent()
        tasks.saveGate?.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.convertCalls)
        assertEquals(1, tasks.tasks.count { it.title == "Charger" })
        assertNull(vm.uiState.editor)
    }

    @Test
    fun aSaveWhoseTaskAlreadyExistsCountsAsSavedAndWritesNothingElse() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        val newId = checkNotNull(vm.editor.newTaskId)
        // An earlier attempt committed although its answer was lost.
        tasks.seed(testTask(newId.value, title = "Charger", weekStart = thisWeek))

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        assertEquals(1, tasks.tasks.count { it.title == "Charger" })
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles(), "the fake, like storage, deletes nothing further")
    }

    // Source or parent gone (AC-TA27)

    @Test
    fun aSourceThatIsGoneStillCreatesTheTaskAndSaysSo() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        tasks.deleteChecklistItem(charger)
        runCurrent()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertIs<PlannerMessage.ConvertedSourceGone>(vm.uiState.message)
        assertEquals(1, tasks.tasks.count { it.title == "Charger" })
        assertEquals(listOf("Passport", "Adapter"), itemTitles(), "nothing else was touched")
    }

    @Test
    fun aParentDeletedWhileTheEditorIsOpenStillConvertsAndSaysSo() = runTest {
        val vm = opened()
        vm.convertSubtask(charger)
        tasks.deleteTask(parentId)
        runCurrent()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(1, tasks.tasks.count { it.title == "Charger" })
        assertIs<PlannerMessage.ConvertedSourceGone>(vm.uiState.message)
        assertNull(tasks.tasks.firstOrNull { it.id == parentId })
    }

    // The recoverable draft (AC-TA26)

    @Test
    fun theConversionIsKeptInTheDraftAndSurvivesARestartThenSaveConverts() = runTest {
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = opened(drafts = drafts, scope = first)
        vm.convertSubtask(charger)
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.updateTitle("Buy a charger")
        vm.flushDraft()
        settle()
        val stored = assertNotNull(drafts.stored)
        assertEquals(ConversionSource(charger, parentId), stored.conversion)
        assertEquals(newId, stored.newTaskId)
        assertEquals(EditorReturn.DETAIL, stored.editorReturn)
        first.cancel() // the process dies before Save

        val restarted = vm(drafts)
        settle()

        assertEquals(ConversionSource(charger, parentId), restarted.editor.conversion)
        assertEquals("Buy a charger", restarted.editor.fields.title)
        assertEquals(newId, restarted.editor.newTaskId)
        assertEquals(parentId, restarted.detail.taskId, "the parent's page reopens under the editor")
        assertEquals(listOf("Passport", "Charger", "Adapter"), itemTitles(), "interrupted before Save: the subtask is intact")
        restarted.save()
        settle()

        assertNull(restarted.uiState.editor)
        assertEquals(listOf(ConversionSource(charger, parentId) to newId), tasks.convertRequests)
        assertEquals(listOf("Passport", "Adapter"), itemTitles())
        assertNull(drafts.stored)
    }

    @Test
    fun aConversionDraftWhoseTaskWasCommittedIsDroppedAndNeverConvertsTwice() = runTest {
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = opened(drafts = drafts, scope = first)
        vm.convertSubtask(charger)
        val newId = checkNotNull(vm.editor.newTaskId)
        vm.flushDraft()
        settle()
        assertNotNull(drafts.stored)
        // The commit succeeded; the process died before the draft was cleared.
        drafts.clearFailures.add(RuntimeException("process killed"))
        vm.save()
        runCurrent()
        first.cancel()
        assertNotNull(drafts.stored, "the clear never happened")
        assertEquals(1, tasks.convertCalls)

        val restarted = vm(drafts)
        settle()

        assertNull(restarted.uiState.editor)
        assertNull(restarted.uiState.detail)
        assertNull(drafts.stored, "the stale draft is cleared")
        assertEquals(1, tasks.convertCalls, "no second conversion")
        assertEquals(1, tasks.tasks.count { it.id == newId })
        assertEquals(listOf("Passport", "Adapter"), itemTitles(), "interrupted after the commit: the subtask is gone")
    }

    @Test
    fun aRestoredConversionWhoseParentIsGoneOpensTheOriginAndSaveStillCreatesTheTask() = runTest {
        val drafts = FakeEditorDraftStore()
        val first = childScope()
        val vm = opened(drafts = drafts, scope = first)
        vm.convertSubtask(charger)
        vm.flushDraft()
        settle()
        first.cancel()
        tasks.deleteTask(parentId)

        val restarted = vm(drafts)
        settle()

        assertNull(restarted.uiState.detail, "no page for a parent that no longer exists (D-66)")
        assertEquals(ConversionSource(charger, parentId), restarted.editor.conversion)
        restarted.save()
        settle()

        assertNull(restarted.uiState.editor)
        assertEquals(1, tasks.tasks.count { it.title == "Charger" })
        assertIs<PlannerMessage.ConvertedSourceGone>(restarted.uiState.message)
    }
}
