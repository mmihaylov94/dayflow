package app.dayflow.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which request a save screen answers, also after the activity was recreated (F001-4). */
class OpenSavePickersTest {
    @Test
    fun anAnswerBelongsToTheRequestOfItsScreen() {
        val pickers = OpenSavePickers()
        assertNull(pickers.onAnswered(), "nothing is open")
        pickers.onOpened(1)
        assertEquals(1, pickers.onAnswered())
        assertNull(pickers.giveUp(), "it has answered")
    }

    @Test
    fun aScreenThatIsGoneIsGivenUpOnceAndStillKnownWhenItAnswers() {
        val pickers = OpenSavePickers()
        pickers.onOpened(1)
        assertEquals(1, pickers.giveUp())
        assertNull(pickers.giveUp())
        pickers.onOpened(2)
        assertEquals(listOf(1L, 2L), pickers.requests)
        assertEquals(2, pickers.onAnswered(), "it lies on top")
        assertNull(pickers.giveUp())
        assertEquals(1, pickers.onAnswered())
        assertEquals(emptyList(), pickers.requests)
    }

    @Test
    fun aRecreatedActivityKnowsTheOpenScreen() {
        val before = OpenSavePickers()
        before.onOpened(3)
        assertEquals(3, OpenSavePickers(before.requests).onAnswered(), "the answer comes first")
        assertEquals(3, OpenSavePickers(before.requests).giveUp(), "or none does")
    }
}
