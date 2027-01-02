package app.dayflow.planner

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryPaint
import app.dayflow.task.Hsv
import app.dayflow.task.hsvToRgb
import app.dayflow.task.paint
import app.dayflow.task.rgbToHsv
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The category editor's icon and color dialogs in the ViewModel (D-220). */
class CategoryPickerTest {

    private val yellow = CategoryPaint.Custom(0xFFD400)
    private val odd = Category(CategoryId("odd"), "Odd", CategoryIcon.LABEL, 0, "chartreuse", "unicorn")
    private val sunny = Category(CategoryId("sunny"), "Sunny", CategoryIcon.WB_SUNNY, 1, yellow.key)
    private val coral = Category(CategoryId("coral"), "Reef", CategoryIcon.POOL, 2, CategoryColor.CORAL.key)
    private val teal = Category(CategoryId("garden"), "Garden", CategoryIcon.ECO, 3, CategoryColor.TEAL.key)
    private val categories = FakeCategoryOperations(listOf(odd, sunny, coral, teal))

    private fun TestScope.newViewModel() = CategoriesViewModel(categories, backgroundScope).also { runCurrent() }

    private fun TestScope.editing(category: Category) = newViewModel().apply { startRename(category.id) }

    private fun CategoriesViewModel.editor() = assertNotNull(uiState.editor, "the editor is open")

    private fun CategoriesViewModel.colors() = assertIs<CategoryPicker.Colors>(editor().picker)

    private fun CategoriesViewModel.icons() = assertIs<CategoryPicker.Icons>(editor().picker)

    private fun stored(category: Category) = categories.categories.single { it.id == category.id }

    private fun TestScope.saved(vm: CategoriesViewModel, category: Category): Category {
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        return stored(category)
    }

    @Test
    fun theTenPresetsAreNamedColorsWithPlumFirst() {
        assertEquals(
            listOf("plum", "red", "orange", "amber", "green", "teal", "blue", "indigo", "violet", "pink"),
            CategoryPaint.PRESETS.map { it.key },
        )
    }

    @Test
    fun aPickedIconReachesTheEditorOnlyWithApply() = runTest {
        val vm = editing(teal)
        vm.openIconPicker()
        assertEquals(CategoryPicker.Icons(CategoryIcon.ECO), vm.icons())

        vm.searchIcons("dog")
        vm.chooseIcon(CategoryIcon.PETS)
        assertEquals(CategoryPicker.Icons(CategoryIcon.PETS, "dog"), vm.icons())
        assertEquals(CategoryIcon.ECO, vm.editor().icon)
        assertFalse(vm.editor().isChanged, "an unconfirmed pick is no change of the category")

        vm.applyPicker()
        assertNull(vm.editor().picker)
        assertEquals(CategoryIcon.PETS, vm.editor().icon)
        assertEquals(emptyList(), categories.writes, "Apply changes only the draft")
        assertEquals("pets" to "teal", saved(vm, teal).let { it.iconKey to it.colorKey })
    }

    @Test
    fun cancelAndBackLeaveTheDraftAlone() = runTest {
        val vm = editing(teal)
        for (close in listOf<() -> Unit>(vm::dismissPicker, { assertTrue(vm.back()) })) {
            vm.openColorPicker()
            vm.chooseColor(CategoryColor.RED)
            close()
            assertNull(vm.editor().picker)
            assertEquals(CategoryColor.TEAL.paint, vm.editor().color)
            vm.openIconPicker()
            vm.chooseIcon(CategoryIcon.PETS)
            close()
            assertNull(vm.editor().picker)
            assertEquals(CategoryIcon.ECO, vm.editor().icon)
        }
        vm.openColorPicker()
        assertEquals(CategoryPicker.Colors(CategoryColor.TEAL.paint), vm.colors(), "the next opening starts from the draft again")
        vm.dismissPicker()
        assertTrue(vm.back(), "the next Back closes the unchanged editor")
        assertNull(vm.uiState.editor)
        assertEquals(emptyList(), categories.writes)
    }

    @Test
    fun onlyTheDialogTakesInputWhileItIsOpen() = runTest {
        val vm = editing(teal)
        vm.openColorPicker()
        vm.updateName("Other")
        vm.openIconPicker()
        vm.chooseIcon(CategoryIcon.PETS)
        vm.searchIcons("dog")
        vm.requestCloseEditor()
        vm.requestDeleteEdited()
        vm.save()
        runCurrent()

        assertEquals("Garden", vm.editor().name)
        assertIs<CategoryPicker.Colors>(vm.editor().picker)
        assertFalse(vm.editor().confirmingDiscard)
        assertNull(vm.uiState.dialog)
        assertEquals(emptyList(), categories.writes)
    }

