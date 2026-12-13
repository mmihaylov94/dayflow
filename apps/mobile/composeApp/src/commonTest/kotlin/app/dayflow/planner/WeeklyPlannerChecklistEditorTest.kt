package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.TemplateItem
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The editor's Notes | Subtasks section (AC-TF18, AC-87, AC-93, plan 003 section 8, slice B2): inline subtask rows
 * with one trailing empty row, a new task's template sheet copying items with new ids, retained ids keeping their
 * checks, the U-2 question and the I3 notice (I5 was withdrawn by D-91); and ticks, which moved to the task's details page (AC-TF15), with
 * a failed tick and its Retry.
 */
class WeeklyPlannerChecklistEditorTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val tripList = ListId("trip")
    private val trip = ChecklistTemplate(
        tripList,
        "Trip",
        listOf(TemplateItem(ListItemId("p"), "Passport"), TemplateItem(ListItemId("c"), "Charger"), TemplateItem(ListItemId("a"), "Adapter")),
    )

    private fun TestScope.vm(): WeeklyPlannerViewModel {
        tasks.setTemplates(listOf(trip))
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail get() = assertNotNull(uiState.detail)

    /** Types [text] into the trailing empty row, which becomes a subtask. */
    private fun WeeklyPlannerViewModel.addSubtask(text: String) = updateSubtask(editor.trailingSubtaskId, text)

    private fun checklistTask(
        id: String,
        items: List<app.dayflow.task.ChecklistItem>,
        completedAt: Instant? = null,
    ): app.dayflow.task.Task {
        val task = testTask(id, weekStart = thisWeek, completedAt = completedAt)
        tasks.seedChecklistTask(task, items)
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private val ticked = Instant.parse("2026-12-08T10:00:00Z")

    // Inline rows (AC-TF18)

    @Test
    fun typingInTheTrailingRowKeepsItsIdAndAddsANewEmptyRow() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        val first = vm.editor.trailingSubtaskId

        vm.updateSubtask(first, "  ")
        assertEquals(emptyList(), vm.editor.fields.subtasks, "blank text stays in the trailing row")
        assertEquals(first, vm.editor.trailingSubtaskId)

        vm.updateSubtask(first, "Snacks")
        assertEquals(listOf(first), vm.editor.fields.subtasks.map { it.id }, "the row keeps its id, so its field stays")
        assertNotEquals(first, vm.editor.trailingSubtaskId)
        assertEquals("", vm.editor.trailingSubtaskText, "exactly one empty trailing row")

        vm.updateSubtask(first, "Snacks and water")
        assertEquals(listOf("Snacks and water"), vm.editor.fields.subtasks.map { it.title })
    }

    @Test
    fun aRowTypedAndClearedAgainIsNotAnUnsavedChange() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.hasUnsavedChanges)
        val id = vm.editor.trailingSubtaskId

        vm.updateSubtask(id, "Milk")
        assertTrue(vm.editor.hasUnsavedChanges)
        vm.updateSubtask(id, "")
        assertFalse(vm.editor.hasUnsavedChanges, "blank rows are dropped on Save")
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor, "closes at once, nothing to discard")
    }

    @Test
    fun clearedRowsAreDroppedOnSave() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.startEditing(task)
        runCurrent()

        vm.updateSubtask(ChecklistItemId("x2"), "")
        assertTrue(vm.editor.hasUnsavedChanges)
        vm.save()
        runCurrent()

        assertEquals(listOf("Bread"), tasks.checklistOf(task.id).map { it.title })
    }

    @Test
    fun aTooLongRowIsRefusedOnSaveAndFocusesTheSubtasks() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Passport")
        val long = vm.editor.trailingSubtaskId
        vm.updateSubtask(long, "x".repeat(201))

        vm.save()
        runCurrent()

        assertIs<TaskInputError.ChecklistItemTooLong>(vm.editor.subtaskError(long))
        assertNull(vm.editor.subtaskError(vm.editor.fields.subtasks.first().id))
        assertEquals(TaskInputField.CHECKLIST, vm.editor.focusRequest?.field)
        assertFalse(vm.editor.moreExpanded, "Subtasks are outside More")
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun aRetriedSaveAfterAFailureCreatesTheChecklistWithTheSameItemIds() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Snacks")
        tasks.saveFailures.add(RuntimeException("disk"))

        vm.save()
        runCurrent()
        assertEquals(SaveFailure.STORAGE_ERROR, vm.editor.failure)
        vm.save()
        runCurrent()

        assertEquals(2, tasks.savedDrafts.size)
        assertEquals(tasks.savedDrafts[0].checklist.map { it.id }, tasks.savedDrafts[1].checklist.map { it.id }, "ids are generated once")
        assertEquals(listOf("Snacks"), tasks.checklistOf(tasks.tasks.single().id).map { it.title })
    }

    @Test
    fun retainedIdsKeepTheirChecksOnSave() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs", position = 1)),
        )
        vm.startEditing(task)
        runCurrent()
        assertTrue(vm.editor.isItemChecked(ChecklistItemId("x1")))

        vm.updateSubtask(ChecklistItemId("x1"), "Sourdough")
        vm.addSubtask("Milk")
        vm.save()
        runCurrent()

        val items = tasks.checklistOf(task.id)
        assertEquals(listOf("Sourdough", "Eggs", "Milk"), items.map { it.title })
        assertEquals(listOf(true, false, false), items.map { it.isChecked }, "a save never writes a tick")
        assertEquals(ChecklistItemId("x1"), items[0].id)
    }

    @Test
    fun cancelLeavesTheSavedChecklistIntact() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.startEditing(task)
        runCurrent()
        vm.updateSubtask(ChecklistItemId("x1"), "Sourdough")
        vm.updateSubtask(ChecklistItemId("x2"), "")

        vm.requestCloseEditor()
        vm.confirmDiscard()
        runCurrent()

        assertEquals(0, tasks.editCalls)
        assertEquals(listOf("Bread", "Eggs"), tasks.checklistOf(task.id).map { it.title })
    }

    // The template sheet (a new task only)

    @Test
    fun theTemplateSheetCopiesTheChosenItemsWithNewIdsAfterTheRows() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.PERSONAL_DEVELOPMENT.id)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Snacks")
        assertTrue(vm.editor.offersTemplates(vm.uiState.checklistTemplates))

        vm.openTemplatePicker()
        val picker = assertNotNull(vm.editor.templatePicker)
        assertEquals(tripList, picker.listId)
        assertEquals(setOf(ListItemId("p"), ListItemId("c"), ListItemId("a")), picker.selected, "all preselected")
        vm.toggleTemplatePickerItem(ListItemId("c"))
        vm.confirmTemplatePicker()

        assertNull(vm.editor.templatePicker)
        val subtasks = vm.editor.fields.subtasks
        assertEquals(listOf("Snacks", "Passport", "Adapter"), subtasks.map { it.title })
        assertEquals(3, subtasks.map { it.id }.toSet().size, "every copy has its own id")
        assertTrue(subtasks.none { it.id.value == "p" || it.id.value == "a" }, "new ids, not the template's")
        assertTrue(subtasks.none { it.id == vm.editor.trailingSubtaskId }, "the trailing empty row stays last")

        vm.save()
        runCurrent()
        val items = tasks.checklistOf(tasks.tasks.single().id)
        assertEquals(listOf("Snacks", "Passport", "Adapter"), items.map { it.title })
        assertEquals(listOf(null, "p", "a"), items.map { it.sourceItemId })
        assertTrue(items.none { it.isChecked })
    }

    @Test
    fun usingATemplateTwiceCopiesItAgainWithFreshIds() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)

        vm.openTemplatePicker()
        vm.confirmTemplatePicker()
        vm.openTemplatePicker()
        vm.confirmTemplatePicker()

        assertEquals(6, vm.editor.fields.subtasks.map { it.id }.toSet().size)
    }

    @Test
    fun selectAllClearAndCancelInTheSheet() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.openTemplatePicker()

        vm.clearTemplatePickerItems()
        assertEquals(emptySet(), vm.editor.templatePicker?.selected)
        vm.confirmTemplatePicker()
        assertNotNull(vm.editor.templatePicker, "Use 0 items does nothing")
        vm.selectAllTemplatePickerItems()
        assertEquals(3, vm.editor.templatePicker?.selected?.size)

        vm.requestCloseEditor()
        assertNull(vm.editor.templatePicker, "Back closes the sheet first and keeps the editor")
        assertEquals(emptyList(), vm.editor.fields.subtasks, "nothing was added")
    }

    @Test
    fun theTemplateSheetIsOfferedOnlyForANewTaskWithTemplates() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.offersTemplates(vm.uiState.checklistTemplates))
        vm.openTemplatePicker()
        assertNull(vm.editor.templatePicker)
        vm.requestCloseEditor()

        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        tasks.setTemplates(emptyList())
        runCurrent()
        assertFalse(vm.editor.offersTemplates(vm.uiState.checklistTemplates))
        vm.openTemplatePicker()
        assertNull(vm.editor.templatePicker)
    }

    // Ticks on the details page (AC-TF15, AC-90)

    @Test
    fun aTickOnTheDetailsPageIsStoredAtOnce() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        assertEquals(listOf("Bread", "Eggs"), vm.detail.items.map { it.title })

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        assertEquals(listOf(ChecklistItemId("x1") to true), tasks.tickRequests)
        assertTrue(tasks.checklistOf(task.id)[0].isChecked)
        assertNotNull(vm.detail.items[0].checkedAt, "the page shows the stored tick")
        assertEquals(emptySet(), vm.detail.pendingTicks)
    }

    @Test
    fun theLastTickCompletesTheTaskOnTheDetailsPageAndAnUntickReopensIt() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1, checkedAt = ticked)),
        )
        vm.openTask(task)
        runCurrent()

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        assertNotNull(vm.detail.task?.completedAt, "I1")

        vm.setChecklistItemChecked(ChecklistItemId("x2"), false)
        runCurrent()
        assertNull(vm.detail.task?.completedAt, "I2")
    }

    @Test
    fun theEditorDoesNotTick() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.openTask(task)
        runCurrent()
        vm.editFromDetail()
        runCurrent()

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        assertEquals(emptyList(), tasks.tickRequests)
    }

    @Test
    fun aFailedTickOffersRetryAndTheRetryTicksOnce() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        tasks.tickFailures.add(RuntimeException("disk"))

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        val message = assertIs<PlannerMessage.ChecklistTickFailed>(vm.uiState.message)
        assertEquals("Bread", message.title)
        assertEquals(emptySet(), vm.detail.pendingTicks, "the checkbox is usable again")
        assertFalse(tasks.checklistOf(task.id)[0].isChecked)

        vm.onMessageAction(message)
        runCurrent()

        assertTrue(tasks.checklistOf(task.id)[0].isChecked)
        assertEquals(2, tasks.tickCalls)
    }

    @Test
    fun aSecondTickOnAnItemWaitsWhileTheFirstIsInFlight() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        tasks.tickGate = CompletableDeferred()

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        vm.setChecklistItemChecked(ChecklistItemId("x1"), false)
        runCurrent()

        assertEquals(setOf(ChecklistItemId("x1")), vm.detail.pendingTicks)
        assertEquals(1, tasks.tickCalls, "one tick per item at a time")
        vm.editFromDetail()
        assertNull(vm.uiState.editor, "Edit waits for the tick")
        tasks.tickGate?.complete(Unit)
        runCurrent()
        assertEquals(emptySet(), vm.detail.pendingTicks)
    }

    // I3 (I5 was withdrawn by D-91)

    @Test
    fun keepingOnlyTickedItemsShowsTheI3NoticeAndSavingDoesNotCompleteTheTask() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs", position = 1)),
        )
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.showsAllCheckedNotice)

        vm.updateSubtask(ChecklistItemId("x2"), "")
        assertTrue(vm.editor.showsAllCheckedNotice)
        vm.save()
        runCurrent()

        assertNull(tasks.tasks.single().completedAt, "I3: only a tick completes")
        assertEquals(listOf("Bread"), tasks.checklistOf(task.id).map { it.title })
    }

    @Test
    fun addingAnItemToACompletedTaskKeepsItCompletedWithTheNewItemOpen() = runTest {
        val vm = vm()
        val done = ticked
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = done)), completedAt = done)
        vm.startEditing(task)
        runCurrent()

        vm.addSubtask("Eggs")
        vm.save()
        runCurrent()

        // D-91 withdraws I5: the save keeps the completion and the new item is open.
        assertEquals(done, tasks.tasks.single().completedAt)
        assertEquals(listOf(true, false), tasks.checklistOf(task.id).map { it.isChecked })
    }

    // AC-93: the U-2 question

    @Test
    fun savingSubtasksModeWithNotesAsksToRemoveTheNotesAndKeepEditingChangesNothing() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.updateNotes("Remember the visa")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Passport")

        vm.save()
        assertEquals(ContentRemovalPrompt.Notes, vm.editor.contentRemovalPrompt)
        assertEquals(0, tasks.createCalls)
        vm.dismissContentRemoval()

        assertNull(vm.editor.contentRemovalPrompt)
        assertEquals("Remember the visa", vm.editor.fields.notes, "every edit stays")
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun confirmingTheNotesRemovalSavesOnlyTheSubtasks() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.updateNotes("Remember the visa")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Passport")
        vm.save()

        vm.confirmContentRemoval()
        runCurrent()

        val stored = tasks.tasks.single()
        assertNull(stored.notes)
        assertEquals(listOf("Passport"), tasks.checklistOf(stored.id).map { it.title })
    }

    @Test
    fun savingNotesModeWithAChecklistAsksHowManyAreCheckedAndRemovingKeepsOnlyTheNotes() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs", position = 1)),
        )
        vm.startEditing(task)
        runCurrent()
        vm.selectContentMode(TaskContentMode.NOTES)
        vm.updateNotes("Plain words")

        vm.save()
        assertEquals(ContentRemovalPrompt.Checklist(checked = 1, total = 2), vm.editor.contentRemovalPrompt)
        vm.confirmContentRemoval()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(TaskContentMode.NOTES, stored.contentMode)
        assertEquals("Plain words", stored.notes)
        assertEquals(emptyList(), tasks.checklistOf(task.id))
    }

    @Test
    fun withNothingInTheOtherModeSaveAsksNothing() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(1, tasks.tasks.size)
    }

    // Failures

    @Test
    fun savingATaskThatWasDeletedMeanwhileReportsTaskMissingAndKeepsTheEdits() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.startEditing(task)
        runCurrent()
        tasks.deleteTask(task.id)
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertEquals(SaveFailure.TASK_MISSING, vm.editor.failure)
        assertEquals("Renamed", vm.editor.fields.title)
    }

    // Review finding 4: a checklist that failed to load blocks Save in either mode, and says so

    private fun TestScope.openWithFailedLoad(): Pair<WeeklyPlannerViewModel, app.dayflow.task.Task> {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        vm.startEditing(task)
        runCurrent()
        return vm to task
    }

    @Test
    fun saveAfterALoadFailureInNotesModeIsBlockedAndFocusesTheChecklist() = runTest {
        val (vm, task) = openWithFailedLoad()
        assertTrue(vm.editor.checklistLoadFailed)
        vm.selectContentMode(TaskContentMode.NOTES)
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertEquals(0, tasks.editCalls, "nothing is saved; the stored items cannot be dropped")
        assertTrue(vm.editor.showValidation)
        assertEquals(TaskInputField.CHECKLIST, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.checklistLoadFailed)
        assertEquals(listOf("Bread"), tasks.checklistOf(task.id).map { it.title })
        assertEquals("Renamed", vm.editor.fields.title, "the edits are kept")
    }

    @Test
    fun saveAfterALoadFailureInSubtasksModeIsBlockedAndFocusesTheChecklist() = runTest {
        val (vm, _) = openWithFailedLoad()
        assertEquals(TaskContentMode.CHECKLIST, vm.editor.fields.contentMode)
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertEquals(0, tasks.editCalls)
        assertTrue(vm.editor.showValidation)
        assertEquals(TaskInputField.CHECKLIST, vm.editor.focusRequest?.field)
        assertTrue(vm.editor.checklistLoadFailed)
    }

    @Test
    fun tryAgainReloadsTheChecklistAndSaveThenWorks() = runTest {
        val (vm, task) = openWithFailedLoad()
        vm.save()
        runCurrent()
        assertEquals(0, tasks.editCalls)

        vm.retryChecklist()
        runCurrent()

        assertFalse(vm.editor.checklistLoadFailed)
        assertTrue(vm.editor.isChecklistLoaded)
        assertEquals(listOf("Bread"), vm.editor.fields.subtasks.map { it.title })
        vm.updateTitle("Renamed")
        vm.save()
        runCurrent()

        assertEquals(1, tasks.editCalls)
        assertNull(vm.uiState.editor)
        assertEquals("Renamed", tasks.tasks.single { it.id == task.id }.title)
        assertEquals(listOf("Bread"), tasks.checklistOf(task.id).map { it.title }, "the items survived")
    }

    @Test
    fun saveWhileTheChecklistIsStillLoadingWaitsSilently() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        tasks.checklistLoadGate = CompletableDeferred()
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.isChecklistLoaded)
        assertFalse(vm.editor.checklistLoadFailed)

        vm.save()
        runCurrent()

        assertEquals(0, tasks.editCalls)
        assertFalse(vm.editor.showValidation)
        assertNull(vm.editor.focusRequest, "no error while it is merely loading")
    }

    // Review finding 5, on the details page: leaving it clears a failed tick's message, whose Retry needs the page

    private fun TestScope.openWithFailedTick(): Pair<WeeklyPlannerViewModel, app.dayflow.task.Task> {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        tasks.tickFailures.add(RuntimeException("disk"))
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        assertIs<PlannerMessage.ChecklistTickFailed>(vm.uiState.message)
        return vm to task
    }

    @Test
    fun backFromTheDetailsPageClearsTheFailedTickMessage() = runTest {
        val (vm, _) = openWithFailedTick()

        vm.closeDetail()

        assertNull(vm.uiState.detail)
        assertNull(vm.uiState.message)
    }

    @Test
    fun aSaveFromTheDetailsPageThatPostsItsOwnMessageReplacesTheFailedTickMessage() = runTest {
        val (vm, task) = openWithFailedTick()
        vm.editFromDetail()
        runCurrent()
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(task.id, vm.detail.taskId, "Save returns to the details page")
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
    }

    @Test
    fun deletingFromTheEditorClosesTheDetailsPageAndClearsTheFailedTickMessage() = runTest {
        val (vm, _) = openWithFailedTick()
        vm.editFromDetail()
        runCurrent()
        vm.requestDeleteFromEditor()

        vm.confirmEditorDelete()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.detail)
        assertFalse(vm.uiState.message is PlannerMessage.ChecklistTickFailed)
    }

    @Test
    fun openingAnotherTaskFromAReminderClearsTheFailedTickMessage() = runTest {
        val other = testTask("other", weekStart = thisWeek)
        tasks.seed(other)
        val (vm, task) = openWithFailedTick()

        vm.openTaskFromReminder(other.id)
        runCurrent()

        assertEquals(other.id, vm.detail.taskId)
        assertFalse(vm.uiState.message is PlannerMessage.ChecklistTickFailed)
        assertEquals(1, tasks.tickCalls, "the failed tick was not retried")
        assertFalse(tasks.checklistOf(task.id)[0].isChecked)
    }

    @Test
    fun aTickThatFailsAfterTheDetailsPageClosedPostsNoMessage() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        tasks.tickGate = CompletableDeferred()
        tasks.tickFailures.add(RuntimeException("disk"))
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        assertEquals(setOf(ChecklistItemId("x1")), vm.detail.pendingTicks)

        vm.closeDetail()
        assertNull(vm.uiState.detail)
        tasks.tickGate?.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.message, "its Retry would have nothing to tick in")
    }

    @Test
    fun aTickThatFailsAfterAnotherTaskOpenedPostsNoMessage() = runTest {
        val other = testTask("other", weekStart = thisWeek)
        tasks.seed(other)
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        tasks.tickGate = CompletableDeferred()
        tasks.tickFailures.add(RuntimeException("disk"))
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        vm.closeDetail()
        vm.openTask(other)
        tasks.tickGate?.complete(Unit)
        runCurrent()

        assertEquals(other.id, vm.detail.taskId)
        assertNull(vm.uiState.message)
    }

    @Test
    fun aMessageOtherThanAFailedTickSurvivesClosingTheDetailsPage() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.openTask(task)
        runCurrent()
        vm.openTaskFromReminder(app.dayflow.task.TaskId("gone"))
        runCurrent()
        assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)

        vm.closeDetail()

        assertNull(vm.uiState.detail)
        assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)
    }
}
