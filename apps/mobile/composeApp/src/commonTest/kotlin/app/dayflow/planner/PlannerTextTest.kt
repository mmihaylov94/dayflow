package app.dayflow.planner

import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.WeekStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

class PlannerTextTest {

    @Test
    fun everyInputErrorHasAMessage() {
        assertEquals("Enter a title.", PlannerText.inputErrorMessage(TaskInputError.TitleBlank))
        assertEquals(
            "Title is too long: 201 of 200 characters.",
            PlannerText.inputErrorMessage(TaskInputError.TitleTooLong(201, 200)),
        )
        assertEquals("Choose a category.", PlannerText.inputErrorMessage(TaskInputError.CategoryMissing))
        assertEquals("Choose a category.", PlannerText.inputErrorMessage(TaskInputError.CategoryUnknown("gym")))
        assertEquals(
            "Notes are too long: 10,234 of 10,000 characters.",
            PlannerText.inputErrorMessage(TaskInputError.NotesTooLong(10_234, 10_000)),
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
        val saved = PlannerMessage.SavedToWeek(4, WeekStart.containing(LocalDate.parse("2026-12-14")))

        assertEquals("Couldn't mark “Buy milk” complete.", PlannerText.messageText(complete))
        assertEquals("Retry", PlannerText.messageAction(complete))
        assertEquals("Couldn't reopen “Buy milk”.", PlannerText.messageText(reopen))
        assertEquals("Retry", PlannerText.messageAction(reopen))
        assertEquals("“Buy milk” no longer exists.", PlannerText.messageText(missing))
        assertNull(PlannerText.messageAction(missing))
        assertEquals("Saved to 14 – 20 Dec 2026.", PlannerText.messageText(saved))
        assertEquals("Show", PlannerText.messageAction(saved))
    }

    @Test
    fun messagesQuoteShortenedTitles() {
        val long = "x".repeat(50)

        assertEquals("“${"x".repeat(40)}…” no longer exists.", PlannerText.messageText(PlannerMessage.TaskMissing(1, long)))
    }
}
