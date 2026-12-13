package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TaggingTaskDateFormat
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/**
 * F001 FU3: formatting task dates is display only. The same stored task gives different due and reminder text under two
 * [TaskDateFormat] instances (a locale change), while the stored task, the editor's field values and the written draft
 * stay exactly as they were.
 */
class TaskDateDisplayOnlyTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val today = LocalDate.parse("2026-12-09")
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val task = testTask(
        "dated",
        title = "Pay rent",
        weekStart = week("2026-12-28"),
        dueDate = LocalDate.parse("2027-01-01"),
        reminderAt = LocalDateTime.parse("2027-01-03T09:05"),
    )

    private fun TestScope.viewModel(): WeeklyPlannerViewModel {
        tasks.seed(task)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
    }

    /** Every date text a screen shows for [task], from [dates]. */
    private fun texts(due: LocalDate, reminder: LocalDateTime, dates: TaskDateFormat): List<String> = listOf(
        formatDueLabel(due, today, completed = false, dates = dates),
        formatEditorDate(due, dates),
        formatReminder(reminder, dates, is24Hour = true),
        formatReminder(reminder, dates, is24Hour = false),
        formatHistoryDate(due, today, dates),
    )

    @Test
    fun aLocaleChangeChangesTheDueAndReminderTextButNotTheStoredTaskOrTheDraft() = runTest {
        val vm = viewModel()
        vm.openTask(task)
        val detail = assertNotNull(vm.uiState.detail?.task)
        val due = assertNotNull(detail.dueDate)
        val reminder = assertNotNull(detail.reminderAt)
        vm.editFromDetail()
        vm.flushDraft()
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        val storedBefore = tasks.tasks.single()
        val draftBefore = assertNotNull(drafts.stored)
        val writesBefore = drafts.saveCalls
        val fieldsBefore = assertNotNull(vm.uiState.editor).fields

        val english = texts(due, reminder, EnglishTaskDateFormat)
        val tagged = texts(due, reminder, TaggingTaskDateFormat)

        assertEquals(
            listOf("Planned Fri 1 Jan 2027", "Friday 1 January 2027", "03/01/2027, 09:05", "03/01/2027, 9:05 am", "Fri 1 Jan 2027"),
            english,
        )
        assertEquals(
            listOf(
                "Planned wdm+y(2027-01-01)",
                "full(2027-01-01)",
                "reminder24(2027-01-03T09:05)",
                "reminder12(2027-01-03T09:05)",
                "wdm+y(2027-01-01)",
            ),
            tagged,
        )
        english.zip(tagged).forEach { (a, b) -> assertNotEquals(a, b, "the two formatters give different text") }

        // Formatting touched nothing: the stored task, the editor's values and the draft are unchanged.
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
        assertEquals(storedBefore, tasks.tasks.single())
        assertEquals(LocalDate.parse("2027-01-01"), tasks.tasks.single().dueDate)
        assertEquals(LocalDateTime.parse("2027-01-03T09:05"), tasks.tasks.single().reminderAt)
        assertEquals(fieldsBefore, assertNotNull(vm.uiState.editor).fields)
        assertEquals(LocalDate.parse("2027-01-01"), vm.uiState.editor?.fields?.dueDate)
        assertEquals(LocalDateTime.parse("2027-01-03T09:05"), vm.uiState.editor?.fields?.reminderAt)
        assertEquals(draftBefore, drafts.stored)
        assertEquals(writesBefore, drafts.saveCalls, "no draft write")
    }
}
