package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * The V2 repeat-end contract (plan revision 002 sections 1.1, 1.2 and 1.4): the pure count helpers, [RepeatEnd] and the
 * [Occurrence] end invariants, and the new ID enums. Defined in Wave 1; nothing calls the helpers yet.
 */
class RepeatLimitTest {

    private fun date(text: String) = LocalDate.parse(text)

    private val daily = RepeatSchedule(RepeatRule.DAILY)
    private val weekly = RepeatSchedule(RepeatRule.WEEKLY)
    private val monWedFri = RepeatSchedule(
        RepeatRule.WEEKDAYS,
        setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
    )
    private val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

    // 2026-12-07 is a Monday.

    @Test
    fun theFirstOccurrenceIsTheAnchor() {
        assertEquals(date("2026-12-07"), nthOccurrenceDate(daily, date("2026-12-07"), 1))
        assertEquals(date("2026-12-10"), nthOccurrenceDate(weekly, date("2026-12-10"), 1))
        assertEquals(date("2026-12-09"), nthOccurrenceDate(monWedFri, date("2026-12-09"), 1))
    }

    @Test
    fun dailyAndOncePerWeekStepByTheirFixedInterval() {
        assertEquals(date("2026-12-08"), nthOccurrenceDate(daily, date("2026-12-07"), 2))
        assertEquals(date("2027-01-02"), nthOccurrenceDate(daily, date("2026-12-07"), 27))
        assertEquals(date("2026-12-24"), nthOccurrenceDate(weekly, date("2026-12-10"), 3))
        assertEquals(date("2027-01-07"), nthOccurrenceDate(weekly, date("2026-12-10"), 5))
    }

    @Test
    fun chooseDaysCountsSelectedDaysFromTheAnchor() {
        // AC12: Mon/Wed/Fri, N = 4, first slot Monday: Mon, Wed, Fri and next Monday.
        assertEquals(date("2026-12-14"), nthOccurrenceDate(monWedFri, date("2026-12-07"), 4))
        // Anchored mid-week on a Wednesday: Wed, Fri, Mon, Wed, Fri, Mon.
        assertEquals(date("2026-12-11"), nthOccurrenceDate(monWedFri, date("2026-12-09"), 2))
        assertEquals(date("2026-12-14"), nthOccurrenceDate(monWedFri, date("2026-12-09"), 3))
        assertEquals(date("2026-12-21"), nthOccurrenceDate(monWedFri, date("2026-12-09"), 6))
        // Across the year boundary: Tue/Thu from Tue 29 Dec 2026.
        assertEquals(date("2027-01-05"), nthOccurrenceDate(tueThu, date("2026-12-29"), 3))
    }

    @Test
    fun nthOccurrenceDateAgreesWithTheGeneratedGrid() {
        val anchors = listOf(
            daily to date("2026-12-07"),
            weekly to date("2026-12-10"),
            monWedFri to date("2026-12-09"),
            tueThu to date("2026-12-29"),
        )
        anchors.forEach { (schedule, anchor) ->
            val after = anchor.minus(1, DateTimeUnit.DAY)
            val grid = occurrenceDates(schedule, anchor, after, anchor.plus(400, DateTimeUnit.DAY))
            grid.take(40).forEachIndexed { index, expected ->
                assertEquals(expected, nthOccurrenceDate(schedule, anchor, index + 1), "${schedule.rule} n=${index + 1}")
            }
        }
    }

    @Test
    fun nthOccurrenceDateRejectsACountBelowOneAndAnAnchorOffTheGrid() {
        assertFailsWith<IllegalArgumentException> { nthOccurrenceDate(daily, date("2026-12-07"), 0) }
        // Tuesday is not a Mon/Wed/Fri slot.
        assertFailsWith<IllegalArgumentException> { nthOccurrenceDate(monWedFri, date("2026-12-08"), 1) }
    }

    @Test
    fun slotCountCountsGridDatesInAnInclusiveRange() {
        assertEquals(7, slotCount(daily, date("2026-12-07"), date("2026-12-07"), date("2026-12-13")))
        assertEquals(1, slotCount(daily, date("2026-12-07"), date("2026-12-10"), date("2026-12-10")))
        assertEquals(2, slotCount(weekly, date("2026-12-10"), date("2026-12-10"), date("2026-12-23")))
        assertEquals(3, slotCount(weekly, date("2026-12-10"), date("2026-12-10"), date("2026-12-24")))
        assertEquals(3, slotCount(monWedFri, date("2026-12-07"), date("2026-12-07"), date("2026-12-13")))
        assertEquals(2, slotCount(monWedFri, date("2026-12-07"), date("2026-12-08"), date("2026-12-12")))
    }

