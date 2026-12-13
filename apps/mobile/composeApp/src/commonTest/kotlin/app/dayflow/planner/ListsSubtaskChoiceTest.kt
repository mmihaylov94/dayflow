package app.dayflow.planner

import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.lists.ui.ListSubtaskChoicePrompt
import app.dayflow.lists.ui.ListWrite
import app.dayflow.lists.ui.ListsMessage
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * "Complete open subtasks too?" from a linked List item (D-91, AC-TA37 to AC-TA44), at ViewModel level: the three
 * outcomes, no prompt without open items or for an unlinked item, Retry that repeats the chosen action, and the guards.
 */
class ListsSubtaskChoiceTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val tasks = FakeTaskOperations(clock)
    private val lists = FakeListOperations(clock, tasks)

    private fun TestScope.opened(vararg titles: String): Pair<ListsViewModel, ListId> {
        val id = lists.seedList("Dayflow features", ListKind.LIST, *titles)
        val vm = ListsViewModel(lists, clock, { TimeZone.UTC }, FakeCategoryOperations(), backgroundScope)
        runCurrent()
        vm.openList(id)
        runCurrent()
        return vm to id
    }

    private val ListsViewModel.items get() = assertNotNull(uiState.loadedDetail).items

    /** Schedules item [index] and gives its task a checklist of [open] items (true: open). Returns the task id. */
    private suspend fun link(vm: ListsViewModel, index: Int, vararg open: Boolean): TaskId {
        val itemId = vm.items[index].id
        val task = lists.scheduleItem(itemId, TestCategories.WORK_TASKS.id, thisWeek).let {
            assertIs<ItemScheduled>(it).task
        }
        if (open.isNotEmpty()) {
            tasks.editTask(
                task.id,
                TaskDraft(
                    title = task.title,
                    categoryId = task.categoryId,
                    notes = null,
                    weekStart = thisWeek,
                    contentMode = TaskContentMode.CHECKLIST,
                    checklist = open.indices.map { ChecklistDraftItem(ChecklistItemId("${task.id.value}-$it"), "Sub $it") },
                ),
                today = LocalDate.parse("2026-12-09"),
            )
            open.forEachIndexed { i, isOpen ->
                if (!isOpen) tasks.setChecklistItemChecked(ChecklistItemId("${task.id.value}-$i"), true)
            }
        }
        return task.id
    }

    private fun stored(id: TaskId) = tasks.tasks.single { it.id == id }

    private fun subtasks(id: TaskId) = tasks.checklistOf(id)

    // Outcomes

    @Test
    fun checkingAnItemWithOpenSubtasksAsksAndWritesNothing() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, false, true, true)
        runCurrent()
        val before = subtasks(task)

        vm.toggleChecked(vm.items[0])
        runCurrent()

        assertEquals(ListSubtaskChoicePrompt(vm.items[0].id, "Write roadmap", open = 2, total = 3), vm.uiState.subtaskChoice)
        assertNull(stored(task).completedAt)
        assertFalse(vm.items[0].isChecked)
        assertEquals(before, subtasks(task))
        assertFalse(vm.uiState.isPending(vm.items[0].id), "the row is free while the dialog waits")
        assertEquals(listOf(Triple<ListItemId, Boolean, OpenSubtaskChoice?>(vm.items[0].id, true, null)), lists.checkChoices, "the ask is a check with no choice")
    }

    @Test
    fun completeAllChecksTheItemCompletesTheTaskAndTicksEveryOpenSubtask() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, false, true, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()

        assertNull(vm.uiState.subtaskChoice)
        assertTrue(vm.items[0].isChecked)
        assertNotNull(stored(task).completedAt)
        assertTrue(subtasks(task).all { it.isChecked })
        assertEquals(listOf(false, true, true), subtasks(task).map { it.checkedByCompletion })
        assertEquals(
            listOf(null, OpenSubtaskChoice.COMPLETE_ALL),
            lists.checkChoices.map { it.third },
            "the check with no choice asks; the answer writes Complete all",
        )
        assertTrue(lists.checkChoices.all { it.first == vm.items[0].id && it.second })
    }

    @Test
    fun keepOpenChecksTheItemAndCompletesTheTaskWithoutTouchingSubtasks() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, false, true, true)
        runCurrent()
        val before = subtasks(task)
        vm.toggleChecked(vm.items[0])
        runCurrent()

        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()

        assertTrue(vm.items[0].isChecked)
        assertNotNull(stored(task).completedAt)
        assertEquals(before, subtasks(task))
        assertEquals(listOf(null, OpenSubtaskChoice.KEEP_OPEN), lists.checkChoices.map { it.third })
    }

    @Test
    fun cancelChangesNothingAndTheNextCheckAsksAgain() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, true, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()

        vm.cancelOpenSubtasks()
        runCurrent()

        assertNull(vm.uiState.subtaskChoice)
        assertFalse(vm.items[0].isChecked)
        assertNull(stored(task).completedAt)
        assertTrue(subtasks(task).none { it.isChecked })
        vm.toggleChecked(vm.items[0])
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)
    }

    @Test
    fun theSwipeUsesTheSamePath() = runTest {
        val (vm, _) = opened("Write roadmap")
        link(vm, 0, true)
        runCurrent()

        vm.toggleChecked(vm.items[0])
        runCurrent()

        assertEquals(1, assertNotNull(vm.uiState.subtaskChoice).total)
    }

    // No prompt

    @Test
    fun noPromptForAnUnlinkedItemANotesTask() = runTest {
        val (vm, _) = opened("Plain", "Notes task")
        link(vm, 1)
        runCurrent()

        vm.items.indices.forEach {
            vm.toggleChecked(vm.items[it])
            runCurrent()
            assertNull(vm.uiState.subtaskChoice, "item $it")
        }

        assertTrue(vm.items.all { it.isChecked })
    }

    @Test
    fun aDanglingLinkChecksLikeAPlainItem() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, true, true)
        runCurrent()
        tasks.deleteTask(task)
        runCurrent()

        vm.toggleChecked(vm.items[0])
        runCurrent()

        assertNull(vm.uiState.subtaskChoice)
        assertTrue(vm.items[0].isChecked)
    }

    @Test
    fun uncheckingACompletedLinkedItemReopensWithoutAsking() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, true, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()
        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()

        vm.toggleChecked(vm.items[0])
        runCurrent()

        assertNull(vm.uiState.subtaskChoice)
        assertFalse(vm.items[0].isChecked)
        assertNull(stored(task).completedAt)
        assertTrue(subtasks(task).none { it.isChecked }, "a reopen unticks what the completion ticked")
    }

    // Retry carries the choice (M2)

    @Test
    fun aFailedCompleteAllRetriesCompleteAllWithoutAsking() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, true, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()
        lists.failNext("setItemChecked", RuntimeException("disk"))

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()

        val failed = assertIs<ListsMessage.WriteFailed>(vm.uiState.message)
        val write = assertIs<ListWrite.SetChecked>(failed.write)
        assertEquals(OpenSubtaskChoice.COMPLETE_ALL, write.choice)
        assertTrue(write.checked)
        assertNull(stored(task).completedAt)
        vm.onMessageAction(failed)
        runCurrent()

        assertNull(vm.uiState.subtaskChoice, "the answer is not asked for again")
        assertTrue(vm.items[0].isChecked)
        assertTrue(subtasks(task).all { it.isChecked })
        assertEquals(
            listOf(null, OpenSubtaskChoice.COMPLETE_ALL, OpenSubtaskChoice.COMPLETE_ALL),
            lists.checkChoices.map { it.third },
            "the retry repeats the choice that failed",
        )
    }

    @Test
    fun aFailedKeepOpenRetriesKeepOpen() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, true, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()
        lists.failNext("setItemChecked", RuntimeException("disk"))
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()

        vm.onMessageAction(assertIs<ListsMessage.WriteFailed>(vm.uiState.message))
        runCurrent()

        assertNotNull(stored(task).completedAt)
        assertTrue(subtasks(task).none { it.isChecked })
        assertNull(vm.uiState.subtaskChoice)
        assertEquals(
            listOf(null, OpenSubtaskChoice.KEEP_OPEN, OpenSubtaskChoice.KEEP_OPEN),
            lists.checkChoices.map { it.third },
        )
    }

    @Test
    fun aFailedCheckMadeWithoutAChoiceRetriesByAsking() = runTest {
        val (vm, _) = opened("Write roadmap")
        val task = link(vm, 0, true, true)
        runCurrent()
        lists.failNext("setItemChecked", RuntimeException("disk"))
        vm.toggleChecked(vm.items[0])
        runCurrent()
        val failed = assertIs<ListsMessage.WriteFailed>(vm.uiState.message)
        assertNull(assertIs<ListWrite.SetChecked>(failed.write).choice)

        vm.onMessageAction(failed)
        runCurrent()

        assertEquals(2, assertNotNull(vm.uiState.subtaskChoice).open)
        assertNull(stored(task).completedAt)
        assertEquals(listOf<OpenSubtaskChoice?>(null, null), lists.checkChoices.map { it.third })
    }

    // Guards

    @Test
    fun whileTheDialogShowsAnotherCheckIsIgnored() = runTest {
        val (vm, _) = opened("Write roadmap", "Other")
        link(vm, 0, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()
        val writes = lists.calls.count { it == "setItemChecked" }

        vm.toggleChecked(vm.items[1])
        runCurrent()

        assertEquals(writes, lists.calls.count { it == "setItemChecked" })
        assertFalse(vm.items[1].isChecked)
        assertEquals(vm.items[0].id, vm.uiState.subtaskChoice?.itemId)
    }

    @Test
    fun aDoubleAnswerWritesOnce() = runTest {
        val (vm, _) = opened("Write roadmap")
        link(vm, 0, true, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()
        val writes = lists.calls.count { it == "setItemChecked" }
        val gate = lists.gate("setItemChecked")

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(writes + 1, lists.calls.count { it == "setItemChecked" })
    }

    @Test
    fun thePromptClearsWhenItsItemIsGoneAndWhenListsResets() = runTest {
        val (vm, _) = opened("Write roadmap", "Other")
        link(vm, 0, true)
        link(vm, 1, true)
        runCurrent()
        vm.toggleChecked(vm.items[0])
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)

        lists.deleteItem(vm.items[0].id)
        runCurrent()
        assertNull(vm.uiState.subtaskChoice, "the dialog closes with its item")

        vm.toggleChecked(vm.items[0])
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)
        vm.reset()
        assertNull(vm.uiState.subtaskChoice)
    }

    @Test
    fun anAnswerWithNoDialogDoesNothing() = runTest {
        val (vm, _) = opened("Write roadmap")
        link(vm, 0, true)
        runCurrent()
        val writes = lists.calls.count { it == "setItemChecked" }

        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        vm.cancelOpenSubtasks()
        runCurrent()

        assertEquals(writes, lists.calls.count { it == "setItemChecked" })
    }
}
