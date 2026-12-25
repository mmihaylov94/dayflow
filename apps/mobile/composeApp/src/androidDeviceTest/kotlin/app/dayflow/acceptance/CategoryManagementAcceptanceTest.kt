package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsActions
import kotlin.math.abs
import app.dayflow.planner.ReorderLifted
import app.dayflow.planner.CategoryIconKey
import app.dayflow.planner.CategoryColorKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.up
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.down
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.advanceEventTime
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.CategoryText
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Category management on a device (V2 section 3, AC-CS1 to AC-CS13): Profile opens Categories; create validates; rename;
 * the handle drag and the Move up and Move down accessibility actions reorder; delete asks for a replacement when used.
 */
@RunWith(AndroidJUnit4::class)
class CategoryManagementAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val fake = FakeTaskOperations()
    private val categories = FakeCategoryOperations(tasks = fake)
    private val week = currentWeek()

    private fun openCategories() {
        rule.startApp(fake, categories, FakePlannerPreferences())
        rule.waitForIdle()
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_CATEGORIES).assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
    }

    private fun row(id: CategoryId) = rule.onNodeWithTag(PlannerTestTags.categoryRow(id))

    private fun SemanticsNodeInteraction.perform(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnUiThread { action.action() }
        rule.waitForIdle()
    }

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    /** [text] on the full-screen category editor (V2.1, D-187), which replaced the Create/Edit dialog. */
    private fun inEditor(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(PlannerTestTags.CATEGORY_EDITOR)))

    private fun nameField() = rule.onNodeWithTag(PlannerTestTags.CATEGORY_NAME_FIELD)

    private fun choice(name: String) =
        rule.onNode(isSelectable() and hasContentDescription(name) and hasAnyAncestor(hasTestTag(PlannerTestTags.CATEGORY_EDITOR)))

    /** Scrolls the editor's one column to the choice named [name] and taps it. */
    private fun pick(name: String) {
        choice(name).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun radios() = rule.onAllNodes(
        isSelectable() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and
            hasAnyAncestor(hasTestTag(PlannerTestTags.CATEGORY_EDITOR)),
    )

    private fun previewKeys(): Pair<String?, String?> {
        val config = rule.onNodeWithTag(PlannerTestTags.CATEGORY_EDITOR_PREVIEW).fetchSemanticsNode().config
        return config.getOrNull(CategoryIconKey) to config.getOrNull(CategoryColorKey)
    }

    private fun assertChosen(icon: CategoryIcon?, color: CategoryColor?) {
        CategoryIcon.entries.forEach {
            val node = choice(CategoryText.iconName(it))
            if (it == icon) node.assertIsSelected() else node.assertIsNotSelected()
        }
        CategoryColor.entries.forEach {
            val node = choice(CategoryText.colorName(it))
            if (it == color) node.assertIsSelected() else node.assertIsNotSelected()
        }
    }

    private fun openEdit(id: CategoryId) {
        row(id).perform(CategoryText.EDIT)
        inEditor(CategoryText.EDIT_CATEGORY).assertExists()
    }

    /** The superseded menu label; a literal because the production constant is being removed. */
    private val OLD_RENAME_LABEL = "Rename"

    private val tealLeaf = Category(CategoryId("garden"), "Garden", CategoryIcon.ECO, 0, CategoryColor.TEAL.key)
    private val unknownColored = Category(CategoryId("odd"), "Odd", CategoryIcon.EVENT, 0, "chartreuse")

    private fun exists(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun profileOpensCategoriesWithEverySeededRow() {
        openCategories()

        TestCategories.all.forEach { row(it.id).assertExists() }
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).assertExists()
        captureScreen("categories-list")
    }

    @Test
    fun createValidatesBlankAndDuplicateThenAddsTheCategory() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()
        inEditor(CategoryText.CREATE_CATEGORY).assertExists()

        inEditor(PlannerText.CREATE).performClick()
        rule.waitForIdle()
        inEditor(PlannerText.CATEGORY_NAME_BLANK).assertExists()

        nameField().performTextInput("fitness")
        inEditor(PlannerText.CREATE).performClick()
        rule.waitForIdle()
        inEditor(PlannerText.categoryNameDuplicate("Fitness")).assertExists()
        captureScreen("categories-duplicate")

        nameField().performTextClearance()
        nameField().performTextInput("Garden")
        inEditor(PlannerText.CREATE).performClick()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
        assertEquals("Garden", categories.categories.last().name)
        assertTrue(exists("Garden"))
    }

    @Test
    fun aNameOverFortyCharactersShowsTheTooLongError() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()

        nameField().performTextInput("x".repeat(41))
        rule.waitForIdle()

        inEditor(PlannerText.CATEGORY_NAME_TOO_LONG).assertExists()
    }

    @Test
    fun editingTheNameChangesItAndKeepsTheOrder() {
        openCategories()

        row(TestCategories.EVENTS.id).perform(CategoryText.EDIT)
        inEditor(CategoryText.EDIT_CATEGORY).assertExists()
        nameField().performTextClearance()
        nameField().performTextInput("Parties")
        inEditor(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        assertEquals("Parties", categories.categories.single { it.id == TestCategories.EVENTS.id }.name)
        assertEquals(TestCategories.EVENTS.id, categories.categories[3].id)
        assertTrue(exists("Parties"))
    }

    @Test
    fun moveUpAndMoveDownAreAccessibilityActionsOnTheHandleAndTheRow() {
        openCategories()
        val handle = rule.onNodeWithTag(PlannerTestTags.categoryHandle(TestCategories.SHOPPING.id))
        val labels = handle.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertTrue(PlannerText.MOVE_UP in labels && PlannerText.MOVE_DOWN in labels, "handle actions: $labels")
        assertEquals(PlannerText.reorderCategory("Shopping"), handle.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())

        handle.perform(PlannerText.MOVE_UP)
        assertEquals(TestCategories.SHOPPING.id, categories.categories[3].id)

        row(TestCategories.SHOPPING.id).perform(PlannerText.MOVE_DOWN)
        assertEquals(TestCategories.SHOPPING.id, categories.categories[4].id)
    }

    @Test
    fun theFirstRowOffersNoMoveUpAndTheLastNoMoveDown() {
        openCategories()

        val first = row(TestCategories.WORK_TASKS.id).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        val last = row(TestCategories.RANDOM.id).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }

        assertTrue(PlannerText.MOVE_UP !in first && PlannerText.MOVE_DOWN in first, "first: $first")
        assertTrue(PlannerText.MOVE_DOWN !in last && PlannerText.MOVE_UP in last, "last: $last")
    }

    @Test
    fun draggingTheHandleDownReordersTheCategory() {
        openCategories()
        val rowHeight = row(TestCategories.WORK_TASKS.id).fetchSemanticsNode().size.height

        rule.onNodeWithTag(PlannerTestTags.categoryHandle(TestCategories.WORK_TASKS.id)).performTouchInput {
            swipeDown(startY = centerY, endY = centerY + rowHeight * 1.6f, durationMillis = 600)
        }
        rule.waitForIdle()

        assertTrue(categories.categories.indexOfFirst { it.id == TestCategories.WORK_TASKS.id } >= 1, "the first category moved down")
        captureScreen("categories-dragged")
    }

    @Test
    fun deletingAnUnusedCategoryAsksOnceAndRemovesIt() {
        openCategories()

        row(TestCategories.SHOPPING.id).perform(PlannerText.DELETE)
        inDialog(PlannerText.deleteCategoryTitle("Shopping")).assertExists()
        inDialog(PlannerText.DELETE).performClick()
        rule.waitForIdle()

        assertTrue(categories.categories.none { it.id == TestCategories.SHOPPING.id })
        row(TestCategories.SHOPPING.id).assertDoesNotExist()
    }

    @Test
    fun deletingAUsedCategoryNeedsAReplacementAndMovesItsTasks() {
        fake.seed(
            testTask("a", category = TestCategories.EVENTS, weekStart = week),
            testTask("b", category = TestCategories.EVENTS, weekStart = null),
        )
        openCategories()

        row(TestCategories.EVENTS.id).perform(PlannerText.DELETE)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("2 tasks", substring = true).fetchSemanticsNodes().isNotEmpty(), "the impact is listed")
        inDialog(PlannerText.MOVE_AND_DELETE).assertIsNotEnabled()
        captureScreen("categories-delete-used")

        inDialog(TestCategories.FITNESS.name).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.MOVE_AND_DELETE).assertIsEnabled().performClick()
        rule.waitForIdle()

        assertTrue(categories.categories.none { it.id == TestCategories.EVENTS.id })
        assertTrue(fake.tasks.all { it.categoryId == TestCategories.FITNESS.id })
    }

    @Test
    fun theLastCategoryCannotBeDeleted() {
        categories.setCategories(listOf(TestCategories.WORK_TASKS))
        openCategories()

        row(TestCategories.WORK_TASKS.id).perform(PlannerText.DELETE)
        rule.waitForIdle()

        inDialog(PlannerText.KEEP_ONE_CATEGORY).assertExists()
        assertEquals(1, categories.categories.size)
    }

    // Post-v2 smoke fixes (AC3.1 to AC3.3, AC3.10): the Create and Edit dialog's icon and color choices.

    @Test
    fun theRowActionsOfferEditAndNoRename() {
        openCategories()

        val labels = row(TestCategories.EVENTS.id).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertTrue(CategoryText.EDIT in labels, "actions: $labels")
        assertTrue(OLD_RENAME_LABEL !in labels, "no Rename action: $labels")
    }

    @Test
    fun theRowMenuItemIsEditAndOpensTheEditEditor() {
        openCategories()

        rule.onNodeWithContentDescription(PlannerText.categoryActions(TestCategories.EVENTS.name)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(OLD_RENAME_LABEL).assertDoesNotExist()
        rule.onNodeWithText(CategoryText.EDIT).performClick()
        rule.waitForIdle()

        inEditor(CategoryText.EDIT_CATEGORY).assertExists()
        captureScreen("categories-edit-editor")
    }

    @Test
    fun theCreateEditorOffersNinetySixIconsAndThirtyTwoColorsDefaultingToLabelAndPlum() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()

        inEditor(CategoryText.CREATE_CATEGORY).assertExists()
        inEditor(CategoryText.ICON).assertExists()
        inEditor(CategoryText.COLOR).assertExists()
        // The editor's single column composes every choice, so the count holds however far it is scrolled.
        radios().assertCountEquals(CategoryIcon.entries.size + CategoryColor.entries.size)
        assertEquals(96, CategoryIcon.entries.size)
        assertEquals(32, CategoryColor.entries.size)
        assertChosen(CategoryIcon.LABEL, CategoryColor.PLUM)
        rule.onNodeWithTag(PlannerTestTags.categoryIconOption(CategoryIcon.PUBLIC.key)).performScrollTo().assertIsDisplayed()
        captureScreen("categories-create-editor")
    }

    @Test
    fun createSavesTheChosenIconAndColor() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()

        nameField().performTextInput("Briefcase club")
        pick(CategoryText.iconName(CategoryIcon.WORK))
        pick(CategoryText.colorName(CategoryColor.CORAL))
        rule.waitForIdle()
        assertChosen(CategoryIcon.WORK, CategoryColor.CORAL)
        inEditor(PlannerText.CREATE).performClick()
        rule.waitForIdle()

        val created = categories.categories.last()
        assertEquals("Briefcase club", created.name)
        assertEquals(CategoryIcon.WORK, created.icon)
        assertEquals(CategoryColor.CORAL.key, created.colorKey)
    }

    @Test
    fun theEditDialogPreselectsTheSavedIconAndColor() {
        categories.setCategories(listOf(tealLeaf, TestCategories.FITNESS))
        openCategories()

        openEdit(tealLeaf.id)

        assertChosen(CategoryIcon.ECO, CategoryColor.TEAL)
        assertEquals("Garden", nameField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun anIconOnlyEditPersistsAndKeepsTheColorAfterReopening() {
        categories.setCategories(listOf(tealLeaf, TestCategories.FITNESS))
        openCategories()

        openEdit(tealLeaf.id)
        pick(CategoryText.iconName(CategoryIcon.SHOPPING))
        inEditor(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        val saved = categories.categories.single { it.id == tealLeaf.id }
        assertEquals(CategoryIcon.SHOPPING, saved.icon)
        assertEquals(CategoryColor.TEAL.key, saved.colorKey, "the color is untouched")
        assertEquals("Garden", saved.name)
        openEdit(tealLeaf.id)
        assertChosen(CategoryIcon.SHOPPING, CategoryColor.TEAL)
    }

    @Test
    fun aColorOnlyEditPersistsAndKeepsTheIconAfterReopening() {
        categories.setCategories(listOf(tealLeaf, TestCategories.FITNESS))
        openCategories()

        openEdit(tealLeaf.id)
        pick(CategoryText.colorName(CategoryColor.VIOLET))
        inEditor(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        val saved = categories.categories.single { it.id == tealLeaf.id }
        assertEquals(CategoryColor.VIOLET.key, saved.colorKey)
        assertEquals(CategoryIcon.ECO, saved.icon, "the icon is untouched")
        openEdit(tealLeaf.id)
        assertChosen(CategoryIcon.ECO, CategoryColor.VIOLET)
    }

    @Test
    fun cancellingAnEditWritesNothing() {
        categories.setCategories(listOf(tealLeaf, TestCategories.FITNESS))
        openCategories()
        val before = categories.categories
        val writesBefore = categories.writes.toList()

        openEdit(tealLeaf.id)
        nameField().performTextClearance()
        nameField().performTextInput("Changed")
        pick(CategoryText.iconName(CategoryIcon.SPARKLE))
        pick(CategoryText.colorName(CategoryColor.AMBER))
        inEditor(PlannerText.CANCEL).performClick()
        rule.waitForIdle()
        // A changed editor asks first (V2.1, D-187); Discard closes it.
        inDialog(PlannerText.DISCARD).performClick()
        rule.waitForIdle()

        assertEquals(before, categories.categories, "the catalog is unchanged")
        assertEquals(writesBefore, categories.writes.toList(), "no write was attempted")
        assertTrue(exists("Garden") && !exists("Changed"))
    }

    @Test
    fun anUnknownStoredColorSelectsNoSwatchAndIsKeptUntilAColorIsPicked() {
        categories.setCategories(listOf(unknownColored, TestCategories.FITNESS))
        openCategories()

        openEdit(unknownColored.id)
        assertChosen(CategoryIcon.EVENT, null)
        // "None selected" is hidden from accessibility (as in the prototype); the unselected swatches and the help show it.
        inEditor(CategoryText.UNKNOWN_COLOR_HELP).assertExists()
        pick(CategoryText.iconName(CategoryIcon.FITNESS))
        inEditor(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        assertEquals("chartreuse", categories.categories.single { it.id == unknownColored.id }.colorKey, "kept")

        openEdit(unknownColored.id)
        pick(CategoryText.colorName(CategoryColor.BLUE))
        inEditor(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        assertEquals(CategoryColor.BLUE.key, categories.categories.single { it.id == unknownColored.id }.colorKey, "replaced")
    }

    @Test
    fun anEditWithABlankNameShowsTheErrorAndKeepsTheChosenIconAndColor() {
        openCategories()

        openEdit(TestCategories.EVENTS.id)
        nameField().performTextClearance()
        pick(CategoryText.iconName(CategoryIcon.SPARKLE))
        pick(CategoryText.colorName(CategoryColor.SLATE))
        inEditor(PlannerText.SAVE).performClick()
        rule.waitForIdle()

        inEditor(PlannerText.CATEGORY_NAME_BLANK).assertExists()
        assertChosen(CategoryIcon.SPARKLE, CategoryColor.SLATE)
        assertEquals(CategoryIcon.EVENT, categories.categories.single { it.id == TestCategories.EVENTS.id }.icon)
    }

    // V2.1 (D-187 to D-189): the full-screen editor's preview, discard question, Back and top-bar delete.

    @Test
    fun createWithV21KeysUpdatesThePreviewOnEachTapAndStoresThem() {
        openCategories()
        rule.onNodeWithContentDescription(PlannerText.ADD_CATEGORY).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.EDITOR_DELETE).assertDoesNotExist()
        assertEquals("label" to "plum", previewKeys())

        nameField().performTextInput("Cooking")
        pick(CategoryText.colorName(CategoryColor.MOCHA))
        assertEquals("label" to "mocha", previewKeys())
        pick(CategoryText.iconName(CategoryIcon.SOUP_KITCHEN))
        assertEquals("soup_kitchen" to "mocha", previewKeys())
        assertChosen(CategoryIcon.SOUP_KITCHEN, CategoryColor.MOCHA)
        inEditor(PlannerText.CREATE).performClick()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
        val created = categories.categories.last()
        assertEquals(Triple("Cooking", "soup_kitchen", "mocha"), Triple(created.name, created.iconKey, created.colorKey))
    }

    @Test
    fun backOnAChangedEditorAsksToDiscardAndKeepEditingKeepsTheEdits() {
        openCategories()
        openEdit(TestCategories.EVENTS.id)
        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()

        openEdit(TestCategories.EVENTS.id)
        pick(CategoryText.colorName(CategoryColor.ROSE))
        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.DISCARD_TITLE).assertExists()
        inDialog(PlannerText.KEEP_EDITING).performClick()
        rule.waitForIdle()
        assertChosen(CategoryIcon.EVENT, CategoryColor.ROSE)
        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.DISCARD).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
        assertTrue(categories.writes.isEmpty(), "nothing was written")
    }

    @Test
    fun theEditorsTopBarDeleteRunsTheDeleteFlowOverTheEditor() {
        fake.seed(testTask("used", category = TestCategories.SHOPPING, weekStart = week))
        openCategories()
        openEdit(TestCategories.SHOPPING.id)
        nameField().performTextClearance()
        nameField().performTextInput("Groceries")
        rule.onNodeWithTag(PlannerTestTags.EDITOR_DELETE).assertContentDescriptionEquals(CategoryText.DELETE_CATEGORY).performClick()
        rule.waitForIdle()
        inDialog(PlannerText.deleteCategoryTitle(TestCategories.SHOPPING.name)).assertExists()
        inDialog(PlannerText.CANCEL).performClick()
        rule.waitForIdle()
        assertEquals("Groceries", nameField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text, "edits kept")

        rule.onNodeWithTag(PlannerTestTags.EDITOR_DELETE).performClick()
        rule.waitForIdle()
        inDialog(TestCategories.RANDOM.name).performClick()
        inDialog(PlannerText.MOVE_AND_DELETE).assertIsEnabled().performClick()
        rule.waitForIdle()

        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_EDITOR).assertDoesNotExist()
        assertTrue(categories.categories.none { it.id == TestCategories.SHOPPING.id })
        assertEquals(TestCategories.RANDOM.id, fake.tasks.single().categoryId)
    }

    // Post-v2 smoke fixes change 4 (AC4.1 to AC4.7, AC3.4): the held drag on the real pointer path, injected on the list.

    private val list get() = rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST)

    private fun handleNode(id: CategoryId) = rule.onNodeWithTag(PlannerTestTags.categoryHandle(id))

    private fun isLifted(id: CategoryId): Boolean = handleNode(id).fetchSemanticsNode().config.getOrNull(ReorderLifted) == true

    private fun slotCount() = rule.onAllNodesWithTag(PlannerTestTags.CATEGORY_DROP_SLOT).fetchSemanticsNodes().size

    private fun moveCalls() = categories.writes.count { it.startsWith("move ") }

    private fun centreY(id: CategoryId) = row(id).windowBounds().center.y

    /** The stored order as the screen shows it: the ids of the displayed rows from top to bottom. */
    private fun shownOrder(ids: List<CategoryId>): List<CategoryId> = ids.filter {
        rule.onAllNodesWithTag(PlannerTestTags.categoryRow(it)).fetchSemanticsNodes().isNotEmpty()
    }.sortedBy { centreY(it) }

    /** Puts a finger down on the handle (injected through the list, whose own bounds do not move) and returns the point. */
    private fun grab(id: CategoryId): Offset {
        val point = list.localOf(handleNode(id).windowBounds().center)
        list.performTouchInput { down(point) }
        rule.waitForIdle()
        return point
    }

    private fun dragTo(from: Offset, to: Offset, steps: Int = 14) {
        list.performTouchInput {
            for (step in 1..steps) moveTo(from + (to - from) * (step / steps.toFloat()))
        }
        rule.waitForIdle()
    }

    private fun release() {
        list.performTouchInput { up() }
        rule.waitForIdle()
    }

    /** Back to Profile (Categories opens from there), then Categories again: the list is read from the catalog anew. */
    private fun leaveAndReopenCategories() {
        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_CATEGORIES).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_LIST).assertExists()
    }

    private fun rowHeight() = row(TestCategories.WORK_TASKS.id).fetchSemanticsNode().size.height.toFloat()

    @Test
    fun aHeldDragLiftsTheRowAndShowsOneInsertionSlotAtTheDropPositionBeforeRelease() {
        openCategories()
        val work = TestCategories.WORK_TASKS.id
        val rowCentres = TestCategories.all.map { centreY(it.id) }

        val from = grab(work)
        dragTo(from, from + Offset(0f, rowHeight() * 1.6f))

        assertTrue(isLifted(work), "the handle reports the lift")
        assertEquals(1, slotCount(), "exactly one insertion slot while dragging")
        val slot = rule.onNodeWithTag(PlannerTestTags.CATEGORY_DROP_SLOT).windowBounds().center.y
        val slotIndex = rowCentres.indices.minBy { abs(rowCentres[it] - slot) }
        assertTrue(slotIndex >= 1, "the slot moved down from the first place: $slot vs $rowCentres")
        assertTrue(abs(slot - rowCentres[slotIndex]) < rowHeight() / 2, "the slot ($slot) is at row $slotIndex's place")
        assertEquals(0, moveCalls(), "nothing is written before release")
        captureScreen("categories-drag-lifted")

        release()

        assertEquals(0, slotCount(), "the slot is gone after the drop")
        assertEquals(1, moveCalls(), "exactly one move call for the drop")
        val stored = categories.categories.map { it.id }
        assertEquals(slotIndex, stored.indexOf(work), "the drop lands where the slot was")
        assertEquals(stored, shownOrder(stored), "the screen shows the stored order")
    }

    @Test
    fun theDropPersistsWhenTheScreenIsLeftAndReopened() {
        openCategories()
        val work = TestCategories.WORK_TASKS.id

        val from = grab(work)
        dragTo(from, from + Offset(0f, rowHeight() * 1.6f))
        release()
        val stored = categories.categories.map { it.id }
        leaveAndReopenCategories()

        assertEquals(stored, shownOrder(stored), "the reopened screen keeps the dropped order")
        assertEquals(1, moveCalls())
    }

    @Test
    fun aDragThatEndsWhereItStartedWritesNothing() {
        openCategories()
        val work = TestCategories.WORK_TASKS.id
        val before = categories.categories.map { it.id }

        val from = grab(work)
        val away = from + Offset(0f, rowHeight() * 1.6f)
        dragTo(from, away)
        dragTo(away, from)
        assertEquals(1, slotCount(), "the slot shows while the finger is still down")
        release()

        assertEquals(0, moveCalls(), "an unchanged drop does not call move")
        assertEquals(before, categories.categories.map { it.id })
        assertEquals(0, slotCount())
    }

    @Test
    fun aDragShorterThanAHalfRowWritesNothing() {
        openCategories()
        val before = categories.categories.map { it.id }

        val from = grab(TestCategories.PERSONAL_DEVELOPMENT.id)
        dragTo(from, from + Offset(0f, rowHeight() * 0.3f))
        release()

        assertEquals(0, moveCalls())
        assertEquals(before, categories.categories.map { it.id })
    }

    @Test
    fun aCancelledDragRestoresTheOrderAndWritesNothing() {
        openCategories()
        val work = TestCategories.WORK_TASKS.id
        val before = categories.categories.map { it.id }

        val from = grab(work)
        dragTo(from, from + Offset(0f, rowHeight() * 1.6f))
        assertEquals(1, slotCount())
        list.performTouchInput { cancel() }
        rule.waitForIdle()

        assertEquals(0, slotCount(), "the slot is gone")
        assertEquals(0, moveCalls())
        assertEquals(before, categories.categories.map { it.id })
        assertEquals(before, shownOrder(before), "the rows are back in the stored order")
        assertTrue(!isLifted(work))
    }

    @Test
    fun aSecondPointerCancelsTheDragAndRestoresTheOrder() {
        openCategories()
        val work = TestCategories.WORK_TASKS.id
        val before = categories.categories.map { it.id }

        val from = grab(work)
        dragTo(from, from + Offset(0f, rowHeight() * 1.6f))
        list.performTouchInput {
            advanceEventTime(100)
            down(1, from + Offset(300f, 0f))
            advanceEventTime(100)
            up(1)
            up(0)
        }
        rule.waitForIdle()

        assertEquals(0, slotCount())
        assertEquals(0, moveCalls(), "no move is written for a cancelled drag")
        assertEquals(before, categories.categories.map { it.id })
        assertEquals(before, shownOrder(before))
    }

    @Test
    fun theRowIconIsTintedWithItsCategoryColorOnTheCategoriesScreen() {
        categories.setCategories(
            TestCategories.all.map {
                when (it.id) {
                    TestCategories.WORK_TASKS.id -> it.copy(colorKey = CategoryColor.BLUE.key)
                    TestCategories.EVENTS.id -> it.copy(colorKey = "chartreuse")
                    else -> it
                }
            },
        )
        openCategories()

        fun icon(id: CategoryId) = rule.onNodeWithTag(PlannerTestTags.categoryRowIcon(id), useUnmergedTree = true).fetchSemanticsNode().config
        assertEquals(CategoryColor.BLUE.key, icon(TestCategories.WORK_TASKS.id)[CategoryColorKey])
        assertEquals(TestCategories.WORK_TASKS.icon.key, icon(TestCategories.WORK_TASKS.id)[CategoryIconKey])
        assertEquals(CategoryColor.PLUM.key, icon(TestCategories.FITNESS.id)[CategoryColorKey])
        assertEquals(CategoryColor.PLUM.key, icon(TestCategories.EVENTS.id)[CategoryColorKey], "an unknown key reads as Plum")
    }

    @Test
    fun moveDownStillMovesTheRowAndAnnouncesTheNewPosition() {
        openCategories()

        row(TestCategories.WORK_TASKS.id).perform(PlannerText.MOVE_DOWN)

        assertEquals(1, categories.categories.indexOfFirst { it.id == TestCategories.WORK_TASKS.id })
        val expected = PlannerText.categoryMoved(TestCategories.WORK_TASKS.name, 2, TestCategories.all.size)
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasContentDescription(expected) or hasText(expected)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * The preview index of the insertion slot: the first composed other row's index in [others] plus the other composed
     * rows whose centre is above the slot (the composed rows are contiguous, so the count is the slot's place).
     */
    private fun slotIndexAmong(others: List<CategoryId>): Int {
        val slot = rule.onNodeWithTag(PlannerTestTags.CATEGORY_DROP_SLOT).windowBounds().center.y
        val composed = others.filter { rule.onAllNodesWithTag(PlannerTestTags.categoryRow(it)).fetchSemanticsNodes().isNotEmpty() }
        return others.indexOf(composed.first()) + composed.count { centreY(it) < slot }
    }

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun twentyCategoriesAt200PercentAutoScrollDownThenBackToTheMiddleInOneDragWithoutCancelling() {
        val many = (1..20).map { Category(CategoryId("c%02d".format(it)), "Category %02d".format(it), CategoryIcon.LABEL, it - 1) }
        categories.setCategories(many)
        openCategories()
        assertEquals(2f, rule.activity.resources.configuration.fontScale, "the font scale is forced")
        val last = many.last().id
        val dragged = many[9].id
        val others = many.map { it.id }.filter { it != dragged }
        list.performScrollToNode(hasTestTag(PlannerTestTags.categoryRow(dragged)))
        rule.waitForIdle()
        val bounds = list.windowBounds()
        val height = bounds.bottom - bounds.top

        val from = grab(dragged)
        // Down into the bottom edge zone and hold: the list scrolls under the finger.
        list.performTouchInput {
            val target = Offset(from.x, height - 24.dp.toPx())
            for (step in 1..14) moveTo(from + (target - from) * (step / 14f))
            repeat(16) {
                advanceEventTime(250)
                moveTo(target + Offset(0f, if (it % 2 == 0) 1f else -1f))
            }
        }
        rule.waitUntil(5_000) { isLifted(dragged) }
        assertTrue(isLifted(dragged), "the drag was not cancelled by the auto-scroll down")
        assertEquals(1, slotCount())
        row(last).assertIsDisplayed()
        assertEquals(0, moveCalls(), "no write while dragging")

        // Reverse in the same drag to the middle of the list (away from both edge zones) and hold there.
        list.performTouchInput {
            val here = Offset(from.x, height - 24.dp.toPx())
            val middle = Offset(from.x, height / 2f)
            for (step in 1..14) moveTo(here + (middle - here) * (step / 14f))
            repeat(8) {
                advanceEventTime(250)
                moveTo(middle + Offset(0f, if (it % 2 == 0) 1f else -1f))
            }
        }
        rule.waitUntil(5_000) { isLifted(dragged) }
        assertTrue(isLifted(dragged), "the drag was not cancelled after reversing")
        assertEquals(1, slotCount())
        val previewIndex = slotIndexAmong(others)

        release()

        val stored = categories.categories.map { it.id }
        assertEquals(previewIndex, stored.indexOf(dragged), "the stored index equals the preview index recorded before release")
        assertEquals(if (previewIndex == 9) 0 else 1, moveCalls(), "one move exactly when the order changed")
        assertEquals(0, slotCount())

        leaveAndReopenCategories()
        val reopened = stored.filter { rule.onAllNodesWithTag(PlannerTestTags.categoryRow(it)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(reopened, shownOrder(reopened), "the reopened list keeps the stored order")
        assertEquals(stored, categories.categories.map { it.id })
        captureScreen("categories-20-200pct-dragged")
    }
}