    @Test
    fun slotCountIsZeroForAnEmptyRangeAndStartsAtTheAnchor() {
        assertEquals(0, slotCount(daily, date("2026-12-07"), date("2026-12-10"), date("2026-12-09")))
        assertEquals(0, slotCount(daily, date("2026-12-07"), date("2026-12-01"), date("2026-12-06")))
        // Nothing before the anchor is on the grid.
        assertEquals(2, slotCount(daily, date("2026-12-07"), date("2026-12-01"), date("2026-12-08")))
        assertEquals(1, slotCount(monWedFri, date("2026-12-09"), date("2026-12-07"), date("2026-12-10")))
    }

    @Test
    fun slotCountAgreesWithTheGeneratedGridAndInvertsNthOccurrenceDate() {
        val anchor = date("2026-12-09")
        listOf(daily, weekly, monWedFri).forEach { schedule ->
            for (fromOffset in -3..10) {
                for (length in -1..30) {
                    val from = anchor.plus(fromOffset, DateTimeUnit.DAY)
                    val through = from.plus(length, DateTimeUnit.DAY)
                    val expected = occurrenceDates(schedule, anchor, from.minus(1, DateTimeUnit.DAY), through).size
                    assertEquals(expected, slotCount(schedule, anchor, from, through), "${schedule.rule} $from..$through")
                }
            }
            for (n in 1..25) {
                assertEquals(n, slotCount(schedule, anchor, anchor, nthOccurrenceDate(schedule, anchor, n)))
            }
        }
    }

    @Test
    fun remainingSlotsCountsTheOwnPieceFromTheOccurrenceThroughItsEnd() {
        val own = ChainPiece(daily, anchor = date("2026-12-07"), start = date("2026-12-07"), until = date("2026-12-13"))

        assertEquals(4, remainingSlots(own, date("2026-12-10"), later = emptyList()))
        assertEquals(1, remainingSlots(own, date("2026-12-13"), later = emptyList()))
    }

    @Test
    fun remainingSlotsAddsLaterActivePiecesFromTheirFirstSlot() {
        val own = ChainPiece(daily, anchor = date("2026-12-07"), start = date("2026-12-07"), until = date("2026-12-13"))
        // Split from Mon 14 Dec to Mon/Wed/Fri through Fri 25 Dec: 14, 16, 18, 21, 23, 25.
        val later =
            ChainPiece(monWedFri, anchor = date("2026-12-14"), start = date("2026-12-14"), until = date("2026-12-25"))
        // A split piece whose anchor lies before its chain position counts from its position only.
        val shifted =
            ChainPiece(monWedFri, anchor = date("2026-12-11"), start = date("2026-12-14"), until = date("2026-12-18"))

        assertEquals(4 + 6, remainingSlots(own, date("2026-12-10"), listOf(later)))
        assertEquals(4 + 3, remainingSlots(own, date("2026-12-10"), listOf(shifted)))
    }

    @Test
    fun remainingSlotsIgnoresPiecesAtOrBeforeThePositionAndInactivePieces() {
        val own = ChainPiece(daily, anchor = date("2026-12-07"), start = date("2026-12-09"), until = date("2026-12-13"))
        val earlier =
            ChainPiece(weekly, anchor = date("2026-11-30"), start = date("2026-11-30"), until = date("2026-12-31"))
        val atPosition =
            ChainPiece(daily, anchor = date("2026-12-09"), start = date("2026-12-09"), until = date("2026-12-31"))
        // Ended before its anchor: stopped before its first slot.
        val inactive =
            ChainPiece(daily, anchor = date("2026-12-20"), start = date("2026-12-20"), until = date("2026-12-19"))

        // The row on 8 Dec sits at chain position 9 Dec (its series' start); own slots 8..13 = 6.
        assertEquals(6, remainingSlots(own, date("2026-12-08"), listOf(earlier, atPosition, inactive)))
    }

    @Test
    fun remainingSlotsRequiresEveryPieceToEnd() {
        val open = ChainPiece(daily, anchor = date("2026-12-07"), start = date("2026-12-07"), until = null)
        val closed = ChainPiece(daily, anchor = date("2026-12-07"), start = date("2026-12-07"), until = date("2026-12-13"))
        val laterOpen = ChainPiece(daily, anchor = date("2026-12-14"), start = date("2026-12-14"), until = null)

        assertFailsWith<IllegalArgumentException> { remainingSlots(open, date("2026-12-08"), emptyList()) }
        assertFailsWith<IllegalArgumentException> { remainingSlots(closed, date("2026-12-08"), listOf(laterOpen)) }
    }

