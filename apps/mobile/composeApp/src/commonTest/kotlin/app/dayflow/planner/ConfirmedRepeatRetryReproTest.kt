package app.dayflow.planner

import app.dayflow.task.ChangeScope
import app.dayflow.task.EditUnit
import app.dayflow.task.Keep
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.testing.today
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * AC-SY12 (F001-3): the user confirmed their own repeat, none, over a series another writer made; the save was refused
 * for the week. The next save with a valid week keeps that answer instead of taking the stored repeat silently.
 */
class ConfirmedRepeatRetryReproTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val water = testTask("w", title = "Water plants", weekStart = thisWeek)
    private val stored: Task get() = tasks.tasks.single { it.id == water.id }
    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private fun TestScope.process(scope: CoroutineScope) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope).also { settle() }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    /** Another writer's save of the stored task as a series of [rule]. */
    private suspend fun repeatElsewhere(rule: RepeatRule) {
        val task = stored
        val draft = TaskDraft(task.title, task.categoryId, task.notes, task.weekStart, task.dueDate, RepeatSchedule(rule), priority = task.priority)
        val scope = if (task.isRecurring) ChangeScope.THIS_AND_FOLLOWING else ChangeScope.THIS_OCCURRENCE
        tasks.editTask(water.id, draft, scope, clock.today())
    }

    /** Up to the refusal: moved to the Backlog, "Keep mine" for both units, "This and following", the week error. */
    private suspend fun TestScope.refused(scope: CoroutineScope): WeeklyPlannerViewModel {
        tasks.seed(water)
        val vm = process(scope)
        vm.startEditing(water)
        repeatElsewhere(RepeatRule.WEEKLY)
        vm.moveEditorToInbox()
        vm.save()
        settle()
        val question = assertNotNull(vm.editor.conflict).question
        assertEquals(listOf(EditUnit.SCHEDULE, EditUnit.REPEAT), question.units.map { it.ref.unit })
        question.units.forEach { vm.answerConflict(it.ref, Keep.MINE) }
        vm.saveWithAnswers()
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        settle()
        assertEquals(TaskInputError.RepeatNeedsWeek, vm.editor.errorFor(TaskInputField.WEEK))
        assertTrue(stored.isRecurring, "nothing written")
        return vm
    }

    private fun WeeklyPlannerViewModel.pick(week: WeekStart) {
        openEditorWeekPicker()
        selectPickerWeek(week)
        confirmWeekPicker()
    }

    private fun assertMineSaved(vm: WeeklyPlannerViewModel, week: WeekStart) {
        assertNull(vm.uiState.editor)
        assertEquals(week, stored.weekStart)
        assertFalse(stored.isRecurring, "the confirmed repeat, none, was saved")
    }

    @Test
    fun theRetryWithAValidWeekKeepsTheConfirmedRepeat() = runTest {
        val vm = refused(backgroundScope)
        vm.pick(thisWeek.next())
        vm.save()
        settle()
        assertMineSaved(vm, thisWeek.next())
    }

    @Test
    fun aRestoredDraftStillKeepsTheConfirmedRepeat() = runTest {
        val first = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        refused(first)
        first.cancel()

        val vm = process(backgroundScope)
        vm.pick(thisWeek.next())
        vm.save()
        settle()
        assertMineSaved(vm, thisWeek.next())
    }

    @Test
    fun aRepeatThatChangedAgainIsAskedAgain() = runTest {
        val vm = refused(backgroundScope)
        repeatElsewhere(RepeatRule.DAILY)
        val before = stored
        vm.pick(thisWeek.next())
        vm.save()
        settle()
        val question = assertNotNull(vm.editor.conflict).question
        assertTrue(question.isOpen)
        assertEquals(listOf(EditUnit.REPEAT), question.units.map { it.ref.unit })
        assertEquals(before, stored, "nothing written")
    }
}
