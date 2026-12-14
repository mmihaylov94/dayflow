package app.dayflow.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate

/** The pure same-date carry-over rule (D-114): one goal per date carries, two different goals carry none. */
class GoalCarryTest {

    private fun link(date: String, goal: String) = OccurrenceGoalLink(date, goal)
    private fun date(text: String) = LocalDate.parse(text)

    @Test
    fun oneGoalPerDateCarries() {
        assertEquals(
            mapOf(date("2026-12-09") to "g1", date("2026-12-11") to "g2"),
            goalCarry(listOf(link("2026-12-09", "g1"), link("2026-12-11", "g2")), editedDate = date("2026-12-07")),
        )
    }

    @Test
    fun sameGoalTwiceCarries() {
        assertEquals(
            mapOf(date("2026-12-09") to "g1"),
            goalCarry(listOf(link("2026-12-09", "g1"), link("2026-12-09", "g1")), editedDate = date("2026-12-07")),
        )
    }

    @Test
    fun twoGoalsOnADateCarryNone() {
        assertEquals(
            mapOf(date("2026-12-11") to "g3"),
            goalCarry(
                listOf(link("2026-12-09", "g1"), link("2026-12-09", "g2"), link("2026-12-11", "g3")),
                editedDate = date("2026-12-07"),
            ),
            "only the conflicting date is left out",
        )
    }

    @Test
    fun editedDateIsLeftOut() {
        assertEquals(
            mapOf(date("2026-12-11") to "g2"),
            goalCarry(listOf(link("2026-12-09", "g1"), link("2026-12-11", "g2")), editedDate = date("2026-12-09")),
        )
    }

    @Test
    fun nothingDeletedCarriesNothing() {
        assertEquals(emptyMap(), goalCarry(emptyList(), editedDate = date("2026-12-09")))
    }
}
