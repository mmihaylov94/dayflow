package app.dayflow.task

import app.dayflow.testing.TestCategories
import app.dayflow.task.TaskInputError.CategoryMissing
import app.dayflow.task.TaskInputError.CategoryUnknown
import app.dayflow.task.TaskInputError.NotesTooLong
import app.dayflow.task.TaskInputError.TitleBlank
import app.dayflow.task.TaskInputError.TitleTooLong
import app.dayflow.task.TaskInputValidationResult.Invalid
import app.dayflow.task.TaskInputValidationResult.Valid
import kotlin.test.Test
import kotlin.test.assertEquals

class TaskInputValidationTest {

    private val grinningFace = "😀"

    private fun assertValid(expected: Valid, title: String, categoryId: String?, notes: String?) {
        assertEquals(expected, validateTaskInput(title, categoryId?.let(::CategoryId), notes))
    }

    private fun assertInvalid(expected: List<TaskInputError>, title: String, categoryId: String?, notes: String?) {
        assertEquals(Invalid(expected), validateTaskInput(title, categoryId?.let(::CategoryId), notes))
    }

    // Code-point counter

    @Test
    fun countCodePointsOfEmptyStringIsZero() {
        assertEquals(0, countCodePoints(""))
    }

    @Test
    fun countCodePointsCountsAsciiAndBmpCharactersOnce() {
        assertEquals(3, countCodePoints("abc"))
        assertEquals(1, countCodePoints("é"))
        assertEquals(2, countCodePoints("é"))
    }

    @Test
    fun countCodePointsCountsSurrogatePairOnce() {
        assertEquals(2, grinningFace.length)
        assertEquals(1, countCodePoints(grinningFace))
    }

    @Test
    fun countCodePointsCountsCombinedEmojiByCodePoint() {
        val flagGb = "🇬🇧"
        val family = "👨‍👩‍👧‍👦"
        assertEquals(2, countCodePoints(flagGb))
        assertEquals(7, countCodePoints(family))
    }

    @Test
    fun countCodePointsCountsUnpairedSurrogatesIndividually() {
        assertEquals(1, countCodePoints("\uD83D"))
        assertEquals(2, countCodePoints("a\uDE00"))
        assertEquals(2, countCodePoints("\uDE00\uD83D"))
        assertEquals(2, countCodePoints("\uD83Da"))
    }

    // Valid input and title

    @Test
    fun validInputReturnsNormalizedValues() {
        assertValid(Valid("Buy milk", TestCategories.SHOPPING.id, "2 litres"), "Buy milk", "shopping", "2 litres")
    }

    @Test
    fun titleOuterWhitespaceIsTrimmed() {
        assertValid(Valid("Plan sprint", TestCategories.WORK_TASKS.id, null), " \t\n Plan sprint \r\n ", "work_tasks", null)
        assertValid(Valid("Plan", TestCategories.WORK_TASKS.id, null), " Plan　", "work_tasks", null)
    }

    @Test
    fun titleInternalWhitespaceAndLineBreaksArePreserved() {
        val title = "[Mon]  call\n\tmum"
        assertValid(Valid(title, TestCategories.PERSONAL_DEVELOPMENT.id, null), title, "personal_development", null)
    }

    @Test
    fun emptyTitleIsRejected() {
        assertInvalid(listOf(TitleBlank), "", "events", null)
    }

    @Test
    fun whitespaceOnlyTitleIsRejected() {
        listOf("   ", "\t\n\r\n", " 　", " ").forEach { title ->
            assertInvalid(listOf(TitleBlank), title, "events", null)
        }
    }

    @Test
    fun longWhitespaceOnlyTitleReportsBlankNotTooLong() {
        assertInvalid(listOf(TitleBlank), " ".repeat(500), "events", null)
    }

    // Title boundaries

    @Test
    fun titleOf200CodePointsIsValid() {
        val title = "a".repeat(200)
        assertValid(Valid(title, TestCategories.RANDOM.id, null), title, "random", null)
    }

    @Test
    fun titleOf201CodePointsIsRejected() {
        assertInvalid(listOf(TitleTooLong(201, 200)), "a".repeat(201), "random", null)
    }

    @Test
    fun titleLengthIsMeasuredAfterTrimming() {
        assertValid(Valid("a".repeat(200), TestCategories.RANDOM.id, null), "  " + "a".repeat(200) + "\n", "random", null)
    }

