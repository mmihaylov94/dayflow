package app.dayflow.acceptance

import app.dayflow.testing.TestCategories
import android.content.res.Configuration
import android.provider.Settings
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.testing.FakeTaskOperations
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Validation acceptance in the owner's worst case (AC-04, D-29, AC-17, DESIGN "Task editor"): 200% text, landscape,
 * Gboard. After a rejected Save the focused field's complete error must be visible between the top bar and the
 * pinned Cancel and Save, and those buttons must be above the keyboard and reachable by a real tap.
 *
 * The environment is asserted, not assumed: the tests fail unless font scale is 2.0, the window is landscape and
 * Gboard is the default keyboard. Set it up before running with `settings put system font_scale 2.0`,
 * `settings put system accelerometer_rotation 0`, `settings put system user_rotation 1` and
 * `ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME` (adb shell, same emulator).
 */
@RunWith(AndroidJUnit4::class)
class EditorValidationAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val notesError = "Notes are too long: 10,001 of 10,000 characters."
    // The scripted rejection is CategoryUnknown, which since v2 section 3 says the category is gone (AC-CS14).
    private val categoryError = PlannerText.CATEGORY_GONE

    private fun log(message: String) = Log.i(ACCEPTANCE_TAG, message)

    private fun requireWorstCaseEnvironment() {
        val activity = rule.activity
        val configuration = activity.resources.configuration
        val ime = Settings.Secure.getString(activity.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        log(
            "environment fontScale=${configuration.fontScale} orientation=${configuration.orientation} " +
                "ime=$ime density=${configuration.densityDpi}",
        )
        if (configuration.fontScale != 2.0f) throw AssertionError("font_scale must be 2.0 but is ${configuration.fontScale}")
        if (configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            throw AssertionError("orientation must be landscape but is ${configuration.orientation}")
        }
        if (ime?.startsWith("com.google.android.inputmethod.latin/") != true) {
            throw AssertionError("the default keyboard must be Gboard but is $ime")
        }
    }

    /** Taps the Title field (scrolling it into the form first), waits for Gboard and its animation, and returns the IME top. */
    private fun focusTitleWithKeyboard(): Int {
        rule.editorField("Title").performScrollTo().performClick()
        rule.waitForIdle()
        rule.activity.awaitImeVisible()
        val imeTop = rule.activity.awaitImeSettled()
        rule.waitForIdle()
        rule.editorField("Title").assertIsFocused()
        return imeTop
    }

    private fun typeTitle(text: String) {
        rule.editorField("Title").performScrollTo().performClick()
        rule.activity.awaitImeVisible()
        rule.waitForIdle()
        rule.editorField("Title").performTextInput(text)
        rule.waitForIdle()
    }

    /** What was read from the window once the keyboard had settled; it records values and checks nothing. */
    private class Measured(val imeVisible: Boolean, val imeTop: Int, val bottomLimit: Int)

    /**
     * Asserts that [errorText] is completely visible between the editor top bar's bottom (or the status bar, when the
     * bar has scrolled away) and the tops of Cancel and Save, and that Cancel and Save are enabled, at least 48 dp
     * high, fully on screen and above the bottom limit: the window height minus the larger of the keyboard's and the
     * navigation bar's bottom insets (the keyboard top when it is shown, the gesture bar's top when it is hidden).
     * With a [fieldHint], also asserts that the field is partly visible (clipped height above 0) and logs its bounds.
     * Waits for the keyboard animation to finish first.
     */
    private fun assertErrorBetweenBarAndActions(label: String, errorText: String, fieldHint: String? = null): Measured {
        val activity = rule.activity
        val imeTop = activity.awaitImeSettled()
        val imeVisible = activity.imeVisible()
        rule.waitForIdle()
        val statusBottom = activity.statusBarBottomPx()
        val bottomLimit = activity.bottomLimitPx()

        val back = rule.onNodeWithContentDescription(PlannerText.BACK).windowBounds()
        val barTitle = rule.onNodeWithText(PlannerText.NEW_TASK).windowBounds()
        // The bar is as tall as the taller of its two children (48 dp minimum, set by the Back button).
        val topBarBottom = max(back.bottom, barTitle.bottom)
        val lowerBound = max(statusBottom.toFloat(), topBarBottom)

        val cancel = rule.onNodeWithText(PlannerText.CANCEL)
        val save = rule.onNodeWithText(PlannerText.SAVE)
        val cancelBounds = cancel.windowBounds()
        val saveBounds = save.windowBounds()
        val upperBound = min(cancelBounds.top, saveBounds.top)

        val error = rule.onNodeWithText(errorText, useUnmergedTree = true)
        val errorBounds = error.windowBounds()
        log(
            "measure $label: imeVisible=$imeVisible imeTop=$imeTop bottomLimit=$bottomLimit statusBottom=$statusBottom " +
                "topBarBottom=$topBarBottom error=[${errorBounds.top},${errorBounds.bottom}] " +
                "cancel=[${cancelBounds.top},${cancelBounds.bottom}] save=[${saveBounds.top},${saveBounds.bottom}] " +
                "windowHeight=${activity.window.decorView.height}",
        )

        error.assertCompletelyVisible(ceil(lowerBound).toInt(), floor(upperBound).toInt(), "$label error")
        val minButtonHeight = with(rule.density) { 48.dp.toPx() }
        for ((name, node, bounds) in listOf(
            Triple("Cancel", cancel, cancelBounds),
            Triple("Save", save, saveBounds),
        )) {
            node.assertIsEnabled()
            assertTrue(bounds.height >= minButtonHeight - 1f, "$label $name is ${bounds.height} px high, needs ${minButtonHeight} px")
            node.assertCompletelyVisible(0, bottomLimit, "$label $name")
        }
        if (fieldHint != null) {
            val field = rule.editorField(fieldHint)
            val clipped = field.clippedBounds()
            log("measure $label $fieldHint field clipped=$clipped window=${field.windowBounds()}")
            assertTrue(clipped.height > 0f, "$label: the $fieldHint field is scrolled fully out of view (clipped=$clipped)")
        }
        return Measured(imeVisible, imeTop, bottomLimit)
    }

    private fun assertFieldFocusedWithError(hint: String) {
        rule.awaitFieldFocus(hint)
        rule.editorField(hint).assertIsFocused()
        rule.editorField(hint).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
    }

    @Test
    fun v1_notesTooLong_errorVisibleAndActionsReachableWithGboard() {
        val fake = FakeTaskOperations()
        rule.startApp(fake)
        rule.waitForIdle()
        requireWorstCaseEnvironment()

        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        typeTitle("Plan the week")
        val longNotes = "abcdefghi ".repeat(1_001).take(10_001)
        assertEquals(10_001, longNotes.length)
        rule.editorField("Notes (optional)").performScrollTo().performClick()
        rule.activity.awaitImeVisible()
        rule.waitForIdle()
        rule.editorField("Notes (optional)").performTextInput(longNotes)
        rule.waitForIdle()

        // Focus moves to Title with Gboard still open, so a Save that brings focus back to Notes is an observable effect.
        val imeTopBeforeSave = focusTitleWithKeyboard()
        assertTrue(rule.activity.imeVisible(), "Gboard is visible before Save")
        log("v1 before Save: imeTop=$imeTopBeforeSave")
        logBounds("v1 Save before tap", rule.onNodeWithText(PlannerText.SAVE))
        rule.onNodeWithText(PlannerText.SAVE).realTap()
        rule.waitForIdle()

        assertFieldFocusedWithError("Notes (optional)")
        assertEquals(0, rule.onFake(fake) { createCalls }, "createTask calls after the rejected Save")
        val first = assertErrorBetweenBarAndActions("v1-first-save", notesError)
        assertTrue(first.imeVisible, "Gboard stays open after focus returns to Notes")
        captureScreen("v1-notes-error-gboard")

        // Move focus back to Title and prove again, with a real tap, that Save is reachable above Gboard.
        focusTitleWithKeyboard()
        rule.onNodeWithText(PlannerText.SAVE).realTap()
        rule.waitForIdle()
        assertFieldFocusedWithError("Notes (optional)")
        assertEquals(0, rule.onFake(fake) { createCalls }, "createTask calls after the second real Save tap")
        assertErrorBetweenBarAndActions("v1-second-save", notesError)

        // Cancel, tapped for real with the keyboard open, asks before discarding.
        assertTrue(rule.activity.imeVisible(), "Gboard is visible before Cancel")
        rule.onNodeWithText(PlannerText.CANCEL).realTap()
        rule.waitForIdle()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.onNodeWithText(PlannerText.DISCARD_TITLE).assertIsDisplayed()
        assertEquals(0, rule.onFake(fake) { createCalls }, "createTask calls after Cancel")
        captureScreen("v1-discard-dialog")
    }

    @Test
    fun v2_categoryRejected_errorVisibleAndActionsReachable() {
        val fake = FakeTaskOperations().apply {
            repeat(2) { scriptedRejections += TaskInputRejected(listOf(TaskInputError.CategoryUnknown(TestCategories.WORK_TASKS.id))) }
        }
        rule.startApp(fake)
        rule.waitForIdle()
        requireWorstCaseEnvironment()

        rule.openNewTaskEditor(TestCategories.WORK_TASKS)
        typeTitle("Plan the week")
        assertTrue(rule.activity.imeVisible(), "Gboard is visible before Save")
        val imeTopBeforeSave = rule.activity.awaitImeSettled()
        rule.waitForIdle()
        log("v2 before Save: imeVisible=${rule.activity.imeVisible()} imeTop=$imeTopBeforeSave")
        rule.onNodeWithText(PlannerText.SAVE).realTap()
        rule.waitForIdle()

        rule.waitUntil(10_000) { rule.onFake(fake) { createCalls } == 1 }
        assertFieldFocusedWithError("Category")
        // Category is read-only, so Gboard probably closes; give it time and record the outcome either way.
        val closedFirst = rule.activity.awaitImeHidden(4_000)
        val afterFirst = assertErrorBetweenBarAndActions("v2-first-save", categoryError, fieldHint = "Category")
        log("v2 IME state after the rejection: closedWithin4s=$closedFirst visible=${afterFirst.imeVisible} imeTop=${afterFirst.imeTop}")
        assertEquals(1, rule.onFake(fake) { createCalls }, "createTask calls after the rejected Save")
        assertEquals(emptyList(), rule.onFake(fake) { tasks.toList() }, "stored tasks")
        captureScreen("v2-category-error-ime-${if (afterFirst.imeVisible) "open" else "closed"}")

        // Reopen Gboard with Title, then Save for real: still rejected, error stays, focus returns to Category.
        focusTitleWithKeyboard()
        assertTrue(rule.activity.imeVisible(), "Gboard is visible before the second Save")
        rule.onNodeWithText(PlannerText.SAVE).realTap()
        rule.waitForIdle()
        rule.waitUntil(10_000) { rule.onFake(fake) { createCalls } == 2 }
        assertFieldFocusedWithError("Category")
        val closedSecond = rule.activity.awaitImeHidden(4_000)
        val afterSecond = assertErrorBetweenBarAndActions("v2-second-save", categoryError, fieldHint = "Category")
        log("v2 IME state after the second rejection: closedWithin4s=$closedSecond visible=${afterSecond.imeVisible} imeTop=${afterSecond.imeTop}")
        assertEquals(2, rule.onFake(fake) { createCalls }, "createTask calls after the second Save")
        assertEquals(emptyList(), rule.onFake(fake) { tasks.toList() }, "stored tasks after the second Save")
        captureScreen("v2-second-save-category-error")

        // Cancel with Gboard open.
        focusTitleWithKeyboard()
        assertTrue(rule.activity.imeVisible(), "Gboard is visible before Cancel")
        captureScreen("v2-title-gboard-before-cancel")
        rule.onNodeWithText(PlannerText.CANCEL).realTap()
        rule.waitForIdle()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.onNodeWithText(PlannerText.DISCARD_TITLE).assertIsDisplayed()
        assertEquals(2, rule.onFake(fake) { createCalls }, "createTask calls after Cancel")
        captureScreen("v2-discard-dialog")
    }
}
