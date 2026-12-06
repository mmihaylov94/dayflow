package app.dayflow.planner

import androidx.compose.ui.unit.dp
import app.dayflow.data.TaskOperations
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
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
import kotlinx.datetime.TimeZone

/**
 * The planner's side of Lists: the shortcut chip and its Back (AC-57), opening a linked task's editor over Lists
 * (AC-63, plan 003 disposition 4) and revealing a scheduled task in its week (AC-62, "Scheduled in {range}" Show).
 */
class WeeklyPlannerListsTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)

    private val weekTask = testTask("w", title = "Write roadmap", weekStart = nextWeek, notes = "v2", category = Category.WORK_TASKS)
    private val inboxTask = testTask("i", title = "Pay rent", weekStart = null)
    private val otherTask = testTask("o", title = "Other", weekStart = thisWeek)

    private fun TestScope.loadedViewModel(operations: TaskOperations = tasks): WeeklyPlannerViewModel {
        tasks.seed(weekTask, inboxTask, otherTask)
        return WeeklyPlannerViewModel(operations, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    // AC-57: the Lists chip

    @Test
    fun aColdLaunchOpensTheWeeklyPlannerNotLists() = runTest {
        val vm = loadedViewModel()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun everyWeekShowsAListsChipAfterHistory() = runTest {
        val vm = loadedViewModel()

        assertEquals(PlannerShortcut.Lists, vm.uiState.shortcuts().last())
        assertEquals("Lists", PlannerText.shortcutText(PlannerShortcut.Lists))
        assertEquals("Lists", PlannerText.shortcutLabel(PlannerShortcut.Lists))
        vm.showNextWeek()
        runCurrent()
        assertEquals(PlannerShortcut.Lists, vm.uiState.shortcuts().last())
        vm.showPreviousWeek()
        vm.showPreviousWeek()
        runCurrent()
        assertEquals(PlannerShortcut.Lists, vm.uiState.shortcuts().last())
        assertEquals(PlannerShortcut.History, vm.uiState.shortcuts()[vm.uiState.shortcuts().lastIndex - 1])
    }

    @Test
    fun theListsChipDoesNotChangeTheOtherChipsOrTheirCounts() = runTest {
        val vm = loadedViewModel()

        val shortcuts = vm.uiState.shortcuts()

        assertEquals(PlannerShortcut.Inbox(1), shortcuts.first())
        assertEquals(listOf(PlannerShortcut.Inbox(1), PlannerShortcut.History, PlannerShortcut.Lists), shortcuts)
        assertEquals(shortcuts.size, shortcuts.map { it.key }.toSet().size, "every chip has its own key")
    }

    @Test
    fun openingListsRecordsTheDestinationAndBackReturnsToTheSameWeek() = runTest {
        val vm = loadedViewModel()
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek

        vm.openLists()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        assertEquals(viewed, vm.uiState.selectedWeek, "opening Lists does not move the viewed week")

        vm.returnToWeek()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(nextWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun listsDoesNotOpenWhileTheEditorIsOpen() = runTest {
        val vm = loadedViewModel()
        vm.startEditing(otherTask)

        vm.openLists()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    // AC-63: the task editor over Lists

    @Test
    fun openTaskInPlaceOpensTheEditorOverListsWithoutNavigating() = runTest {
        val vm = loadedViewModel()
        vm.openLists()

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination, "the list stays underneath")
        assertEquals(thisWeek, vm.uiState.selectedWeek, "the viewed week is left alone")
        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertEquals("Write roadmap", vm.editor.fields.title)
        assertEquals(Category.WORK_TASKS, vm.editor.fields.category)
        assertEquals("v2", vm.editor.fields.notes)
        assertEquals(nextWeek, vm.editor.fields.week)
        assertFalse(vm.editor.hasUnsavedChanges)
        assertNull(vm.uiState.message)
    }

    @Test
    fun anInboxTaskAlsoOpensInPlaceRatherThanShowingTheInbox() = runTest {
        val vm = loadedViewModel()
        vm.openLists()

        vm.openTaskInPlace(inboxTask.id)
        runCurrent()

        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        assertEquals(EditorTarget.Existing(inboxTask.id), vm.editor.target)
        assertNull(vm.editor.fields.week)
    }

    @Test
    fun closingTheEditorLeavesTheUserOnLists() = runTest {
        val vm = loadedViewModel()
        vm.openLists()
        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        vm.requestCloseEditor()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
    }

    @Test
    fun aMissingTaskShowsTheMessageAndOpensNothing() = runTest {
        val vm = loadedViewModel()
        vm.openLists()

        vm.openTaskInPlace(TaskId("gone"))
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("This task no longer exists.", PlannerText.messageText(assertIs<PlannerMessage.OpenedTaskMissing>(vm.uiState.message)))
        assertEquals(PlannerDestination.Lists, vm.uiState.destination)
        assertEquals(0, tasks.editCalls + tasks.createCalls + tasks.deleteCalls)
    }

    @Test
    fun aFailedReadOffersRetryWhichOpensTheTaskInPlace() = runTest {
        var failing = true
        val flaky = object : TaskOperations by tasks {
            override suspend fun getTask(id: TaskId): Task? {
                if (failing) throw IllegalStateException("storage down")
                return tasks.getTask(id)
            }
        }
        val vm = loadedViewModel(flaky)
        vm.openLists()

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertNull(vm.uiState.editor)
        val message = assertIs<PlannerMessage.OpenTaskFailed>(vm.uiState.message)
        assertEquals(weekTask.id, message.taskId)
        assertEquals("Retry", PlannerText.messageAction(message))

        failing = false
        vm.onMessageAction(message)
        runCurrent()

        assertEquals(EditorTarget.Existing(weekTask.id), vm.editor.target)
        assertEquals(PlannerDestination.Lists, vm.uiState.destination, "Retry also opens in place, not through the week")
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertNull(vm.uiState.message)
    }

    @Test
    fun theEditorDoesNotOpenIfTheUserLeftListsWhileTheTaskWasRead() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = object : TaskOperations by tasks {
            override suspend fun getTask(id: TaskId): Task? {
                gate.await()
                return tasks.getTask(id)
            }
        }
        val vm = loadedViewModel(slow)
        vm.openLists()

        vm.openTaskInPlace(weekTask.id)
        runCurrent()
        vm.returnToWeek()
        gate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.editor, "nothing opens over a screen the request did not come from")
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun anEditorThatIsAlreadyOpenIsNeitherReplacedNorQuestioned() = runTest {
        val vm = loadedViewModel()
        vm.openLists()
        vm.startEditing(otherTask)
        vm.updateTitle("Half-typed change")
        val before = vm.editor

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertEquals(before, vm.editor)
        assertFalse(vm.editor.isConfirmingDiscard)
    }

    @Test
    fun openingATaskInPlaceChangesNoTask() = runTest {
        val vm = loadedViewModel()
        vm.openLists()
        val before = tasks.tasks

        vm.openTaskInPlace(weekTask.id)
        runCurrent()

        assertEquals(before, tasks.tasks)
        assertEquals(0, tasks.editCalls + tasks.createCalls + tasks.deleteCalls + tasks.completeCalls + tasks.moveCalls)
    }

    // AC-62: Show reveals the scheduled task in its week

    @Test
    fun showTaskInWeekLeavesListsAndRevealsTheTaskUnderItsCategory() = runTest {
        val vm = loadedViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        vm.openLists()

        vm.showTaskInWeek(nextWeek, Category.WORK_TASKS, weekTask.id)
        runCurrent()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(nextWeek, vm.uiState.selectedWeek)
        assertNull(vm.uiState.recordedExpansion(Category.WORK_TASKS), "the category follows its default rule again")
        assertTrue(vm.uiState.isExpanded(Category.WORK_TASKS), "the category holding the task is open")
        assertEquals(listOf(weekTask), vm.shownTasks())
        assertEquals(weekTask.id, assertNotNull(vm.uiState.pendingReveal).taskId)
        assertNull(vm.uiState.message)
    }

    // Text and icons

    @Test
    fun theListsChipTextIsExact() {
        assertEquals("Lists", PlannerText.LISTS)
    }

    @Test
    fun theListsIconsAre24DpWithContent() {
        listOf(PlannerIcons.Checklist, PlannerIcons.MoreVert, PlannerIcons.Close).forEach {
            assertEquals(24.dp, it.defaultWidth, "${it.name} width")
            assertEquals(24.dp, it.defaultHeight, "${it.name} height")
            assertTrue(it.root.iterator().hasNext(), "${it.name} has no paths")
        }
        assertEquals(3, listOf(PlannerIcons.Checklist, PlannerIcons.MoreVert, PlannerIcons.Close).map { it.name }.toSet().size)
    }
}
