package app.dayflow.acceptance

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.AndroidTaskDateFormat
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerText
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.ui.ConflictSamples
import app.dayflow.sync.ui.ConflictsAlert
import app.dayflow.sync.ui.ConflictsEffects
import app.dayflow.sync.ui.ConflictsPages
import app.dayflow.sync.ui.ConflictsText
import app.dayflow.sync.ui.ConflictsViewModel
import app.dayflow.sync.ui.FakeConflictResolver
import app.dayflow.sync.ui.row
import app.dayflow.sync.ui.text
import app.dayflow.task.TaskDraft
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.theme.DayflowTheme
import java.util.Locale
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pages of the sync conflicts and notices (V3-16) by themselves, over a fake resolver. What a choice does is covered on
 * the host; here it is what a device adds: focus, spoken names and roles, large text, touch targets and long values.
 */
@RunWith(AndroidJUnit4::class)
class ConflictsAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hints = mutableListOf<String>()
    private var exports = 0
    private lateinit var resolver: FakeConflictResolver
    private lateinit var viewModel: ConflictsViewModel

    @After
    fun tearDown() = scope.cancel()

    private fun show(vararg entries: ConflictDetails) {
        resolver = FakeConflictResolver(*entries)
        rule.runOnUiThread { viewModel = ConflictsViewModel(resolver, FakeTaskOperations(), coroutineScope = scope) }
        rule.setContent {
            DayflowTheme {
                CompositionLocalProvider(
                    LocalWeekRangeFormat provides AndroidWeekRangeFormat(Locale.UK),
                    LocalTaskDateFormat provides AndroidTaskDateFormat(Locale.UK),
                ) {
                    val snackbars = remember { SnackbarHostState() }
                    val today = LocalDate(2027, 1, 4)
                    Box {
                        ConflictsEffects(viewModel, isOnProfile = true, today, snackbars, onOpenProfile = {}, onOpenEditor = { _, hint -> hints += hint })
                        ConflictsPages(viewModel, today, snackbars, { enabled, onBack -> BackHandler(enabled, onBack) }, onExportBackup = { exports++ })
                    }
                }
            }
        }
        rule.runOnIdle { viewModel.open() }
        rule.waitForIdle()
    }

    private fun card(entry: ConflictDetails) = "${entry.itemName}, ${ConflictsText.line(entry)}"
    private fun open(entry: ConflictDetails) {
        rule.onNodeWithContentDescription(card(entry)).performScrollTo().performClick()
        rule.awaitText(ConflictsText.ENTRY_TITLE)
    }

    private fun button(label: String): SemanticsNodeInteraction = rule.onNode(hasClickAction() and hasText(label))
    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
    private fun assertTarget(node: SemanticsNodeInteraction) =
        node.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)

    private fun awaitFocus(text: String) = rule.waitUntil(5_000) {
        rule.onAllNodes(isFocused() and hasText(text), useUnmergedTree = false).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun theListSpeaksItsCardsAndNoticesAndFocusesItsTop() {
        show(ConflictSamples.schedule, ConflictSamples.changed)
        awaitFocus(ConflictsText.INTRO)
        rule.onNodeWithContentDescription(card(ConflictSamples.schedule)).assert(hasRole(Role.Button))
        val notice = ConflictsText.notice(ConflictSamples.changed)
        listOf("Delete again", "Dismiss").forEach { assertTarget(rule.onNodeWithContentDescription("$it: $notice").assert(hasRole(Role.Button))) }
        captureScreen("conflicts-list")
        rule.onNodeWithContentDescription("Dismiss: $notice").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(ConflictsText.NOTICES).assertCountEquals(0)
        awaitFocus(ConflictsText.INTRO)
    }

    /** The list was scrolled, so its top was not even there. */
    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun aChoiceOnANoticeReturnsToTheTopOfALongList() {
        show(ConflictSamples.schedule, ConflictSamples.copy, *ConflictSamples.notices.toTypedArray())
        awaitFocus(ConflictsText.INTRO)
        val last = "Dismiss: ${ConflictsText.notice(ConflictSamples.notices.last())}"
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription(last))
        rule.onNodeWithContentDescription(last).performScrollTo().performClick()
        awaitFocus(ConflictsText.INTRO)
        rule.onNodeWithText(ConflictsText.INTRO).assertIsDisplayed()
        rule.runOnIdle { assertEquals(1, resolver.closed.size) }
    }

    /** On a wide screen each text fits on one line, and the lines are not equally long. */
    @ForcedDisplay(widthDp = 840, fontScale = 1f)
    @Test
    fun theActionsOfEveryNoticeSitAtTheEdgeOfItsCard() {
        val notices = listOf(ConflictSamples.changed, ConflictSamples.notices.last())
        show(*notices.toTypedArray())
        val edges = notices.map { rule.onNodeWithContentDescription("Dismiss: ${ConflictsText.notice(it)}").fetchSemanticsNode().boundsInRoot.right }
        assertEquals(edges[0], edges[1], 1f)
    }

    @Test
    fun aChoiceReturnsToTheListWithItsMessage() {
        show(ConflictSamples.schedule)
        open(ConflictSamples.schedule)
        awaitFocus("Water plants")
        button("Keep other").performClick()
        rule.awaitText("Kept the other version")
        rule.awaitText(ConflictsText.NONE)
        awaitFocus(ConflictsText.NONE)
    }

    @Test
    fun discardAsksAndCancelKeepsTheEntry() {
        show(ConflictSamples.deleted)
        open(ConflictSamples.deleted)
        button(ConflictsText.DISCARD).performClick()
        rule.awaitText(ConflictsText.DISCARD_TITLE)
        button(ConflictsText.CANCEL).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(ConflictsText.DISCARD_TITLE).assertCountEquals(0)
        button("Restore").assertIsDisplayed()
        rule.runOnIdle { assertEquals(emptyList(), resolver.closed) }
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun aShortenedEntrySaysSoAboveItsVersionAndItsButtons() {
        show(ConflictSamples.shortened)
        open(ConflictSamples.shortened)
        val note = rule.onNodeWithText(ConflictsText.SHORTENED).performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(true, button("Restore").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top >= note.bottom)
        captureScreen("conflicts-shortened")
    }

    @Test
    fun aStoppedChoiceFocusesItsReason() {
        show(ConflictSamples.deleted)
        resolver.answer = { _, _ -> ResolveOutcome.Refused("T1") }
        open(ConflictSamples.deleted)
        button("Restore").performClick()
        val reason = ConflictsText.alert(ConflictsAlert.Refused("T1"), ConflictSamples.deleted)
        rule.awaitText(reason)
        rule.onNodeWithText(reason).assertIsDisplayed()
        rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and hasText(reason)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(isFocused()).assertTextEquals(reason)
        captureScreen("conflicts-refused")
    }

    @Test
    fun aChoiceThatNeedsAnEditHandsOverTheHintAndStays() {
        show(ConflictSamples.doesNotFit)
        resolver.answer = { _, _ ->
            ResolveOutcome.OpenEditor(ConflictSamples.doesNotFit.id, null, TaskDraft("Water plants", null, null, null, plannedTime = LocalTime(14, 0)), rule = "T1")
        }
        open(ConflictSamples.doesNotFit)
        button("Keep mine").performClick()
        rule.waitUntil(5_000) { hints.isNotEmpty() }
        rule.runOnIdle { assertEquals(emptyList(), resolver.closed) }
        rule.onNodeWithText(ConflictsText.ENTRY_TITLE).assertIsDisplayed()
    }

    @Test
    fun openSubtasksAreAskedAboutAgain() {
        show(ConflictSamples.completion)
        resolver.answer = { _, choice -> if (choice == null) ResolveOutcome.NeedsSubtaskChoice(1, 2) else ResolveOutcome.Done }
        open(ConflictSamples.completion)
        button("Apply again").performClick()
        rule.awaitText(PlannerText.COMPLETE_OPEN_SUBTASKS_TITLE)
        button(PlannerText.COMPLETE_ALL).performClick()
        rule.awaitText("Task completed")
    }

    @Test
    fun aLongValueShowsFourLinesUntilItIsOpened() {
        val notes = List(40) { "A line of notes about the garden" }.joinToString(" ")
        val long = ConflictSamples.schedule.copy(
            unit = "content",
            mine = listOf(row("content_mode" to text("notes"), "notes" to text(notes))),
            other = listOf(row("content_mode" to text("notes"), "notes" to text("Short"))),
        )
        show(long)
        open(long)
        assertTarget(button(ConflictsText.SHOW_FULL_TEXT).performScrollTo())
        button(ConflictsText.SHOW_FULL_TEXT).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(ConflictsText.SHOW_FULL_TEXT).assertCountEquals(0)
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun largeTextStacksTheFooterAndKeepsEveryActionReachable() {
        show(ConflictSamples.replacedOccurrence, ConflictSamples.tooLarge)
        open(ConflictSamples.replacedOccurrence)
        listOf("Discard", "Restore as a one-off task").forEach { assertTarget(button(it).assertIsDisplayed()) }
        val discard = button("Discard").fetchSemanticsNode().boundsInRoot
        val restore = button("Restore as a one-off task").fetchSemanticsNode().boundsInRoot
        assertEquals(true, restore.top >= discard.bottom, "stacked")
        captureScreen("conflicts-entry-large-text")
        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.waitForIdle()
        open(ConflictSamples.tooLarge)
        button(ConflictsText.EXPORT_BACKUP).performClick()
        rule.runOnIdle { assertEquals(1, exports) }
    }
}
