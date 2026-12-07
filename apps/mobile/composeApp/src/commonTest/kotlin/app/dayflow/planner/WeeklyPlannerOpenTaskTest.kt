package app.dayflow.planner

import app.dayflow.data.TaskOperations
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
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
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/** Opening the task a reminder notification was tapped for (AC-47). */
class WeeklyPlannerOpenTaskTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private val weekTask = testTask(
        "w",
        title = "Water plants",
        weekStart = thisWeek.next(),
        notes = "Back garden",
        dueDate = LocalDate.parse("2026-12-16"),
        reminderAt = LocalDateTime.parse("2026-12-15T09:00"),
        category = Category.RANDOM,
    )
    private val inboxTask = testTask("i", title = "Pay rent", weekStart = null)
    private val otherTask = testTask("o", title = "Other", weekStart = thisWeek)

    private fun TestScope.loadedViewModel(operations: TaskOperations = tasks): WeeklyPlannerViewModel {
        tasks.seed(weekTask, inboxTask, otherTask)
        return WeeklyPlannerViewModel(operations, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private fun TestScope.open(vm: WeeklyPlannerViewModel, task: Task) {
        vm.openTaskFromReminder(task.id)
        runCurrent()
    }

    @Test
    fun anExistingWeekTaskShowsItsWeekWithItsEditorOpen() = runTest {
        val vm = loadedViewModel()
        assertEquals(thisWeek, vm.uiState.selectedWeek)

        open(vm, weekTask)

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertEquals(
            EditorFields(
                "Water plants",
                Category.RANDOM,
                "Back garden",
                thisWeek.next(),
                LocalDate.parse("2026-12-16"),
                null,
                LocalDateTime.parse("2026-12-15T09:00"),
            ),
            vm.editor.fields,
        )
        assertFalse(vm.editor.hasUnsavedChanges)
        assertEquals(listOf(weekTask), vm.shownTasks())
        assertNull(vm.uiState.message)
    }

    @Test
    fun anInboxTaskShowsTheInboxWithItsEditorOpen() = runTest {
        val vm = loadedViewModel()

        open(vm, inboxTask)

        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertEquals(EditorTarget.Existing(inboxTask.id), vm.editor.target)
        assertNull(vm.editor.fields.week)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the viewed week is left alone")
    }

    @Test
    fun aTapFromTheReviewHistoryOrAnOpenSheetStillShowsTheTask() = runTest {
        val vm = loadedViewModel()
        vm.openHistory()
        vm.openCategoryChooser()
        runCurrent()

        open(vm, otherTask)

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertFalse(vm.uiState.isCategoryChooserOpen)
        assertEquals(EditorTarget.Existing(otherTask.id), vm.editor.target)
    }

    @Test
    fun aMissingTaskShowsTheMessageAndOpensNothing() = runTest {
        val vm = loadedViewModel()

        vm.openTaskFromReminder(TaskId("gone"))
        runCurrent()

        assertNull(vm.uiState.editor)
        val message = assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)
        assertEquals("This task no longer exists.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertNull(PlannerText.messageAction(message))
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(0, tasks.editCalls + tasks.createCalls + tasks.deleteCalls)
    }

    @Test
    fun aTaskDeletedAfterTheNotificationIsTreatedAsMissing() = runTest {
        val vm = loadedViewModel()
        tasks.deleteTask(weekTask.id)
        runCurrent()

        open(vm, weekTask)

        assertNull(vm.uiState.editor)
        assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)
    }

    @Test
    fun aFailedReadOffersRetryWhichOpensTheTask() = runTest {
        var failing = true
        val flaky = object : TaskOperations by tasks {
            override suspend fun getTask(id: TaskId): Task? {
                if (failing) throw IllegalStateException("storage down")
                return tasks.getTask(id)
            }
        }
        val vm = loadedViewModel(flaky)

        open(vm, weekTask)

        assertNull(vm.uiState.editor)
        val message = assertIs<PlannerMessage.OpenTaskFailed>(vm.uiState.message)
        assertEquals(weekTask.id, message.taskId)
        assertEquals("Couldn't open the task.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals("Retry", PlannerText.messageAction(message))

        failing = false
        vm.onMessageAction(message)
        runCurrent()

        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertNull(vm.uiState.message)
    }

    @Test
    fun aCleanEditorOnAnotherTaskIsReplaced() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(otherTask)

        open(vm, weekTask)

        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertFalse(vm.editor.isConfirmingDiscard)
    }

    @Test
    fun aDirtyEditorAsksToDiscardAndOpensTheTaskOnlyAfterDiscard() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(otherTask)
        vm.updateTitle("Half-typed change")

        open(vm, weekTask)

        assertTrue(vm.editor.isConfirmingDiscard)
        assertEquals(EditorTarget.Existing(otherTask.id), vm.editor.target, "nothing switches before the answer")
        assertEquals("Half-typed change", vm.editor.fields.title)
        assertEquals(thisWeek, vm.uiState.selectedWeek)

        vm.confirmDiscard()

        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertEquals("Water plants", vm.editor.fields.title)
        assertEquals(thisWeek.next(), vm.uiState.selectedWeek)
        assertEquals(0, tasks.editCalls, "the discarded edit was never saved")
        assertEquals("Other", tasks.tasks.first { it.id == otherTask.id }.title)
    }

    @Test
    fun keepEditingCancelsTheOpenAndALaterDiscardDoesNotResurrectIt() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(otherTask)
        vm.updateTitle("Half-typed change")
        open(vm, weekTask)

        vm.dismissDiscardPrompt()
        assertFalse(vm.editor.isConfirmingDiscard)
        assertEquals("Half-typed change", vm.editor.fields.title)

        vm.requestCloseEditor()
        vm.confirmDiscard()

        assertNull(vm.uiState.editor, "the cancelled tap does not open the task later")
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun aDirtyNewTaskEditorAlsoAsksFirst() = runTest {
        val vm = loadedViewModel()
        vm.startNewTask(Category.EVENTS)
        vm.updateTitle("Unsaved party")

        open(vm, inboxTask)

        assertTrue(vm.editor.isConfirmingDiscard)
        assertEquals(EditorTarget.New, vm.editor.target)
        vm.confirmDiscard()
        assertEquals(EditorTarget.Existing(inboxTask.id), vm.editor.target)
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
    }

    @Test
    fun theTaskAlreadyOpenStaysAsItIsEvenWithUnsavedChanges() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(otherTask)
        vm.updateTitle("Half-typed change")
        val before = vm.editor

        open(vm, otherTask)

        assertEquals(before, vm.editor)
        assertFalse(vm.editor.isConfirmingDiscard)
    }

    @Test
    fun anEditorThatIsSavingIsLeftAlone() = runTest {
        val gate = CompletableDeferred<Unit>()
        tasks.saveGate = gate
        val vm = loadedViewModel()
        vm.startEditing(otherTask)
        vm.updateTitle("Saving now")
        vm.save()
        runCurrent()
        assertTrue(vm.editor.isSaving)

        open(vm, weekTask)

        assertEquals(EditorTarget.Existing(otherTask.id), vm.editor.target)
        assertTrue(vm.editor.isSaving)
        assertFalse(vm.editor.isConfirmingDiscard)

        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals("Saving now", tasks.tasks.first { it.id == otherTask.id }.title)
    }
}
