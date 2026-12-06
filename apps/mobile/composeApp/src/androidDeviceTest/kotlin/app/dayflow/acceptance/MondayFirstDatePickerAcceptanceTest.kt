package app.dayflow.acceptance

import android.content.res.Resources
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The date picker's calendar starts on Monday in en-US and en-GB, in both flows that open it (prompt 003, plan 004):
 * choosing a task deadline and choosing the first date of a repeat. Names, the full-date text of each day, the date-entry
 * order (`12/11/2026` in en-US, `11/12/2026` in en-GB) stay the locale's own, and choosing, saving and reopening keeps
 * 2026-12-11.
 *
 * The activity runs in the forced locale (see [ForcedLocaleRule]), and each test first checks that it really does. The
 * system locale is logged and, for en-GB, must differ, so a device whose own locale is en-GB cannot make the Monday
 * checks pass for the wrong reason.
 *
 * Node tree on emulator-5556 (API 32): the weekday headers are nodes whose content description is the full day name;
 * each day is a node with a click action and the text "Friday, December 11, 2026" (en-US) or "Friday, 11 December 2026"
 * (en-GB), plus a "Today, " prefix for today and `Selected` for the chosen one; the text-input field carries its value in
 * `EditableText` and is described "Date, MM/DD/YYYY" or "Date, DD/MM/YYYY".
 */
@RunWith(AndroidJUnit4::class)
class MondayFirstDatePickerAcceptanceTest {
    @get:Rule(order = 0)
    val forcedLocale = ForcedLocaleRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val inDialog = hasAnyAncestor(isDialog())
    private val week = currentWeek()
    private val dec11 = LocalDate.of(2026, 12, 11)

    /** What differs between the two locales: the day cells' text, the typed digits and the shown entry text. */
    private class Flavour(
        val tag: String,
        val fullDatePattern: String,
        val dec11Entry: String,
        val dec11Digits: String,
        val entryHint: String,
    ) {
        val locale: Locale = Locale.forLanguageTag(tag)
        fun fullDate(date: LocalDate): String = DateTimeFormatter.ofPattern(fullDatePattern, locale).format(date)
    }

    private val enUs = Flavour("en-US", "EEEE, MMMM d, yyyy", "12/11/2026", "12112026", "Date, MM/DD/YYYY")
    private val enGb = Flavour("en-GB", "EEEE, d MMMM yyyy", "11/12/2026", "11122026", "Date, DD/MM/YYYY")

    // The four tests

    @Test
    @ForcedLocale("en-US")
    fun deadlinePickerStartsOnMondayInEnUs() = deadlineFlow(enUs)

    @Test
    @ForcedLocale("en-GB")
    fun deadlinePickerStartsOnMondayInEnGb() = deadlineFlow(enGb)

    @Test
    @ForcedLocale("en-US")
    fun repeatPickerStartsOnMondayInEnUs() = repeatFlow(enUs)

    @Test
    @ForcedLocale("en-GB")
    fun repeatPickerStartsOnMondayInEnGb() = repeatFlow(enGb)

    // Flows

    private fun deadlineFlow(flavour: Flavour) {
        val fake = FakeTaskOperations().apply {
            seed(testTask("pick", title = "Pick me", category = Category.WORK_TASKS, weekStart = week, dueDate = kotlinx.datetime.LocalDate(2026, 12, 1)))
        }
        rule.startApp(fake)
        rule.waitForIdle()
        guardLocale(flavour)

        openEditorAndPickDate("Pick me")
        rule.awaitText(PlannerText.CHOOSE_DUE_DATE)
        rule.waitForIdle()
        captureScreen("picker-deadline-${flavour.tag}-calendar")
        assertMondayFirst(flavour, LocalDate.of(2026, 12, 1))

        rule.onNode(dayCell(flavour, dec11)).performClick()
        rule.waitForIdle()
        switchToTextInput()
        assertEquals(flavour.dec11Entry, entryField().editableText(), "text entry shows 11 Dec 2026 in ${flavour.tag}")
        assertEntryHint(flavour)
        captureScreen("picker-deadline-${flavour.tag}-input")
        rule.onNode(hasText(PlannerText.OK) and inDialog).performClick()
        rule.waitForIdle()

        rule.awaitText("Fri 11 Dec 2026")
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.awaitNoText(PlannerText.EDIT_TASK)
        assertEquals(kotlinx.datetime.LocalDate(2026, 12, 11), rule.onFake(fake) { tasks.single().dueDate }, "saved due date")

        // Reopen: 11 Dec is the selected day and the text entry shows the same date.
        openEditorAndPickDate("Pick me")
        rule.awaitText(PlannerText.CHOOSE_DUE_DATE)
        rule.waitForIdle()
        assertSelectedDay(flavour, dec11)
        switchToTextInput()
        assertEquals(flavour.dec11Entry, entryField().editableText(), "reopened text entry in ${flavour.tag}")
        captureScreen("picker-deadline-${flavour.tag}-reopened")
        rule.onNode(hasText(PlannerText.CANCEL) and inDialog).performClick()
    }

