package app.dayflow.planner

import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The planner's side of goals (V2 section 4): Profile → Goals and Back, the editor's Goal row choices, the goal saved
 * with the task only, the goal kept in the editor draft across a restart, and clone and convert starting without one.
 */
class WeeklyPlannerGoalTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val goal = GoalId("g1")

    private fun TestScope.viewModel(drafts: FakeEditorDraftStore = FakeEditorDraftStore()): WeeklyPlannerViewModel {
        goals.seed(testGoal("g1", name = "Finish work tasks"), testGoal("g2", name = "Read"))
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope, goals = goals).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    @Test
    fun goalsOpensFromProfileAndBackReturnsToProfile() = runTest {
        val vm = viewModel()
        vm.selectTab(PlannerTab.Profile)

        vm.openGoals()

        assertEquals(PlannerDestination.Goals, vm.uiState.destination)
        assertEquals(PlannerTab.Profile, vm.uiState.tab)
        vm.navigateBack()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
    }

    @Test
    fun theEditorOffersTheStoredGoalsOldestFirst() = runTest {
        val vm = viewModel()

        assertEquals(
            listOf(GoalChoice(goal, "Finish work tasks"), GoalChoice(GoalId("g2"), "Read")),
            vm.uiState.goalChoices,
        )
    }

    @Test
    fun aGoalChosenInTheEditorIsSavedWithTheNewTask() = runTest {
        val vm = viewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Brief")

        vm.openGoalChooser()
        assertTrue(vm.editor.isChoosingGoal)
        vm.selectGoal(goal)
        assertFalse(vm.editor.isChoosingGoal)
        assertTrue(vm.editor.hasUnsavedChanges)
        vm.save()
        runCurrent()

        assertEquals(goal, tasks.savedDrafts.last().goalId)
        assertEquals(goal, tasks.tasks.single { it.title == "Brief" }.goalId)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun editingALinkedTaskShowsItsGoalAndNoGoalUnlinksIt() = runTest {
        val task = testTask("t", title = "Brief", weekStart = thisWeek, goalId = goal)
        tasks.seed(task)
        val vm = viewModel()
        vm.startEditing(task)
        assertEquals(goal, vm.editor.fields.goalId)
        assertFalse(vm.editor.hasUnsavedChanges)

        vm.selectGoal(null)
        vm.save()
        runCurrent()

        assertNull(tasks.tasks.single().goalId)
    }

    @Test
    fun aGoalOnlyChangeOnAnOccurrenceAsksNoScope() = runTest {
        val vm = viewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Run")
        vm.selectRepeat(app.dayflow.task.RepeatRule.DAILY)
        vm.save()
        runCurrent()
        val occurrence = tasks.tasks.first { it.occurrence != null }

        vm.startEditing(occurrence)
        vm.selectGoal(goal)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor?.scopePrompt)
        assertEquals(app.dayflow.task.ChangeScope.THIS_OCCURRENCE, tasks.editScopes.last())
        assertEquals(listOf(occurrence.id), tasks.tasks.filter { it.goalId == goal }.map { it.id })
    }

    @Test
    fun theEditorDraftKeepsTheGoalChoiceAndARestartRestoresIt() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = viewModel(drafts)
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Brief")
        vm.selectGoal(goal)
        settle()
        val stored = assertNotNull(drafts.stored)
        assertEquals(goal, stored.goalId)

        val restored = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(stored), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope, goals = goals)
        settle()

        assertEquals(goal, assertNotNull(restored.uiState.editor).fields.goalId)
        assertEquals("Brief", assertNotNull(restored.uiState.editor).fields.title)
    }

    @Test
    fun aDraftOpenedOverGoalsReturnsToGoals() = runTest {
        val drafts = FakeEditorDraftStore(
            EditorDraft(
                targetTaskId = null,
                newTaskId = TaskId("new-1"),
                editorReturn = EditorReturn.GOALS,
                detailReturn = null,
                listId = null,
                tab = EditorDraftTab.PROFILE,
                viewedWeek = thisWeek,
                title = "Half typed",
                category = TestCategories.FITNESS.id,
                notes = "",
                contentMode = TaskContentMode.NOTES,
                weekStart = thisWeek,
                dueDate = null,
                repeatRule = null,
                weekdays = emptySet(),
                reminderAt = null,
                moreExpanded = true,
                initialCategory = TestCategories.FITNESS.id,
                initialWeekStart = thisWeek,
                updatedAt = Instant.parse("2026-12-09T08:00:00Z"),
                items = emptyList(),
                goalId = GoalId("g2"),
            ),
        )
        val vm = viewModel(drafts)
        settle()

        assertEquals(GoalId("g2"), vm.editor.fields.goalId)
        vm.requestCloseEditor()
        vm.confirmDiscard()
        runCurrent()
        assertEquals(PlannerDestination.Goals, vm.uiState.destination)
    }

    @Test
    fun aCloneStartsWithoutTheGoal() = runTest {
        val task = testTask("t", title = "Brief", weekStart = thisWeek, goalId = goal)

        assertNull(cloneFields(task, emptyList()).goalId)

        tasks.seed(task)
        val vm = viewModel()
        vm.cloneTask(task)
        runCurrent()
        assertNull(vm.editor.fields.goalId)
    }

    @Test
    fun aConvertedSubtaskStartsWithoutItsParentsGoal() = runTest {
        val parent = testTask("p", title = "Pack", weekStart = thisWeek, goalId = goal)
        tasks.seedChecklistTask(parent, listOf(testChecklistItem("x1", "Passport")))
        val vm = viewModel()
        vm.openTask(tasks.tasks.single())
        runCurrent()

        vm.convertSubtask(ChecklistItemId("x1"))

        assertNull(vm.editor.fields.goalId)
    }

    @Test
    fun goalChoicesChangingWhileTheEditorIsOpenKeepMoreExpandedAndEveryEdit() = runTest {
        // D023 (E-1): a goal emission must not overwrite the open editor (More, typed fields, the chosen goal).
        val vm = viewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Gym")
        vm.toggleMore()
        vm.openGoalChooser()
        vm.selectGoal(goal)
        settle()
        val before = vm.editor

        goals.seed(testGoal("g3", name = "Sleep"))
        runCurrent()
        goals.editGoal(GoalId("g2"), app.dayflow.goals.GoalDraft("Read more", app.dayflow.goals.GoalKind.LINKED_TASKS, "3"))
        settle()

        assertEquals(3, vm.uiState.goalChoices.size, "the choices did change")
        assertTrue(vm.editor.moreExpanded, "More stays expanded")
        assertEquals(before.fields, vm.editor.fields, "no typed field or the chosen goal is lost")
        assertEquals(before.moreExpanded, vm.editor.moreExpanded)
    }
}