    @Test
    fun aPresetIsStoredByItsNameAndAMixByItsCode() = runTest {
        val vm = editing(teal)
        vm.openColorPicker()
        vm.mixColor(Hsv(210.0, 0.5, 0.8))
        assertEquals(CategoryPicker.Colors(CategoryPaint.Custom(0x6699CC), Hsv(210.0, 0.5, 0.8), "#6699CC"), vm.colors())
        vm.chooseColor(CategoryColor.BLUE)
        assertEquals(CategoryPicker.Colors(CategoryColor.BLUE.paint), vm.colors(), "the code field is empty again")
        vm.applyPicker()
        assertEquals("blue", saved(vm, teal).colorKey)

        vm.startRename(teal.id)
        vm.openColorPicker()
        vm.mixColor(Hsv(210.0, 0.5, 0.8))
        vm.applyPicker()
        assertEquals("#6699CC", saved(vm, teal).colorKey)
    }

    @Test
    fun anUntouchedColorDialogChangesNothingWhateverColorIsStored() = runTest {
        for (category in listOf(odd, sunny, coral, teal)) {
            val vm = editing(category)
            val before = vm.editor()
            vm.openColorPicker()
            assertEquals(before.color, vm.colors().chosen)
            vm.applyPicker()
            vm.openIconPicker()
            vm.applyPicker()
            assertEquals(before, vm.editor(), category.name)
            assertFalse(vm.editor().isChanged)
            vm.updateName(category.name + "!")
            assertEquals(category.copy(name = category.name + "!"), saved(vm, category), "the stored keys stay")
        }
    }

    @Test
    fun aStoredCustomColorOpensWithItsCodeAndAnUnknownOneWithNone() = runTest {
        val custom = editing(sunny)
        custom.openColorPicker()
        assertEquals(CategoryPicker.Colors(yellow, code = "#FFD400"), custom.colors())
        val unknown = editing(odd)
        unknown.openColorPicker()
        assertEquals(CategoryPicker.Colors(null), unknown.colors())
        unknown.chooseColor(CategoryColor.PLUM)
        unknown.applyPicker()
        assertTrue(unknown.editor().isChanged, "Plum picked is not the unknown color shown as Plum")
        assertEquals("plum", saved(unknown, odd).colorKey)
    }

    @Test
    fun aTypedCodeCountsOnceItIsComplete() = runTest {
        val vm = editing(teal)
        vm.openColorPicker()
        vm.typeColorCode("#2f5ea", hue = 181.0)
        assertEquals(CategoryPicker.Colors(CategoryColor.TEAL.paint, code = "#2F5EA"), vm.colors(), "the color stays while typing")
        vm.applyPicker()
        assertTrue(vm.colors().isCodeInvalid, "Apply asks for the rest and keeps the dialog open")
        assertEquals(CategoryColor.TEAL.paint, vm.editor().color)

        vm.typeColorCode("#2f5ea8", hue = 181.0)
        assertEquals(CategoryPicker.Colors(CategoryPaint.Custom(0x2F5EA8), rgbToHsv(0x2F5EA8), "#2F5EA8"), vm.colors())
        vm.typeColorCode("ffd400", hue = 217.0)
        assertEquals(yellow, vm.colors().chosen, "also without the #")
        vm.typeColorCode("", hue = 50.0)
        assertEquals(yellow, vm.colors().chosen, "an emptied field keeps the last color")
        vm.applyPicker()
        assertEquals("#FFD400", saved(vm, teal).colorKey)
    }

    @Test
    fun anythingButAColorCodeIsRefused() = runTest {
        for (text in listOf("blue", "#12345G", "12345", "#", "1234567")) {
            val vm = editing(teal)
            vm.openColorPicker()
            vm.typeColorCode(text, hue = 0.0)
            vm.applyPicker()
            assertTrue(vm.colors().isCodeInvalid, text)
            vm.chooseColor(CategoryColor.TEAL)
            assertFalse(vm.colors().isCodeInvalid, "another choice takes the error away")
        }
        val pasted = editing(teal)
        pasted.openColorPicker()
        pasted.typeColorCode(" #ffd400\n", hue = 0.0)
        assertEquals(yellow, pasted.colors().chosen, "spaces around a pasted code are no part of it")
    }

    @Test
    fun aTypedGrayKeepsTheHue() = runTest {
        val vm = editing(teal)
        vm.openColorPicker()
        vm.typeColorCode("#808080", hue = 181.0)
        assertEquals(181.0, assertNotNull(vm.colors().mixed).hue)
    }

    @Test
    fun theColorAreaReachesItsEdgesAndStaysInside() {
        val size = IntSize(300, 100)
        val place = Hsv(210.0, 0.3, 0.3)
        fun at(x: Float, y: Float) = colorInArea(place, Offset(x, y), size)
        assertEquals(Hsv(210.0, 0.0, 1.0), at(0f, 0f))
        assertEquals(Hsv(210.0, 1.0, 1.0), at(300f, 0f))
        assertEquals(Hsv(210.0, 0.0, 0.0), at(0f, 100f))
        assertEquals(Hsv(210.0, 1.0, 0.0), at(300f, 100f))
        assertEquals(Hsv(210.0, 0.5, 0.75), at(150f, 25f))
        assertEquals(at(0f, 0f), at(-40f, -1f), "a finger outside keeps the nearest edge")
        assertEquals(at(300f, 100f), at(999f, 250f))
        assertEquals(0xFFFFFF, hsvToRgb(at(0f, 0f)))
        assertEquals(0x0080FF, hsvToRgb(at(300f, 0f)))
        assertEquals(0x000000, hsvToRgb(at(300f, 100f)))
        assertEquals(Hsv(210.0, 0.0, 1.0), colorInArea(place, Offset(5f, 5f), IntSize.Zero), "before it has a size")
    }