    private fun repeatFlow(flavour: Flavour) {
        val fake = FakeTaskOperations().apply {
            seed(testTask("pick", title = "Pick me", category = Category.WORK_TASKS, weekStart = week))
        }
        rule.startApp(fake)
        rule.waitForIdle()
        guardLocale(flavour)

        rule.onNodeWithText("Pick me").performClick()
        rule.awaitText(PlannerText.EDIT_TASK)
        rule.onNodeWithText("Weekly").performClick()
        rule.awaitText(PlannerText.CHOOSE_FIRST_DUE_DATE)
        rule.waitForIdle()
        captureScreen("picker-repeat-${flavour.tag}-calendar")
        // The picker opens on today's month.
        assertMondayFirst(flavour, LocalDate.now(ZoneId.systemDefault()).withDayOfMonth(1))

        switchToTextInput()
        entryField().performTextReplacement(flavour.dec11Digits)
        rule.waitForIdle()
        assertEquals(flavour.dec11Entry, entryField().editableText(), "typed text entry in ${flavour.tag}")
        assertEntryHint(flavour)
        captureScreen("picker-repeat-${flavour.tag}-input")
        rule.onNode(hasText(PlannerText.OK) and inDialog).performClick()
        rule.waitForIdle()

        rule.awaitText("Fri 11 Dec 2026")
        rule.awaitText("Repeats every Friday")
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.awaitNoText(PlannerText.EDIT_TASK)
        val saved = rule.onFake(fake) { tasks.single() }
        assertEquals(kotlinx.datetime.LocalDate(2026, 12, 11), saved.dueDate, "saved due date")
        assertEquals(RepeatRule.WEEKLY, saved.occurrence?.rule, "saved repeat")

        openEditorAndPickDate("Pick me")
        rule.awaitText(PlannerText.CHOOSE_DUE_DATE)
        rule.waitForIdle()
        assertSelectedDay(flavour, dec11)
        switchToTextInput()
        assertEquals(flavour.dec11Entry, entryField().editableText(), "reopened text entry in ${flavour.tag}")
        captureScreen("picker-repeat-${flavour.tag}-reopened")
        rule.onNode(hasText(PlannerText.CANCEL) and inDialog).performClick()
    }

    // Steps and checks

    /** The activity runs in the forced locale; the system locale is logged, and for the en-GB control must differ. */
    private fun guardLocale(flavour: Flavour) {
        val activityTag = rule.activity.resources.configuration.locales[0].toLanguageTag()
        val systemTag = Resources.getSystem().configuration.locales[0].toLanguageTag()
        Log.i(ACCEPTANCE_TAG, "picker test ${flavour.tag}: activity locale=$activityTag, system locale=$systemTag")
        assertEquals(flavour.tag, activityTag, "the activity runs in the forced locale")
        if (flavour.tag == "en-GB") {
            assertNotEquals("en-GB", systemTag, "the en-GB control needs a system locale that is not en-GB (it starts on Monday by itself there)")
        }
    }

    /** Opens [title]'s editor, then the date picker through the "Pick date" chip. */
    private fun openEditorAndPickDate(title: String) {
        rule.onNodeWithText(title).performClick()
        rule.awaitText(PlannerText.EDIT_TASK)
        rule.onNodeWithText(PlannerText.PICK_DATE).performClick()
    }

    private fun switchToTextInput() {
        rule.onNode(hasContentDescription("Switch to text input mode") and inDialog).performClick()
        rule.waitForIdle()
    }

    private fun entryField() = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and inDialog)

    private fun assertEntryHint(flavour: Flavour) {
        rule.onNode(hasContentDescription(flavour.entryHint) and inDialog).assertExistsNode()
    }

    /** A day cell: its localized full-date text, which carries a "Today, " prefix for today, and a click action. */
    private fun dayCell(flavour: Flavour, date: LocalDate) =
        hasText(flavour.fullDate(date), substring = true) and hasClickAction() and inDialog

    private fun assertSelectedDay(flavour: Flavour, date: LocalDate) {
        rule.onNode(dayCell(flavour, date) and isSelected()).assertExistsNode()
    }

    /**
     * Monday is the leftmost weekday header and Sunday the rightmost (Q-2), and [firstOfMonth]'s cell sits under its own
     * weekday's header, so the grid offset is right too: Tue 1 Dec 2026 is in the second column under "Tuesday".
     */
    private fun assertMondayFirst(flavour: Flavour, firstOfMonth: LocalDate) {
        val names = DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) }
        val lefts = names.associateWith { name ->
            rule.onNode(hasContentDescription(name) and inDialog).fetchSemanticsNode("header $name").boundsInWindow.left
        }
        val order = lefts.entries.sortedBy { it.value }.map { it.key }
        Log.i(ACCEPTANCE_TAG, "picker ${flavour.tag}: weekday headers left to right: $order")
        assertEquals(names, order, "weekday headers run Monday to Sunday from the left in ${flavour.tag}; left to right they are $order")

        val cellLeft = rule.onNode(dayCell(flavour, firstOfMonth)).fetchSemanticsNode("cell $firstOfMonth").boundsInWindow.left
        val headerLeft = lefts.getValue(names[firstOfMonth.dayOfWeek.ordinal])
        assertTrue(
            kotlin.math.abs(cellLeft - headerLeft) < 2f,
            "$firstOfMonth (${names[firstOfMonth.dayOfWeek.ordinal]}) sits at x=$cellLeft, its header at x=$headerLeft, in ${flavour.tag}",
        )
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsNode() {
        fetchSemanticsNode("node")
    }
}
