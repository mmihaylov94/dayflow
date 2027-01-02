package app.dayflow.planner

import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryPaint
import app.dayflow.task.CategoryUsage
import app.dayflow.task.paint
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

/** The Categories screen's state holder (V2 section 3, AC-CS1 to AC-CS13; post-v2 smoke fixes AC3.1 to AC3.3, AC3.10). */
class CategoriesViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val categories = FakeCategoryOperations(tasks = tasks)

    private fun TestScope.newViewModel() = CategoriesViewModel(categories, backgroundScope).also { runCurrent() }

    private fun CategoriesViewModel.editor(): CategoryEditorState = assertNotNull(uiState.editor, "the editor is open")

    /** Cancel on the editor, confirming "Discard changes?" when it asks. */
    private fun CategoriesViewModel.cancelEditor() {
        requestCloseEditor()
        confirmDiscard()
    }

    @Test
    fun createValidatesLocallyThenStores() = runTest {
        val vm = newViewModel()
        vm.startCreate()

        vm.save()
        assertEquals(CategoryNameError.Blank, vm.editor().error)

        vm.updateName("x".repeat(41))
        assertEquals(CategoryNameError.TooLong, vm.editor().liveError(), "shown while typing")

        vm.updateName("Garden")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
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

        val error = assertIs<CategoryNameError.Duplicate>(vm.editor().error)
        assertEquals("A category named “${TestCategories.WORK_TASKS.name}” already exists.", categoryNameErrorText(error))
    }

    @Test
    fun aFailedSaveKeepsTheEditorWithTheFailure() = runTest {
        val vm = newViewModel()
        categories.writeFailures += IllegalStateException("disk")
        vm.startRename(TestCategories.EVENTS.id)
        vm.updateName("Plans")

        vm.save()
        runCurrent()

        assertEquals(CategoryNameError.SaveFailed, vm.editor().error)
    }

    // Post-v2 smoke fixes: Create and Edit with icon and color (AC3.1 to AC3.3, AC3.10).

    @Test
    fun createDefaultsToLabelAndPlumAndStoresTheChosenIconAndColor() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        val fresh = vm.editor()
        assertEquals(CategoryIcon.LABEL to CategoryColor.PLUM.paint, fresh.icon to fresh.color)

        vm.updateName("Garden")
        vm.selectIcon(CategoryIcon.ECO)
        vm.selectColor(CategoryColor.GREEN.paint)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        val stored = categories.categories.last()
        assertEquals(Triple("Garden", CategoryIcon.ECO, "green"), Triple(stored.name, stored.icon, stored.colorKey))
        assertEquals(listOf("create ${stored.id} Garden"), categories.writes, "one write")
    }

    @Test
    fun editPreselectsTheSavedValuesAndIconOnlyAndColorOnlyEditsSaveOnASeededCategory() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.FITNESS.id)
        val opened = vm.editor()
        assertEquals(CategoryIcon.FITNESS to CategoryColor.PLUM.paint, opened.icon to opened.color)
        assertEquals(CategoryIcon.FITNESS.key to "plum", opened.initialIconKey to opened.initialColorKey)

        vm.selectIcon(CategoryIcon.SPARKLE)
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals("Saved Fitness", vm.uiState.announcement?.text)
        assertEquals(CategoryIcon.SPARKLE, categories.categories.single { it.id == TestCategories.FITNESS.id }.icon)

        vm.startRename(TestCategories.FITNESS.id)
        vm.selectColor(CategoryColor.CORAL.paint)
        vm.save()
        runCurrent()
        val after = categories.categories.single { it.id == TestCategories.FITNESS.id }
        assertEquals(Triple("Fitness", CategoryIcon.SPARKLE, CategoryColor.CORAL.paint), Triple(after.name, after.icon, after.paint))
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
        vm.selectColor(CategoryColor.PLUM.paint)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.announcement)
        assertEquals(before, categories.categories)
    }

    @Test
    fun anUnknownStoredColorSelectsNoSwatchAndIsKeptUntilAColorIsPicked() = runTest {
        categories.setCategories(TestCategories.all.map { if (it.id == TestCategories.EVENTS.id) it.copy(colorKey = "magenta") else it })
        val vm = newViewModel()

        vm.startRename(TestCategories.EVENTS.id)
        val opened = vm.editor()
        assertNull(opened.color, "no swatch is selected")
        assertEquals(CategoryColor.PLUM.paint, opened.shownColor, "it previews as Plum")
        assertEquals("magenta", opened.initialColorKey)

        vm.updateName("Parties")
        vm.selectIcon(CategoryIcon.SPARKLE)
        vm.save()
        runCurrent()
        val renamed = categories.categories.single { it.id == TestCategories.EVENTS.id }
        assertEquals(Triple("Parties", CategoryIcon.SPARKLE, "magenta"), Triple(renamed.name, renamed.icon, renamed.colorKey))
        assertEquals(CategoryColor.PLUM.paint, renamed.paint, "rendered as Plum")

        vm.startRename(TestCategories.EVENTS.id)
        vm.selectColor(CategoryColor.TEAL.paint)
        vm.save()
        runCurrent()
        assertEquals("teal", categories.categories.single { it.id == TestCategories.EVENTS.id }.colorKey)
    }

    /** D-220: a stored custom color is the current choice, is kept by an edit of the name and gives way to a picked color. */
    @Test
    fun aCustomStoredColorIsSelectedAndKeptUntilAnotherIsPicked() = runTest {
        val yellow = CategoryPaint.Custom(0xFFD400)
        categories.setCategories(TestCategories.all.map { if (it.id == TestCategories.EVENTS.id) it.copy(colorKey = "#FFD400") else it })
        val vm = newViewModel()

        vm.startRename(TestCategories.EVENTS.id)
        assertEquals(yellow to yellow, vm.editor().color to vm.editor().shownColor)
        assertFalse(vm.editor().isChanged)
        vm.updateName("Parties")
        vm.save()
        runCurrent()
        assertEquals("#FFD400", categories.categories.single { it.id == TestCategories.EVENTS.id }.colorKey)

        vm.startRename(TestCategories.EVENTS.id)
        vm.selectColor(CategoryColor.TEAL.paint)
        assertTrue(vm.editor().isChanged)
        vm.selectColor(yellow)
        assertFalse(vm.editor().isChanged, "the color it had is no change")
        vm.selectColor(CategoryPaint.Custom(0x3A7BD5))
        vm.save()
        runCurrent()
        assertEquals("#3A7BD5", categories.categories.single { it.id == TestCategories.EVENTS.id }.colorKey)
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
        val opened = vm.editor()
        assertNull(opened.icon, "no icon is selected")
        assertEquals(CategoryIcon.LABEL, opened.shownIcon, "it previews as Label")
        assertEquals("sparkles", opened.initialIconKey)

        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.announcement, "an untouched save is Unchanged and announces nothing")
        assertEquals(before, categories.categories)
        assertEquals(listOf("update events Events - plum"), categories.writes, "no icon is sent")

        vm.startRename(events)
        vm.updateName("Parties")
        vm.selectColor(CategoryColor.CORAL.paint)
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
        vm.selectColor(CategoryColor.AMBER.paint)

        vm.save()
        runCurrent()

        val kept = vm.editor()
        assertEquals(CategoryNameError.SaveFailed, kept.error)
        assertEquals(Triple("Groceries", CategoryIcon.LABEL, CategoryColor.AMBER.paint), Triple(kept.name, kept.icon, kept.color))
        assertEquals(TestCategories.SHOPPING, categories.categories.single { it.id == TestCategories.SHOPPING.id })

        val writes = categories.writes.size
        vm.cancelEditor()
        vm.startRename(TestCategories.SHOPPING.id)
        vm.selectColor(CategoryColor.BLUE.paint)
        vm.cancelEditor()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(writes, categories.writes.size, "Cancel writes nothing")
        assertEquals(TestCategories.SHOPPING, categories.categories.single { it.id == TestCategories.SHOPPING.id })
    }

    @Test
    fun choicesAreIgnoredWhileSaving() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        categories.writeGate = gate
        val vm = newViewModel()
        vm.startRename(TestCategories.WORK_TASKS.id)
        vm.selectColor(CategoryColor.SLATE.paint)
        vm.save()
        runCurrent()

        vm.selectIcon(CategoryIcon.EVENT)
        vm.selectColor(CategoryColor.BLUE.paint)
        val saving = vm.editor()
        assertEquals(CategoryIcon.WORK to CategoryColor.SLATE.paint, saving.icon to saving.color)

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

    // V2.1 (D-187): the full-screen editor's state, discard question, ordered Back and delete from its top bar.

    @Test
    fun theEditorOpensForCreateAndEditAndAnUnchangedEditorClosesAtOnce() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        val create = vm.editor()
        assertNull(create.id)
        assertFalse(create.isChanged, "a fresh Create editor is unchanged")
        vm.requestCloseEditor()
        assertNull(vm.uiState.editor, "Cancel on an unchanged editor closes it at once")

        vm.startRename(TestCategories.FITNESS.id)
        assertEquals(TestCategories.FITNESS.id, vm.editor().id)
        vm.selectColor(CategoryColor.CORAL.paint)
        assertTrue(vm.editor().isChanged)
        vm.selectColor(CategoryColor.PLUM.paint)
        assertFalse(vm.editor().isChanged, "a change put back is unchanged")
        assertTrue(vm.back(), "Back closes the unchanged editor")
        assertNull(vm.uiState.editor)
        assertFalse(vm.back(), "nothing is open, so the caller leaves Categories")
        assertEquals(emptyList(), categories.writes)
    }

    @Test
    fun aChangedEditorAsksToDiscardAndKeepEditingKeepsEveryValue() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.SHOPPING.id)
        vm.updateName("Groceries")
        vm.selectIcon(CategoryIcon.SOUP_KITCHEN)
        vm.selectColor(CategoryColor.MOCHA.paint)

        vm.requestCloseEditor()
        assertTrue(vm.editor().confirmingDiscard)
        vm.updateName("Ignored while the question shows")
        vm.keepEditing()
        val kept = vm.editor()
        assertFalse(kept.confirmingDiscard)
        assertEquals(Triple("Groceries", CategoryIcon.SOUP_KITCHEN, CategoryColor.MOCHA.paint), Triple(kept.name, kept.icon, kept.color))

        // System Back: the question first (as Keep editing), then the editor asks again.
        assertTrue(vm.back())
        assertTrue(vm.editor().confirmingDiscard)
        assertTrue(vm.back())
        assertFalse(vm.editor().confirmingDiscard)
        vm.requestCloseEditor()
        vm.confirmDiscard()
        assertNull(vm.uiState.editor)
        assertEquals(emptyList(), categories.writes, "Discard writes nothing")
        assertEquals(TestCategories.SHOPPING, categories.categories.single { it.id == TestCategories.SHOPPING.id })
    }

    @Test
    fun aCategoryCreatedWithV21KeysStoresThemAndAnUntouchedEditKeepsThem() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        vm.updateName("Cooking")
        vm.selectIcon(CategoryIcon.SOUP_KITCHEN)
        vm.selectColor(CategoryColor.MOCHA.paint)
        vm.save()
        runCurrent()
        val created = categories.categories.last()
        assertEquals("soup_kitchen" to "mocha", created.iconKey to created.colorKey)

        vm.startRename(created.id)
        val opened = vm.editor()
        assertEquals(CategoryIcon.SOUP_KITCHEN to CategoryColor.MOCHA.paint, opened.icon to opened.color)
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        val after = categories.categories.single { it.id == created.id }
        assertEquals("soup_kitchen" to "mocha", after.iconKey to after.colorKey)
    }

    @Test
    fun deletingFromTheEditorRunsTheDeleteFlowAndClosesTheEditor() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        vm.requestDeleteEdited()
        runCurrent()
        assertNull(vm.uiState.dialog, "Create has no delete")

        vm.startRename(TestCategories.EVENTS.id)
        vm.updateName("Parties")
        vm.requestDeleteEdited()
        runCurrent()
        assertIs<CategoryDialog.Delete>(vm.uiState.dialog)
        vm.updateName("Ignored under the dialog")
        // Back closes the dialog first and keeps the edits.
        assertTrue(vm.back())
        assertNull(vm.uiState.dialog)
        assertEquals("Parties", vm.editor().name)

        vm.requestDeleteEdited()
        runCurrent()
        vm.confirmDelete()
        runCurrent()
        assertNull(vm.uiState.dialog)
        assertNull(vm.uiState.editor, "a successful delete of the edited category closes the editor")
        assertEquals("Deleted ${TestCategories.EVENTS.name}.", vm.uiState.message?.text)
        assertTrue(categories.categories.none { it.id == TestCategories.EVENTS.id })
    }

    @Test
    fun deletingAUsedCategoryFromTheEditorNeedsAReplacementAndCancelKeepsTheEditor() = runTest {
        tasks.seed(testTask("a", category = TestCategories.SHOPPING, weekStart = null))
        val vm = newViewModel()
        vm.startRename(TestCategories.SHOPPING.id)
        vm.selectColor(CategoryColor.ROSE.paint)
        vm.requestDeleteEdited()
        runCurrent()
        assertTrue(assertIs<CategoryDialog.Delete>(vm.uiState.dialog).usage.isUsed)
        vm.dismissDialog()
        assertEquals(CategoryColor.ROSE.paint, vm.editor().color, "Cancel returns to the editor with its edits")

        vm.requestDeleteEdited()
        runCurrent()
        vm.selectReplacement(TestCategories.RANDOM.id)
        vm.confirmDelete()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertTrue(tasks.tasks.all { it.categoryId == TestCategories.RANDOM.id })
    }

    @Test
    fun deletingTheLastCategoryFromTheEditorShowsLastCategoryOverIt() = runTest {
        categories.setCategories(listOf(TestCategories.WORK_TASKS))
        val vm = newViewModel()
        vm.startRename(TestCategories.WORK_TASKS.id)
        vm.requestDeleteEdited()
        assertEquals(CategoryDialog.LastCategory, vm.uiState.dialog)
        assertTrue(vm.back())
        assertNull(vm.uiState.dialog)
        assertEquals(TestCategories.WORK_TASKS.id, vm.editor().id, "the editor stays open")
    }

    @Test
    fun theEditorClosesWhenItsCategoryIsDeletedElsewhere() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.EVENTS.id)
        categories.setCategories(TestCategories.all.filter { it.id != TestCategories.EVENTS.id })
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(PlannerText.CATEGORY_GONE_SHORT, vm.uiState.message?.text)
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
