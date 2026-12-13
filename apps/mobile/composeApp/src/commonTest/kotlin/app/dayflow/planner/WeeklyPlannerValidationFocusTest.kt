package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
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

/** Validation feedback: which field a failed save asks the editor to focus (plan 002 criteria 4.1–4.3). */
class WeeklyPlannerValidationFocusTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.focusRequest: FieldFocusRequest get() = assertNotNull(editor.focusRequest)

    /** Valid text that is long enough to push the title off screen in a real editor. */
    private val longNotes = (1..300).joinToString("\n") { "Line $it of the plan" }

    // 4.1 Reproduction

    @Test
    fun blankTitleWithLongNotesRequestsTitleFocusWithoutSavingAndKeepsContent() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.PERSONAL_DEVELOPMENT.id)
        vm.updateNotes(longNotes)

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.TITLE, vm.focusRequest.field)
        assertEquals(0, tasks.createCalls)
        assertEquals(0, tasks.editCalls)
        assertEquals(EditorFields("", TestCategories.PERSONAL_DEVELOPMENT.id, longNotes, thisWeek), vm.editor.fields)
        assertEquals(TaskInputError.TitleBlank, vm.editor.errorFor(TaskInputField.TITLE))
        assertNull(vm.editor.errorFor(TaskInputField.NOTES))
        assertFalse(vm.editor.isSaving)
    }

    @Test
    fun whitespaceTitleRequestsTitleFocusAndKeepsTheTypedText() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("   ")
        vm.updateNotes(longNotes)

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.TITLE, vm.focusRequest.field)
        assertEquals("   ", vm.editor.fields.title)
        assertEquals(longNotes, vm.editor.fields.notes)
        assertEquals(0, tasks.createCalls)
    }

    // 4.2 Field order: title, category, notes

    @Test
    fun notesOverLimitAloneRequestsNotesFocus() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Plan sprint")
        vm.updateNotes("y".repeat(10_001))

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.NOTES, vm.focusRequest.field)
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun titleAndNotesErrorsRequestTitleFocus() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("x".repeat(201))
        vm.updateNotes("y".repeat(10_001))

        vm.save()
        assertEquals(TaskInputField.TITLE, vm.focusRequest.field)

        vm.updateTitle("")
        vm.save()
        assertEquals(TaskInputField.TITLE, vm.focusRequest.field)
        runCurrent()
        assertEquals(0, tasks.createCalls)
    }

    @Test
    fun repositoryRejectionRequestsFocusOnTheFirstRejectedField() = runTest {
        val notesRejected = TaskInputError.NotesTooLong(10_500, 10_000)
        tasks.scriptedRejections += TaskInputRejected(listOf(notesRejected))
        tasks.scriptedRejections += TaskInputRejected(listOf(TaskInputError.TitleTooLong(250, 200), notesRejected))
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Plan sprint")
        val fields = vm.editor.fields

        vm.save()
        assertNull(vm.editor.focusRequest, "no request while the save is in flight")
        runCurrent()
        assertEquals(TaskInputField.NOTES, vm.focusRequest.field)
        assertEquals(notesRejected, vm.editor.errorFor(TaskInputField.NOTES))

        vm.save()
        runCurrent()
        assertEquals(TaskInputField.TITLE, vm.focusRequest.field)

        assertEquals(2, tasks.createCalls)
        assertEquals(fields, vm.editor.fields)
        assertFalse(vm.editor.isSaving)
    }

    @Test
    fun categoryUnknownRejectionRequestsCategoryFocusAndShowsCategoryError() = runTest {
        val rejection = TaskInputError.CategoryUnknown(app.dayflow.task.CategoryId("shopping"))
        tasks.scriptedRejections += TaskInputRejected(listOf(rejection))
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.SHOPPING.id)
        vm.updateTitle("Buy milk")

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.CATEGORY, vm.focusRequest.field)
        val shown = assertNotNull(vm.editor.errorFor(TaskInputField.CATEGORY))
        assertEquals(rejection, shown)
        assertEquals("This category no longer exists. Choose another.", // V2 section 3 (AC-CS14)
            PlannerText.inputErrorMessage(shown, EnglishWeekRangeFormat, EnglishTaskDateFormat))
        assertNull(vm.editor.errorFor(TaskInputField.TITLE))
        assertEquals(EditorFields("Buy milk", TestCategories.SHOPPING.id, "", thisWeek), vm.editor.fields)
        assertTrue(tasks.tasks.isEmpty())
    }

    @Test
    fun rejectedEditRequestsFocusToo() = runTest {
        val task = testTask("a", title = "Buy milk", category = TestCategories.SHOPPING, weekStart = thisWeek)
        tasks.seed(task)
        tasks.scriptedRejections += TaskInputRejected(listOf(TaskInputError.TitleTooLong(250, 200)))
        val vm = loadedViewModel()
        vm.startEditing(task)
        vm.updateTitle("Buy oat milk")

        vm.save()
        runCurrent()

        assertEquals(TaskInputField.TITLE, vm.focusRequest.field)
        assertEquals(1, tasks.editCalls)
        assertEquals(task, tasks.tasks.single())
    }

    // 4.3 Request ids and acknowledgement

    @Test
    fun everyFailedSaveIssuesANewRequestIdEvenForTheSameField() = runTest {
        tasks.scriptedRejections += TaskInputRejected(listOf(TaskInputError.TitleTooLong(250, 200)))
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.save()
        val first = vm.focusRequest
        vm.save()
        val second = vm.focusRequest
        vm.updateTitle("Plan sprint")
        vm.save()
        runCurrent()
        val third = vm.focusRequest

        assertEquals(listOf(TaskInputField.TITLE, TaskInputField.TITLE, TaskInputField.TITLE), listOf(first, second, third).map { it.field })
        assertEquals(3, setOf(first.id, second.id, third.id).size)
    }

    @Test
    fun acknowledgingClearsOnlyTheCurrentRequest() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.save()
        val first = vm.focusRequest
        vm.save()
        val second = vm.focusRequest
        assertNotEquals(first.id, second.id)

        vm.acknowledgeFocusRequest(first.id)
        assertEquals(second, vm.editor.focusRequest, "a stale id is ignored")

        vm.acknowledgeFocusRequest(second.id)
        assertNull(vm.editor.focusRequest)
        assertEquals(TaskInputError.TitleBlank, vm.editor.errorFor(TaskInputField.TITLE), "the error stays visible")
    }

    @Test
    fun successfulSaveIssuesNoRequest() = runTest {
        val gate = CompletableDeferred<Unit>().also { tasks.saveGate = it }
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.save()
        assertNotNull(vm.editor.focusRequest) // left unacknowledged on purpose
        vm.updateTitle("Plan sprint")

        vm.save()
        assertTrue(vm.editor.isSaving)
        assertNull(vm.editor.focusRequest)
        gate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.editor)
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertNull(vm.editor.focusRequest, "a new editor starts without a request")
    }

    @Test
    fun storageErrorIssuesNoRequest() = runTest {
        tasks.saveFailures += IllegalStateException("disk full")
        val vm = loadedViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.save()
        assertNotNull(vm.editor.focusRequest) // left unacknowledged on purpose
        vm.updateTitle("Plan sprint")

        vm.save()
        runCurrent()

        assertEquals(SaveFailure.STORAGE_ERROR, vm.editor.failure)
        assertNull(vm.editor.focusRequest)
    }

    @Test
    fun missingTaskIssuesNoRequest() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(testTask("ghost", title = "Old", weekStart = thisWeek))
        vm.updateTitle("Old, renamed")

        vm.save()
        runCurrent()

        assertEquals(SaveFailure.TASK_MISSING, vm.editor.failure)
        assertNull(vm.editor.focusRequest)
    }
}
