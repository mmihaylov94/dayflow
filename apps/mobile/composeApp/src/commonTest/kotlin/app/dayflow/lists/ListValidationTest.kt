package app.dayflow.lists

import app.dayflow.lists.ListTextError.Blank
import app.dayflow.lists.ListTextError.TooLong
import app.dayflow.lists.ListTextValidationResult.Invalid
import app.dayflow.lists.ListTextValidationResult.Valid
import kotlin.test.Test
import kotlin.test.assertEquals

/** AC-58 and AC-59: list names, item titles and trip extras share one rule, the task title rule (D-11, D-12). */
class ListValidationTest {

    private val grinningFace = "😀"

    @Test
    fun theLimitIsTwoHundredCodePoints() {
        assertEquals(200, LIST_TEXT_MAX_CODE_POINTS)
    }

    @Test
    fun ordinaryTextIsValid() {
        assertEquals(Valid("Usual groceries"), validateListText("Usual groceries"))
    }

    @Test
    fun outerWhitespaceIsTrimmed() {
        assertEquals(Valid("Bread"), validateListText(" \t\n Bread \r\n "))
        assertEquals(Valid("Bread"), validateListText("　Bread　"))
    }

    @Test
    fun innerWhitespaceAndLineBreaksAreKept() {
        assertEquals(Valid("Brown  bread\n(sliced)"), validateListText("  Brown  bread\n(sliced)  "))
    }

    @Test
    fun blankTextIsRejected() {
        assertEquals(Invalid(Blank), validateListText(""))
        assertEquals(Invalid(Blank), validateListText("   "))
        assertEquals(Invalid(Blank), validateListText(" \t\r\n　 "))
    }

    @Test
    fun textAtTheLimitIsValidAndOneOverIsRejected() {
        val atLimit = "a".repeat(200)
        assertEquals(Valid(atLimit), validateListText(atLimit))
        assertEquals(Invalid(TooLong(201, 200)), validateListText("a".repeat(201)))
    }

    @Test
    fun theLimitIsCountedOnTheTrimmedText() {
        val atLimit = "a".repeat(200)
        assertEquals(Valid(atLimit), validateListText("   $atLimit   "))
        assertEquals(Invalid(TooLong(201, 200)), validateListText("   ${atLimit}a   "))
    }

    @Test
    fun theLimitCountsCodePointsNotUtf16Units() {
        val atLimit = grinningFace.repeat(200)
        assertEquals(400, atLimit.length)
        assertEquals(Valid(atLimit), validateListText(atLimit))
        assertEquals(Invalid(TooLong(201, 200)), validateListText(atLimit + grinningFace))
    }

    @Test
    fun theSameTextIsAcceptedOrRejectedLikeATaskTitle() {
        listOf("", "  ", "Bread", "a".repeat(200), "a".repeat(201), grinningFace.repeat(200), grinningFace.repeat(201)).forEach { text ->
            val task = app.dayflow.task.validateTaskInput(text, app.dayflow.task.CategoryId("random"), null)
            val accepted = task is app.dayflow.task.TaskInputValidationResult.Valid
            assertEquals(accepted, validateListText(text) is Valid, "\"${text.take(12)}\" (${text.length} units)")
        }
    }
}
