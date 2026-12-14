package app.dayflow.goals

import app.dayflow.goals.ui.GoalsText
import app.dayflow.goals.ui.goalKindLabelsFit
import app.dayflow.testing.testGoal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The goal model (V2 section 4): amounts, validation, the capped progress and the link sheet's copy. Pure. */
class GoalTest {

    @Test
    fun amountsParseWithUpToTwoDecimalsAndFormatWithoutTrailingZeros() {
        assertEquals(GoalAmount(1250), parseGoalAmount("12.5"))
        assertEquals(GoalAmount(1250), parseGoalAmount("12,50"))
        assertEquals(GoalAmount(-100), parseGoalAmount("-1"))
        assertEquals(GoalAmount(5), parseGoalAmount(" 0.05 "))
        assertNull(parseGoalAmount("1.234"))
        assertNull(parseGoalAmount("abc"))
        assertNull(parseGoalAmount("1234567890"), "at most nine integer digits")
        assertEquals("12.5", GoalAmount(1250).format())
        assertEquals("12.25", GoalAmount(1225).format())
        assertEquals("10", GoalAmount(1000).format())
        assertEquals("0.05", GoalAmount(5).format())
    }

    @Test
    fun validationNeedsANameAPositiveTargetAndANonNegativeCurrentValue() {
        val invalid = assertIs<GoalValidation.Invalid>(validateGoalDraft(GoalDraft(" ", GoalKind.NUMERIC, "0", currentText = "-1")))
        assertEquals(
            listOf(GoalInputError.NameBlank, GoalInputError.TargetNotPositive, GoalInputError.CurrentNegative),
            invalid.errors,
        )
        assertEquals(
            listOf<GoalInputError>(GoalInputError.TargetNotPositive),
            assertIs<GoalValidation.Invalid>(validateGoalDraft(GoalDraft("Run", GoalKind.NUMERIC, "-2"))).errors,
        )
        assertEquals(
            listOf<GoalInputError>(GoalInputError.NotANumber(GoalInputField.TARGET)),
            assertIs<GoalValidation.Invalid>(validateGoalDraft(GoalDraft("Run", GoalKind.NUMERIC, "ten"))).errors,
        )
        assertEquals(
            listOf<GoalInputError>(GoalInputError.TargetNotWhole),
            assertIs<GoalValidation.Invalid>(validateGoalDraft(GoalDraft("Tasks", GoalKind.LINKED_TASKS, "2.5"))).errors,
        )
        assertEquals(
            listOf<GoalInputError>(GoalInputError.NameTooLong(GOAL_NAME_MAX_CODE_POINTS)),
            assertIs<GoalValidation.Invalid>(validateGoalDraft(GoalDraft("x".repeat(201), GoalKind.NUMERIC, "1"))).errors,
        )
    }

    @Test
    fun aValidNumericGoalTrimsAndABlankCurrentValueMeansZero() {
        val valid = assertIs<GoalValidation.Valid>(validateGoalDraft(GoalDraft(" Run ", GoalKind.NUMERIC, "50", unit = " km ")))
        assertEquals("Run", valid.name)
        assertEquals("km", valid.unit)
        assertEquals(GoalAmount.ZERO, valid.current)
        assertEquals(GoalAmount(5000), valid.target)
    }

    @Test
    fun aLinkedTasksGoalIgnoresUnitAndCurrentText() {
        val valid = assertIs<GoalValidation.Valid>(
            validateGoalDraft(GoalDraft("Tasks", GoalKind.LINKED_TASKS, "3", unit = "km", currentText = "-9")),
        )
        assertNull(valid.unit)
        assertEquals(GoalAmount.ZERO, valid.current)
    }

    @Test
    fun progressIsCappedAtOneHundredPercentWhileTheTextShowsActualTotals() {
        val goal = testGoal("g", target = "3")
        val over = GoalSummary(goal, linkedCount = 5, completedCount = 4)

        assertEquals(1f, over.progress.fraction)
        assertEquals(100, over.progress.percent)
        assertTrue(over.progress.isReached)
        assertEquals("4 / 3 tasks completed", GoalsText.progressText(over))

        val partial = GoalSummary(goal, linkedCount = 3, completedCount = 2)
        assertEquals(2f / 3f, partial.progress.fraction)
        assertEquals(66, partial.progress.percent)
        assertEquals("2 / 3 tasks completed", GoalsText.progressText(partial))
    }

    @Test
    fun aNumericGoalShowsItsManualValueWhateverItsLinkedTasksDo() {
        val distance = testGoal("d", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km")
        val summary = GoalSummary(distance, linkedCount = 2, completedCount = 2)

        assertEquals("12.5 / 50 km", GoalsText.progressText(summary))
        assertEquals(0.25f, summary.progress.fraction)
        assertFalse(summary.progress.isReached)
        val overshoot = GoalSummary(distance.copy(current = GoalAmount(6000)), 0, 0)
        assertEquals("60 / 50 km", GoalsText.progressText(overshoot))
        assertEquals(1f, overshoot.progress.fraction)
    }

    @Test
    fun theLinkSheetSpeaksEveryPartOfARowAndTheMoveConfirmationNamesBothGoals() {
        assertEquals(
            "Link Run, High priority, Health, Backlog, Completed, Linked to Read",
            GoalsText.linkRowLabel("Run", linkedHere = false, details = listOf("High priority", "Health", "Backlog", "Completed", "Linked to Read")),
        )
        assertEquals("Run, Health, Backlog, Linked to this goal", GoalsText.linkRowLabel("Run", linkedHere = true, details = listOf("Health", "Backlog", "Linked to this goal")))
        assertEquals("Move “Run” to Fitness?", GoalsText.replaceTitle("Run", "Fitness"))
        assertEquals("It will be removed from Read.", GoalsText.replaceText("Read"))
        assertEquals("Move “Run” to this goal?", GoalsText.replaceTitle("Run", null))
        assertEquals("It will be removed from its current goal.", GoalsText.replaceText(null))
    }

    @Test
    fun theTypeChoiceStaysSegmentedOnlyWhileEveryWordFitsItsHalf() {
        val labels = listOf(GoalsText.NUMERIC, GoalsText.LINKED_TASKS)
        val tenPerLetter = { word: String -> word.length * 10f }

        assertTrue(goalKindLabelsFit(labels, segmentWidth = 90f, measure = tenPerLetter), "\"Completed\" is 90: wraps between words")
        assertFalse(goalKindLabelsFit(labels, segmentWidth = 89f, measure = tenPerLetter), "a word would break: stacked rows")
        assertFalse(goalKindLabelsFit(labels, segmentWidth = 0f, measure = tenPerLetter))
    }
}
