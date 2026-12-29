package app.dayflow.planner

import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.ui.ConflictSamples
import app.dayflow.sync.ui.FakeConflictResolver
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import app.dayflow.testing.today
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

private const val HINT = "Choose a planned day, then set the time to 14:00."

/** The editor that a sync conflict opens (V3-16): its save closes the conflict, and nothing else does. */
class WeeklyPlannerConflictEditorTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val entry = ConflictSamples.doesNotFit
    private val resolver = FakeConflictResolver(entry)
    private val water = testTask("w", title = "Water plants", weekStart = thisWeek, notes = "Back garden")

    private val drafts = FakeEditorDraftStore()

    private fun TestScope.viewModel(scope: CoroutineScope = backgroundScope): WeeklyPlannerViewModel = WeeklyPlannerViewModel(
        tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope, conflicts = resolver,
    ).also { runCurrent() }

    /** Runs [edit] in a process that is killed once the draft is written, and returns the next one. */
    private suspend fun TestScope.afterProcessDeath(edit: suspend (WeeklyPlannerViewModel) -> Unit): WeeklyPlannerViewModel {
        val process = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        edit(viewModel(process))
        advanceTimeBy(DRAFT_DEBOUNCE + 1.milliseconds)
        runCurrent()
        process.cancel()
        return viewModel()
    }

    private fun Task.draft() = TaskDraft(title, categoryId, notes, weekStart, dueDate, priority = priority)

    private suspend fun WeeklyPlannerViewModel.open(task: Task, draft: TaskDraft) = openConflictEditor(
        ResolveOutcome.OpenEditor(entry.id, task.id.value, draft, rule = "T1"), tasks.getTask(task.id), tasks.observeTaskChecklist(task.id).first(), HINT,
    )

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)
    private fun stored(task: Task) = tasks.tasks.single { it.id == task.id }

    @Test
    fun theChangeIsFilledInWithItsHintAndSavingClosesTheConflict() = runTest {
        tasks.seed(water)
        val vm = viewModel()
        vm.open(water, water.draft().copy(title = "Water all plants", plannedTime = LocalTime(14, 0)))
        runCurrent()
        assertEquals(HINT, vm.conflictHint)
        assertEquals("Water all plants", vm.editor.fields.title)
        assertEquals("Water plants", vm.editor.initial.title)
        assertTrue(vm.editor.hasUnsavedChanges)

        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertNull(vm.conflictHint)
        assertEquals("Water all plants", stored(water).title)
        assertEquals(listOf(entry.id), resolver.closed)
    }

    @Test
    fun leavingTheEditorKeepsTheConflictAndItsLinkEnds() = runTest {
        tasks.seed(water)
        val vm = viewModel()
        vm.open(water, water.draft().copy(title = "Water all plants"))
        vm.requestCloseEditor()
        vm.confirmDiscard()
        runCurrent()
        assertNull(vm.conflictHint)
        assertEquals("Water plants", stored(water).title)

        vm.startEditing(stored(water))
        vm.updateTitle("Something else")
        vm.save()
        runCurrent()
        assertEquals("Something else", stored(water).title)
        assertEquals(emptyList(), resolver.closed, "an ordinary edit has nothing to do with it")
    }

    @Test
    fun aSaveThatAsksFirstKeepsTheConflict() = runTest {
        tasks.seed(water)
        val vm = viewModel()
        vm.open(water, water.draft().copy(title = "Mine"))
        tasks.editTask(water.id, water.draft().copy(title = "Theirs"), today = clock.today())
        vm.save()
        runCurrent()
        assertEquals(true, vm.editor.conflict?.question?.isOpen, "the later change is not overwritten unseen")
        assertEquals("Theirs", stored(water).title)
        assertEquals(emptyList(), resolver.closed)
        assertEquals(HINT, vm.conflictHint)
    }

    @Test
    fun subtasksOfTheChangeReplaceTheStoredOnesOnlyWhenSaved() = runTest {
        val shopping = testTask("c", title = "Shopping", weekStart = thisWeek)
        tasks.seedChecklistTask(shopping, listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))
        val vm = viewModel()
        val rows = listOf(ChecklistDraftItem(ChecklistItemId("x1"), "Rye bread"), ChecklistDraftItem(ChecklistItemId("x3"), "Milk"))
        vm.open(shopping, stored(shopping).draft().copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = rows))
        runCurrent()
        assertTrue(vm.editor.isChecklistLoaded)
        assertEquals(listOf("Rye bread", "Milk"), vm.editor.fields.subtasks.map { it.title })
        assertEquals(listOf("Bread", "Eggs"), vm.editor.initial.subtasks.map { it.title })
        vm.save()
        runCurrent()
        assertEquals(listOf("Rye bread", "Milk"), tasks.checklistOf(shopping.id).map { it.title })
        assertEquals(listOf(entry.id), resolver.closed)
    }

    @Test
    fun aRefusedNewTaskOpensAsANewTask() = runTest {
        val vm = viewModel()
        vm.openConflictEditor(ResolveOutcome.OpenEditor(entry.id, null, water.draft()), null, null, HINT)
        runCurrent()
        assertEquals(EditorTarget.New, vm.editor.target)
        assertTrue(vm.editor.hasUnsavedChanges)
        vm.save()
        runCurrent()
        assertEquals(listOf("Water plants"), tasks.tasks.map { it.title })
        assertEquals(listOf(entry.id), resolver.closed)
    }

    @Test
    fun afterAProcessDeathTheRestoredEditorStillClosesItsConflict() = runTest {
        tasks.seed(water)
        val vm = afterProcessDeath { it.open(water, water.draft().copy(title = "Water all plants")) }
        assertEquals("Water all plants", vm.editor.fields.title)
        assertEquals(HINT, vm.conflictHint)
        vm.updateTitle("Water every plant")
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertNull(vm.conflictHint)
        assertEquals("Water every plant", stored(water).title)
        assertEquals(listOf(entry.id), resolver.closed)
    }

    @Test
    fun afterAProcessDeathARefusedNewTaskStillClosesItsConflict() = runTest {
        val vm = afterProcessDeath { it.openConflictEditor(ResolveOutcome.OpenEditor(entry.id, null, water.draft()), null, null, HINT) }
        assertEquals(EditorTarget.New, vm.editor.target)
        assertEquals(HINT, vm.conflictHint)
        vm.save()
        runCurrent()
        assertEquals(listOf("Water plants"), tasks.tasks.map { it.title })
        assertEquals(listOf(entry.id), resolver.closed)
    }

    @Test
    fun afterAProcessDeathAConflictThatWasClosedMeanwhileDoesNotStopTheSave() = runTest {
        tasks.seed(water)
        val vm = afterProcessDeath { it.open(water, water.draft().copy(title = "Water all plants")) }
        resolver.entries.value = emptyList()
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals("Water all plants", stored(water).title)
    }

    @Test
    fun afterAProcessDeathTheChangeOfADeletedTaskClosesItsConflictAsANewTask() = runTest {
        tasks.seed(water)
        val vm = afterProcessDeath {
            it.open(water, water.draft().copy(title = "Water all plants"))
            runCurrent()
            tasks.deleteTask(water.id)
        }
        assertEquals(SaveFailure.TASK_MISSING, vm.editor.failure)
        assertEquals(HINT, vm.conflictHint)
        vm.saveAsNewTask()
        runCurrent()
        assertEquals(listOf("Water all plants"), tasks.tasks.map { it.title })
        assertEquals(listOf(entry.id), resolver.closed)
    }

    @Test
    fun anOrdinaryDraftHoldsNoConflict() = runTest {
        tasks.seed(water)
        val vm = afterProcessDeath {
            it.startEditing(water)
            it.updateTitle("Typed")
        }
        assertEquals("Typed", vm.editor.fields.title)
        assertNull(vm.conflictHint)
        assertNull(drafts.stored?.conflict)
        vm.save()
        runCurrent()
        assertEquals(emptyList(), resolver.closed)
    }

    @Test
    fun anOpenEditorIsNotReplaced() = runTest {
        tasks.seed(water)
        val vm = viewModel()
        vm.startEditing(water)
        vm.updateTitle("Typed")
        vm.open(water, water.draft())
        assertEquals("Typed", vm.editor.fields.title)
        assertNull(vm.conflictHint)
        assertFalse(resolver.closed.isNotEmpty())
    }
}
