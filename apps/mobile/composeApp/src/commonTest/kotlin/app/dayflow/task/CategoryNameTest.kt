package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CategoryNameTest {

    private fun valid(name: String): CategoryNameValidation.Valid = assertIs<CategoryNameValidation.Valid>(validateCategoryName(name))

    @Test
    fun aNameIsTrimmedAndItsKeyIsLowercase() {
        val result = valid("  Home Office \t")

        assertEquals("Home Office", result.name)
        assertEquals("home office", result.key)
    }

    @Test
    fun emptyAndWhitespaceOnlyNamesAreBlank() {
        assertEquals(CategoryNameValidation.Blank, validateCategoryName(""))
        assertEquals(CategoryNameValidation.Blank, validateCategoryName("   \t\n "))
    }

    @Test
    fun fortyCodePointsAreAllowedAndFortyOneAreTooLong() {
        assertEquals("a".repeat(40), valid("a".repeat(40)).name)

        assertEquals(CategoryNameValidation.TooLong(41, 40), validateCategoryName("a".repeat(41)))
    }

    @Test
    fun theLengthIsMeasuredAfterTrimming() {
        assertEquals("a".repeat(40), valid("  " + "a".repeat(40) + "  ").name)
    }

    @Test
    fun theLengthCountsCodePointsNotUtf16Units() {
        val emoji = "\uD83D\uDE00" // one code point, two UTF-16 units
        assertEquals(emoji.repeat(40), valid(emoji.repeat(40)).name)

        assertEquals(CategoryNameValidation.TooLong(41, 40), validateCategoryName(emoji.repeat(41)))
    }

    @Test
    fun bulgarianNamesFoldToTheSameKeyWhateverTheirCase() {
        assertEquals("работа", valid("РАБОТА").key)
        assertEquals(valid("Работа").key, valid("  работа ").key)
        assertEquals(categoryNameKey("РАБОТА"), categoryNameKey("работа"))
    }

    @Test
    fun differentNamesHaveDifferentKeys() {
        assertEquals(false, valid("Work").key == valid("Works").key)
    }

    @Test
    fun theKeyOfANameIsTrimmedToo() {
        assertEquals("fitness", categoryNameKey("  FITNESS  "))
    }

    @Test
    fun theSearchKeyIsUnicodeLowercaseAndKeepsInnerWhitespaceAndSpecialCharacters() {
        assertEquals("100% да_5 \\ 'x'", searchKey("100% ДА_5 \\ 'X'"))
    }
}
