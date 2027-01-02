package app.dayflow.planner

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryIconGroup
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryPaint
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.theme.DayflowTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val SMALL_PHONE = "w360dp-h640dp-mdpi"
private const val LANDSCAPE = "w640dp-h360dp-mdpi"

/** As low as a phone in landscape with the keyboard open. */
private const val ABOVE_KEYBOARD = "w640dp-h180dp-mdpi"

/** The compact category editor and its color and icon dialogs on screen (D-220), with real text sizes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryPickerDialogsTest {

    @get:Rule(order = 0)
    val activityIsDeclared = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createEmptyComposeRule()

    private val garden = Category(CategoryId("garden"), "Garden", CategoryIcon.ECO, 0, CategoryColor.TEAL.key)
    private val reef = Category(CategoryId("reef"), "Reef", CategoryIcon.POOL, 1, CategoryColor.CORAL.key)
    private val odd = Category(CategoryId("odd"), "Odd", CategoryIcon.LABEL, 2, "chartreuse", "unicorn")
    private val sunny = Category(CategoryId("sunny"), "Sunny", CategoryIcon.WB_SUNNY, 3, "#FFD400")
    private val categories = FakeCategoryOperations(listOf(garden, reef, odd, sunny))

    private lateinit var vm: CategoriesViewModel
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var isDark by mutableStateOf(false)

    /** How often the restored editor asked for its screen. */
    private var returns = 0

    @AfterTest
    fun close() {
        scenario?.close()
    }

    /** The screen on a window of [window]; its ViewModel does not outlive the activity, as after process death. */
    private fun show(window: String = SMALL_PHONE, fontScale: Float = 1f) {
        RuntimeEnvironment.setQualifiers(window)
        RuntimeEnvironment.setFontScale(fontScale)
        scenario = ActivityScenario.launch(ComponentActivity::class.java)
        setContent()
    }

    private fun setContent() {
        scenario!!.onActivity { activity ->
            activity.setContent {
                DayflowTheme(isDark) {
                    val viewModel = remember { CategoriesViewModel(categories).also { vm = it } }
                    CategoryEditorEffect(viewModel) { returns++ }
                    CategoriesScreen(
                        state = viewModel.uiState,
                        snackbarHostState = remember { SnackbarHostState() },
                        backHandler = { _, _ -> },
                        onBack = {},
                        onRetry = {},
                        onAdd = {},
                        onEdit = {},
                        onMove = { _, _ -> },
                        onDelete = {},
                        onNameChange = viewModel::updateName,
                        pickers = viewModel,
                        onSave = viewModel::save,
                        onSelectReplacement = {},
                        onConfirmDelete = {},
                        onDismissDialog = {},
                        onMessageShown = {},
                        onAnnouncementMade = {},
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun edit(category: Category) {
        rule.runOnIdle { vm.startRename(category.id) }
        rule.waitForIdle()
    }

    private fun tag(tag: String) = rule.onNodeWithTag(tag)

    private fun dialogWindow() = rule.onNode(isRoot() and hasAnyDescendant(isDialog()))

    private fun inDialog(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun openColors(category: Category = garden) {
        edit(category)
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).performScrollTo().performClick()
        tag(PlannerTestTags.CATEGORY_COLOR_DIALOG).assertExists()
    }

    private fun openIcons(category: Category = garden) {
        edit(category)
        tag(PlannerTestTags.CATEGORY_ICON_ROW).performScrollTo().performClick()
        tag(PlannerTestTags.CATEGORY_ICON_DIALOG).assertExists()
    }

    private fun editor() = assertNotNull(vm.uiState.editor)
    private fun chosenColor() = (editor().picker as CategoryPicker.Colors).chosen
    private fun chosenIcon() = (editor().picker as CategoryPicker.Icons).chosen
    private fun swatch(color: CategoryColor) = tag(PlannerTestTags.categoryColorSwatch(color.key))
    private fun option(icon: CategoryIcon) = tag(PlannerTestTags.categoryIconOption(icon.key))
    private fun slider(name: String) = rule.onNode(hasContentDescription(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    /** A button that stands still under the scrolling part, or scrolls with it in a low window. */
    private fun SemanticsNodeInteraction.inReach() = apply { if (!isShown()) performScrollTo() }.assertIsDisplayed()

    private fun SemanticsNodeInteraction.isShown() = node().boundsInRoot.height >= 48f

    private fun SemanticsNodeInteraction.node(): SemanticsNode = fetchSemanticsNode()
    private fun SemanticsNodeInteraction.spoken() = node().config.getOrNull(SemanticsProperties.StateDescription)
    private fun SemanticsNodeInteraction.set(value: Float) = performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    private fun SemanticsNodeInteraction.press(key: Key) {
        performSemanticsAction(SemanticsActions.RequestFocus)
        performKeyInput { pressKey(key) }
    }

    private fun SemanticsNodeInteraction.scrolledBy() = node().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun nodes(matcher: SemanticsMatcher) =
        rule.onAllNodes(matcher and hasAnyAncestor(isDialog())).fetchSemanticsNodes()

    private val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    /** Everything that can be tapped or adjusted in the open dialog is at least 48 dp each way (mdpi: 48 px). */
    private fun assertLargeTargets() {
        val targets = nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)) + nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        assertTrue(targets.size > 10)
        for (node in targets) {
            val size = node.size
            assertTrue(size.width >= 48 && size.height >= 48, "${node.config.getOrNull(SemanticsProperties.ContentDescription)} is $size")
        }
    }

    // The editor

    @Test
    fun theRowsSayWhatIsChosenAndNoCatalogIsOnThePage() {
        show()
        edit(garden)
        tag(PlannerTestTags.CATEGORY_ICON_ROW).assertTextEquals("Icon", "Leaf").assertHasClickAction()
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).assertTextEquals("Color", "Teal").assertHasClickAction()
        assertEquals(Role.Button, tag(PlannerTestTags.CATEGORY_COLOR_ROW).node().config[SemanticsProperties.Role])
        assertEquals(0, rule.onAllNodes(isRadio).fetchSemanticsNodes().size)
        edit(sunny)
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).assertTextEquals("Color", "Custom #FFD400")
        edit(odd)
        tag(PlannerTestTags.CATEGORY_ICON_ROW).assertTextEquals("Icon", "Shown as Label")
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).assertTextEquals("Color", "Shown as Plum")
    }

    // The color dialog

    @Test
    fun theColorDialogOffersTenNamedColorsInTwoRowsAndMarksTheChosenOne() {
        show()
        openColors()
        val presets = nodes(isRadio)
        assertEquals(
            listOf("Plum", "Red", "Orange", "Amber", "Green", "Teal", "Blue", "Indigo", "Violet", "Pink"),
            presets.map { it.config[SemanticsProperties.ContentDescription].single() },
        )
        assertEquals(listOf(5, 5), presets.groupBy { it.boundsInRoot.top }.values.map { it.size })
        swatch(CategoryColor.TEAL).assertIsSelected()
        swatch(CategoryColor.PLUM).assertIsNotSelected()
        tag(PlannerTestTags.CATEGORY_COLOR_PREVIEW).assertTextEquals("Selected color", "Teal")
        assertLargeTargets()
    }

    @Test
    fun aColorOutsideTheTenIsNamedAndMarksNone() {
        show()
        for ((category, name) in listOf(reef to "Coral", sunny to "Custom #FFD400", odd to "Shown as Plum")) {
            openColors(category)
            tag(PlannerTestTags.CATEGORY_COLOR_PREVIEW).assertTextEquals("Selected color", name)
            CategoryPaint.PRESETS.forEach { swatch(it).assertIsNotSelected() }
            val before = editor()
            inDialog("Apply").inReach().performClick()
            rule.runOnIdle { assertEquals(before.copy(picker = null), editor(), "an untouched dialog changes nothing") }
        }
    }

    @Test
    fun applyTakesTheColorAndEveryOtherWayOutLeavesIt() {
        show()
        openColors()
        swatch(CategoryColor.RED).performClick().assertIsSelected()
        inDialog("Cancel").inReach().performClick()
        tag(PlannerTestTags.CATEGORY_COLOR_DIALOG).assertDoesNotExist()
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).assertTextContains("Teal")

        openColors()
        swatch(CategoryColor.RED).performClick()
        dialogWindow().performTouchInput { click(Offset(3f, 3f)) }
        tag(PlannerTestTags.CATEGORY_COLOR_DIALOG).assertDoesNotExist()

        openColors()
        swatch(CategoryColor.RED).performClick()
        @Suppress("DEPRECATION")
        rule.runOnIdle { ShadowDialog.getLatestDialog().onBackPressed() }
        tag(PlannerTestTags.CATEGORY_COLOR_DIALOG).assertDoesNotExist()
        rule.runOnIdle { assertEquals(CategoryPaint.Named(CategoryColor.TEAL), editor().color) }

        openColors()
        inDialog("Or mix your own").performTouchInput { click() }
        swatch(CategoryColor.RED).performClick()
        inDialog("Apply").inReach().performClick()
        tag(PlannerTestTags.CATEGORY_COLOR_DIALOG).assertDoesNotExist()
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).assertTextContains("Red")
    }

    @Test
    fun theColorAreaFollowsAFingerAlsoBeyondItsEdges() {
        show()
        openColors()
        val area = tag(PlannerTestTags.CATEGORY_COLOR_AREA)
        slider(CategoryText.HUE).set(210f)
        area.performScrollTo().performTouchInput { click(topLeft + Offset(0.1f, 0.1f)) }
        rule.runOnIdle { assertEquals(CategoryPaint.Custom(0xFFFFFF), chosenColor()) }
        area.performTouchInput { swipe(center, topRight + Offset(40f, -20f)) }
        rule.runOnIdle { assertEquals(CategoryPaint.Custom(0x0080FF), chosenColor()) }
        area.performTouchInput { swipe(center, bottomRight + Offset(0f, 30f)) }
        rule.runOnIdle { assertEquals(CategoryPaint.Custom(0x000000), chosenColor()) }
        tag(PlannerTestTags.CATEGORY_COLOR_CODE).assertTextContains("#000000")
        assertEquals("Blue, 210 degrees", slider(CategoryText.HUE).spoken(), "black keeps the hue")
    }

    @Test
    fun theSlidersSpeakTheirValuesAndMoveWithTalkBackAndTheKeyboard() {
        show()
        openColors(sunny)
        val strength = slider(CategoryText.COLOR_STRENGTH)
        val brightness = slider(CategoryText.BRIGHTNESS)
        val hue = slider(CategoryText.HUE)
        assertEquals(listOf<String?>("100%", "100%", "Yellow, 50 degrees"), listOf(strength, brightness, hue).map { it.spoken() })
        assertEquals(0f..359f, hue.node().config[SemanticsProperties.ProgressBarRangeInfo].range)

        brightness.set(50f)
        assertEquals("50%", brightness.spoken())
        rule.runOnIdle { assertEquals(CategoryPaint.Custom(0x806A00), chosenColor()) }

        brightness.press(Key.DirectionUp)
        assertEquals("51%", brightness.spoken())
        strength.press(Key.DirectionLeft)
        assertEquals("99%", strength.spoken())
        strength.press(Key.PageDown)
        assertEquals("89%", strength.spoken())
        strength.press(Key.MoveHome)
        assertEquals("0%", strength.spoken())
        hue.press(Key.MoveEnd)
        assertEquals("Red, 359 degrees", hue.spoken())
        hue.press(Key.DirectionRight)
        assertEquals("Red, 359 degrees", hue.spoken())
    }

    /** The open dialog as it is drawn. */
    private fun picture(): Bitmap = rule.runOnIdle {
        val view = ShadowDialog.getLatestDialog().window!!.decorView
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    /** Whether the slider [name] has its focus and, first, its black ring, which would be at the middle of its upper edge. */
    private fun ringAndFocus(name: String): Pair<Boolean, Boolean> {
        val node = slider(name).performScrollTo().node()
        val edge = node.boundsInRoot
        val pixel = picture().getPixel(edge.center.x.toInt(), edge.top.toInt() + 1)
        return (pixel == Color.Black.toArgb()) to (node.config[SemanticsProperties.Focused])
    }

    @Test
    fun theFocusRingShowsOnlyWhileKeysAreInUse() {
        val sliders = listOf(CategoryText.COLOR_STRENGTH, CategoryText.BRIGHTNESS, CategoryText.HUE)
        val device = InstrumentationRegistry.getInstrumentation()
        try {
            for (isTouched in listOf(true, false)) {
                device.setInTouchMode(isTouched)
                show()
                openColors()
                for (name in sliders) {
                    slider(name).performSemanticsAction(SemanticsActions.RequestFocus)
                    assertEquals(!isTouched to true, ringAndFocus(name), "$name, touched: $isTouched")
                    for (other in sliders - name) assertEquals(false to false, ringAndFocus(other), "$other beside $name")
                }
                scenario!!.close()
            }
        } finally {
            device.setInTouchMode(true)
        }
    }

    @Test
    fun aValueSetToWhatItIsKeepsTheNamedColor() {
        show()
        openColors()
        val hue = slider(CategoryText.HUE)
        hue.set(hue.node().config[SemanticsProperties.ProgressBarRangeInfo].current)
        rule.runOnIdle { assertEquals(CategoryPaint.Named(CategoryColor.TEAL), chosenColor()) }
    }

    @Test
    fun aDragOnTheColorAreaOrTheHueBarNeverScrollsTheDialog() {
        show(LANDSCAPE)
        openColors()
        val scroll = tag(PlannerTestTags.CATEGORY_COLOR_SCROLL)
        for (control in listOf(tag(PlannerTestTags.CATEGORY_COLOR_AREA), slider(CategoryText.HUE))) {
            control.performScrollTo()
            val before = scroll.scrolledBy()
            control.performTouchInput { swipe(center, center + Offset(5f, -150f), 300) }
            assertEquals(before, scroll.scrolledBy())
            control.performTouchInput { swipe(center, center + Offset(5f, 150f), 300) }
            assertEquals(before, scroll.scrolledBy())
        }
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -scroll.scrolledBy()) }
        rule.waitForIdle()
        assertEquals(0f, scroll.scrolledBy())
        scroll.performTouchInput { swipe(Offset(centerX, height * 0.6f), Offset(centerX, 20f), 300) }
        assertTrue(scroll.scrolledBy() > 0f, "the rest of the dialog does scroll")
    }

    @Test
    fun anUnfinishedCodeIsExplainedAtApply() {
        show()
        openColors()
        val code = tag(PlannerTestTags.CATEGORY_COLOR_CODE)
        code.performScrollTo().performTextInput("#2f5e")
        inDialog("Apply").inReach().performClick()
        inDialog("Use 6 letters or digits, like #2F5EA8.").assertExists()
        code.performTextInput("a8")
        inDialog("Use 6 letters or digits, like #2F5EA8.").assertDoesNotExist()
        tag(PlannerTestTags.CATEGORY_COLOR_PREVIEW).assertTextContains("Custom #2F5EA8")
        inDialog("Apply").inReach().performClick()
        tag(PlannerTestTags.CATEGORY_COLOR_ROW).assertTextContains("Custom #2F5EA8")
    }

    // The icon dialog

    private fun search(text: String) {
        tag(PlannerTestTags.CATEGORY_ICON_SEARCH).performTextClearance()
        tag(PlannerTestTags.CATEGORY_ICON_SEARCH).performTextInput(text)
        rule.waitForIdle()
    }

    @Test
    fun theIconDialogOpensAtTheChosenIconAndHoldsTheSearchFieldWhileItScrolls() {
        show()
        openIcons()
        option(CategoryIcon.ECO).assertIsDisplayed().assertIsSelected()
        tag(PlannerTestTags.CATEGORY_ICON_PREVIEW).assertTextEquals("Selected icon", "Leaf")
        assertLargeTargets()
        val field = tag(PlannerTestTags.CATEGORY_ICON_SEARCH).assertIsDisplayed().node().boundsInRoot
        val grid = tag(PlannerTestTags.CATEGORY_ICON_GRID)
        for (group in CategoryIconGroup.entries) {
            grid.performScrollToKey(group.name)
            inDialog(CategoryText.groupName(group)).assertIsDisplayed()
        }
        for (icon in CategoryIcon.entries) {
            grid.performScrollToKey(icon.key)
            option(icon).assertIsDisplayed()
            assertEquals(CategoryText.iconName(icon), option(icon).node().config[SemanticsProperties.ContentDescription].single())
        }
        assertEquals(field, tag(PlannerTestTags.CATEGORY_ICON_SEARCH).assertIsDisplayed().node().boundsInRoot)
        inDialog("Apply").assertIsDisplayed()
    }

    /** The keyboard takes [height] of the dialog's window, as when it slides in or out. */
    private fun keyboard(height: Int) {
        rule.runOnIdle {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
                .setVisible(WindowInsetsCompat.Type.ime(), height > 0)
                .build()
            ViewCompat.dispatchApplyWindowInsets(ShadowDialog.getLatestDialog().window!!.decorView, insets)
        }
        rule.waitForIdle()
    }

    @Test
    fun theKeyboardNeverHidesAChosenIconThatWasInView() {
        for (icon in listOf(CategoryIcon.LABEL, CategoryIcon.ECO, CategoryIcon.entries.last())) {
            show()
            edit(garden)
            rule.runOnIdle {
                vm.openIconPicker()
                vm.chooseIcon(icon)
                vm.applyPicker()
                vm.openIconPicker()
            }
            val whole = option(icon).assertIsDisplayed().assertIsSelected().node().boundsInRoot.height
            val grid = tag(PlannerTestTags.CATEGORY_ICON_GRID)
            val room = grid.node().boundsInRoot.height
            for (height in listOf(60, 120, 180, 240, 280)) {
                keyboard(height)
                assertEquals(whole, option(icon).assertIsDisplayed().node().boundsInRoot.height, "$icon above a keyboard of $height")
            }
            assertTrue(grid.node().boundsInRoot.height < room, "the keyboard takes room from the grid")
            keyboard(0)

            val first = CategoryIconGroup.entries.first()
            grid.performScrollToKey(first.name)
            option(icon).assertDoesNotExist()
            keyboard(280)
            inDialog(CategoryText.groupName(first)).assertIsDisplayed()
            option(icon).assertDoesNotExist()
            scenario!!.close()
        }
    }

    @Test
    fun resultsShowWhileTypingAndClearReturnsToTheGroups() {
        show()
        openIcons()
        tag(PlannerTestTags.CATEGORY_ICON_GRID).performTouchInput { swipeUp() }
        rule.waitForIdle()
        search("GYM")
        assertEquals("Dumbbell", nodes(isRadio).first().config[SemanticsProperties.ContentDescription].single())
        option(CategoryIcon.POOL).performClick().assertIsSelected()
        tag(PlannerTestTags.CATEGORY_ICON_PREVIEW).assertTextContains("Swimming")
        search("zzz")
        inDialog("No icons found").assertIsDisplayed()
        inDialog("Try another word, like home, money or travel.").assertIsDisplayed()
        assertEquals(0, nodes(isRadio).size)
        rule.onNode(hasContentDescription("Clear search text")).performClick()
        rule.onNode(hasContentDescription("Clear search text")).assertDoesNotExist()
        assertTrue(nodes(isRadio).size > 10)
        inDialog("Apply").performClick()
        tag(PlannerTestTags.CATEGORY_ICON_ROW).assertTextContains("Swimming")
    }

    @Test
    fun cancelAndATapOutsideKeepTheIcon() {
        show()
        openIcons()
        option(CategoryIcon.PETS).performClick()
        inDialog("Cancel").performClick()
        openIcons()
        option(CategoryIcon.PETS).performClick()
        dialogWindow().performTouchInput { click(Offset(3f, 3f)) }
        tag(PlannerTestTags.CATEGORY_ICON_DIALOG).assertDoesNotExist()
        tag(PlannerTestTags.CATEGORY_ICON_ROW).assertTextContains("Leaf")
    }

    @Test
    fun theNumberOfResultsIsReadOutOnceAfterTypingRests() {
        show()
        openIcons()
        val announced = { nodes(hasTestTag(PlannerTestTags.ANNOUNCEMENT)).single().config.getOrNull(SemanticsProperties.ContentDescription)?.single() }
        rule.mainClock.autoAdvance = false
        assertNull(announced())
        for (text in listOf("d", "o", "g")) {
            tag(PlannerTestTags.CATEGORY_ICON_SEARCH).performTextInput(text)
            rule.mainClock.advanceTimeBy(200)
            assertNull(announced(), "not while typing")
        }
        rule.mainClock.advanceTimeBy(600)
        assertEquals("1 icon", announced())
        tag(PlannerTestTags.CATEGORY_ICON_SEARCH).performTextInput("zz")
        rule.mainClock.advanceTimeBy(100)
        assertNull(announced())
        rule.mainClock.advanceTimeBy(600)
        assertEquals("No icons found", announced())
    }

    // Small windows and large text

    private fun assertInWindow(node: SemanticsNodeInteraction) {
        val root = dialogWindow().node().boundsInRoot
        val bounds = node.node().boundsInRoot
        assertTrue(bounds.left >= 0 && bounds.right <= root.right && bounds.bottom <= root.bottom && bounds.height > 0, "$bounds in $root")
    }

    @Test
    fun everythingIsInReachAtTwiceTheTextSizeAndInLowWindows() {
        for ((window, scale) in listOf(SMALL_PHONE to 2f, LANDSCAPE to 1f, LANDSCAPE to 2f, ABOVE_KEYBOARD to 1f, ABOVE_KEYBOARD to 2f)) {
            show(window, scale)
            edit(sunny)
            for (row in listOf(PlannerTestTags.CATEGORY_ICON_ROW, PlannerTestTags.CATEGORY_COLOR_ROW)) assertTrue(tag(row).node().size.height >= 48)
            rule.runOnIdle { vm.openColorPicker() }
            for (color in CategoryPaint.PRESETS) swatch(color).performScrollTo().assertIsDisplayed()
            slider(CategoryText.BRIGHTNESS).performScrollTo().assertIsDisplayed()
            slider(CategoryText.HUE).performScrollTo().assertIsDisplayed()
            tag(PlannerTestTags.CATEGORY_COLOR_CODE).performScrollTo().assertIsDisplayed()
            assertLargeTargets()
            for (button in listOf("Cancel", "Apply")) assertInWindow(inDialog(button).inReach())
            rule.runOnIdle { vm.dismissPicker() }

            rule.runOnIdle { vm.openIconPicker() }
            for (button in listOf("Cancel", "Apply")) assertInWindow(inDialog(button).inReach())
            assertInWindow(tag(PlannerTestTags.CATEGORY_ICON_SEARCH).assertIsDisplayed())
            search("car")
            option(CategoryIcon.DIRECTIONS_CAR).assertIsDisplayed()
            assertTrue(tag(PlannerTestTags.CATEGORY_ICON_GRID).node().boundsInRoot.height >= 48f, "$window $scale leaves room for the icons")
            scenario!!.close()
        }
    }

    // Rotation and process death

    @Test
    fun theOpenDialogReturnsInANewProcessWithWhatWasPicked() {
        show()
        edit(garden)
        rule.runOnIdle { vm.updateName("Greenhouse") }
        tag(PlannerTestTags.CATEGORY_ICON_ROW).performScrollTo().performClick()
        search("dog")
        option(CategoryIcon.PETS).performClick()
        val before = editor()
        val firstViewModel = vm
        scenario!!.recreate()
        setContent()

        assertTrue(vm !== firstViewModel)
        rule.runOnIdle { assertEquals(before, editor()) }
        assertEquals(1, returns, "the app is asked to show Categories")
        option(CategoryIcon.PETS).assertIsSelected()
        inDialog("Apply").performClick()
        rule.runOnIdle { assertEquals(CategoryIcon.PETS, editor().icon) }
    }

    @Test
    fun bothDialogsShowInTheDarkTheme() {
        isDark = true
        show()
        openColors(odd)
        tag(PlannerTestTags.CATEGORY_COLOR_PREVIEW).assertTextContains("Shown as Plum")
        slider(CategoryText.HUE).set(120f)
        rule.runOnIdle { assertTrue(chosenColor() is CategoryPaint.Custom) }
        rule.runOnIdle { vm.dismissPicker() }
        tag(PlannerTestTags.CATEGORY_ICON_ROW).performScrollTo().performClick()
        option(CategoryIcon.WORK).assertIsDisplayed().assertIsNotSelected()
    }
}
