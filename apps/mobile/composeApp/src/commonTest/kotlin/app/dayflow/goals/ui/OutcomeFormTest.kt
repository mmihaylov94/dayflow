package app.dayflow.goals.ui

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.task.Keep
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testGoal
import app.dayflow.testing.testOutcome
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** The outcome in the goal editor and its status buttons (OG1, OG3, OG4, OG7, OG8). */
@OptIn(ExperimentalCoroutinesApi::class)
class OutcomeFormTest {
    private val clock = TestClock(Instant.parse("2027-01-10T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val g = GoalId("g")
    private val may = LocalDate(2027, 5, 21)

    private fun TestScope.vm(open: Boolean = false) = GoalsViewModel(goals, backgroundScope).also {
        runCurrent()
        if (open) it.openGoal(g)
        runCurrent()
    }

    private val GoalsViewModel.form get() = assertNotNull(uiState.form)
    private fun goalOf(task: String) = tasks.tasks.single { it.id.value == task }.goalId
    private fun task(id: String) = tasks.tasks.single { it.id.value == id }
    private fun stored() = goals.stored.single { it.id == g }

    private fun TestScope.save(vm: GoalsViewModel) {
        vm.saveForm()
        runCurrent()
    }

    @Test
    fun aTitleAloneMakesAnOutcome() = runTest {
        val vm = vm()
        vm.startNewGoal()
        assertEquals(GoalKind.NUMERIC, vm.form.kind, "the first type")
        vm.selectKind(GoalKind.OUTCOME)
        save(vm)
        assertEquals(listOf<GoalInputError>(GoalInputError.NameBlank), vm.form.errors)
        assertEquals(GoalFormFocus.ERROR, vm.form.focus)
        assertEquals("Enter a title.", GoalsText.inputError(vm.form.errors.single(), vm.form.kind))
        vm.updateName("Find a job")
        save(vm)
        val goal = goals.stored.single()
        assertEquals(GoalKind.OUTCOME to GoalStatus.ACTIVE, goal.kind to goal.status)
        assertNull(goal.targetDate ?: goal.startDate ?: goal.plan ?: goal.description)
        assertEquals(goal.id, vm.uiState.openGoalId)
    }

    @Test
    fun everyFieldIsStored() = runTest {
        tasks.seed(testTask("a", weekStart = null))
        val vm = vm()
        vm.startNewGoal()
        vm.selectKind(GoalKind.OUTCOME)
        vm.updateName("Find a job")
        vm.updateDescription("Work I like")
        vm.updatePlan("1. CV\n2. Ask around")
        vm.openDatePicker(GoalDateField.TARGET)
        vm.pickDate(may)
        assertNull(vm.form.picking)
        vm.openDatePicker(GoalDateField.START)
        vm.pickDate(LocalDate(2027, 1, 4))
        vm.updateStatus(GoalStatus.PAUSED)
        vm.openPickerInForm()
        vm.requestLink(task("a"))
        assertNull(goalOf("a"), "only Save links it")
        assertEquals(listOf("a"), vm.uiState.formTasks.map { it.id.value })
        vm.dismissPicker()
        save(vm)
        val goal = goals.stored.single()
        assertEquals(
            listOf("Work I like", "1. CV\n2. Ask around", LocalDate(2027, 1, 4), may, GoalStatus.PAUSED),
            listOf(goal.description, goal.plan, goal.startDate, goal.targetDate, goal.status),
        )
        assertEquals(goal.id, goalOf("a"))
    }

    @Test
    fun aStartAfterTheTargetIsRefusedAtTheDates() = runTest {
        goals.seed(testOutcome("g", targetDate = may))
        val vm = vm(open = true)
        vm.editOpenGoal()
        vm.openDatePicker(GoalDateField.START)
        vm.pickDate(LocalDate(2027, 5, 22))
        save(vm)
        assertEquals(listOf<GoalInputError>(GoalInputError.StartAfterTarget), vm.form.errors)
        assertNull(stored().startDate)
        vm.clearDate(GoalDateField.TARGET)
        assertEquals(emptyList(), vm.form.errors)
        save(vm)
        assertEquals(LocalDate(2027, 5, 22) to null, stored().startDate to stored().targetDate)
    }

    @Test
    fun aSavedGoalKeepsItsType() = runTest {
        goals.seed(testOutcome("g"), testGoal("n"))
        val vm = vm(open = true)
        vm.editOpenGoal()
        vm.selectKind(GoalKind.NUMERIC)
        assertEquals(GoalKind.OUTCOME, vm.form.kind)
        vm.requestCloseForm()
        vm.openGoal(GoalId("n"))
        runCurrent()
        vm.editOpenGoal()
        vm.selectKind(GoalKind.OUTCOME)
        assertEquals(GoalKind.LINKED_TASKS, vm.form.kind)
        vm.selectKind(GoalKind.NUMERIC)
        assertEquals(GoalKind.NUMERIC, vm.form.kind)
    }

    @Test
    fun everyFieldAsksBeforeItIsLost() = runTest {
        goals.seed(testOutcome("g", description = "D", plan = "P", startDate = may, targetDate = may))
        tasks.seed(testTask("a", weekStart = null, goalId = g), testTask("b", weekStart = null))
        val vm = vm(open = true)
        val changes = listOf<(GoalsViewModel) -> Unit>(
            { it.updateDescription("") }, { it.updatePlan("P ") }, { it.clearDate(GoalDateField.START) }, { it.clearDate(GoalDateField.TARGET) },
            { it.updateStatus(GoalStatus.ACHIEVED) }, { it.unlinkInForm(task("a")) },
            { it.openPickerInForm(); it.requestLink(task("b")); it.dismissPicker() },
        )
        changes.forEachIndexed { index, change ->
            vm.editOpenGoal()
            change(vm)
            vm.requestCloseForm()
            assertTrue(vm.form.confirmingDiscard, "change $index")
            vm.confirmDiscard()
            runCurrent()
        }
        vm.editOpenGoal()
        vm.unlinkInForm(task("a"))
        vm.openPickerInForm()
        vm.requestLink(task("a"))
        vm.dismissPicker()
        assertFalse(vm.form.isChanged, "unlinked and linked again")
        assertEquals(g to null, goalOf("a") to goalOf("b"))
    }

    @Test
    fun saveMovesAndUnlinksWhatTheFormSays() = runTest {
        goals.seed(testOutcome("g"), testOutcome("o", name = "Other"))
        tasks.seed(testTask("a", weekStart = null, goalId = g), testTask("b", weekStart = null, goalId = GoalId("o")), testTask("c", weekStart = null, goalId = g))
        val vm = vm(open = true)
        vm.editOpenGoal()
        vm.unlinkInForm(task("a"))
        vm.openPickerInForm()
        vm.requestLink(task("b"))
        assertEquals("b", assertNotNull(vm.uiState.picker?.replaceConfirmation).id.value, "moving asks first")
        vm.dismissReplace()
        assertEquals(listOf("c"), vm.uiState.formTasks.map { it.id.value })
        vm.requestLink(task("b"))
        vm.confirmReplace()
        vm.dismissPicker()
        assertEquals(setOf("b", "c"), vm.uiState.formTasks.map { it.id.value }.toSet())
        assertEquals(g to GoalId("o"), goalOf("a") to goalOf("b"))
        save(vm)
        assertEquals(listOf(null, g, g), listOf(goalOf("a"), goalOf("b"), goalOf("c")))
        assertNull(vm.uiState.form)
    }

    @Test
    fun aFailedSaveKeepsTheLinksForTheNextOne() = runTest {
        goals.seed(testOutcome("g"))
        tasks.seed(testTask("a", weekStart = null))
        val vm = vm(open = true)
        vm.editOpenGoal()
        vm.openPickerInForm()
        vm.requestLink(task("a"))
        vm.dismissPicker()
        goals.failNext.add(IllegalStateException("disk"))
        save(vm)
        assertTrue(vm.form.failed)
        assertNull(goalOf("a"))
        save(vm)
        assertEquals(g, goalOf("a"))
    }

    @Test
    fun anotherTypeTakesNoTasksWithIt() = runTest {
        tasks.seed(testTask("a", weekStart = null))
        val vm = vm()
        vm.startNewGoal()
        vm.selectKind(GoalKind.OUTCOME)
        vm.openPickerInForm()
        vm.requestLink(task("a"))
        vm.dismissPicker()
        vm.selectKind(GoalKind.LINKED_TASKS)
        vm.updateName("Count")
        vm.updateTarget("3")
        save(vm)
        assertEquals(1, goals.stored.size)
        assertNull(goalOf("a"))
    }

    @Test
    fun changesOfAnotherDeviceAreAskedAbout() = runTest {
        goals.seed(testOutcome("g", plan = "Old", targetDate = may))
        tasks.seed(testTask("a", weekStart = null, goalId = g))
        val vm = vm(open = true)
        vm.editOpenGoal()
        vm.updatePlan("Mine")
        vm.unlinkInForm(task("a"))
        goals.editGoal(g, goals.stored.single().let { GoalDraft(it.name, it.kind, plan = "Theirs", status = GoalStatus.PAUSED) })
        runCurrent()
        save(vm)
        val question = assertNotNull(vm.form.conflict).question
        assertTrue(question.isOpen)
        assertEquals(g, goalOf("a"), "a refused save changes no task")
        question.units.forEach { vm.answerConflict(it.ref, Keep.MINE) }
        vm.saveWithAnswers()
        runCurrent()
        assertEquals("Mine" to GoalStatus.PAUSED, stored().plan to stored().status)
        assertNull(stored().targetDate, "what only they changed stays theirs")
        assertNull(goalOf("a"))
    }

    @Test
    fun onlyTheUserChangesTheStatus() = runTest {
        goals.seed(testOutcome("g"))
        tasks.seed(testTask("a", weekStart = null, goalId = g))
        val vm = vm(open = true)
        tasks.completeTask(task("a").id)
        runCurrent()
        val summary = assertIs<GoalDetailState.Loaded>(vm.uiState.detail).detail.summary
        assertEquals("1 of 1 task completed" to GoalStatus.ACTIVE, GoalsText.progressText(summary) to summary.goal.status)

        vm.setStatus(GoalStatus.ACHIEVED)
        runCurrent()
        assertEquals("Goal achieved", GoalsText.messageText(assertNotNull(vm.uiState.message)))
        tasks.reopenTask(task("a").id)
        runCurrent()
        assertEquals(GoalStatus.ACHIEVED, vm.uiState.openGoal?.status, "a reopened task reopens no goal")
        for (status in listOf(GoalStatus.ACTIVE, GoalStatus.PAUSED, GoalStatus.ACTIVE)) {
            vm.setStatus(status)
            runCurrent()
            assertEquals(status, vm.uiState.openGoal?.status)
        }
    }

    @Test
    fun aStatusIsWrittenOnceAndAFailureOffersRetry() = runTest {
        goals.seed(testOutcome("g", name = "Find a job"))
        val vm = vm(open = true)
        goals.gate = CompletableDeferred()
        goals.failNext.add(IllegalStateException("disk"))
        vm.setStatus(GoalStatus.PAUSED)
        vm.setStatus(GoalStatus.ACHIEVED)
        runCurrent()
        assertTrue(vm.uiState.isStatusPending)
        goals.gate?.complete(Unit)
        runCurrent()
        val message = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals("Couldn't change “Find a job”.", GoalsText.messageText(message))
        assertEquals(GoalStatus.ACTIVE, vm.uiState.openGoal?.status)
        vm.onMessageAction(message)
        runCurrent()
        assertEquals(GoalStatus.PAUSED, vm.uiState.openGoal?.status)
    }

    @Test
    fun deletingAnOutcomeKeepsItsTasks() = runTest {
        goals.seed(testOutcome("g"))
        tasks.seed(testTask("a", weekStart = null, goalId = g))
        val vm = vm(open = true)
        vm.editOpenGoal()
        vm.requestDelete()
        vm.confirmDelete()
        runCurrent()
        assertEquals(emptyList(), goals.stored)
        assertNull(task("a").goalId)
        assertNull(vm.uiState.form)
    }
}