    @Test
    fun theHueBarRunsFromRedToTheLastHueBeforeRed() {
        assertEquals(0.0, hueInBar(0f, 300))
        assertEquals(359.0, hueInBar(300f, 300))
        assertEquals(179.5, hueInBar(150f, 300))
        assertEquals(0.0, hueInBar(-5f, 300))
        assertEquals(359.0, hueInBar(900f, 300))
    }

    /** What the next process makes of the saved state of this one. */
    private fun TestScope.afterProcessDeath(vm: CategoriesViewModel): CategoriesViewModel {
        val saved = assertNotNull(vm.savedEditor())
        return newViewModel().also { assertTrue(it.restoreEditor(saved)) }
    }

    @Test
    fun theEditorAndItsOpenDialogSurviveProcessDeath() = runTest {
        val vm = editing(coral)
        vm.updateName("Lagoon")
        vm.selectIcon(CategoryIcon.BEACH_ACCESS)
        vm.openColorPicker()
        vm.mixColor(Hsv(210.0, 0.0, 0.8))
        val restored = afterProcessDeath(vm)
        assertEquals(vm.editor(), restored.editor(), "also the hue of a gray")
        restored.applyPicker()
        assertEquals(Triple("Lagoon", "beach_access", "#CCCCCC"), saved(restored, coral).let { Triple(it.name, it.iconKey, it.colorKey) })

        val searching = editing(odd)
        searching.openIconPicker()
        searching.searchIcons("dog")
        searching.chooseIcon(CategoryIcon.PETS)
        val found = afterProcessDeath(searching)
        assertEquals(searching.editor(), found.editor())
        assertTrue(found.back())
        assertNull(found.editor().icon, "the unknown icon is still the one stored")
        assertFalse(found.editor().isChanged)
    }

    @Test
    fun aNewCategorySurvivesProcessDeathAndAQuestionIsAskedAgain() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        vm.updateName("Cooking")
        vm.openColorPicker()
        vm.typeColorCode("#12", hue = 3.0)
        vm.applyPicker()
        assertEquals(vm.editor(), afterProcessDeath(vm).editor(), "with the unfinished code and its error")

        vm.dismissPicker()
        vm.requestCloseEditor()
        val restored = afterProcessDeath(vm)
        assertFalse(restored.editor().confirmingDiscard)
        assertEquals("Cooking", restored.editor().name)
    }

    @Test
    fun theSavedEditorReopensOnlyInANewProcessAndOnlyWhenItsCategoryIsThere() = runTest {
        val vm = editing(teal)
        vm.updateName("Parties")
        val saved = assertNotNull(vm.savedEditor())
        vm.requestCloseEditor()
        vm.confirmDiscard()
        assertNull(vm.savedEditor())
        assertFalse(vm.restoreEditor(saved), "the same process knows that the editor was closed")
        assertNull(vm.uiState.editor)

        assertFalse(newViewModel().restoreEditor("not an editor"))

        categories.setCategories(listOf(coral))
        val late = newViewModel()
        assertFalse(late.restoreEditor(saved))
        assertNull(late.uiState.editor)
        assertEquals(ConflictText.goneWhileEditing(EditorKind.CATEGORY), late.uiState.message?.text)
    }

    @Test
    fun aCategoryDeletedElsewhereClosesItsEditorWithTheDialog() = runTest {
        val vm = editing(teal)
        vm.openIconPicker()
        categories.setCategories(listOf(coral))
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(PlannerText.CATEGORY_GONE_SHORT, vm.uiState.message?.text)
    }

    @Test
    fun theHueIsReadAsAColorAndDegrees() {
        assertEquals("Red, 0 degrees", CategoryText.hue(0.0))
        assertEquals("Yellow, 50 degrees", CategoryText.hue(50.0))
        assertEquals("Blue, 217 degrees", CategoryText.hue(216.7))
        assertEquals("Red, 359 degrees", CategoryText.hue(359.0))
    }

    @Test
    fun everyColorHasASpokenName() {
        assertEquals("Teal", CategoryText.shownColorName(CategoryColor.TEAL.paint))
        assertEquals("Custom #FFD400", CategoryText.shownColorName(yellow))
        assertEquals("Shown as Plum", CategoryText.shownColorName(null))
        assertEquals("Shown as Label", CategoryText.shownIconName(null))
    }

    @Test
    fun theSeededCategoriesStillOpenWithTheirOwnIconAndColor() = runTest {
        categories.setCategories(TestCategories.all)
        val vm = newViewModel()
        for (category in TestCategories.all) {
            vm.startRename(category.id)
            assertEquals(category.knownIcon to category.paint, vm.editor().icon to vm.editor().color)
            vm.requestCloseEditor()
        }
    }
}
