package app.dayflow.planner

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

class PlannerTextTest {

    @Test
    fun everyInputErrorHasAMessage() {
        assertEquals("Enter a title.", PlannerText.inputErrorMessage(TaskInputError.TitleBlank, EnglishWeekRangeFormat, EnglishTaskDateFormat))
        assertEquals(
            "Title is too long: 201 of 200 characters.",
            PlannerText.inputErrorMessage(TaskInputError.TitleTooLong(201, 200), EnglishWeekRangeFormat, EnglishTaskDateFormat),
        )
        assertEquals("Choose a category.", PlannerText.inputErrorMessage(TaskInputError.CategoryMissing, EnglishWeekRangeFormat, EnglishTaskDateFormat))
        assertEquals("This category no longer exists. Choose another.", PlannerText.inputErrorMessage(TaskInputError.CategoryUnknown(app.dayflow.task.CategoryId("gym")), EnglishWeekRangeFormat, EnglishTaskDateFormat))
        assertEquals(
            "Notes are too long: 10,234 of 10,000 characters.",
            PlannerText.inputErrorMessage(TaskInputError.NotesTooLong(10_234, 10_000), EnglishWeekRangeFormat, EnglishTaskDateFormat),
        )
    }

    @Test
    fun aWeekRowNamesTodaysFullDateLastAndOnlyInTheWeekThatHoldsIt() {
        val label = { week: String, today: String ->
            weekPickerRowLabel(
                WeekStart.containing(LocalDate.parse(week)), LocalDate.parse(today), EnglishWeekRangeFormat, EnglishTaskDateFormat,
            )
        }

        assertEquals("Week 51, 14 to 20 December 2026, today is Wednesday 16 December 2026", label("2026-12-14", "2026-12-16"))
        assertEquals("Week 51, 14 to 20 December 2026, today is Monday 14 December 2026", label("2026-12-14", "2026-12-14"))
        assertEquals("Week 51, 14 to 20 December 2026, today is Sunday 20 December 2026", label("2026-12-14", "2026-12-20"))
        assertEquals("Week 51, 14 to 20 December 2026", label("2026-12-14", "2026-12-13"))
        assertEquals("Week 51, 14 to 20 December 2026", label("2026-12-14", "2026-12-21"))
        assertEquals("Week 51, 14 to 20 December 2026", label("2026-12-14", "2025-12-16"), "the same day of another year")
        assertEquals(
            "Week 53, 28 December 2026 to 3 January 2027, today is Friday 1 January 2027", label("2026-12-28", "2027-01-01"),
        )
    }

    @Test
    fun groupsThousands() {
        assertEquals("0", PlannerText.groupThousands(0))
        assertEquals("999", PlannerText.groupThousands(999))
        assertEquals("1,000", PlannerText.groupThousands(1_000))
        assertEquals("10,234", PlannerText.groupThousands(10_234))
        assertEquals("1,234,567", PlannerText.groupThousands(1_234_567))
        assertEquals("-1,000", PlannerText.groupThousands(-1_000))
    }

    @Test
    fun shortTitleTruncatesByCodePointWithoutSplittingSurrogates() {
        assertEquals("Buy milk", PlannerText.shortTitle("Buy milk"))
        assertEquals("abc", PlannerText.shortTitle("abc", maxCodePoints = 3))
        assertEquals("abc…", PlannerText.shortTitle("abcd", maxCodePoints = 3))

        val flags = "🇧🇬" // two regional indicators: 4 UTF-16 units, 2 code points
        assertEquals(flags, PlannerText.shortTitle(flags, maxCodePoints = 2))
        assertEquals("🇧…", PlannerText.shortTitle(flags, maxCodePoints = 1))
        assertEquals("a🇧…", PlannerText.shortTitle("a${flags}b", maxCodePoints = 2))
    }

    @Test
    fun everyMessageHasTextAndExpectedAction() {
        val id = TaskId("t1")
        val complete = PlannerMessage.CompletionFailed(1, id, "Buy milk", completed = true)
        val reopen = PlannerMessage.CompletionFailed(2, id, "Buy milk", completed = false)
        val missing = PlannerMessage.TaskMissing(3, "Buy milk")
        val saved = PlannerMessage.SavedToWeek(4, WeekStart.containing(LocalDate.parse("2026-12-14")), id, TestCategories.SHOPPING.id)

        assertEquals("Couldn't mark “Buy milk” complete.", PlannerText.messageText(complete, EnglishWeekRangeFormat))
        assertEquals("Retry", PlannerText.messageAction(complete))
        assertEquals("Couldn't reopen “Buy milk”.", PlannerText.messageText(reopen, EnglishWeekRangeFormat))
        assertEquals("Retry", PlannerText.messageAction(reopen))
        assertEquals("“Buy milk” no longer exists.", PlannerText.messageText(missing, EnglishWeekRangeFormat))
        assertNull(PlannerText.messageAction(missing))
        assertEquals("Saved to 14–20 Dec 2026.", PlannerText.messageText(saved, EnglishWeekRangeFormat))
        assertEquals("Show", PlannerText.messageAction(saved))
    }

    @Test
    fun deletionTextIsExact() {
        assertEquals("Are you sure you want to delete?", PlannerText.DELETE_CONFIRM_MESSAGE)
        assertEquals("Delete task", PlannerText.DELETE_TASK)
        assertEquals("Cancel", PlannerText.CANCEL)
        assertEquals("Delete", PlannerText.DELETE)
        assertEquals("Couldn't delete the task. Your changes are still here.", PlannerText.DELETE_FAILED)
    }

    @Test
    fun editorBackAndNotesIndicatorLabelsAreExact() {
        assertEquals("Back", PlannerText.BACK)
        assertEquals("Notes", PlannerText.NOTES_INDICATOR)
    }

