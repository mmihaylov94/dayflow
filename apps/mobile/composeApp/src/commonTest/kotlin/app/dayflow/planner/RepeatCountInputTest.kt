package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * The "After N" field (F001 F1, D028, D031): every digit is kept (never shortened into another number), surrounding
 * spaces trimmed, thousands separators dropped, signs, decimals, zero-led groups, non-thousands inner spaces and letters
 * refused whole, at most 18 digits, 1..999 valid, no Int overflow, and the typed count survives the recoverable draft.
 */
class RepeatCountInputTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)

    /** Edits that would change the value silently if their non-digits were dropped (D028, D031). */
    private val refusedEdits = listOf(
        "-5", "+5", "0.5", "1.5", "1,5", "1,00", "1.000,000", "abc", ",", "1,000.5", "5-",
        "0.500", "0,005", "0 500", "1 5", "0 5", "12 34", "1  000", "1 000,000", "1  000",
    )

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    /** A new Daily task ending "After" with the count field empty. */
    private fun TestScope.counting(drafts: FakeEditorDraftStore = FakeEditorDraftStore()): WeeklyPlannerViewModel {
        val vm = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
        runCurrent()
        vm.startNewTask(TestCategories.FITNESS.id)
        vm.updateTitle("Stretch")
        vm.selectRepeat(RepeatRule.DAILY)
        vm.selectRepeatEnd(RepeatEndKind.COUNT)
        return vm
    }

    private fun WeeklyPlannerViewModel.assertRefused(text: String) {
        assertEquals(0, tasks.createCalls, "\"$text\" is not saved")
        assertIs<TaskInputError.RepeatCountOutOfRange>(editor.errorFor(TaskInputField.REPEAT_END), text)
        assertEquals(TaskInputField.REPEAT_END, editor.focusRequest?.field)
        assertTrue(editor.moreExpanded)
    }

    @Test
    fun outOfRangeCountsAreKeptVerbatimAndRefused() = runTest {
        val vm = counting()
        val values = listOf(
            "", "0", "1000", "3650", "2147483647", "2147483648", "999999999999999999", "922337203685477580",
        )
        values.forEach { text ->
            vm.updateRepeatCount(text)
            assertEquals(text, vm.editor.fields.repeatCountText, "kept verbatim")
            vm.save()
            vm.assertRefused(text)
            val end = assertIs<RepeatEnd.AfterCount>(vm.editor.fields.repeatEnd)
            assertTrue(end.count !in 1..999, "$text never becomes a valid count (${end.count})")
        }
    }

    @Test
    fun oneAnd999AreSaved() = runTest {
        listOf(1, 999).forEach { count ->
            val vm = counting()
            vm.updateRepeatCount(count.toString())
            vm.save()
            runCurrent()
            assertNull(vm.uiState.editor, "$count saves")
            assertEquals(RepeatEnd.AfterCount(count), tasks.savedDrafts.last().repeatEnd)
        }
    }

    @Test
    fun anEditBeyond18DigitsIsRefusedWhole() = runTest {
        val vm = counting()
        vm.updateRepeatCount("123")
        vm.updateRepeatCount("1234567890123456789")
        assertEquals("123", vm.editor.fields.repeatCountText, "19 digits: the field keeps its text")
        vm.updateRepeatCount("123456789012345678")
        vm.updateRepeatCount("1234567890123456780")
        assertEquals("123456789012345678", vm.editor.fields.repeatCountText, "one more digit is refused")
        vm.updateRepeatCount("9223372036854775807") // Long.MAX_VALUE has 19 digits
        assertEquals("123456789012345678", vm.editor.fields.repeatCountText)
    }

    @Test
    fun pastedSpacesAndSeparatorsAreDropped() = runTest {
        val vm = counting()
        vm.updateRepeatCount(" 1,000 ")
        assertEquals("1000", vm.editor.fields.repeatCountText)
        vm.save()
        vm.assertRefused("1000")
    }

    @Test
    fun groupedThousandsAreAcceptedAsDigits() = runTest {
        listOf(
            "1.000" to "1000",
            "12,345,678" to "12345678",
            "1 000" to "1000",
            "1 000" to "1000",
            "12 345 678" to "12345678",
            "1 000 000" to "1000000",
        ).forEach { (pasted, digits) ->
            val vm = counting()
            vm.updateRepeatCount(pasted)
            assertEquals(digits, vm.editor.fields.repeatCountText, pasted)
            vm.save()
            vm.assertRefused(pasted)
        }
    }

    @Test
    fun surroundingSpacesAreTrimmedAndDigitsKeptAsTyped() = runTest {
        listOf(" 42 " to "42", "0005" to "0005", " 7\t" to "7").forEach { (pasted, kept) ->
            val vm = counting()
            vm.updateRepeatCount(pasted)
            assertEquals(kept, vm.editor.fields.repeatCountText, "\"$pasted\"")
        }
    }

    @Test
    fun signsDecimalsAndLettersAreRefusedWhole() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = counting(drafts)
        vm.updateRepeatCount("12")
        settle()
        assertEquals(12L, assertNotNull(drafts.stored).repeatCount)
        refusedEdits.forEach { text ->
            vm.updateRepeatCount(text)
            settle()
            assertEquals("12", vm.editor.fields.repeatCountText, "\"$text\" keeps the field")
            assertEquals(12L, assertNotNull(drafts.stored).repeatCount, "\"$text\" keeps the draft")
        }
    }

    @Test
    fun refusedPastesLeaveAnEmptyFieldEmpty() = runTest {
        refusedEdits.forEach { text ->
            val vm = counting()
            vm.updateRepeatCount(text)
            assertEquals("", vm.editor.fields.repeatCountText, "\"$text\" into an empty field")
        }
    }

    @Test
    fun typingThousandsKeyByKeyGivesThePastedNumber() = runTest {
        val vm = counting()
        listOf("1", "1,", "1", "10", "100", "1000").forEach { vm.updateRepeatCount(it) }
        assertEquals("1000", vm.editor.fields.repeatCountText, "\"1,\" is refused, then \"000\" is typed")
    }

    @Test
    fun correctingTheCountLetsSaveSucceed() = runTest {
        val vm = counting()
        vm.updateRepeatCount("1000")
        vm.save()
        vm.assertRefused("1000")
        vm.updateRepeatCount("10")
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(RepeatEnd.AfterCount(10), tasks.savedDrafts.single().repeatEnd)
    }

    @Test
    fun theDraftKeepsTheTypedCount() = runTest {
        listOf("1000" to "1000", "3650" to "3650", "999999999999999999" to "999999999999999999", "0005" to "5")
            .forEach { (typed, restored) ->
                val drafts = FakeEditorDraftStore()
                val vm = counting(drafts)
                vm.updateRepeatCount(typed)
                settle()
                assertEquals(typed.toLong(), assertNotNull(drafts.stored).repeatCount)

                val again = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(drafts.stored), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope)
                settle()
                val fields = assertNotNull(again.uiState.editor).fields
                assertEquals(RepeatEndKind.COUNT, fields.repeatEndKind)
                assertEquals(restored, fields.repeatCountText, "restored after process death")
            }
    }

    /** AC1.1, AC1.2 (post-v2 smoke fixes): 16 dp corners, 96 dp minimum, wider when "999" needs it at large text. */
    @Test
    fun theCountFieldIsRoundedAndGrowsForThreeDigits() {
        assertEquals(androidx.compose.foundation.shape.RoundedCornerShape(16.dp), CountFieldShape)
        assertEquals(96.dp, countFieldWidth(20.dp), "default text: the 96 dp minimum")
        assertEquals(96.dp, countFieldWidth(56.dp), "exactly the minimum")
        assertEquals(100.dp, countFieldWidth(60.dp), "200% text: the digits plus 40 dp of padding")
    }

    @Test
    fun theDraftCountNeverWrapsIntoARange() {
        assertEquals(0, repeatCountForDraft(null))
        assertEquals(999, repeatCountForDraft(999))
        assertEquals(Int.MAX_VALUE, repeatCountForDraft(Int.MAX_VALUE.toLong()))
        assertEquals(Int.MAX_VALUE, repeatCountForDraft(Int.MAX_VALUE + 1L))
        assertEquals(Int.MAX_VALUE, repeatCountForDraft(4_294_967_297L), "2^32 + 1 would wrap to 1")
        assertEquals(Int.MAX_VALUE, repeatCountForDraft(999_999_999_999_999_999L))
    }
}
