package app.dayflow.planner

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

class EditorScopeTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val otherWeek = week.next()
    private val occurrenceDate = LocalDate.parse("2026-12-12") // a Saturday; the weekly grid continues on 19 Dec
    private val created = Instant.parse("2026-12-07T09:00:00Z")

    private fun occurrence(
        rule: RepeatRule = RepeatRule.WEEKLY,
        until: LocalDate? = null,
        date: LocalDate = occurrenceDate,
    ) = Occurrence(SeriesId("series-1"), date, rule, until)

    private fun task(occurrence: Occurrence?, dueDate: LocalDate? = occurrenceDate) = Task(
        id = TaskId("t"),
        title = "Water plants",
        categoryId = TestCategories.RANDOM.id,
        notes = null,
        weekStart = week,
        createdAt = created,
        updatedAt = created,
        completedAt = null,
        dueDate = dueDate,
        occurrence = occurrence,
    )

    private val initial = EditorFields(
        title = "Water plants",
        category = TestCategories.RANDOM.id,
        notes = "",
        week = week,
        dueDate = occurrenceDate,
        repeat = RepeatRule.WEEKLY,
    )

    private fun choice(edited: EditorFields, occurrence: Occurrence? = occurrence()) =
        saveScopeChoice(occurrence, initial, edited)

    // D022-2: a confirmed repeat kept over the stored one

    @Test
    fun aKeptRepeatAnswerLeavesOnlyThisAndFollowingWhereBothWereOffered() {
        val renamed = initial.copy(title = "Other")
        assertEquals(ScopeChoice.BOTH, saveScopeChoice(occurrence(), initial, renamed))
        assertEquals(ScopeChoice.FOLLOWING_ONLY, saveScopeChoice(occurrence(), initial, renamed, replacesRepeat = true))
        assertEquals(ScopeChoice.NONE, saveScopeChoice(occurrence(), initial, initial, replacesRepeat = true), "confirmed before: not asked twice")
    }

    // saveScopeChoice: NONE

    @Test
    fun nothingChangedAsksNothing() {
        assertEquals(ScopeChoice.NONE, choice(initial))
    }

    @Test
    fun aWeekOnlyChangeAsksNothing() {
        assertEquals(ScopeChoice.NONE, choice(initial.copy(week = otherWeek)))
    }

    @Test
    fun aTaskThatIsNotAnOccurrenceNeverAsksEvenWhenEverythingChanges() {
        val everything = initial.copy(
            title = "Other",
            category = TestCategories.EVENTS.id,
            notes = "n",
            week = otherWeek,
            dueDate = LocalDate.parse("2026-12-20"),
            repeat = RepeatRule.DAILY,
        )

        assertEquals(ScopeChoice.NONE, choice(everything, occurrence = null))
    }

    @Test
    fun anOccurrenceOfAStoppedSeriesNeverAsks() {
        val stoppedAtThis = occurrence(until = occurrenceDate)
        // Weekly: the next grid date after 12 Dec is 19 Dec, so a series that ended on 18 Dec has nothing after it (C-7).
        val endsBeforeNextDate = occurrence(until = LocalDate.parse("2026-12-18"))
        val edit = initial.copy(title = "Other", dueDate = LocalDate.parse("2026-12-20"), repeat = RepeatRule.DAILY)

        assertEquals(ScopeChoice.NONE, choice(edit, stoppedAtThis))
        assertEquals(ScopeChoice.NONE, choice(edit, endsBeforeNextDate))
    }

    @Test
    fun anOccurrenceWhoseSeriesEndsOnItsNextDateStillAsks() {
        val endsOnNextDate = occurrence(until = LocalDate.parse("2026-12-19"))

        assertEquals(ScopeChoice.BOTH, choice(initial.copy(title = "Other"), endsOnNextDate))
    }

    @Test
    fun whitespaceOnlyEditsOfTitleOrNotesAskNothing() {
        // The saved values are trimmed (C-6), so these edits would save nothing different.
        assertEquals(ScopeChoice.NONE, choice(initial.copy(title = "  Water plants \n")))
        assertEquals(ScopeChoice.NONE, choice(initial.copy(notes = " \t ")))
    }

    @Test
    fun whitespaceInsideAValueOrAroundARealChangeStillCounts() {
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(title = "Water  plants")))
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(title = "  Water the ferns  ")))
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(notes = "  Back garden  ")))
    }

    // saveScopeChoice: FOLLOWING_ONLY

    @Test
    fun changingTheRepeatOffersOnlyThisAndFollowing() {
        assertEquals(ScopeChoice.FOLLOWING_ONLY, choice(initial.copy(repeat = null)))
        assertEquals(ScopeChoice.FOLLOWING_ONLY, choice(initial.copy(repeat = RepeatRule.DAILY)))
    }

    @Test
    fun aRepeatChangeWinsOverOtherFieldChanges() {
        // "This occurrence" with a changed repeat is rejected by the repository, so it must not be offered (C-6).
        assertEquals(
            ScopeChoice.FOLLOWING_ONLY,
            choice(initial.copy(repeat = RepeatRule.DAILY, title = "Other", dueDate = LocalDate.parse("2026-12-13"))),
        )
        assertEquals(ScopeChoice.FOLLOWING_ONLY, choice(initial.copy(title = " Water plants ", repeat = null)))
    }

    @Test
    fun repeatIsComparedWithTheInitialEditorRepeat() {
        // An unchanged daily-repeat editor asks nothing; switching it to weekly offers only this-and-following.
        val dailyInitial = initial.copy(repeat = RepeatRule.DAILY)
        val daily = occurrence(RepeatRule.DAILY)

        assertEquals(ScopeChoice.NONE, saveScopeChoice(daily, dailyInitial, dailyInitial))
        assertEquals(
            ScopeChoice.FOLLOWING_ONLY,
            saveScopeChoice(daily, dailyInitial, dailyInitial.copy(repeat = RepeatRule.WEEKLY)),
        )
    }

    // saveScopeChoice: BOTH

    @Test
    fun aChangedTitleCategoryNotesOrDueDateOffersBothScopes() {
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(title = "Water the ferns")))
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(category = TestCategories.PERSONAL_DEVELOPMENT.id)))
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(notes = "Back garden too")))
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(dueDate = LocalDate.parse("2026-12-13"))))
    }

    @Test
    fun aWeekChangeAlongsideAContentChangeStillOffersBothScopes() {
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(week = otherWeek, title = "Water the ferns")))
    }

    @Test
    fun aCaseOnlyTitleChangeIsAChange() {
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(title = "water plants")))
    }

    // initialRepeat

    @Test
    fun initialRepeatIsTheRuleWhileTheSeriesContinuesAfterThisOccurrence() {
        assertEquals(RepeatRule.WEEKLY, initialRepeat(task(occurrence(RepeatRule.WEEKLY, until = null))))
        assertEquals(RepeatRule.DAILY, initialRepeat(task(occurrence(RepeatRule.DAILY, until = null))))
        // A series that ends on its next grid date still repeats after this occurrence.
        assertEquals(RepeatRule.WEEKLY, initialRepeat(task(occurrence(until = LocalDate.parse("2026-12-19")))))
        assertEquals(RepeatRule.DAILY, initialRepeat(task(occurrence(RepeatRule.DAILY, until = LocalDate.parse("2026-12-13")))))
    }

    @Test
    fun initialRepeatIsNoneForAStoppedSeriesOrATaskThatNeverRepeated() {
        assertNull(initialRepeat(task(occurrence(until = occurrenceDate))))
        assertNull(initialRepeat(task(occurrence(until = LocalDate.parse("2026-12-11")))))
        // An earlier occurrence of a series that ended before its next weekly date, with no later piece active (C-7, C-13).
        assertNull(initialRepeat(task(occurrence(until = LocalDate.parse("2026-12-18")))))
        assertNull(initialRepeat(task(occurrence = null)))
    }

    // deleteScopeChoice

    @Test
    fun deletingAnOccurrenceOfAContinuingSeriesOffersBothScopes() {
        assertEquals(ScopeChoice.BOTH, deleteScopeChoice(task(occurrence())))
        assertEquals(ScopeChoice.BOTH, deleteScopeChoice(task(occurrence(RepeatRule.DAILY))))
    }

    @Test
    fun deletingATaskThatDoesNotRepeatOrWhoseSeriesStoppedAsksNothing() {
        assertEquals(ScopeChoice.NONE, deleteScopeChoice(task(occurrence = null)))
        assertEquals(ScopeChoice.NONE, deleteScopeChoice(task(occurrence(until = occurrenceDate))))
        assertEquals(ScopeChoice.NONE, deleteScopeChoice(task(occurrence(until = LocalDate.parse("2026-12-18")))))
    }

    // Chains (C-13): an occurrence before a split boundary still repeats

    @Test
    fun anOccurrenceBeforeASplitBoundaryStillShowsItsRepeatAndOffersScopes() {
        // The series ended on 18 Dec, before 12 Dec's next weekly date, but a later piece of the chain continues.
        val beforeBoundary = occurrence(until = LocalDate.parse("2026-12-18")).copy(chainContinues = true)

        assertEquals(RepeatRule.WEEKLY, initialRepeat(task(beforeBoundary)))
        assertEquals(ScopeChoice.BOTH, deleteScopeChoice(task(beforeBoundary)))
        assertEquals(ScopeChoice.BOTH, choice(initial.copy(title = "Other"), beforeBoundary))
        assertEquals(ScopeChoice.FOLLOWING_ONLY, choice(initial.copy(repeat = null), beforeBoundary))
    }

    // repeatRuleDate: which date the Repeat rule text describes (R-4)

    @Test
    fun theRuleTextUsesTheOccurrenceDateWhileTheDueDateIsUnchanged() {
        // A Saturday occurrence (12 Dec) whose own due date was moved to Monday 14 Dec.
        val moved = LocalDate.parse("2026-12-14")
        val movedInitial = initial.copy(dueDate = moved)

        val date = repeatRuleDate(occurrence(), movedInitial, movedInitial.copy(title = "Renamed"))

        assertEquals(occurrenceDate, date)
        assertEquals(
            "Repeats every Saturday.",
            describeRepeatChoice(RepeatRule.WEEKLY, emptySet(), checkNotNull(date), WeekdayNames.English),
        )
    }

    @Test
    fun theRuleTextFollowsTheDueDateOnceTheUserChangesIt() {
        val moved = LocalDate.parse("2026-12-14")
        val movedInitial = initial.copy(dueDate = moved)
        val sunday = LocalDate.parse("2026-12-13")

        assertEquals(sunday, repeatRuleDate(occurrence(), movedInitial, movedInitial.copy(dueDate = sunday)))
        assertEquals(sunday, repeatRuleDate(occurrence(), initial, initial.copy(dueDate = sunday)))
        // Changing it back to where it started is "unchanged" again.
        assertEquals(occurrenceDate, repeatRuleDate(occurrence(), movedInitial, movedInitial.copy(dueDate = moved)))
    }

    @Test
    fun theRuleTextWithoutADueDateDescribesNothing() {
        val noDate = initial.copy(dueDate = null)

        assertNull(repeatRuleDate(occurrence(), initial, noDate))
        assertNull(repeatRuleDate(occurrence = null, initial = noDate, edited = noDate))
    }

    @Test
    fun aTaskThatDoesNotRepeatAfterItsOccurrenceUsesTheEditedDueDate() {
        val stopped = occurrence(until = occurrenceDate)
        val movedInitial = initial.copy(dueDate = LocalDate.parse("2026-12-14"), repeat = null)
        val chosen = movedInitial.copy(repeat = RepeatRule.WEEKLY)

        // Re-enabling a repeat anchors at the due date, so the rule text follows the due date, not the old occurrence.
        assertEquals(LocalDate.parse("2026-12-14"), repeatRuleDate(stopped, movedInitial, chosen))
        assertEquals(LocalDate.parse("2026-12-14"), repeatRuleDate(occurrence = null, initial = movedInitial, edited = chosen))
    }

    @Test
    fun aChainContinuingOccurrenceUsesItsOccurrenceDateForTheRuleText() {
        val beforeBoundary = occurrence(until = LocalDate.parse("2026-12-18")).copy(chainContinues = true)
        val movedInitial = initial.copy(dueDate = LocalDate.parse("2026-12-14"))

        assertEquals(occurrenceDate, repeatRuleDate(beforeBoundary, movedInitial, movedInitial.copy(notes = "x")))
    }

    // Re-enabling a repeat on a row of a chain whose other piece still runs (prompt 002 item 1)

    private val strayChain = occurrence(RepeatRule.DAILY, until = LocalDate.parse("2026-12-11")).copy(chainActiveAfter = true)

    @Test
    fun aStrayRowStillOpensWithRepeatNoneAndNoSeriesWideChange() {
        assertNull(initialRepeat(task(strayChain)))
        assertEquals(ScopeChoice.NONE, deleteScopeChoice(task(strayChain)))
    }

    @Test
    fun reEnablingARepeatOnAStrayRowOffersOnlyThisAndFollowing() {
        val none = initial.copy(repeat = null)

        assertEquals(ScopeChoice.FOLLOWING_ONLY, saveScopeChoice(strayChain, none, none.copy(repeat = RepeatRule.WEEKLY)))
        assertEquals(ScopeChoice.FOLLOWING_ONLY, saveScopeChoice(strayChain, none, none.copy(repeat = RepeatRule.DAILY, title = "Other")))
    }

    @Test
    fun aStrayRowWithoutANewRepeatStillAsksNothing() {
        val none = initial.copy(repeat = null)

        assertEquals(ScopeChoice.NONE, saveScopeChoice(strayChain, none, none))
        assertEquals(ScopeChoice.NONE, saveScopeChoice(strayChain, none, none.copy(title = "Other", notes = "x")))
    }

    @Test
    fun reEnablingARepeatWhenNoOtherPieceIsActiveAsksNothing() {
        val ended = occurrence(RepeatRule.DAILY, until = LocalDate.parse("2026-12-11"))
        val none = initial.copy(repeat = null)

        assertEquals(false, ended.chainActiveAfter)
        assertEquals(ScopeChoice.NONE, saveScopeChoice(ended, none, none.copy(repeat = RepeatRule.WEEKLY)))
    }

    @Test
    fun chainActiveAfterIsOffByDefaultAndDoesNotChangeRepeatsAfter() {
        assertEquals(false, Occurrence(SeriesId("s"), occurrenceDate, RepeatRule.WEEKLY, occurrenceDate).chainActiveAfter)
        assertEquals(false, strayChain.repeatsAfter)
    }

    // Reminders: the reminder is shared by the series through its template, so changing it asks like the other fields

    private val reminder = LocalDateTime.parse("2026-12-11T09:00")

    @Test
    fun settingChangingOrRemovingAReminderOffersBothScopes() {
        val withReminder = initial.copy(reminderAt = reminder)

        assertEquals(ScopeChoice.BOTH, saveScopeChoice(occurrence(), initial, withReminder))
        assertEquals(ScopeChoice.BOTH, saveScopeChoice(occurrence(), withReminder, withReminder.copy(reminderAt = LocalDateTime.parse("2026-12-11T09:30"))))
        assertEquals(ScopeChoice.BOTH, saveScopeChoice(occurrence(), withReminder, initial))
    }

    @Test
    fun anUnchangedReminderAsksNothing() {
        val withReminder = initial.copy(reminderAt = reminder)

        assertEquals(ScopeChoice.NONE, saveScopeChoice(occurrence(), withReminder, withReminder))
        assertEquals(ScopeChoice.NONE, saveScopeChoice(occurrence(), withReminder, withReminder.copy(week = otherWeek)))
    }

    @Test
    fun aRepeatChangeStillWinsOverAReminderChange() {
        val edited = initial.copy(reminderAt = reminder, repeat = RepeatRule.DAILY)

        assertEquals(ScopeChoice.FOLLOWING_ONLY, choice(edited))
    }

    @Test
    fun aReminderChangeOnATaskWithoutASeriesOrWithAStoppedSeriesAsksNothing() {
        val edited = initial.copy(reminderAt = reminder)

        assertEquals(ScopeChoice.NONE, choice(edited, occurrence = null))
        assertEquals(ScopeChoice.NONE, choice(edited, occurrence(until = occurrenceDate)))
    }
}
