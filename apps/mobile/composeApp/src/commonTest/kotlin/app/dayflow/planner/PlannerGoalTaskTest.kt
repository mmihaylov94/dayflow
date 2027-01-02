package app.dayflow.planner

import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalStatus
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testOutcome
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** The planner under an outcome's page: its new tasks, its completions, its day and its kept form (OG2, OG6, OG10, OG11). */
@OptIn(ExperimentalCoroutinesApi::class)
class PlannerGoalTaskTest {
    private val clock = TestClock(Instant.parse("2027-01-05T21:59:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val drafts = FakeEditorDraftStore()
    private val g = GoalId("g")
    private var zone = TimeZone.of("Europe/Sofia")

    private fun TestScope.start() = WeeklyPlannerViewModel(
        tasks, clock, { zone }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope, goals = goals,
    ).also { settle() }

    private fun TestScope.onGoals(): WeeklyPlannerViewModel {
        goals.seed(testOutcome("g", name = "Find a job"))
        return start().also {
            it.selectTab(PlannerTab.Profile)
            it.openGoals()
        }
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    @Test
    fun aNewTaskHasTheGoalThisWeekAndNoCategory() = runTest {
        val vm = onGoals()
        vm.startTaskForGoal(g)
        assertEquals(Triple(g, vm.uiState.currentWeek, null), Triple(vm.editor.fields.goalId, vm.editor.fields.week, vm.editor.fields.category))
        assertFalse(vm.editor.hasUnsavedChanges)
        vm.updateTitle("Write the CV")
        vm.save()
        runCurrent()
        assertNotNull(vm.uiState.editor, "a category is still needed")
        vm.selectCategory(TestCategories.WORK_TASKS.id)
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(PlannerDestination.Goals, vm.uiState.destination)
        assertEquals("Task created", PlannerText.messageText(assertIs<PlannerMessage.TaskCreated>(vm.uiState.message), EnglishWeekRangeFormat))
        val task = tasks.tasks.single()
        assertEquals(Triple(g, vm.uiState.currentWeek, TestCategories.WORK_TASKS.id), Triple(task.goalId, task.weekStart, task.categoryId))
    }

    @Test
    fun itsDraftComesBackOverTheGoal() = runTest {
        val first = onGoals()
        first.startTaskForGoal(g)
        first.updateTitle("Write the CV")
        settle()
        assertNotNull(drafts.stored)

        val vm = start()
        assertEquals("Write the CV", vm.editor.fields.title)
        assertNull(vm.editor.fields.category, "still none")
        assertEquals(g, vm.goalToOpen)
        vm.onGoalOpened()
        vm.selectCategory(TestCategories.FITNESS.id)
        vm.save()
        runCurrent()
        assertEquals(PlannerDestination.Goals, vm.uiState.destination)
        assertEquals(TestCategories.FITNESS.id, tasks.tasks.single().categoryId)
    }

    @Test
    fun everyGoalIsOfferedToATask() = runTest {
        goals.seed(testOutcome("a", status = GoalStatus.ACHIEVED), testOutcome("p", status = GoalStatus.PAUSED), testOutcome("g"))
        assertEquals(setOf("a", "p", "g"), start().uiState.goalChoices.map { it.id.value }.toSet())
    }

    @Test
    fun completingAsksAboutOpenSubtasks() = runTest {
        tasks.seedChecklistTask(testTask("t", weekStart = null, goalId = g), listOf(testChecklistItem("x", "Passport")))
        val vm = onGoals()
        vm.showGoalTasks(tasks.tasks)
        vm.setCompleted(tasks.tasks.single(), true)
        runCurrent()
        assertNotNull(vm.uiState.subtaskChoice)
        assertFalse(tasks.tasks.single().isCompleted)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertTrue(tasks.tasks.single().isCompleted)
        vm.setCompleted(tasks.tasks.single(), false)
        runCurrent()
        assertFalse(tasks.tasks.single().isCompleted)
    }

    @Test
    fun aReminderOpensOverAChangedForm() = runTest {
        tasks.seed(testTask("t", weekStart = null))
        val vm = onGoals()
        vm.hasGoalFormBehind = true
        vm.openTaskFromReminder(tasks.tasks.single().id)
        runCurrent()
        assertNotNull(vm.uiState.detail)
        assertEquals(PlannerDestination.Goals, vm.uiState.destination)

        vm.hasGoalFormBehind = false
        vm.openTaskFromReminder(tasks.tasks.single().id)
        runCurrent()
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
    }

    @Test
    fun aKeptFormOpensGoalsUnderAnOpenTask() = runTest {
        tasks.seed(testTask("t", weekStart = null))
        val vm = start()
        vm.openTask(tasks.tasks.single())
        runCurrent()
        vm.showGoalForm()
        assertEquals(PlannerDestination.Goals, vm.uiState.destination)
        assertNotNull(vm.uiState.detail, "the task stays on top")
    }

    @Test
    fun theDayOfTheTimeTextFollowsMidnightAndTheZone() = runTest {
        val vm = onGoals()
        assertEquals(LocalDate(2027, 1, 5), vm.uiState.today)
        clock.advanceBy(1.minutes)
        vm.onDateMayHaveChanged()
        runCurrent()
        assertEquals(LocalDate(2027, 1, 6), vm.uiState.today)
        zone = TimeZone.of("America/New_York")
        vm.onDateMayHaveChanged()
        runCurrent()
        assertEquals(LocalDate(2027, 1, 5), vm.uiState.today)
    }
}
