package app.dayflow.planner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The account in Profile's header (AC8). */
class ProfileAccountTest {
    private fun account(name: String?, email: String? = "sam@example.invalid") = ProfileAccount(name, email, {}, {})

    @Test
    fun theInitialsAreOfTheFirstAndTheLastWord() {
        val names = mapOf(
            "Sam Carter" to "SC", "sam" to "S", "Ana Maria de Souza" to "AS", "  Lea   Öz " to "LÖ", "Мария Иванова" to "МИ", "李 小龙" to "李小",
            "\uD83D\uDE00 Smith" to "\uD83D\uDE00S", "" to "",
        )
        names.forEach { (name, initials) -> assertEquals(initials, initialsOf(name), name) }
    }

    @Test
    fun theNameStandsForTheAccountAndElseItsEmail() {
        with(account("Sam Carter")) {
            assertEquals(listOf("Sam Carter", "SC", "Sam Carter, sam@example.invalid, Profile settings"), listOf(title, initials, spoken))
        }
        with(account(null)) {
            assertEquals(listOf("sam@example.invalid", "S", "sam@example.invalid, Profile settings"), listOf(title, initials, spoken))
        }
        with(account("Sam Carter", email = null)) { assertEquals("Sam Carter, Profile settings", spoken) }
        with(account(null, email = null)) {
            assertEquals("Your account, Profile settings", spoken)
            assertNull(initials, "nothing is made up")
        }
    }
}
