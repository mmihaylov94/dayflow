package app.dayflow.goals.ui

import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.testGoal
import app.dayflow.testing.testOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

/** What an outcome says about its dates (OG5, OG6). */
class GoalTimeTest {
    private val today = LocalDate(2027, 1, 10)
    private fun day(day: Int) = LocalDate(2027, 1, day)
    private fun text(target: LocalDate?, start: LocalDate? = null, status: GoalStatus = GoalStatus.ACTIVE) =
        goalTime(testOutcome("g", status = status, startDate = start, targetDate = target), today)

    @Test
    fun onlyATargetDateGivesATime() {
        assertNull(text(target = null))
        assertNull(text(target = null, start = day(1)))
        assertEquals(GoalTime("5 days left", false), text(target = day(15)))
        assertEquals(GoalTime("5 days left", false), text(target = day(15), start = day(12)), "a start ahead changes nothing")
    }

    @Test
    fun theDaysAroundTheTarget() {
        assertEquals(GoalTime("2 days left", false), text(day(12)))
        assertEquals(GoalTime("1 day left", false), text(day(11)))
        assertEquals(GoalTime("Due today", false), text(day(10)))
        assertEquals(GoalTime("Overdue by 1 day", true), text(day(9)))
        assertEquals(GoalTime("Overdue by 9 days", true), text(day(1)))
        assertEquals("365 days left", text(LocalDate(2028, 1, 10))?.text, "always in days")
    }

    @Test
    fun aPausedOrAchievedGoalIsNeverOverdue() {
        for (status in listOf(GoalStatus.PAUSED, GoalStatus.ACHIEVED)) for (target in listOf(day(1), day(20))) assertNull(text(target, status = status))
        val numeric = testGoal("n", kind = GoalKind.NUMERIC).copy(targetDate = day(1))
        assertNull(goalTime(numeric, today))
    }

    @Test
    fun theStartDateSaysWhetherItHasCome() {
        assertEquals("Starts", startName(day(11), today))
        assertEquals("Started", startName(day(10), today))
        assertEquals("Started", startName(day(9), today))
    }

    @Test
    fun aCardReadsEverythingItShows() {
        val goal = testOutcome("g", name = "Find a job", targetDate = day(9))
        fun label(linked: Int, completed: Int) = GoalsText.cardLabel(GoalSummary(goal, linked, completed), today, EnglishTaskDateFormat)
        assertEquals("Find a job, Active, Target 9 Jan 2027, Overdue by 1 day, 4 of 10 tasks completed, 40%", label(10, 4))
        assertEquals("Find a job, Active, Target 9 Jan 2027, Overdue by 1 day, No tasks yet", label(0, 0))
        val fitness = testGoal("f", name = "Fitness")
        assertEquals("Fitness, 1 / 3 tasks completed", GoalsText.cardLabel(GoalSummary(fitness, 1, 1), today, EnglishTaskDateFormat))
    }
}
