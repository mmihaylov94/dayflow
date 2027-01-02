package app.dayflow.goals

import app.dayflow.goals.ui.GoalsText
import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.Keep
import app.dayflow.task.MergeOutcome
import app.dayflow.task.Resolution
import app.dayflow.testing.testGoal
import app.dayflow.testing.testOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

/** The outcome goal (3.1.0, D-218): what a draft may hold, its progress and how two edits of one combine. Pure. */
class OutcomeGoalTest {
    private val early = LocalDate(2027, 1, 4)
    private val late = LocalDate(2027, 3, 1)
    private val draft = GoalDraft("Find a job", GoalKind.OUTCOME)

    private fun valid(draft: GoalDraft) = assertIs<GoalValidation.Valid>(validateGoalDraft(draft))

    private fun errors(draft: GoalDraft) = assertIs<GoalValidation.Invalid>(validateGoalDraft(draft)).errors

    @Test
    fun anOutcomeNeedsOnlyANameAndHasNoTargetUnitOrCurrentValue() {
        val valid = valid(GoalDraft(" Find a job ", GoalKind.OUTCOME, targetText = "ten", unit = "km", currentText = "-1"))
        assertEquals(GoalValidation.Valid("Find a job", GoalKind.OUTCOME, GoalAmount.ZERO, null, GoalAmount.ZERO), valid)
        assertEquals(listOf<GoalInputError>(GoalInputError.NameBlank), errors(draft.copy(name = " ")))
    }

    @Test
    fun theTwoTextsKeepEveryCharacterAndABlankOneIsNone() {
        val text = "  First line\n\n- second line \uD83C\uDFC3\n"
        assertEquals(text to text, valid(draft.copy(description = text, plan = text)).let { it.description to it.plan })
        assertEquals(null to null, valid(draft.copy(description = " \n ", plan = "")).let { it.description to it.plan })

        // Code points, not UTF-16 units.
        val longest = "\uD83C\uDFC3".repeat(GOAL_TEXT_MAX_CODE_POINTS)
        assertEquals(longest, valid(draft.copy(description = longest, plan = longest)).plan)
        assertEquals(
            listOf(GoalInputError.DescriptionTooLong(GOAL_TEXT_MAX_CODE_POINTS), GoalInputError.StartAfterTarget, GoalInputError.PlanTooLong(GOAL_TEXT_MAX_CODE_POINTS)),
            errors(draft.copy(description = longest + "x", plan = longest + "x", startDate = late, targetDate = early)),
        )
    }

    @Test
    fun eachDateIsOptionalAndTheStartMayNotFollowTheTarget() {
        for ((start, target) in listOf(null to null, early to null, null to early, early to late, early to early)) {
            assertEquals(start to target, valid(draft.copy(startDate = start, targetDate = target)).let { it.startDate to it.targetDate }, "$start $target")
        }
        assertEquals(listOf<GoalInputError>(GoalInputError.StartAfterTarget), errors(draft.copy(startDate = late, targetDate = early)))
        assertEquals(GoalInputField.DATES, GoalInputError.StartAfterTarget.field)
        // Either one solves it: clearing it or moving it.
        valid(draft.copy(startDate = null, targetDate = early))
        valid(draft.copy(startDate = late, targetDate = null))
        valid(draft.copy(startDate = late, targetDate = late))
    }

    @Test
    fun theOtherKindsIgnoreWhatOnlyAnOutcomeHas() {
        val all = GoalDraft("Run", GoalKind.NUMERIC, "50", "km", "1", "text", "plan", late, early, GoalStatus.PAUSED)
        for (kind in listOf(GoalKind.NUMERIC, GoalKind.LINKED_TASKS)) {
            val valid = valid(all.copy(kind = kind))
            assertEquals(GoalStatus.ACTIVE, valid.status)
            assertEquals(listOf(null, null, null, null), listOf(valid.description, valid.plan, valid.startDate, valid.targetDate))
        }
    }

