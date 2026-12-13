package app.dayflow.planner

import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.task.CategoryUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The Categories screen's state holder (V2 section 3, AC-CS1 to AC-CS13). */
class CategoriesViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val categories = FakeCategoryOperations(tasks = tasks)

    private fun TestScope.newViewModel() = CategoriesViewModel(categories, backgroundScope).also { runCurrent() }

    @Test
    fun createValidatesLocallyThenStores() = runTest {
        val vm = newViewModel()
        vm.startCreate()

        vm.save()
        assertEquals(CategoryNameError.Blank, (vm.uiState.dialog as CategoryDialog.Edit).error)

        vm.updateName("x".repeat(41))
        assertEquals(CategoryNameError.TooLong, (vm.uiState.dialog as CategoryDialog.Edit).liveError(), "shown while typing")

        vm.updateName("Garden")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertEquals("Garden", categories.categories.last().name)
        assertEquals("Added Garden, position 7 of 7", vm.uiState.announcement?.text)
    }

    @Test
    fun duplicateNameShowsTheExistingName() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        vm.updateName(TestCategories.WORK_TASKS.name.uppercase())

        vm.save()
        runCurrent()

        val error = assertIs<CategoryNameError.Duplicate>((vm.uiState.dialog as CategoryDialog.Edit).error)
        assertEquals("A category named “${TestCategories.WORK_TASKS.name}” already exists.", categoryNameErrorText(error))
    }

    @Test
    fun aFailedSaveKeepsTheDialogWithTheFailure() = runTest {
        val vm = newViewModel()
        categories.writeFailures += IllegalStateException("disk")
        vm.startRename(TestCategories.EVENTS.id)
        vm.updateName("Plans")

        vm.save()
        runCurrent()

        assertEquals(CategoryNameError.SaveFailed, (vm.uiState.dialog as CategoryDialog.Edit).error)
    }

    @Test
    fun moveWritesOnceAndAnnouncesThePosition() = runTest {
        val vm = newViewModel()

        vm.move(TestCategories.WORK_TASKS.id, 2)
        runCurrent()

        assertEquals(TestCategories.WORK_TASKS.id, categories.categories[2].id)
        assertEquals("${TestCategories.WORK_TASKS.name} moved to position 3 of 6", vm.uiState.announcement?.text)
        vm.move(TestCategories.WORK_TASKS.id, 2)
        vm.move(TestCategories.WORK_TASKS.id, 99)
        runCurrent()
        assertEquals(1, categories.writes.size, "an unchanged or out-of-range move writes nothing")
    }

    @Test
    fun theLastCategoryIsKept() = runTest {
        categories.setCategories(listOf(TestCategories.WORK_TASKS))
        val vm = newViewModel()

        vm.requestDelete(TestCategories.WORK_TASKS.id)

        assertEquals(CategoryDialog.LastCategory, vm.uiState.dialog)
    }

    @Test
    fun anUnusedCategoryDeletesWithoutAReplacement() = runTest {
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        val dialog = assertIs<CategoryDialog.Delete>(vm.uiState.dialog)
        assertEquals(CategoryUsage.NONE, dialog.usage)

        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertTrue(categories.categories.none { it.id == TestCategories.EVENTS.id })
        assertEquals("Deleted ${TestCategories.EVENTS.name}.", vm.uiState.message?.text)
    }

    @Test
    fun aUsedCategoryNeedsAReplacementAndMovesItsTasks() = runTest {
        tasks.seed(
            testTask("a", category = TestCategories.SHOPPING, weekStart = null),
            testTask("b", category = TestCategories.SHOPPING, weekStart = null, completedAt = Instant.parse("2026-12-08T09:00:00Z")),
        )
        val vm = newViewModel()
        vm.requestDelete(TestCategories.SHOPPING.id)
        runCurrent()
        val dialog = assertIs<CategoryDialog.Delete>(vm.uiState.dialog)
        assertEquals(
            "2 tasks (1 completed) use “${TestCategories.SHOPPING.name}”. Move them to:",
            PlannerText.categoryImpact(dialog.usage, dialog.category.name),
        )

        vm.confirmDelete()
        runCurrent()
        assertIs<CategoryDialog.Delete>(vm.uiState.dialog, "nothing happens before a replacement is chosen")

        vm.selectReplacement(TestCategories.RANDOM.id)
        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertTrue(tasks.tasks.all { it.categoryId == TestCategories.RANDOM.id })
        assertEquals(
            "Deleted ${TestCategories.SHOPPING.name}. Moved 2 tasks to ${TestCategories.RANDOM.name}.",
            vm.uiState.message?.text,
        )
    }

    @Test
    fun impactTextIsSingularForOneThing() {
        assertEquals("1 task uses “Work”. Move it to:", PlannerText.categoryImpact(CategoryUsage(1, 0, 0, 0), "Work"))
        assertEquals(
            "3 tasks, 1 repeating series and an unsaved draft use “Work”. Move them to:",
            PlannerText.categoryImpact(CategoryUsage(3, 0, 1, 1), "Work"),
        )
        assertEquals("an unsaved draft uses “Work”. Move it to:", PlannerText.categoryImpact(CategoryUsage(0, 0, 0, 1), "Work"))
    }
}