    @Test
    fun repeatEndUntilFollowsTheEndKind() {
        val first = date("2026-12-07")

        assertNull(repeatEndUntil(daily, first, RepeatEnd.Never))
        assertEquals(date("2027-01-31"), repeatEndUntil(daily, first, RepeatEnd.OnDate(date("2027-01-31"))))
        // AC12 and AC23: Mon/Wed/Fri N = 4 ends next Monday; Daily N = 2 from Monday ends Tuesday.
        assertEquals(date("2026-12-14"), repeatEndUntil(monWedFri, first, RepeatEnd.AfterCount(4)))
        assertEquals(date("2026-12-08"), repeatEndUntil(daily, first, RepeatEnd.AfterCount(2)))
        // AC22: Daily N = 1 counted from its first slot Wednesday ends that Wednesday.
        assertEquals(date("2026-12-09"), repeatEndUntil(daily, date("2026-12-09"), RepeatEnd.AfterCount(1)))
        assertEquals(
            nthOccurrenceDate(weekly, first, MAX_REPEAT_COUNT),
            repeatEndUntil(weekly, first, RepeatEnd.AfterCount(MAX_REPEAT_COUNT)),
        )
        assertFailsWith<IllegalArgumentException> { repeatEndUntil(daily, first, RepeatEnd.AfterCount(0)) }
    }

    @Test
    fun anOccurrenceEndsWithNeverAndNoEndDateByDefault() {
        val occurrence = Occurrence(SeriesId("s"), date("2026-12-07"), RepeatRule.DAILY, seriesUntil = null)

        assertEquals(RepeatEnd.Never, occurrence.end)
        assertNull(occurrence.endDate)
    }

    @Test
    fun anOccurrenceEndDateIsSetExactlyWhenTheRepeatEnds() {
        fun occurrence(end: RepeatEnd, endDate: String?) = Occurrence(
            SeriesId("s"),
            date("2026-12-07"),
            RepeatRule.DAILY,
            seriesUntil = endDate?.let(::date),
            end = end,
            endDate = endDate?.let(::date),
        )

        assertEquals(date("2026-12-20"), occurrence(RepeatEnd.OnDate(date("2026-12-20")), "2026-12-20").endDate)
        assertEquals(date("2026-12-10"), occurrence(RepeatEnd.AfterCount(4), "2026-12-10").endDate)
        assertFailsWith<IllegalArgumentException> { occurrence(RepeatEnd.Never, "2026-12-20") }
        assertFailsWith<IllegalArgumentException> { occurrence(RepeatEnd.AfterCount(4), null) }
        assertFailsWith<IllegalArgumentException> { occurrence(RepeatEnd.OnDate(date("2026-12-20")), null) }
        assertFailsWith<IllegalArgumentException> { occurrence(RepeatEnd.OnDate(date("2026-12-20")), "2026-12-21") }
    }

    @Test
    fun priorityAndEndKindIdsRoundTripAndUnknownIdsAreNull() {
        TaskPriority.entries.forEach { assertEquals(it, TaskPriority.fromId(it.id)) }
        RepeatEndKind.entries.forEach { assertEquals(it, RepeatEndKind.fromId(it.id)) }
        assertEquals(listOf("high", "medium", "low"), TaskPriority.entries.map { it.id })
        assertEquals(listOf(0, 1, 2), TaskPriority.entries.map { it.rank })
        assertEquals(listOf("never", "until", "count"), RepeatEndKind.entries.map { it.id })
        assertNull(TaskPriority.fromId("HIGH"))
        assertNull(TaskPriority.fromId("urgent"))
        assertNull(RepeatEndKind.fromId("Never"))
    }

    @Test
    fun newDraftAndTaskFieldsDefaultToMediumUntimedNeverEnding() {
        val draft = TaskDraft(title = "t", categoryId = TestCategories.RANDOM.id, notes = null, weekStart = null)

        assertEquals(TaskPriority.MEDIUM, draft.priority)
        assertNull(draft.plannedTime)
        assertEquals(RepeatEnd.Never, draft.repeatEnd)
    }

    @Test
    fun repeatEndErrorsBelongToTheEndFieldBetweenTimeAndReminder() {
        assertEquals(TaskInputField.REPEAT_END, TaskInputError.RepeatEndBeforeFirst(date("2026-12-09")).field)
        val outOfRange = TaskInputError.RepeatCountOutOfRange(1000)
        assertEquals(TaskInputField.REPEAT_END, outOfRange.field)
        assertEquals(MIN_REPEAT_COUNT to MAX_REPEAT_COUNT, outOfRange.min to outOfRange.max)
        assertEquals(1 to 999, MIN_REPEAT_COUNT to MAX_REPEAT_COUNT)
        assertEquals(
            listOf(
                TaskInputField.DUE_DATE,
                TaskInputField.TIME,
                TaskInputField.REPEAT_END,
                TaskInputField.REMINDER,
            ),
            TaskInputField.entries.takeLast(4),
        )
    }
}
