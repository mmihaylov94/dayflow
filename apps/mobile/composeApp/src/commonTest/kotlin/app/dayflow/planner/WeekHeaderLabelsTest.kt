package app.dayflow.planner

import app.dayflow.task.RepeatRule
import app.dayflow.testing.EnglishWeekRangeFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** Header wording, repeat wording and the date picker's UTC-midnight conversion (AC-18, AC-26, AC-20). */
class WeekHeaderLabelsTest {

    private val current = week("2026-12-21")

    private fun header(week: app.dayflow.task.WeekStart) = describeWeekHeader(week, current, EnglishWeekRangeFormat)

    // describeWeekHeader (AC-TF2): the range button opens the week picker on every week

    @Test
    fun theCurrentWeekIsNamedByItsRangeCurrentWeekAndTheChooseAction() {
        assertEquals("21 to 27 December 2026, Current week, choose week", header(current))
    }

    @Test
    fun theNeighbouringWeeksAreLabelledNextAndPreviousAndOfferTheChooseAction() {
        assertEquals("28 December 2026 to 3 January 2027, Next week, choose week", header(current.next()))
        assertEquals("14 to 20 December 2026, Previous week, choose week", header(current.previous()))
    }

    @Test
    fun aWeekTwoOrMoreWeeksAwayHasOnlyItsRangeAndTheChooseAction() {
        assertEquals("4 to 10 January 2027, choose week", header(current.next().next()))
        assertEquals("7 to 13 December 2026, choose week", header(current.previous().previous()))
    }

    @Test
    fun onlyTheCurrentWeekAndItsTwoNeighboursCarryARelativeLabel() {
        val names = (-3..3).map { offset ->
            var w = current
            repeat(kotlin.math.abs(offset)) { w = if (offset < 0) w.previous() else w.next() }
            header(w)
        }

        assertEquals(1, names.count { it.contains(", Current week") })
        assertEquals(1, names.count { it.contains(", Next week") })
        assertEquals(1, names.count { it.contains(", Previous week") })
        assertEquals(7, names.count { it.endsWith(", choose week") })
    }

    // describeRepeatRule

    @Test
    fun aWeeklyRuleNamesTheWeekdayOfTheDueDate() {
        assertEquals("Repeats every Saturday", describeRepeatRule(RepeatRule.WEEKLY, LocalDate.parse("2026-12-26")))
        assertEquals("Repeats every Monday", describeRepeatRule(RepeatRule.WEEKLY, LocalDate.parse("2026-12-28")))
        assertEquals("Repeats every Sunday", describeRepeatRule(RepeatRule.WEEKLY, LocalDate.parse("2027-03-28")))
    }

    @Test
    fun aDailyRuleIgnoresTheWeekday() {
        assertEquals("Repeats daily", describeRepeatRule(RepeatRule.DAILY, LocalDate.parse("2026-12-26")))
        assertEquals("Repeats daily", describeRepeatRule(RepeatRule.DAILY, LocalDate.parse("2026-12-27")))
    }

    // formatEditorDate

    @Test
    fun theEditorDateAlwaysShowsTheYear() {
        assertEquals("Fri 11 Dec 2026", formatEditorDate(LocalDate.parse("2026-12-11")))
        assertEquals("Sat 2 Jan 2027", formatEditorDate(LocalDate.parse("2027-01-02")))
    }

    // Date picker conversion

    @Test
    fun thePickerValueIsUtcMidnightOfTheDate() {
        assertEquals(1_796_947_200_000L, datePickerMillis(LocalDate.parse("2026-12-11")))
        assertEquals(0L, datePickerMillis(LocalDate.parse("1970-01-01")))
        assertEquals(
            Instant.parse("2028-02-29T00:00:00Z").toEpochMilliseconds(),
            datePickerMillis(LocalDate.parse("2028-02-29")),
        )
    }

    @Test
    fun everyDateRoundTripsThroughThePickerAcrossYearsAndLeapDays() {
        var date = LocalDate.parse("2025-12-01")
        repeat(800) {
            assertEquals(date, dateFromPickerMillis(datePickerMillis(date)), "round trip of $date")
            date = date.plus(1, DateTimeUnit.DAY)
        }
        assertEquals(LocalDate.parse("2028-02-29"), dateFromPickerMillis(datePickerMillis(LocalDate.parse("2028-02-29"))))
    }

    @Test
    fun aPickerValueIsReadAsItsUtcDateWhateverTheTimeOfDay() {
        val midnight = datePickerMillis(LocalDate.parse("2026-12-11"))

        assertEquals(LocalDate.parse("2026-12-11"), dateFromPickerMillis(midnight))
        assertEquals(LocalDate.parse("2026-12-11"), dateFromPickerMillis(midnight + 86_399_999L))
        assertEquals(LocalDate.parse("2026-12-10"), dateFromPickerMillis(midnight - 1))
        assertEquals(LocalDate.parse("2026-12-12"), dateFromPickerMillis(midnight + 86_400_000L))
    }

    @Test
    fun noRoundTripIsOffByOneForDatesAroundDaylightSavingAndTheDateLine() {
        // The conversion never uses a time zone, so the clock changes and far-east or far-west zones cannot move a date.
        listOf("2027-03-28", "2026-10-25", "2026-09-06", "2026-12-31", "2027-01-01", "2026-03-08").forEach { text ->
            val date = LocalDate.parse(text)
            assertEquals(date, dateFromPickerMillis(datePickerMillis(date)), text)
            assertEquals(date.plus(1, DateTimeUnit.DAY), dateFromPickerMillis(datePickerMillis(date) + 86_400_000L), text)
        }
    }
}