    @Test
    fun deletionFailureMessageNamesTheShortenedTitleAndOffersRetry() {
        val failed = PlannerMessage.DeletionFailed(5, TaskId("t1"), "Buy milk")
        val long = PlannerMessage.DeletionFailed(6, TaskId("t1"), "x".repeat(50))

        assertEquals("Couldn't delete “Buy milk”.", PlannerText.messageText(failed, EnglishWeekRangeFormat))
        assertEquals("Retry", PlannerText.messageAction(failed))
        assertEquals("Couldn't delete “${"x".repeat(40)}…”.", PlannerText.messageText(long, EnglishWeekRangeFormat))
    }

    @Test
    fun messagesQuoteShortenedTitles() {
        val long = "x".repeat(50)

        assertEquals("“${"x".repeat(40)}…” no longer exists.", PlannerText.messageText(PlannerMessage.TaskMissing(1, long), EnglishWeekRangeFormat))
    }

    // Category headers (plan 002 criteria 1.5 and 3.7)

    @Test
    fun headerCountShowsCompletedOverTotal() {
        assertEquals("3/6", PlannerText.countText(3, 6))
        assertEquals("0/0", PlannerText.countText(0, 0))
        assertEquals("0/2", PlannerText.countText(0, 2))
        assertEquals("12/12", PlannerText.countText(12, 12))
    }

    @Test
    fun headerLabelSpeaksCategoryAndCountInWords() {
        assertEquals("Work Tasks, 3 of 6 completed", PlannerText.categoryHeaderLabel(TestCategories.WORK_TASKS, 3, 6))
        assertEquals("Personal Development, 0 of 1 completed", PlannerText.categoryHeaderLabel(TestCategories.PERSONAL_DEVELOPMENT, 0, 1))
        assertEquals("Shopping, 2 of 2 completed", PlannerText.categoryHeaderLabel(TestCategories.SHOPPING, 2, 2))
        assertEquals("Fitness, no tasks", PlannerText.categoryHeaderLabel(TestCategories.FITNESS, 0, 0))
        TestCategories.all.forEach {
            assertEquals("${it.name}, no tasks", PlannerText.categoryHeaderLabel(it, 0, 0))
        }
    }

    @Test
    fun headerExpansionStateAndActionDescribeTheCurrentStateAndWhatATapDoes() {
        assertEquals("Expanded", PlannerText.expansionState(isExpanded = true))
        assertEquals("Collapsed", PlannerText.expansionState(isExpanded = false))
        assertEquals("Collapse", PlannerText.expansionAction(isExpanded = true))
        assertEquals("Expand", PlannerText.expansionAction(isExpanded = false))
    }

    @Test
    fun headerAddButtonNamesItsCategory() {
        assertEquals("Add task to Work Tasks", PlannerText.addToCategoryLabel(TestCategories.WORK_TASKS))
        assertEquals("Add task to Personal Development", PlannerText.addToCategoryLabel(TestCategories.PERSONAL_DEVELOPMENT))
        assertEquals(TestCategories.all.size, TestCategories.all.map(PlannerText::addToCategoryLabel).toSet().size)
    }

    // Planner, picker and subtask shortcuts (AC-TF49, AC-TF52, AC-TF55 to AC-TF58, AC-TF61)

    @Test
    fun theShortcutWordsAreExactlyTheApprovedOnes() {
        assertEquals("Weekly", PlannerText.WEEKLY)
        assertEquals("Weekly, return to current week", PlannerText.WEEKLY_RETURN_TO_CURRENT)
        assertEquals("Subtask removed", PlannerText.SUBTASK_REMOVED)
        assertEquals("Undo", PlannerText.UNDO)
        assertEquals("Use date", PlannerText.USE_DATE)
        assertEquals("Next", PlannerText.NEXT)
        assertEquals("Check", PlannerText.SWIPE_CHECK)
        assertEquals("Reopen", PlannerText.SWIPE_REOPEN)
        assertEquals("OK", PlannerText.OK, "the reminder time picker keeps OK")
    }

    @Test
    fun theRemoveButtonIsNamedByTheSubtaskTitleOrItsNumberWhenBlank() {
        assertEquals("Remove subtask Passport", PlannerText.removeSubtaskLabel("Passport", 1))
        assertEquals("Remove subtask Passport", PlannerText.removeSubtaskLabel("Passport", 7))
        assertEquals("Remove subtask 2", PlannerText.removeSubtaskLabel("", 2))
        assertEquals("Remove subtask 3", PlannerText.removeSubtaskLabel("   ", 3))
    }

    @Test
    fun aRestoredSubtaskIsAnnouncedByItsTitleOrItsNumberWhenBlank() {
        assertEquals("Passport restored", PlannerText.subtaskRestored("Passport", 1))
        assertEquals("Subtask 2 restored", PlannerText.subtaskRestored("", 2))
        assertEquals("Subtask 3 restored", PlannerText.subtaskRestored("  ", 3))
    }

    @Test
    fun aTickAnnouncementNamesTheItemAndOnlyMentionsTheParentWhenItChanged() {
        assertEquals("Passport checked", PlannerText.tickAnnouncement("Passport", checked = true, parentCompleted = null))
        assertEquals("Passport unchecked", PlannerText.tickAnnouncement("Passport", checked = false, parentCompleted = null))
        assertEquals(
            "Charger checked. Task completed",
            PlannerText.tickAnnouncement("Charger", checked = true, parentCompleted = true),
        )
        assertEquals(
            "Charger unchecked. Task reopened",
            PlannerText.tickAnnouncement("Charger", checked = false, parentCompleted = false),
        )
    }
}
