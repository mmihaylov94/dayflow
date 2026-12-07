package app.dayflow.planner

import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.TemplateItem
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The editor's Notes | Checklist section (AC-87, AC-90, AC-93, plan 003 section 8): template subsets and one-offs in
 * Will attach order, immediate ticks, the U-2 question, the I3 and I5 notices, a failed tick and its Retry.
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
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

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

    // AC-87: a new checklist task

    @Test
    fun aTemplateSubsetThenOneOffsAreStoredInWillAttachOrderWithSourceIds() = runTest {
        val vm = vm()
        vm.startNewTask(Category.PERSONAL_DEVELOPMENT)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.selectTemplate(tripList)
        assertEquals(listOf("Passport", "Charger", "Adapter"), vm.editor.fields.willAttach.map { it.title }, "all preselected")
        vm.toggleTemplateItem(vm.editor.fields.template!!.choices[1].item.id) // clear Charger
        vm.updateNewChecklistItem("Snacks")
        vm.addChecklistItem()
        vm.updateNewChecklistItem("Water")
        vm.addChecklistItem()

        assertEquals(listOf("Passport", "Adapter", "Snacks", "Water"), vm.editor.fields.willAttach.map { it.title })
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(TaskContentMode.CHECKLIST, stored.contentMode)
        val items = tasks.checklistOf(stored.id)
        assertEquals(listOf("Passport", "Adapter", "Snacks", "Water"), items.map { it.title })
        assertEquals(listOf("p", "a", null, null), items.map { it.sourceItemId })
        assertEquals(listOf("trip", "trip", null, null), items.map { it.sourceListId })
        assertTrue(items.none { it.isChecked })
    }

    @Test
    fun selectAllClearAndChoosingNoneChangeTheWillAttachList() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.selectTemplate(tripList)

        vm.clearTemplateItems()
        assertEquals(emptyList(), vm.editor.fields.willAttach)
        vm.selectAllTemplateItems()
        assertEquals(3, vm.editor.fields.willAttach.size)
        vm.selectTemplate(null)
        assertEquals(emptyList(), vm.editor.fields.willAttach)
        assertNull(vm.editor.fields.template)
    }

    @Test
    fun choosingTheTemplateAlreadyShownKeepsTheUsersSelection() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.selectTemplate(tripList)
        vm.toggleTemplateItem(vm.editor.fields.template!!.choices[0].item.id)

        vm.selectTemplate(tripList)

        assertEquals(listOf("Charger", "Adapter"), vm.editor.fields.willAttach.map { it.title })
    }

    @Test
    fun aBlankOrTooLongOneOffIsRejectedInlineAndKeptInTheField() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.selectContentMode(TaskContentMode.CHECKLIST)

        vm.updateNewChecklistItem("   ")
        vm.addChecklistItem()
        assertIs<TaskInputError.ChecklistItemBlank>(vm.editor.newItemError)
        assertEquals("   ", vm.editor.newItemText)

        vm.updateNewChecklistItem("x".repeat(201))
        assertNull(vm.editor.newItemError, "typing clears the rejection")
        vm.addChecklistItem()
        assertIs<TaskInputError.ChecklistItemTooLong>(vm.editor.newItemError)
        assertEquals(emptyList(), vm.editor.fields.willAttach)
    }

    @Test
    fun anItemWaitingInTheAddFieldCountsAsAnUnsavedChange() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.selectContentMode(TaskContentMode.CHECKLIST)

        vm.updateNewChecklistItem("Snacks")

        assertTrue(vm.editor.hasUnsavedChanges)
        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)
    }

    @Test
    fun aRetriedSaveAfterAFailureCreatesTheChecklistWithTheSameItemIds() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.updateTitle("Pack")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.updateNewChecklistItem("Snacks")
        vm.addChecklistItem()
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

    // AC-90: ticks, immediately

    @Test
    fun aTickIsStoredAtOnceIsNotAnUnsavedChangeAndNeedsNoDiscardQuestion() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        assertTrue(vm.editor.isChecklistLoaded)

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        assertEquals(listOf(ChecklistItemId("x1") to true), tasks.tickRequests)
        assertTrue(tasks.checklistOf(task.id)[0].isChecked)
        assertFalse(vm.editor.hasUnsavedChanges)
        assertEquals(emptySet(), vm.editor.pendingTicks)
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor, "closes at once, nothing to discard")
    }

    @Test
    fun tickingRenamingAndSavingKeepsTheTickUnderTheNewName() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        vm.renameChecklistItem(ChecklistItemId("x1"), "Sourdough")
        vm.save()
        runCurrent()

        val items = tasks.checklistOf(task.id)
        assertEquals(listOf("Sourdough", "Eggs"), items.map { it.title })
        assertEquals(listOf(true, false), items.map { it.isChecked }, "a save never writes a tick")
    }

    @Test
    fun theLastTickCompletesTheTaskInTheEditorAndAnUntickReopensIt() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", checkedAt = ticked)))
        vm.startEditing(task)
        runCurrent()

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        assertNotNull(vm.editor.task?.completedAt, "I1")

        vm.setChecklistItemChecked(ChecklistItemId("x2"), false)
        runCurrent()
        assertNull(vm.editor.task?.completedAt, "I2")
    }

    @Test
    fun aTickOfAnItemThatIsNotStoredYetIsIgnored() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.startEditing(task)
        runCurrent()
        vm.updateNewChecklistItem("Eggs")
        vm.addChecklistItem()
        val added = vm.editor.fields.oneOffItems.single().id

        vm.setChecklistItemChecked(added, true)
        runCurrent()

        assertEquals(emptyList(), tasks.tickRequests)
    }

    @Test
    fun aFailedTickOffersRetryAndTheRetryTicksOnce() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        tasks.tickFailures.add(RuntimeException("disk"))

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        val message = assertIs<PlannerMessage.ChecklistTickFailed>(vm.uiState.message)
        assertEquals("Bread", message.title)
        assertEquals(emptySet(), vm.editor.pendingTicks, "the checkbox is usable again")
        assertFalse(tasks.checklistOf(task.id)[0].isChecked)

        vm.onMessageAction(message)
        runCurrent()

        assertTrue(tasks.checklistOf(task.id)[0].isChecked)
        assertEquals(2, tasks.tickCalls)
    }

    @Test
    fun aSecondTickOnAnItemWaitsWhileTheFirstIsInFlight() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        tasks.tickGate = kotlinx.coroutines.CompletableDeferred()

        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        vm.setChecklistItemChecked(ChecklistItemId("x1"), false)
        runCurrent()

        assertEquals(setOf(ChecklistItemId("x1")), vm.editor.pendingTicks)
        assertEquals(1, tasks.tickCalls, "one tick per item at a time")
        tasks.tickGate?.complete(Unit)
        runCurrent()
        assertEquals(emptySet(), vm.editor.pendingTicks)
    }

    // I3 and I5

    @Test
    fun keepingOnlyTickedItemsShowsTheI3NoticeAndSavingDoesNotCompleteTheTask() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.showsAllCheckedNotice)

        vm.removeChecklistItem(ChecklistItemId("x2"))
        assertTrue(vm.editor.showsAllCheckedNotice)
        vm.save()
        runCurrent()

        assertNull(tasks.tasks.single().completedAt, "I3: only a tick completes")
        assertEquals(listOf("Bread"), tasks.checklistOf(task.id).map { it.title })
    }

    @Test
    fun addingAnItemToACompletedTaskShowsTheI5NoticeAndSaveReopensIt() = runTest {
        val vm = vm()
        val done = ticked
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = done)), completedAt = done)
        vm.startEditing(task)
        runCurrent()
        assertFalse(vm.editor.showsReopenNotice)

        vm.updateNewChecklistItem("Eggs")
        vm.addChecklistItem()
        assertTrue(vm.editor.showsReopenNotice)
        vm.save()
        runCurrent()

        assertNull(tasks.tasks.single().completedAt, "I5")
        assertEquals(listOf(true, false), tasks.checklistOf(task.id).map { it.isChecked })
    }

    // AC-93: the U-2 question

    @Test
    fun savingChecklistModeWithNotesAsksToRemoveTheNotesAndKeepEditingChangesNothing() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.updateTitle("Pack")
        vm.updateNotes("Remember the visa")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.updateNewChecklistItem("Passport")
        vm.addChecklistItem()

        vm.save()
        assertEquals(ContentRemovalPrompt.Notes, vm.editor.contentRemovalPrompt)
        assertEquals(0, tasks.createCalls)
        vm.dismissContentRemoval()

        assertNull(vm.editor.contentRemovalPrompt)
        assertEquals("Remember the visa", vm.editor.fields.notes, "every edit stays")
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun confirmingTheNotesRemovalSavesOnlyTheChecklist() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.updateTitle("Pack")
        vm.updateNotes("Remember the visa")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.updateNewChecklistItem("Passport")
        vm.addChecklistItem()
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
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs")))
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
        vm.startNewTask(Category.WORK_TASKS)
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

    @Test
    fun aTemplateDeletedWhileEditingStopsOfferingItsItemsButKeepsTheAttachedOnes() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(testChecklistItem("x1", "Passport", sourceListId = "trip", sourceItemId = "p")),
        )
        vm.startEditing(task)
        runCurrent()
        assertEquals("Trip", vm.editor.sourceTemplate(vm.uiState.checklistTemplates)?.name)
        assertEquals(listOf("Charger", "Adapter"), vm.editor.templateItemsToAdd(vm.uiState.checklistTemplates).map { it.title })

        tasks.setTemplates(emptyList())
        runCurrent()

        assertNull(vm.editor.sourceTemplate(vm.uiState.checklistTemplates))
        assertEquals(emptyList(), vm.editor.templateItemsToAdd(vm.uiState.checklistTemplates))
        assertEquals(listOf("Passport"), vm.editor.fields.willAttach.map { it.title })
    }

    @Test
    fun addFromTemplateAppendsTheMissingItemWithItsSourceIds() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(testChecklistItem("x1", "Passport", sourceListId = "trip", sourceItemId = "p")),
        )
        vm.startEditing(task)
        runCurrent()

        vm.addFromTemplate(ListItemId("a"))

        assertEquals(listOf("Passport", "Adapter"), vm.editor.fields.willAttach.map { it.title })
        assertEquals("a", vm.editor.fields.willAttach.last().sourceItemId)
        assertEquals(listOf("Charger"), vm.editor.templateItemsToAdd(vm.uiState.checklistTemplates).map { it.title })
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
    fun saveAfterALoadFailureInChecklistModeIsBlockedAndFocusesTheChecklist() = runTest {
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
        assertEquals(listOf("Bread"), vm.editor.fields.checklist.map { it.title })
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
        tasks.checklistLoadGate = kotlinx.coroutines.CompletableDeferred()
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

    // Review finding 5: closing the editor clears a failed tick's message, whose Retry needs the open editor

    private fun TestScope.openWithFailedTick(): Pair<WeeklyPlannerViewModel, app.dayflow.task.Task> {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        tasks.tickFailures.add(RuntimeException("disk"))
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        assertIs<PlannerMessage.ChecklistTickFailed>(vm.uiState.message)
        return vm to task
    }

    @Test
    fun backWithNoChangesClearsTheFailedTickMessage() = runTest {
        val (vm, _) = openWithFailedTick()

        vm.requestCloseEditor()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
    }

    @Test
    fun discardingClearsTheFailedTickMessage() = runTest {
        val (vm, _) = openWithFailedTick()
        vm.updateTitle("Changed")
        vm.requestCloseEditor()
        assertTrue(vm.editor.isConfirmingDiscard)

        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
    }

    @Test
    fun savingClearsTheFailedTickMessage() = runTest {
        val (vm, _) = openWithFailedTick()
        vm.updateTitle("Renamed")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message, "no Saved message when the week did not change")
    }

    @Test
    fun aSaveThatPostsItsOwnMessageReplacesTheFailedTickMessage() = runTest {
        val (vm, task) = openWithFailedTick()
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
    }

    @Test
    fun deletingFromTheEditorClearsTheFailedTickMessage() = runTest {
        val (vm, _) = openWithFailedTick()
        vm.requestDeleteFromEditor()

        vm.confirmEditorDelete()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertFalse(vm.uiState.message is PlannerMessage.ChecklistTickFailed)
    }

    @Test
    fun openingAnotherTaskFromAReminderClearsTheFailedTickMessage() = runTest {
        val other = testTask("other", weekStart = thisWeek)
        tasks.seed(other)
        val (vm, task) = openWithFailedTick()

        vm.openTaskFromReminder(other.id)
        runCurrent()

        assertEquals(EditorTarget.Existing(other.id), vm.editor.target)
        assertFalse(vm.uiState.message is PlannerMessage.ChecklistTickFailed)
        assertEquals(1, tasks.tickCalls, "the failed tick was not retried")
        assertFalse(tasks.checklistOf(task.id)[0].isChecked)
    }

    @Test
    fun aTickThatFailsAfterTheEditorClosedPostsNoMessage() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        tasks.tickGate = kotlinx.coroutines.CompletableDeferred()
        tasks.tickFailures.add(RuntimeException("disk"))
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        assertEquals(setOf(ChecklistItemId("x1")), vm.editor.pendingTicks)

        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)
        tasks.tickGate?.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.message, "its Retry would have nothing to tick in")
    }

    @Test
    fun aTickThatFailsAfterAnotherTaskOpenedPostsNoMessage() = runTest {
        val other = testTask("other", weekStart = thisWeek)
        tasks.seed(other)
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        vm.startEditing(task)
        runCurrent()
        tasks.tickGate = kotlinx.coroutines.CompletableDeferred()
        tasks.tickFailures.add(RuntimeException("disk"))
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()

        vm.requestCloseEditor()
        vm.startEditing(other)
        tasks.tickGate?.complete(Unit)
        runCurrent()

        assertEquals(EditorTarget.Existing(other.id), vm.editor.target)
        assertNull(vm.uiState.message)
    }

    @Test
    fun aMessageOtherThanAFailedTickSurvivesClosingTheEditor() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread")))
        vm.startEditing(task)
        runCurrent()
        vm.openTaskFromReminder(app.dayflow.task.TaskId("gone"))
        runCurrent()
        assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)

        vm.requestCloseEditor()

        assertNull(vm.uiState.editor)
        assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)
    }
}
