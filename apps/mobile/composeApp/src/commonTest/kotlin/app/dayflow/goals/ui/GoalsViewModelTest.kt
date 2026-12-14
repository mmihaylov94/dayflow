package app.dayflow.goals.ui

import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalKind
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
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

/**
 * [GoalsViewModel] against [FakeGoalOperations] (V2 section 4): list, form, details, links (with the move confirmation,
 * D-113) and deletion. The link sheet's search is a [app.dayflow.planner.TaskSearchViewModel]; see GoalLinkSearchTest.
 */
class GoalsViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val done = Instant.parse("2026-12-08T10:00:00Z")

    private fun TestScope.newViewModel(): GoalsViewModel = GoalsViewModel(goals, backgroundScope).also { runCurrent() }

    private val GoalsViewModel.list get() = assertIs<GoalListState.Loaded>(uiState.goals).goals
    private val GoalsViewModel.detail get() = assertIs<GoalDetailState.Loaded>(uiState.detail).detail

    @Test
    fun theListShowsEveryGoalWithItsActualTotals() = runTest {
        goals.seed(testGoal("g1", name = "Finish work tasks", target = "3"), testGoal("g2", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        tasks.seed(
            testTask("a", weekStart = thisWeek, completedAt = done, goalId = GoalId("g1")),
            testTask("b", weekStart = thisWeek, completedAt = done, goalId = GoalId("g1")),
            testTask("c", weekStart = thisWeek, goalId = GoalId("g1")),
        )

        val vm = newViewModel()

        assertEquals(
            listOf("2 / 3 tasks completed", "12.5 / 50 km"),
            vm.list.map { GoalsText.progressText(it) },
        )
    }

    @Test
    fun anEmptyListAndAFailedListWithRetry() = runTest {
        goals.failObserve = IllegalStateException("down")
        val vm = newViewModel()
        assertEquals(GoalListState.Failed, vm.uiState.goals)

        goals.failObserve = null
        vm.retryGoals()
        runCurrent()

        assertEquals(emptyList(), vm.list)
    }

    @Test
    fun anInvalidFormShowsItsErrorsOnlyAfterSaveAndStoresNothing() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateTarget("0")
        assertEquals(emptyList(), assertNotNull(vm.uiState.form).errors, "no errors before the first Save")

        vm.saveForm()
        runCurrent()

        val form = assertNotNull(vm.uiState.form)
        assertEquals(listOf(GoalInputError.NameBlank, GoalInputError.TargetNotPositive), form.errors)
        assertEquals(0, goals.createCalls)

        vm.updateName("Run")
        vm.updateTarget("50")
        vm.updateCurrent("-1")
        assertEquals(listOf<GoalInputError>(GoalInputError.CurrentNegative), assertNotNull(vm.uiState.form).errors)
    }

    @Test
    fun creatingAGoalStoresItAndOpensItsDetails() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Finish work tasks")
        vm.selectKind(GoalKind.LINKED_TASKS)
        vm.updateTarget("3")

        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        val goal = goals.stored.single()
        assertEquals("Finish work tasks" to GoalKind.LINKED_TASKS, goal.name to goal.kind)
        assertEquals(goal.id, vm.uiState.openGoalId)
        assertEquals(0, vm.detail.linkedTasks.size)
    }

    @Test
    fun aFailedSaveKeepsTheFormAndARetryUsesTheSameId() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Run")
        vm.updateTarget("50")
        goals.failNext.add(IllegalStateException("disk"))

        vm.saveForm()
        runCurrent()
        assertTrue(assertNotNull(vm.uiState.form).failed)
        val id = assertNotNull(vm.uiState.form).newGoalId

        vm.saveForm()
        runCurrent()

        assertEquals(listOf(id), goals.stored.map { it.id })
    }

    @Test
    fun editingAGoalPrefillsTheStoredValuesAndSaves() = runTest {
        goals.seed(testGoal("g", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.editOpenGoal()
        val form = assertNotNull(vm.uiState.form)
        assertEquals(listOf("Run", "50", "km", "12.5"), listOf(form.name, form.targetText, form.unit, form.currentText))
        vm.updateCurrent("20")
        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        assertEquals("20 / 50 km", GoalsText.progressText(vm.detail.summary))
    }

    @Test
    fun aTappedTaskWithNoGoalLinksAtOnceTheSheetStaysOpenAndUnlinkKeepsTheTask() = runTest {
        goals.seed(testGoal("g", target = "3"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek, completedAt = done), testTask("b", title = "Backlog", weekStart = null))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.openPicker()
        assertEquals(GoalPickerState(GoalId("g")), vm.uiState.picker, "the sheet opens on the hint, nothing asked")
        vm.requestLink(tasks.tasks.single { it.title == "Brief" })
        runCurrent()

        assertEquals("1 / 3 tasks completed", GoalsText.progressText(vm.detail.summary))
        assertEquals(listOf<Pair<GoalId?, TaskId>>(GoalId("g") to TaskId("a")), goals.linkCalls)
        assertNull(assertNotNull(vm.uiState.picker, "the sheet stays open").replaceConfirmation)

        vm.dismissPicker()
        vm.unlink(vm.detail.linkedTasks.single())
        runCurrent()

        assertEquals("0 / 3 tasks completed", GoalsText.progressText(vm.detail.summary))
        assertTrue(assertNotNull(tasks.tasks.single { it.title == "Brief" }).isCompleted, "the task itself is unchanged")
    }

    @Test
    fun aRequestWithoutTheSheetOrForATaskAlreadyOnThisGoalChangesNothing() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", weekStart = thisWeek, goalId = GoalId("g")), testTask("b", weekStart = thisWeek))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.requestLink(tasks.tasks.single { it.id == TaskId("b") })
        runCurrent()
        assertEquals(emptyList(), goals.linkCalls, "no sheet, no link")

        vm.openPicker()
        vm.requestLink(tasks.tasks.single { it.id == TaskId("a") })
        runCurrent()

        assertEquals(emptyList(), goals.linkCalls, "already linked here: a no-op")
        assertNull(assertNotNull(vm.uiState.picker).replaceConfirmation)
    }

    @Test
    fun aTaskOnAnotherGoalAsksFirstAndMoveRelinksItWhileCancelKeepsItsGoal() = runTest {
        goals.seed(testGoal("g", name = "Fitness"), testGoal("o", name = "Read"))
        tasks.seed(testTask("a", title = "Run", weekStart = thisWeek, goalId = GoalId("o")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.openPicker()

        vm.requestLink(tasks.tasks.single())
        runCurrent()
        val asked = assertNotNull(assertNotNull(vm.uiState.picker).replaceConfirmation)
        assertEquals(TaskId("a"), asked.id)
        assertEquals(emptyList(), goals.linkCalls, "nothing changes before Move")
        assertEquals("Read", vm.goalName(GoalId("o")))
        assertEquals("Move “Run” to Fitness?", GoalsText.replaceTitle(asked.title, vm.goalName(GoalId("g"))))

        vm.dismissReplace()
        runCurrent()
        assertNull(assertNotNull(vm.uiState.picker, "Cancel returns to the sheet").replaceConfirmation)
        assertEquals(GoalId("o"), tasks.tasks.single().goalId)

        vm.requestLink(tasks.tasks.single())
        vm.confirmReplace()
        runCurrent()

        assertEquals(GoalId("g"), tasks.tasks.single().goalId)
        assertEquals(listOf<Pair<GoalId?, TaskId>>(GoalId("g") to TaskId("a")), goals.linkCalls)
        val picker = assertNotNull(vm.uiState.picker, "the sheet stays open after Move")
        assertNull(picker.replaceConfirmation)
        assertEquals(1, vm.detail.linkedTasks.size)
        assertEquals(0, vm.list.single { it.goal.id == GoalId("o") }.linkedCount, "removed from the other goal")
    }

    @Test
    fun aDuplicateLinkTapWhileTheFirstIsPendingIsIgnored() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", weekStart = thisWeek))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.openPicker()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        val task = tasks.tasks.single()

        vm.requestLink(task)
        vm.requestLink(task)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, goals.linkCalls.size)
        assertTrue(vm.uiState.pendingLinks.isEmpty())
    }

    @Test
    fun aFailedLinkPostsRetryWhichLinksAgain() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.openPicker()
        runCurrent()
        goals.failNext.add(IllegalStateException("disk"))

        vm.requestLink(tasks.tasks.single())
        runCurrent()
        val message = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals("Couldn't link “Brief”.", GoalsText.messageText(message))

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(GoalId("g"), tasks.tasks.single().goalId)
    }

    @Test
    fun deletingAGoalAsksFirstThenKeepsItsTasks() = runTest {
        goals.seed(testGoal("g", name = "Finish work tasks"))
        tasks.seed(testTask("a", weekStart = thisWeek, completedAt = done, goalId = GoalId("g")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.requestDelete()
        assertEquals("Delete “Finish work tasks”?", GoalsText.deleteTitle(assertNotNull(vm.uiState.deleteConfirmation).name))
        assertEquals(0, goals.deleteCalls, "nothing is deleted before the confirmation")
        vm.dismissDelete()
        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(1, goals.stored.size)

        vm.requestDelete()
        vm.confirmDelete()
        runCurrent()

        assertEquals(emptyList(), goals.stored)
        assertNull(vm.uiState.openGoalId, "the list shows again")
        assertIs<GoalsMessage.GoalDeleted>(vm.uiState.message)
        val task = tasks.tasks.single()
        assertTrue(task.isCompleted)
        assertNull(task.goalId)
    }

    @Test
    fun backClosesTheMoveConfirmationThenTheSheetThenTheDeleteConfirmationThenTheFormThenTheDetails() = runTest {
        goals.seed(testGoal("g"), testGoal("o"))
        tasks.seed(testTask("a", weekStart = thisWeek, goalId = GoalId("o")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.requestDelete()
        vm.openPicker()
        vm.requestLink(tasks.tasks.single())

        assertTrue(vm.back())
        assertNull(assertNotNull(vm.uiState.picker).replaceConfirmation, "the move confirmation first")
        assertTrue(vm.back())
        assertNull(vm.uiState.picker)
        assertNotNull(vm.uiState.deleteConfirmation)
        assertTrue(vm.back())
        assertNull(vm.uiState.deleteConfirmation)
        assertNotNull(vm.uiState.form)
        assertTrue(vm.back())
        assertNull(vm.uiState.form)
        assertNotNull(vm.uiState.openGoalId)
        assertTrue(vm.back())
        assertNull(vm.uiState.openGoalId)
        assertFalse(vm.back(), "the caller leaves Goals")
        assertEquals(emptyList(), goals.linkCalls)
    }

    @Test
    fun aGoalDeletedElsewhereShowsAsMissing() = runTest {
        goals.seed(testGoal("g"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        goals.deleteGoal(GoalId("g"))
        runCurrent()

        assertEquals(GoalDetailState.Missing, vm.uiState.detail)
    }
}
