package app.dayflow.planner

import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * Category collapse (V2 section 3, AC-CS40 to AC-CS43): one stored choice by category id for every week, expanded by
 * default, never changed by a task's create, edit, complete, move or delete, and independent of the overview's toggles.
 */
class WeeklyPlannerCategoryCollapseTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = week("2026-12-14")
    private val tasks = FakeTaskOperations(clock)
    private val categories = FakeCategoryOperations(tasks = tasks)
    private val preferences = FakePlannerPreferences(knownCategories = { categories.categories.map { it.id }.toSet() })
    private val work = TestCategories.WORK_TASKS
    private val fitness = TestCategories.FITNESS

    private fun TestScope.newViewModel() = WeeklyPlannerViewModel(
        tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), categories, preferences, backgroundScope,
    ).also { runCurrent() }

    private fun WeeklyPlannerViewModel.expanded(category: Category) =
        uiState.plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category.id == category.id }.isExpanded


    @Test
    fun theChoiceIsStoredByIdAndSharedByEveryWeek() = runTest {
        tasks.seed(testTask("w", weekStart = thisWeek), testTask("n", weekStart = nextWeek))
        val vm = newViewModel()

        vm.toggleCategory(work.id)
        runCurrent()
        assertEquals(setOf(work.id), preferences.collapsedCategories)

        vm.showNextWeek()
        runCurrent()
        assertFalse(vm.expanded(work), "next week")
        vm.showWeek(week("2027-03-01"))
        runCurrent()
        assertFalse(vm.expanded(work), "a week with no tasks at all")
        assertTrue(vm.expanded(fitness))
    }

    @Test
    fun theChoiceSurvivesRecreatingTheViewModelOverTheSamePreferences() = runTest {
        tasks.seed(testTask("w", weekStart = thisWeek))
        val first = newViewModel()
        first.toggleCategory(work.id)
        first.toggleCategory(fitness.id)
        runCurrent()

        val second = newViewModel()

        assertFalse(second.expanded(work))
        assertFalse(second.expanded(fitness))
        assertTrue(second.expanded(TestCategories.EVENTS))
        assertEquals(setOf(work.id, fitness.id), second.uiState.collapsedCategories)
    }

    @Test
    fun renamingAndReorderingKeepTheCollapse() = runTest {
        val vm = newViewModel()
        vm.toggleCategory(fitness.id)
        runCurrent()

        categories.renameCategory(fitness.id, "Gym")
        categories.moveCategory(fitness.id, 0)
        runCurrent()

        val header = vm.uiState.plannerRows().filterIsInstance<PlannerRow.Header>().first()
        assertEquals("Gym", header.category.name)
        assertFalse(header.isExpanded, "still collapsed after the rename and the move")
        assertEquals(setOf(fitness.id), vm.uiState.collapsedCategories)
    }

    @Test
    fun aDeletedCategoryLeavesNoGroupAndANewOneStartsExpanded() = runTest {
        tasks.seed(testTask("f", category = fitness, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(fitness.id)
        runCurrent()

        categories.deleteCategoryAsShown(fitness.id, work.id)
        runCurrent()
        assertTrue(vm.uiState.plannerRows().filterIsInstance<PlannerRow.Header>().none { it.category.id == fitness.id })
        assertTrue(vm.expanded(work))

        // A new category, even one with the deleted category's name, has its own id and starts expanded.
        val created = CategoryId.random()
        categories.createCategory(created, "Fitness")
        runCurrent()
        val header = vm.uiState.plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category.id == created }
        assertTrue(header.isExpanded)
        assertEquals(CategoryIcon.DEFAULT, header.category.icon)
    }

    @Test
    fun aCollapseRequestForAnUnknownIdWritesNoCollapse() = runTest {
        val vm = newViewModel()

        vm.toggleCategory(CategoryId("no-such-category"))
        runCurrent()

        assertTrue(preferences.collapsedCategories.isEmpty())
        assertTrue(vm.uiState.collapsedCategories.isEmpty(), "repair round 1: an id outside the catalog is ignored outright")
    }

    @Test
    fun createEditCompleteMoveAndDeleteNeverChangeExpansion() = runTest {
        val existing = testTask("a", title = "Alpha", category = work, weekStart = thisWeek)
        val victim = testTask("z", title = "Zed", category = fitness, weekStart = thisWeek)
        tasks.seed(existing, victim)
        val vm = newViewModel()
        vm.toggleCategory(work.id)
        vm.toggleCategory(fitness.id)
        runCurrent()
        val writes = preferences.collapseWrites.size
        val collapsed = vm.uiState.collapsedCategories

        // Create
        vm.startNewTask(work.id)
        vm.updateTitle("Created")
        vm.save()
        runCurrent()
        // Edit (the editor opens from the task, as a details page would)
        vm.startEditing(tasks.tasks.single { it.id.value == "a" })
        vm.updateTitle("Alpha edited")
        vm.save()
        runCurrent()
        // Complete and reopen
        vm.setCompleted(tasks.tasks.single { it.id.value == "a" }, true)
        runCurrent()
        vm.setCompleted(tasks.tasks.single { it.id.value == "a" }, false)
        runCurrent()
        // Move to another week
        tasks.moveTasks(setOf(existing.id), nextWeek)
        runCurrent()
        // Delete
        tasks.deleteTask(victim.id)
        runCurrent()

        assertEquals(collapsed, vm.uiState.collapsedCategories)
        assertEquals(writes, preferences.collapseWrites.size, "no preference write came from a task change")
        assertFalse(vm.expanded(work))
        assertFalse(vm.expanded(fitness))
    }

    @Test
    fun savingIntoACollapsedCategoryOffersShowAndShowExpandsItForGood() = runTest {
        val vm = newViewModel()
        vm.toggleCategory(fitness.id)
        runCurrent()

        vm.startNewTask(fitness.id)
        vm.updateTitle("Run")
        vm.save()
        runCurrent()

        val message = assertIs<PlannerMessage.SavedToCategory>(vm.uiState.message)
        assertEquals("Saved to ${fitness.name}.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals(PlannerText.SHOW, PlannerText.messageAction(message))
        assertFalse(vm.expanded(fitness))

        vm.onMessageAction(message)
        runCurrent()
        assertTrue(vm.expanded(fitness))
        assertNotNull(vm.uiState.pendingReveal)

        // Persistently: a fresh ViewModel on the same preferences starts expanded too, and on other weeks.
        val again = newViewModel()
        assertTrue(again.expanded(fitness))
        again.showNextWeek()
        runCurrent()
        assertTrue(again.expanded(fitness))
        assertTrue(preferences.collapsedCategories.isEmpty())
    }

    @Test
    fun savingIntoAnExpandedCategoryPostsNoCollapseMessage() = runTest {
        val vm = newViewModel()

        vm.startNewTask(work.id)
        vm.updateTitle("Plain")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.message)
        assertTrue(preferences.collapseWrites.isEmpty())
    }

    @Test
    fun theOverviewTogglesAndCategoryCollapseAreIndependent() = runTest {
        tasks.seed(
            testTask("due", category = work, weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-09")),
            testTask("late", category = work, weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-08")),
        )
        val vm = newViewModel()
        val overviewBefore = vm.uiState.isDueTodayCollapsed

        vm.toggleCategory(work.id)
        runCurrent()
        assertEquals(overviewBefore, vm.uiState.isDueTodayCollapsed, "collapsing a category leaves the overview alone")
        assertTrue(vm.uiState.plannerRows().any { it is PlannerRow.DueItem }, "overview rows still show")

        vm.toggleDueTodayCollapsed()
        vm.toggleOverdueExpanded()
        runCurrent()
        assertEquals(setOf(work.id), vm.uiState.collapsedCategories, "the overview toggles leave the stored collapse alone")
        assertFalse(vm.expanded(work))
        assertEquals(1, preferences.collapseWrites.size)
    }

    @Test
    fun togglingTheUnknownGroupsIdWritesNothingAndChangesNoExpansion() = runTest {
        val orphan = TestCategories.RANDOM
        tasks.seed(testTask("g", category = orphan, weekStart = thisWeek), testTask("w", category = work, weekStart = thisWeek))
        val vm = newViewModel()
        categories.setCategories(TestCategories.all.filter { it != orphan })
        runCurrent()
        val before = vm.uiState.plannerRows()
        val unknown = before.filterIsInstance<PlannerRow.Header>().single { it.isUnknown }
        assertTrue(unknown.isExpanded)

        vm.toggleCategory(orphan.id)
        runCurrent()

        assertTrue(preferences.collapseWrites.isEmpty(), "nothing is written for an id outside the catalog")
        assertTrue(preferences.collapsedCategories.isEmpty())
        assertTrue(vm.uiState.collapsedCategories.isEmpty())
        assertEquals(before, vm.uiState.plannerRows(), "the rows, including the Unknown group's, are unchanged")
        assertTrue(vm.uiState.plannerRows().rowIndexOf(app.dayflow.task.TaskId("g")) != null)
    }
}
