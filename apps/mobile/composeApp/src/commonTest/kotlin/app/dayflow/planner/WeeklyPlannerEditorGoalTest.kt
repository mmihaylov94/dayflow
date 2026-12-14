package app.dayflow.planner

import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testGoal
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The editor's Goal row beyond WeeklyPlannerGoalTest (V2 section 4): the "Replaces {goal}" line while another goal is
 * chosen for a stored task, and a stored draft whose goal was deleted restoring as no goal and saving none.
 */
class WeeklyPlannerEditorGoalTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val g1 = GoalId("g1")
    private val g2 = GoalId("g2")

    private fun TestScope.viewModel(drafts: FakeEditorDraftStore = FakeEditorDraftStore()): WeeklyPlannerViewModel {
        goals.seed(testGoal("g1", name = "Finish work tasks"), testGoal("g2", name = "Read"))
        return WeeklyPlannerViewModel(
            tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope,
            goals = goals,
        ).also { settle() }
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private fun WeeklyPlannerViewModel.replaces(): GoalChoice? = editor.replacedGoal(uiState.goalChoices)

    @Test
    fun replacesOtherGoal() = runTest {
        val task = testTask("t", title = "Brief", weekStart = thisWeek, goalId = g1)
        tasks.seed(task)
        val vm = viewModel()
        vm.startEditing(task)
        assertNull(vm.replaces(), "the stored goal is still chosen")

        vm.selectGoal(g2)
        assertEquals(GoalChoice(g1, "Finish work tasks"), vm.replaces())
        assertEquals("Replaces Finish work tasks", PlannerText.replacesGoal(vm.replaces()!!.name))

        vm.selectGoal(null)
        assertNull(vm.replaces(), "no goal removes the link; nothing is replaced")
        vm.selectGoal(g1)
        assertNull(vm.replaces())
    }

    @Test
    fun noReplacesNewTask() = runTest {
        val vm = viewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.selectGoal(g2)

        assertNull(vm.replaces())
    }

    @Test
    fun noReplacesWithoutStored() = runTest {
        val task = testTask("t", title = "Brief", weekStart = thisWeek)
        tasks.seed(task)
        val vm = viewModel()
        vm.startEditing(task)

        vm.selectGoal(g2)

        assertNull(vm.replaces())
    }

    @Test
    fun deletedGoalDraftSavesNone() = runTest {
        // Written while goal "gone" existed; that goal was deleted before this start.
        val stored = EditorDraft(
            targetTaskId = null,
            newTaskId = TaskId("new-1"),
            editorReturn = EditorReturn.WEEK,
            detailReturn = null,
            listId = null,
            tab = EditorDraftTab.WEEK,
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
            goalId = GoalId("gone"),
        )

        val vm = viewModel(FakeEditorDraftStore(stored))

        assertEquals("Half typed", vm.editor.fields.title)
        assertNull(vm.uiState.goalChoices.firstOrNull { it.id == vm.editor.fields.goalId }, "the row shows no goal")
        assertNull(vm.replaces())
        vm.save()
        runCurrent()

        assertNull(tasks.savedDrafts.last().goalId, "Save stores no goal")
        assertNull(tasks.tasks.single { it.title == "Half typed" }.goalId)
        assertNull(vm.uiState.editor)
    }

    @Test
    fun knownGoalStillSaved() = runTest {
        val vm = viewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Brief")
        vm.selectGoal(g2)

        vm.save()
        runCurrent()

        assertEquals(g2, tasks.savedDrafts.last().goalId)
    }
}
