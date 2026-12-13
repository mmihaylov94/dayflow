package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputRejected
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

class WeeklyPlannerEditorTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    /** Opens a new-task editor with valid input. */
    private fun WeeklyPlannerViewModel.startValidTask(title: String = "Plan sprint", category: Category = TestCategories.WORK_TASKS) {
        startNewTask(category.id)
        updateTitle(title)
        selectCategory(category.id)
    }

    // Opening the editor

    @Test
    fun categoryAddStartsWithCategoryInViewedWeek() = runTest {
        val vm = loadedViewModel()
        vm.showNextWeek()
        runCurrent()

        vm.startNewTask(TestCategories.SHOPPING.id)

        val editor = vm.editor
        assertEquals(EditorTarget.New, editor.target)
        assertEquals(EditorFields("", TestCategories.SHOPPING.id, "", thisWeek.next()), editor.fields)
        assertEquals(editor.fields, editor.initial)
        assertFalse(editor.showValidation)
        assertFalse(editor.isSaving)
        assertNull(editor.failure)
        assertFalse(editor.isConfirmingDiscard)
        assertTrue(editor.rejectedErrors.isEmpty())
        assertFalse(editor.moreExpanded, "More starts collapsed")
        assertNull(editor.focusRequest)
    }

    @Test
    fun categoryAddPreselectsCategory() = runTest {
        val vm = loadedViewModel()

        vm.startNewTask(TestCategories.SHOPPING.id)

        assertEquals(TestCategories.SHOPPING.id, vm.editor.fields.category)
        assertFalse(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun editStartsWithTaskValues() = runTest {
        val withoutNotes = testTask("a", title = "Run 5k", category = TestCategories.FITNESS, weekStart = thisWeek)
        val withNotes = testTask("b", title = "Read", category = TestCategories.PERSONAL_DEVELOPMENT, weekStart = thisWeek, notes = "Ch. 3\nCh. 4")
        val vm = loadedViewModel()

        vm.startEditing(withoutNotes)
        assertEquals(EditorTarget.Existing(withoutNotes.id), vm.editor.target)
        assertEquals(EditorFields("Run 5k", TestCategories.FITNESS.id, "", thisWeek), vm.editor.fields)
        assertEquals(vm.editor.fields, vm.editor.initial)
        vm.requestCloseEditor()

        vm.startEditing(withNotes)
        assertEquals(EditorFields("Read", TestCategories.PERSONAL_DEVELOPMENT.id, "Ch. 3\nCh. 4", thisWeek), vm.editor.fields)
    }

    @Test
    fun startingEditorWhileOneIsOpenKeepsExistingEditor() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Unsaved")
        val open = vm.editor

        vm.startEditing(testTask("a", weekStart = thisWeek))
        vm.startNewTask(TestCategories.FITNESS.id)

        assertSame(open, vm.uiState.editor)
    }

    // Validation

    @Test
    fun noErrorsBeforeFirstSave() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("   ")
        vm.updateNotes("x".repeat(10_001))

        assertTrue(vm.editor.errors.isEmpty())
        assertNull(vm.editor.errorFor(TaskInputField.TITLE))
    }

    @Test
    fun emptyTitleShowsTitleErrorAndKeepsContent() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateNotes("Keep me")

        vm.save()

        val editor = vm.editor
        assertTrue(editor.showValidation)
        assertFalse(editor.isSaving)
        assertEquals(TaskInputError.TitleBlank, editor.errorFor(TaskInputField.TITLE))
        assertNull(editor.errorFor(TaskInputField.CATEGORY))
        assertNull(editor.errorFor(TaskInputField.NOTES))
        assertEquals("Keep me", editor.fields.notes)
    }

    @Test
    fun overLimitTitleAndNotesShowErrorsWithCounts() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask(title = "x".repeat(201))
        vm.updateNotes("y".repeat(10_001))

        vm.save()

        val title = assertNotNull(vm.editor.errorFor(TaskInputField.TITLE))
        val notes = assertNotNull(vm.editor.errorFor(TaskInputField.NOTES))
        assertEquals(TaskInputError.TitleTooLong(201, 200), title)
        assertEquals(TaskInputError.NotesTooLong(10_001, 10_000), notes)
        assertEquals("Title is too long: 201 of 200 characters.", PlannerText.inputErrorMessage(title, EnglishWeekRangeFormat, EnglishTaskDateFormat))
        assertEquals("Notes are too long: 10,001 of 10,000 characters.", PlannerText.inputErrorMessage(notes, EnglishWeekRangeFormat, EnglishTaskDateFormat))
        assertEquals("x".repeat(201), vm.editor.fields.title)
    }

    @Test
    fun errorsFollowFieldChangesAfterFailedSave() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.SHOPPING.id)
        vm.save()
        assertEquals(1, vm.editor.errors.size)

        vm.updateTitle("Buy milk")
        assertTrue(vm.editor.errors.isEmpty())

        vm.updateTitle("")
        assertEquals(listOf<TaskInputError>(TaskInputError.TitleBlank), vm.editor.errors)
    }

    @Test
    fun invalidSaveDoesNotCallRepository() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.save()
        runCurrent()

        assertEquals(0, tasks.createCalls)
        assertEquals(0, tasks.editCalls)
        assertTrue(tasks.tasks.isEmpty())
        assertNotNull(vm.uiState.editor)
    }

    @Test
    fun repositoryRejectionShowsReturnedFieldErrors() = runTest {
        val rejection = TaskInputError.TitleTooLong(250, 200)
        tasks.scriptedRejections += TaskInputRejected(listOf(rejection))
        val vm = loadedViewModel()
        vm.startValidTask()
        val fields = vm.editor.fields

        vm.save()
        runCurrent()

        val editor = vm.editor
        assertFalse(editor.isSaving)
        assertTrue(editor.showValidation)
        assertEquals(rejection, editor.errorFor(TaskInputField.TITLE))
        assertEquals(fields, editor.fields)
        assertEquals(1, tasks.createCalls)

        vm.save()
        assertTrue(vm.editor.rejectedErrors.isEmpty())
    }

    // Saving

    @Test
    fun validCreateStoresTaskInEditorWeekAndCategoryAndCloses() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask(title = "Plan sprint", category = TestCategories.WORK_TASKS)

        vm.save()
        assertTrue(vm.editor.isSaving)
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        val stored = tasks.tasks.single()
        assertEquals("Plan sprint", stored.title)
        assertEquals(TestCategories.WORK_TASKS.id, stored.categoryId)
        assertEquals(thisWeek, stored.weekStart)
        assertEquals(listOf(stored), vm.loaded().groups.first { it.category == TestCategories.WORK_TASKS }.tasks)
    }

    @Test
    fun dayPrefixTitleIsSavedAsPlainText() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask(title = "  [Mon] Call bank  ", category = TestCategories.PERSONAL_DEVELOPMENT)

        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals("[Mon] Call bank", stored.title)
        assertEquals(TestCategories.PERSONAL_DEVELOPMENT.id, stored.categoryId)
        assertEquals(thisWeek, stored.weekStart)
        assertEquals(listOf(stored), vm.loaded().groups.first { it.category == TestCategories.PERSONAL_DEVELOPMENT }.tasks)
    }

    @Test
    fun multilineNotesRoundTripAndBlankNotesAreAbsent() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask(title = "Plan sprint")
        vm.updateNotes("Goals:\n- ship\n\n- review")
        vm.save()
        runCurrent()
        vm.startValidTask(title = "Buy milk", category = TestCategories.SHOPPING)
        vm.updateNotes("  \n ")
        vm.save()
        runCurrent()

        val (multiline, blank) = tasks.tasks
        assertEquals("Goals:\n- ship\n\n- review", multiline.notes)
        assertNull(blank.notes)

        vm.startEditing(vm.shownTasks().single { it.id == multiline.id })
        assertEquals("Goals:\n- ship\n\n- review", vm.editor.fields.notes)
        vm.requestCloseEditor()
        vm.startEditing(vm.shownTasks().single { it.id == blank.id })
        assertEquals("", vm.editor.fields.notes)
    }

    @Test
    fun editorWeekMovesToAdjacentWeeks() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask()

        vm.moveEditorToNextWeek()
        vm.moveEditorToNextWeek()
        assertEquals(thisWeek.next().next(), vm.editor.fields.week)
        repeat(3) { vm.moveEditorToPreviousWeek() }
        assertEquals(thisWeek.previous(), vm.editor.fields.week)
        assertEquals(thisWeek, vm.uiState.selectedWeek)

        vm.save()
        runCurrent()

        assertEquals(thisWeek.previous(), tasks.tasks.single().weekStart)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(thisWeek.previous(), assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message).week)
    }

    // Duplicate taps and failures

    @Test
    fun repeatedSaveTapsWhileSavingCreateOneTask() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startValidTask()

        vm.save()
        vm.save()
        vm.save()
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, tasks.createCalls)
        assertEquals(1, tasks.tasks.size)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun saveAfterSuccessIsIgnored() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask()
        vm.save()
        runCurrent()

        vm.save()
        runCurrent()

        assertEquals(1, tasks.createCalls)
        assertEquals(1, tasks.tasks.size)
    }

    @Test
    fun fieldsCannotChangeWhileSaving() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startValidTask(title = "Plan sprint")
        vm.save()
        val fields = vm.editor.fields

        vm.updateTitle("Changed")
        vm.selectCategory(TestCategories.FITNESS.id)
        vm.updateNotes("Late notes")
        vm.moveEditorToNextWeek()
        vm.moveEditorToPreviousWeek()
        assertEquals(fields, vm.editor.fields)

        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(TaskDraft("Plan sprint", TestCategories.WORK_TASKS.id, "", thisWeek)), tasks.savedDrafts)
        assertEquals("Plan sprint", tasks.tasks.single().title)
    }

    @Test
    fun cancelIsIgnoredWhileSaving() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startValidTask()
        vm.save()

        vm.requestCloseEditor()
        vm.confirmDiscard()

        assertTrue(vm.editor.isSaving)
        assertFalse(vm.editor.isConfirmingDiscard)

        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(1, tasks.tasks.size)
    }

    @Test
    fun saveFailureKeepsContentAndShowsRetryableError() = runTest {
        tasks.saveFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startValidTask()
        vm.updateNotes("Notes")
        val before = vm.editor

        vm.save()
        runCurrent()

        val editor = vm.editor
        assertEquals(SaveFailure.STORAGE_ERROR, editor.failure)
        assertFalse(editor.isSaving)
        assertEquals(before.fields, editor.fields)
        assertEquals(before.initial, editor.initial)

        vm.updateTitle("Plan sprint today")
        assertEquals(SaveFailure.STORAGE_ERROR, vm.editor.failure)
    }

    @Test
    fun retryAfterFailureCreatesExactlyOneTask() = runTest {
        tasks.saveFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startValidTask()
        vm.save()
        runCurrent()

        vm.save()
        assertNull(vm.editor.failure)
        assertTrue(vm.editor.isSaving)
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(1, tasks.tasks.size)
        assertEquals(2, tasks.createCalls)
    }

    @Test
    fun failedSaveReportsNoSuccess() = runTest {
        tasks.saveFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        val content = vm.uiState.content
        vm.startValidTask()
        vm.moveEditorToNextWeek()

        vm.save()
        runCurrent()

        assertNotNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        assertTrue(tasks.tasks.isEmpty())
        assertSame(content, vm.uiState.content)
    }

    // Editing

    @Test
    fun editUpdatesSameTaskWithoutDuplicate() = runTest {
        val original = testTask("a", title = "Buy milk", category = TestCategories.SHOPPING, weekStart = thisWeek)
        tasks.seed(original)
        val vm = loadedViewModel()

        vm.startEditing(vm.shownTasks().single())
        vm.updateTitle("Buy tickets")
        vm.selectCategory(TestCategories.EVENTS.id)
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(original.id, stored.id)
        assertEquals("Buy tickets", stored.title)
        assertEquals(TestCategories.EVENTS.id, stored.categoryId)
        assertEquals(original.createdAt, stored.createdAt)
        assertEquals(1, tasks.editCalls)
        assertEquals(0, tasks.createCalls)
        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.message)
        assertEquals(listOf(stored), vm.shownTasks())
    }

    @Test
    fun unchangedEditClosesEditor() = runTest {
        val original = testTask("a", weekStart = thisWeek, notes = "Same")
        tasks.seed(original)
        val vm = loadedViewModel()

        vm.startEditing(vm.shownTasks().single())
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(1, tasks.editCalls)
        assertEquals(original, tasks.tasks.single())
    }

    @Test
    fun editMovingWeekLeavesViewedWeekAndOffersShow() = runTest {
        tasks.seed(testTask("a", weekStart = thisWeek))
        val vm = loadedViewModel()

        vm.startEditing(vm.shownTasks().single())
        vm.moveEditorToNextWeek()
        vm.save()
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertTrue(vm.loaded().isEmpty)
        assertEquals(thisWeek.next(), tasks.tasks.single().weekStart)
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(thisWeek.next(), message.week)
        assertEquals("Show", PlannerText.messageAction(message))
    }

    @Test
    fun savedToWeekShowActionSelectsThatWeek() = runTest {
        tasks.seed(testTask("a", weekStart = thisWeek))
        val vm = loadedViewModel()
        vm.startEditing(vm.shownTasks().single())
        vm.moveEditorToNextWeek()
        vm.save()
        runCurrent()

        vm.onMessageAction(vm.uiState.message!!)
        runCurrent()

        assertNull(vm.uiState.message)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(tasks.tasks, vm.shownTasks())
    }

    @Test
    fun editOfMissingTaskShowsNonRetryableErrorAndKeepsContent() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(testTask("ghost", title = "Old", weekStart = thisWeek))
        vm.updateTitle("Old, renamed")
        val fields = vm.editor.fields

        vm.save()
        runCurrent()

        val editor = vm.editor
        assertEquals(SaveFailure.TASK_MISSING, editor.failure)
        assertFalse(editor.isSaving)
        assertEquals(fields, editor.fields)
        assertTrue(tasks.tasks.isEmpty())
    }

    // Discard prompt

    @Test
    fun cancelWithoutChangesClosesImmediately() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.EVENTS.id)

        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)

        vm.startNewTask(TestCategories.EVENTS.id)
        vm.updateTitle("Typed")
        vm.updateTitle("")
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor)
    }

    @Test
    fun cancelWithChangesAsksBeforeDiscarding() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Typed")

        vm.requestCloseEditor()

        assertTrue(vm.editor.isConfirmingDiscard)
        assertEquals("Typed", vm.editor.fields.title)
    }

    @Test
    fun keepEditingKeepsContent() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Typed")
        vm.requestCloseEditor()

        vm.dismissDiscardPrompt()

        assertFalse(vm.editor.isConfirmingDiscard)
        assertEquals("Typed", vm.editor.fields.title)
    }

    @Test
    fun discardClosesWithoutSaving() = runTest {
        val vm = loadedViewModel()
        vm.startValidTask()
        vm.requestCloseEditor()

        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(0, tasks.createCalls)
        assertTrue(tasks.tasks.isEmpty())
    }
}
