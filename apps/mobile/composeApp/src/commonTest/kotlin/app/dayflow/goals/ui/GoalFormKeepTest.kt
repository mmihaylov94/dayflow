package app.dayflow.goals.ui

import app.dayflow.backup.DraftFlush
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.UnsavedWork
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.GoalFormDraft
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalStatus
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeGoalFormDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testOutcome
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** The goal form kept over the end of the process and a closed planner (OG11). */
@OptIn(ExperimentalCoroutinesApi::class)
class GoalFormKeepTest {
    private val clock = TestClock(Instant.parse("2027-01-10T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val store = FakeGoalFormDraftStore()
    private val epoch = DataEpochCounter()
    private val coordinator = RestoreCoordinator(epoch.value, clock)
    private var account: String? = "one"
    private val g = GoalId("g")
    private val long = "План\n".repeat(2_000)

    /** A ViewModel as a process creates it. */
    private fun TestScope.start() = GoalsViewModel(
        goals, backgroundScope, epoch.value, coordinator, store, { account }, { id -> tasks.tasks.firstOrNull { it.id == id } },
    ).also { runCurrent() }

    private fun TestScope.restored(): GoalsViewModel = start().also {
        it.openRestoredForm()
        runCurrent()
    }

    private val GoalsViewModel.form get() = assertNotNull(uiState.form)

    private fun TestScope.newOutcome(name: String = "Find a job") = start().also {
        it.startNewGoal()
        it.selectKind(GoalKind.OUTCOME)
        it.updateName(name)
    }

    private fun TestScope.pause() {
        advanceTimeBy(501)
        runCurrent()
    }

    private fun kept(goalId: GoalId? = null, name: String = "Find a job", account: String = "one") = GoalFormDraft(
        account, goalId, goalId ?: GoalId("new"), GoalDraft(name, GoalKind.OUTCOME), GoalDraft("", GoalKind.NUMERIC), null,
    )

    @Test
    fun theFormIsKeptHalfASecondAfterTyping() = runTest {
        val vm = newOutcome("F")
        advanceTimeBy(400)
        vm.updateName("Fi")
        advanceTimeBy(400)
        assertEquals(0, store.saved.size)
        pause()
        assertEquals(listOf("Fi"), store.saved.map { it.values.name })
        vm.openDatePicker(GoalDateField.START)
        vm.dismissDatePicker()
        pause()
        assertEquals(1, store.saved.size, "an open calendar is nothing typed")
    }

    @Test
    fun aStoppedAppKeepsItAtOnce() = runTest {
        newOutcome().flushForm()
        runCurrent()
        assertEquals("Find a job", store.stored?.values?.name)
    }

    @Test
    fun twoLongTextsSurviveTheProcess() = runTest {
        goals.seed(testOutcome("g", name = "Find a job", status = GoalStatus.PAUSED))
        tasks.seed(testTask("a", weekStart = null, goalId = g), testTask("b", weekStart = null))
        val vm = start()
        vm.openGoal(g)
        runCurrent()
        vm.editOpenGoal()
        vm.updateDescription(long)
        vm.updatePlan(long)
        vm.openDatePicker(GoalDateField.TARGET)
        vm.pickDate(LocalDate(2027, 5, 21))
        vm.unlinkInForm(tasks.tasks.first { it.id.value == "a" })
        vm.openPickerInForm()
        vm.requestLink(tasks.tasks.first { it.id.value == "b" })
        vm.dismissPicker()
        pause()
        val before = vm.form

        val after = restored()
        assertEquals(10_000, long.length)
        assertEquals(before, after.form)
        assertEquals(g, after.uiState.openGoalId)
        assertEquals(listOf("b"), after.uiState.formTasks.map { it.id.value })
        after.saveForm()
        runCurrent()
        val goal = goals.stored.single()
        // Spaces around a text go when it is stored.
        assertEquals(List(2) { long.trim() }, listOf(goal.description?.trim(), goal.plan?.trim()))
        assertNull(store.stored)
    }

    @Test
    fun savedDiscardedOrPutBackNothingStays() = runTest {
        val saved = newOutcome()
        pause()
        saved.saveForm()
        runCurrent()
        assertNull(store.stored)

        val discarded = newOutcome()
        pause()
        discarded.requestCloseForm()
        discarded.confirmDiscard()
        runCurrent()
        assertNull(store.stored)

        val putBack = newOutcome()
        pause()
        assertNotNull(store.stored)
        putBack.updateName("")
        putBack.selectKind(GoalKind.NUMERIC)
        pause()
        assertNull(store.stored)

        val left = newOutcome()
        pause()
        left.reset()
        pause()
        assertNull(store.stored)
    }

    @Test
    fun aDiscardDuringAWriteLeavesNothing() = runTest {
        val vm = newOutcome()
        vm.flushForm()
        vm.requestCloseForm()
        vm.confirmDiscard()
        pause()
        assertNull(store.stored)
    }

    @Test
    fun deletingTheGoalDropsItsForm() = runTest {
        goals.seed(testOutcome("g"))
        val vm = start()
        vm.openGoal(g)
        runCurrent()
        vm.editOpenGoal()
        vm.updatePlan("P")
        pause()
        vm.requestDelete()
        vm.confirmDelete()
        runCurrent()
        assertNull(store.stored)
    }

    @Test
    fun anotherAccountNeitherSeesNorLosesIt() = runTest {
        store.stored = kept(account = "two")
        val vm = start()
        assertNull(vm.restoredForm)
        vm.reset()
        runCurrent()
        assertEquals(kept(account = "two"), store.stored)
        account = "two"
        assertEquals("Find a job", restored().form.name)
    }

    @Test
    fun withoutAnAccountNothingIsKept() = runTest {
        account = null
        val vm = newOutcome()
        pause()
        assertEquals(DraftFlush.FAILED, vm.keepForm())
        assertNull(store.stored)
        account = "one"
        assertEquals(DraftFlush.STORED, vm.keepForm())
        assertEquals("one", store.stored?.accountId)
    }

    @Test
    fun keepWaitsAndSaysWhatBecameOfIt() = runTest {
        val vm = start()
        assertEquals(DraftFlush.NOTHING, vm.keepForm())
        vm.startNewGoal()
        assertEquals(DraftFlush.NOTHING, vm.keepForm())
        vm.updateName("F")
        store.saveFailures.add(IllegalStateException("disk"))
        assertEquals(DraftFlush.FAILED, vm.keepForm())
        assertEquals(DraftFlush.STORED, vm.keepForm())
        assertEquals(DraftFlush.UNCHANGED, vm.keepForm())
        assertEquals("F", store.stored?.values?.name)
        assertEquals("F", vm.form.name, "the form stays open")
    }

    /** The process ended between the save and the removal of the kept form. */
    @Test
    fun aFormThatWasSavedDoesNotOpenAgain() = runTest {
        goals.seed(testOutcome("new", name = "Find a job"), testOutcome("g", name = "Find a job"))
        tasks.seed(testTask("a", weekStart = null))
        store.stored = kept()
        assertNull(start().restoredForm)
        runCurrent()
        assertNull(store.stored, "a new goal of that ID exists")

        store.stored = kept(g)
        assertNull(start().restoredForm)
        runCurrent()
        assertNull(store.stored, "the goal has every value")

        store.stored = kept(g).copy(links = GoalLinkChanges(setOf(TaskId("a")), emptySet()))
        assertNotNull(start().restoredForm, "the task is not linked yet")
    }

    @Test
    fun theTextOfADeletedGoalBecomesANewOne() = runTest {
        tasks.seed(testTask("b", weekStart = null))
        store.stored = kept(g).copy(links = GoalLinkChanges(setOf(TaskId("b")), setOf(TaskId("a"))))
        val vm = restored()
        assertNull(vm.form.goalId)
        assertNotEquals(g, vm.form.newGoalId)
        assertTrue(vm.form.isFromDeletedGoal && vm.form.isChanged)
        assertEquals(setOf(TaskId("b")), vm.form.links.linked)
        pause()
        assertNull(store.stored?.goalId, "kept as a new goal from now on")
        vm.saveForm()
        runCurrent()
        assertEquals("Find a job", goals.stored.single().name)
        assertEquals(goals.stored.single().id, tasks.tasks.single().goalId)
    }

    @Test
    fun savingADeletedGoalKeepsTheText() = runTest {
        goals.seed(testOutcome("g", name = "Find a job"))
        tasks.seed(testTask("b", weekStart = null))
        val vm = start()
        vm.openGoal(g)
        runCurrent()
        vm.editOpenGoal()
        vm.updatePlan(long)
        vm.openPickerInForm()
        vm.requestLink(tasks.tasks.single())
        vm.dismissPicker()
        goals.deleteGoal(g)
        vm.saveForm()
        runCurrent()
        assertTrue(vm.form.isFromDeletedGoal && vm.form.isChanged && !vm.form.isSaving)
        assertEquals(long to null, vm.form.plan to vm.form.goalId)
        assertNull(vm.uiState.openGoalId)
        assertEquals(emptyList(), goals.stored)
        pause()
        assertEquals(long to null, store.stored?.values?.plan to store.stored?.goalId)

        vm.saveForm()
        runCurrent()
        val goal = goals.stored.single()
        assertNotEquals(g, goal.id)
        assertEquals(goal.id, tasks.tasks.single().goalId)
        assertEquals(goal.id, vm.uiState.openGoalId)
        assertNull(store.stored)
    }

    @Test
    fun aTaskDeletedMeanwhileIsLeftOut() = runTest {
        store.stored = kept().copy(links = GoalLinkChanges(setOf(TaskId("gone")), emptySet()))
        assertEquals(emptyList(), restored().form.linked)
    }

    /** At the start the planner resets every page but the one it shows. */
    @Test
    fun aResetBeforeItOpensKeepsIt() = runTest {
        store.stored = kept()
        store.loadGate = CompletableDeferred()
        val vm = start()
        vm.reset()
        store.loadGate?.complete(Unit)
        runCurrent()
        vm.reset()
        runCurrent()
        assertNotNull(vm.restoredForm)
        assertEquals(kept(), store.stored)
    }

    @Test
    fun replacedDataLeavesNoForm() = runTest {
        store.stored = kept()
        val offered = start()
        epoch.advance()
        runCurrent()
        assertNull(offered.restoredForm)

        val vm = newOutcome()
        pause()
        // The replacement removes the kept form itself, and what it brings belongs to the new data.
        store.stored = kept(account = "two")
        epoch.advance()
        pause()
        assertNull(vm.uiState.form)
        assertEquals(kept(account = "two"), store.stored)
    }

    @Test
    fun aChangedFormStillHoldsARestoreBack() = runTest {
        val unsaved = UnsavedWork(epoch, coordinator) { 5.seconds }
        val vm = newOutcome()
        assertEquals(DraftFlush.STORED, vm.keepForm())
        assertTrue(coordinator.hasUnstoredText, "kept is not saved")
        assertEquals(DraftFlush.FAILED, unsaved.settle())
        vm.requestCloseForm()
        vm.confirmDiscard()
        runCurrent()
        assertFalse(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.NOTHING, unsaved.settle())
    }
}
