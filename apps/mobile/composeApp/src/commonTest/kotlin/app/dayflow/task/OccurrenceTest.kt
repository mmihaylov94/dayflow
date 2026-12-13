package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** When a task counts as repeating: its series has a grid date after it that is not past the series' last date (C-7). */
class OccurrenceTest {

    private fun date(text: String) = LocalDate.parse(text)

    private fun occurrence(rule: RepeatRule, on: String, until: String?, chainContinues: Boolean = false) =
        Occurrence(SeriesId("series-1"), date(on), rule, until?.let(::date), chainContinues)

    @Test
    fun aSeriesWithNoEndRepeatsAfterEveryOccurrence() {
        assertTrue(occurrence(RepeatRule.DAILY, "2026-12-12", until = null).repeatsAfter)
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = null).repeatsAfter)
    }

    @Test
    fun aSeriesStoppedAtOrBeforeTheOccurrenceDoesNotRepeatAfterIt() {
        assertFalse(occurrence(RepeatRule.DAILY, "2026-12-12", until = "2026-12-12").repeatsAfter)
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-12").repeatsAfter)
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-11").repeatsAfter)
    }

    @Test
    fun theNextGridDateOfTheRuleDecidesWhetherASeriesEndingLaterStillRepeats() {
        // Daily: the next date is the day after.
        assertTrue(occurrence(RepeatRule.DAILY, "2026-12-12", until = "2026-12-13").repeatsAfter)
        // Weekly: the next date is seven days after, so ending any earlier day leaves nothing after this one.
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-13").repeatsAfter)
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-18").repeatsAfter)
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-19").repeatsAfter)
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2027-03-01").repeatsAfter)
    }

    @Test
    fun theNextGridDateIsFoundAcrossTheYearBoundary() {
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-26", until = "2027-01-01").repeatsAfter)
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-26", until = "2027-01-02").repeatsAfter)
    }

    @Test
    fun aLaterActivePieceOfTheChainKeepsAnEndedSeriesRepeating() {
        // The series ended on 18 Dec, so its own next grid date after 12 Dec (19 Dec) is past its end, but a later piece
        // split off from 19 Dec is still active (C-13).
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-18").repeatsAfter)
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-18", chainContinues = true).repeatsAfter)
        assertTrue(occurrence(RepeatRule.DAILY, "2026-12-12", until = "2026-12-12", chainContinues = true).repeatsAfter)
    }

    @Test
    fun chainContinuingChangesNothingForASeriesThatAlreadyRepeats() {
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = null, chainContinues = true).repeatsAfter)
        assertTrue(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-19", chainContinues = true).repeatsAfter)
    }

    @Test
    fun aStoppedChainDoesNotRepeatAfterItsLastOccurrence() {
        // Stopped at this occurrence: no later piece is active, so nothing repeats after it.
        assertFalse(occurrence(RepeatRule.WEEKLY, "2026-12-19", until = "2026-12-19", chainContinues = false).repeatsAfter)
        assertFalse(occurrence(RepeatRule.DAILY, "2026-12-19", until = "2026-12-19").repeatsAfter)
    }

    @Test
    fun chainContinuesIsOffByDefault() {
        assertFalse(Occurrence(SeriesId("series-1"), date("2026-12-12"), RepeatRule.WEEKLY, date("2026-12-12")).chainContinues)
    }

    @Test
    fun aTaskIsRecurringExactlyWhenItsOccurrenceRepeatsAfter() {
        val created = Instant.parse("2026-12-07T09:00:00Z")
        fun task(occurrence: Occurrence?) = Task(
            id = TaskId("t"),
            title = "Water plants",
            categoryId = TestCategories.RANDOM.id,
            notes = null,
            weekStart = WeekStart.containing(date("2026-12-07")),
            createdAt = created,
            updatedAt = created,
            completedAt = null,
            dueDate = date("2026-12-12"),
            occurrence = occurrence,
        )

        assertTrue(task(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = null)).isRecurring)
        assertTrue(task(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-19")).isRecurring)
        assertFalse(task(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-12")).isRecurring)
        assertFalse(task(occurrence(RepeatRule.WEEKLY, "2026-12-12", until = "2026-12-18")).isRecurring)
        assertFalse(task(occurrence = null).isRecurring)
    }
}