    @Test
    fun titleLimitCountsCodePointsNotUtf16Units() {
        val emojiTitle = grinningFace.repeat(200)
        assertEquals(400, emojiTitle.length)
        assertValid(Valid(emojiTitle, TestCategories.FITNESS.id, null), emojiTitle, "fitness", null)
        assertInvalid(listOf(TitleTooLong(201, 200)), grinningFace.repeat(201), "fitness", null)
        val mixedTitle = "a".repeat(199) + grinningFace
        assertEquals(201, mixedTitle.length)
        assertValid(Valid(mixedTitle, TestCategories.FITNESS.id, null), mixedTitle, "fitness", null)
    }

    // Category

    @Test
    fun missingCategoryIsRejected() {
        assertInvalid(listOf(CategoryMissing), "Title", null, null)
    }

    @Test
    fun pureValidationChecksOnlyThatACategoryIsPresent() {
        // V2 section 3: whether the id is in the catalog is the repository's check, inside its write transaction.
        listOf("", "Shopping", "SHOPPING", " shopping", "groceries").forEach { id ->
            assertValid(Valid("Title", CategoryId(id), null), "Title", id, null)
        }
    }

    // Notes

    @Test
    fun absentNotesAreNull() {
        assertValid(Valid("Title", TestCategories.EVENTS.id, null), "Title", "events", null)
    }

    @Test
    fun blankNotesAreTreatedAsAbsent() {
        listOf("", "   ", "\n\t\r\n").forEach { notes ->
            assertValid(Valid("Title", TestCategories.EVENTS.id, null), "Title", "events", notes)
        }
    }

    @Test
    fun blankNotesOverTheLimitAreAbsentNotAnError() {
        assertValid(Valid("Title", TestCategories.EVENTS.id, null), "Title", "events", " ".repeat(20_000))
    }

    @Test
    fun multilineNotesArePreservedExactly() {
        val notes = "  line 1\n\nline 3\r\n  "
        assertValid(Valid("Title", TestCategories.EVENTS.id, notes), "Title", "events", notes)
    }

    // Notes boundaries

    @Test
    fun notesOf10000CodePointsAreValid() {
        val notes = "a".repeat(10_000)
        assertValid(Valid("Title", TestCategories.EVENTS.id, notes), "Title", "events", notes)
    }

    @Test
    fun notesOf10001CodePointsAreRejected() {
        assertInvalid(listOf(NotesTooLong(10_001, 10_000)), "Title", "events", "a".repeat(10_001))
    }

    @Test
    fun notesLimitCountsCodePointsNotUtf16Units() {
        val emojiNotes = grinningFace.repeat(10_000)
        assertEquals(20_000, emojiNotes.length)
        assertValid(Valid("Title", TestCategories.EVENTS.id, emojiNotes), "Title", "events", emojiNotes)
        assertInvalid(listOf(NotesTooLong(10_001, 10_000)), "Title", "events", emojiNotes + "a")
    }

    @Test
    fun notesLengthIncludesLineBreaksAndOuterWhitespace() {
        val withNewline = "a".repeat(9_999) + "\n"
        assertValid(Valid("Title", TestCategories.EVENTS.id, withNewline), "Title", "events", withNewline)
        assertInvalid(listOf(NotesTooLong(10_001, 10_000)), "Title", "events", "a".repeat(9_999) + "\r\n")
        assertInvalid(listOf(NotesTooLong(10_001, 10_000)), "Title", "events", " " + "a".repeat(10_000))
    }

    // Multiple errors

    @Test
    fun allFieldErrorsAreReportedTogetherInFieldOrder() {
        assertInvalid(
            listOf(TitleBlank, CategoryMissing, NotesTooLong(10_001, 10_000)),
            "  ",
            null,
            "a".repeat(10_001),
        )
    }

    @Test
    fun errorInOneFieldDoesNotHideErrorsInOthers() {
        assertInvalid(listOf(TitleTooLong(201, 200), CategoryMissing), "a".repeat(201), null, null)
        assertInvalid(listOf(CategoryMissing, NotesTooLong(10_001, 10_000)), "ok", null, "a".repeat(10_001))
    }

    @Test
    fun errorFieldsMatchTheirVariants() {
        assertEquals(TaskInputField.TITLE, TitleBlank.field)
        assertEquals(TaskInputField.TITLE, TitleTooLong(201, 200).field)
        assertEquals(TaskInputField.CATEGORY, CategoryMissing.field)
        assertEquals(TaskInputField.CATEGORY, CategoryUnknown(CategoryId("x")).field)
        assertEquals(TaskInputField.NOTES, NotesTooLong(10_001, 10_000).field)
    }
}
