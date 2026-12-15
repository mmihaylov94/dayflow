package app.dayflow.planner

import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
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

/** The Categories screen's state holder (V2 section 3, AC-CS1 to AC-CS13; post-v2 smoke fixes AC3.1 to AC3.3, AC3.10). */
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

    // Post-v2 smoke fixes: Create and Edit with icon and color (AC3.1 to AC3.3, AC3.10).

    @Test
    fun createDefaultsToLabelAndPlumAndStoresTheChosenIconAndColor() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        val fresh = vm.uiState.dialog as CategoryDialog.Edit
        assertEquals(CategoryIcon.LABEL to CategoryColor.PLUM, fresh.icon to fresh.color)

        vm.updateName("Garden")
        vm.selectIcon(CategoryIcon.ECO)
        vm.selectColor(CategoryColor.GREEN)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.dialog)
        val stored = categories.categories.last()
        assertEquals(Triple("Garden", CategoryIcon.ECO, "green"), Triple(stored.name, stored.icon, stored.colorKey))
        assertEquals(listOf("create ${stored.id} Garden"), categories.writes, "one write")
    }

    @Test
    fun editPreselectsTheSavedValuesAndIconOnlyAndColorOnlyEditsSaveOnASeededCategory() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.FITNESS.id)
        val opened = vm.uiState.dialog as CategoryDialog.Edit
        assertEquals(CategoryIcon.FITNESS to CategoryColor.PLUM, opened.icon to opened.color)
        assertEquals(CategoryIcon.FITNESS.key to "plum", opened.initialIconKey to opened.initialColorKey)

        vm.selectIcon(CategoryIcon.SPARKLE)
        vm.save()
        runCurrent()
        assertNull(vm.uiState.dialog)
        assertEquals("Saved Fitness", vm.uiState.announcement?.text)
        assertEquals(CategoryIcon.SPARKLE, categories.categories.single { it.id == TestCategories.FITNESS.id }.icon)

        vm.startRename(TestCategories.FITNESS.id)
        vm.selectColor(CategoryColor.CORAL)
        vm.save()
        runCurrent()
        val after = categories.categories.single { it.id == TestCategories.FITNESS.id }
        assertEquals(Triple("Fitness", CategoryIcon.SPARKLE, CategoryColor.CORAL), Triple(after.name, after.icon, after.color))
        assertEquals(TestCategories.FITNESS.position, after.position, "the position stays")
        assertEquals(
            listOf("update fitness Fitness auto_awesome plum", "update fitness Fitness auto_awesome coral"),
            categories.writes,
        )
    }

    @Test
    fun anUnchangedEditClosesWithoutAnAnnouncementOrChange() = runTest {
        val vm = newViewModel()
        val before = categories.categories
        vm.startRename(TestCategories.EVENTS.id)
        vm.selectIcon(CategoryIcon.EVENT)
        vm.selectColor(CategoryColor.PLUM)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertNull(vm.uiState.announcement)
        assertEquals(before, categories.categories)
    }

    @Test
    fun anUnknownStoredColorSelectsNoSwatchAndIsKeptUntilAColorIsPicked() = runTest {
        categories.setCategories(TestCategories.all.map { if (it.id == TestCategories.EVENTS.id) it.copy(colorKey = "magenta") else it })
        val vm = newViewModel()

        vm.startRename(TestCategories.EVENTS.id)
        val opened = vm.uiState.dialog as CategoryDialog.Edit
        assertNull(opened.color, "no swatch is selected")
        assertEquals(CategoryColor.PLUM, opened.shownColor, "it previews as Plum")
        assertEquals("magenta", opened.initialColorKey)

        vm.updateName("Parties")
        vm.selectIcon(CategoryIcon.SPARKLE)
        vm.save()
        runCurrent()
        val renamed = categories.categories.single { it.id == TestCategories.EVENTS.id }
        assertEquals(Triple("Parties", CategoryIcon.SPARKLE, "magenta"), Triple(renamed.name, renamed.icon, renamed.colorKey))
        assertEquals(CategoryColor.PLUM, renamed.color, "rendered as Plum")

        vm.startRename(TestCategories.EVENTS.id)
        vm.selectColor(CategoryColor.TEAL)
        vm.save()
        runCurrent()
        assertEquals("teal", categories.categories.single { it.id == TestCategories.EVENTS.id }.colorKey)
    }

    /** Repair R1 M1: an unknown stored icon key follows the unknown color rule. */
    @Test
    fun anUnknownStoredIconSelectsNoIconAndIsKeptUntilAnIconIsPicked() = runTest {
        val events = TestCategories.EVENTS.id
        categories.setCategories(
            TestCategories.all.map { if (it.id == events) it.copy(icon = CategoryIcon.LABEL, iconKey = "sparkles") else it },
        )
        val vm = newViewModel()
        val before = categories.categories

        vm.startRename(events)
        val opened = vm.uiState.dialog as CategoryDialog.Edit
        assertNull(opened.icon, "no icon is selected")
        assertEquals(CategoryIcon.LABEL, opened.shownIcon, "it previews as Label")
        assertEquals("sparkles", opened.initialIconKey)

        vm.save()
        runCurrent()
        assertNull(vm.uiState.dialog)
        assertNull(vm.uiState.announcement, "an untouched save is Unchanged and announces nothing")
        assertEquals(before, categories.categories)
        assertEquals(listOf("update events Events - plum"), categories.writes, "no icon is sent")

        vm.startRename(events)
        vm.updateName("Parties")
        vm.selectColor(CategoryColor.CORAL)
        vm.save()
        runCurrent()
        val edited = categories.categories.single { it.id == events }
        assertEquals(Triple("Parties", "sparkles", "coral"), Triple(edited.name, edited.iconKey, edited.colorKey))

        vm.startRename(events)
        vm.selectIcon(CategoryIcon.SPARKLE)
        vm.save()
        runCurrent()
        val picked = categories.categories.single { it.id == events }
        assertEquals(CategoryIcon.SPARKLE.key to CategoryIcon.SPARKLE, picked.iconKey to picked.knownIcon)
    }

    @Test
    fun aFailedEditKeepsEveryInputAndCancelWritesNothing() = runTest {
        val vm = newViewModel()
        categories.writeFailures += IllegalStateException("disk")
        vm.startRename(TestCategories.SHOPPING.id)
        vm.updateName("Groceries")
        vm.selectIcon(CategoryIcon.LABEL)
        vm.selectColor(CategoryColor.AMBER)

        vm.save()
        runCurrent()

        val kept = vm.uiState.dialog as CategoryDialog.Edit
        assertEquals(CategoryNameError.SaveFailed, kept.error)
        assertEquals(Triple("Groceries", CategoryIcon.LABEL, CategoryColor.AMBER), Triple(kept.name, kept.icon, kept.color))
        assertEquals(TestCategories.SHOPPING, categories.categories.single { it.id == TestCategories.SHOPPING.id })

        val writes = categories.writes.size
        vm.dismissDialog()
        vm.startRename(TestCategories.SHOPPING.id)
        vm.selectColor(CategoryColor.BLUE)
        vm.dismissDialog()
        runCurrent()
        assertNull(vm.uiState.dialog)
        assertEquals(writes, categories.writes.size, "Cancel writes nothing")
        assertEquals(TestCategories.SHOPPING, categories.categories.single { it.id == TestCategories.SHOPPING.id })
    }

    @Test
    fun choicesAreIgnoredWhileSaving() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        categories.writeGate = gate
        val vm = newViewModel()
        vm.startRename(TestCategories.WORK_TASKS.id)
        vm.selectColor(CategoryColor.SLATE)
        vm.save()
        runCurrent()

        vm.selectIcon(CategoryIcon.EVENT)
        vm.selectColor(CategoryColor.BLUE)
        val saving = vm.uiState.dialog as CategoryDialog.Edit
        assertEquals(CategoryIcon.WORK to CategoryColor.SLATE, saving.icon to saving.color)

        gate.complete(Unit)
        runCurrent()
        assertEquals("slate", categories.categories.single { it.id == TestCategories.WORK_TASKS.id }.colorKey)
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