    @Test
    fun onlyAnOutcomeStaysAnOutcome() {
        for (from in GoalKind.entries) for (to in GoalKind.entries) {
            assertEquals(from == to || GoalKind.OUTCOME !in setOf(from, to), goalKindMayChange(from, to), "$from to $to")
        }
    }

    @Test
    fun progressIsTheCompletedLinkedTasksRoundedDown() {
        val goal = testOutcome("o")
        val none = GoalSummary(goal, 0, 0)
        assertEquals(0f to 0, none.progress.fraction to none.progress.percent)
        assertFalse(none.progress.isReached, "no tasks is not every task")
        assertEquals("No tasks yet", GoalsText.progressText(none))

        assertEquals("4 of 10 tasks completed" to 40, GoalSummary(goal, 10, 4).let { GoalsText.progressText(it) to it.progress.percent })
        assertEquals("0 of 1 task completed", GoalsText.progressText(GoalSummary(goal, 1, 0)))
        assertEquals(99, GoalSummary(goal, 200, 199).progress.percent)
        assertEquals(100, GoalSummary(goal, 200, 200).progress.percent)
    }

    // Two edits of one outcome

    private val base = testOutcome("o", "Find a job", description = "Old", startDate = early)

    private fun merge(mine: Goal, stored: Goal, resolutions: List<Resolution> = emptyList()): MergeOutcome<Goal> {
        val typed = GoalDraft(
            mine.name, mine.kind, mine.target.format(), description = mine.description.orEmpty(), plan = mine.plan.orEmpty(), startDate = mine.startDate,
            targetDate = mine.targetDate, status = mine.status,
        )
        return mergeGoalEdit(EditContext(base, resolutions), valid(typed), stored)
    }

    @Test
    fun differentDetailsCombine() {
        val mine = base.copy(plan = "Step 1", targetDate = late, status = GoalStatus.PAUSED)
        val stored = base.copy(name = "Find work", description = null)
        assertEquals(
            base.copy(name = "Find work", description = null, plan = "Step 1", targetDate = late, status = GoalStatus.PAUSED),
            assertIs<MergeOutcome.Merged<Goal>>(merge(mine, stored)).value,
        )
    }

    @Test
    fun theTwoDatesAreOneQuestionSoNoMergePairsDatesThatDoNotFit() {
        // Each side alone is fine; taken date by date the start would follow the target.
        val mine = base.copy(startDate = late)
        val stored = base.copy(targetDate = LocalDate(2027, 2, 1))
        val conflict = assertIs<MergeOutcome.Conflicts>(merge(mine, stored)).units.single()
        assertEquals(EditUnit.DATES, conflict.ref.unit)
        val keep = Resolution(conflict.ref, conflict.mine, conflict.stored, Keep.STORED)
        assertEquals(stored, assertIs<MergeOutcome.Merged<Goal>>(merge(mine, stored, listOf(keep))).value)
        assertEquals(mine, assertIs<MergeOutcome.Merged<Goal>>(merge(mine, stored, listOf(keep.copy(keep = Keep.MINE)))).value)
    }

    @Test
    fun aClearedValueIsAChangeLikeAnyOther() {
        val cleared = base.copy(description = null, startDate = null)
        assertEquals(cleared, assertIs<MergeOutcome.Merged<Goal>>(merge(cleared, base)).value)
        val conflict = assertIs<MergeOutcome.Conflicts>(merge(cleared, base.copy(description = "New"))).units.single()
        assertEquals(EditUnit.DESCRIPTION, conflict.ref.unit)
        assertNull(conflict.mine)
    }

    @Test
    fun anEditOfAnotherKindKeepsItsDefaults() {
        val numeric = testGoal("n", kind = GoalKind.NUMERIC, target = "50")
        val valid = valid(GoalDraft("Run", GoalKind.NUMERIC, "50"))
        assertEquals(numeric.copy(name = "Run"), goalFrom(numeric, valid))
    }
}
