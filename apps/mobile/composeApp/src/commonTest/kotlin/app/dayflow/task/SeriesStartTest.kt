package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** The schedule-aware grid and the series-start rule (plan revision 003 section A; AC-TF28 to AC-TF28e, AC-TF33). */
class SeriesStartTest {

    private fun date(text: String) = LocalDate.parse(text)

    private fun dates(vararg text: String) = text.map(::date)

    private fun week(text: String) = WeekStart.containing(date(text))

    private val monWedFri = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val daily = RepeatSchedule(RepeatRule.DAILY)

    // The weekday grid

    @Test
    fun aWeekdayGridHasOnlyTheSelectedDaysOnOrAfterItsAnchor() {
        assertEquals(
            dates("2026-12-09", "2026-12-11", "2026-12-14", "2026-12-16", "2026-12-18"),
            occurrenceDates(monWedFri, date("2026-12-09"), after = date("2026-12-01"), through = date("2026-12-20")),
        )
        assertEquals(dates("2026-12-11"), occurrenceDates(monWedFri, date("2026-12-07"), date("2026-12-09"), date("2026-12-13")))
    }

    @Test
    fun theNextWeekdayOccurrenceSkipsUnselectedDaysAndWeekends() {
        assertEquals(date("2026-12-09"), nextOccurrenceDate(monWedFri, date("2026-12-07")))
        assertEquals(date("2026-12-14"), nextOccurrenceDate(monWedFri, date("2026-12-11")))
        assertEquals(date("2026-12-08"), nextOccurrenceDate(daily, date("2026-12-07")))
        assertEquals(date("2026-12-14"), nextOccurrenceDate(RepeatSchedule(RepeatRule.WEEKLY), date("2026-12-07")))
    }

    @Test
    fun aWeekdayOccurrenceIsOnTheGridOnlyOnSelectedDaysFromTheAnchor() {
        assertTrue(isOccurrenceDate(monWedFri, date("2026-12-07"), date("2026-12-16")))
        assertFalse(isOccurrenceDate(monWedFri, date("2026-12-07"), date("2026-12-15")))
        assertFalse(isOccurrenceDate(monWedFri, date("2026-12-09"), date("2026-12-07")), "never before the anchor")
    }

    @Test
    fun repeatsAfterUsesTheWeekdayGrid() {
        val friday = Occurrence(SeriesId("s"), date("2026-12-11"), RepeatRule.WEEKDAYS, date("2026-12-13"), weekdays = monWedFri.weekdays)
        assertFalse(friday.repeatsAfter, "no selected day after Fri 11 up to Sun 13")
        assertTrue(friday.copy(seriesUntil = date("2026-12-14")).repeatsAfter)
    }

    @Test
    fun onceAWeekHasNoSlots() {
        assertFailsWith<IllegalArgumentException> { isSlot(RepeatSchedule(RepeatRule.WEEKLY), date("2026-12-07")) }
        assertFailsWith<IllegalArgumentException> {
            seriesStart(RepeatSchedule(RepeatRule.WEEKLY), week("2026-12-07"), date("2026-12-07"), null, null)
        }
    }

    // Deadline offset and generated deadlines

    @Test
    fun theOffsetIsZeroOnASelectedDayAndMeasuredFromTheLatestEarlierSlotOtherwise() {
        assertEquals(0, dueOffsetDays(monWedFri, date("2026-12-11")))
        assertEquals(0, dueOffsetDays(daily, date("2026-12-13")))
        assertEquals(1, dueOffsetDays(monWedFri, date("2026-12-08")), "Tue: base Mon")
        assertEquals(2, dueOffsetDays(monWedFri, date("2026-12-13")), "Sun: base Fri")
        val wedFri = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
        assertEquals(0, dueOffsetDays(wedFri, date("2026-12-07")), "Mon before every slot: base is the first slot, offset never negative")
    }

    @Test
    fun aGeneratedDeadlineIsTheOccurrencePlusTheOffsetClampedToItsSunday() {
        assertEquals(date("2026-12-09"), generatedDueDate(date("2026-12-07"), 2))
        assertEquals(date("2026-12-13"), generatedDueDate(date("2026-12-11"), 2), "Fri + 2 = Sun")
        assertEquals(date("2026-12-13"), generatedDueDate(date("2026-12-12"), 3), "clamped to Sunday")
        assertEquals(date("2026-12-07"), generatedDueDate(date("2026-12-07"), 0))
        assertNull(generatedDueDate(date("2026-12-07"), null), "undated series")
    }

    // Series start (AC-TF28 to AC-TF28e)

    @Test
    fun undatedMonWedFriCreatedOnMondayStartsThatMonday() {
        assertEquals(
            SeriesStart(floor = date("2026-12-07"), slot = date("2026-12-07"), weekShift = 0, dueOffset = null),
            seriesStart(monWedFri, week("2026-12-07"), today = date("2026-12-07"), deadline = null, position = null),
        )
    }

    @Test
    fun undatedOnThursdayStartsOnFridayAndOnSaturdayMovesToNextMonday() {
        assertEquals(
            SeriesStart(date("2026-12-11"), date("2026-12-11"), 0, null),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-10"), null, null),
        )
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-14"), 1, null),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-12"), null, null),
        )
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-14"), 0, null),
            seriesStart(monWedFri, week("2026-12-14"), date("2026-12-10"), null, null),
            "a future week starts on its Monday",
        )
    }

    @Test
    fun aDailySeriesStartsTodayInTheCurrentWeek() {
        assertEquals(
            SeriesStart(date("2026-12-10"), date("2026-12-10"), 0, null),
            seriesStart(daily, week("2026-12-07"), date("2026-12-10"), null, null),
        )
    }

    @Test
    fun aDatedChooseDaysSeriesPlacesTheRowOnItsDeadline() {
        assertEquals(
            SeriesStart(date("2026-12-07"), date("2026-12-11"), 0, 0),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-07"), date("2026-12-11"), null),
        )
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-18"), 0, 0),
            seriesStart(monWedFri, week("2026-12-14"), date("2026-12-07"), date("2026-12-18"), null),
        )
        assertEquals(
            SeriesStart(date("2026-12-11"), date("2026-12-11"), 0, 0),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-10"), date("2026-12-11"), null),
        )
    }

    @Test
    fun onSaturdayADatedSeriesMovesOneWeekWithItsDeadline() {
        assertEquals(
            SeriesStart(date("2026-12-14"), date("2026-12-18"), 1, 0),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-12"), date("2026-12-11"), null),
        )
    }

    @Test
    fun aDeadlineOnAnUnselectedDayKeepsItsOffset() {
        assertEquals(
            SeriesStart(date("2026-12-07"), date("2026-12-07"), 0, 2),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-07"), date("2026-12-13"), null),
        )
    }

    @Test
    fun aPastDeadlineIsKeptAndTheRowGoesToTheFirstSlotFromToday() {
        // AC-TF28e: Daily due Tue 8 on Thu 10 sits on Thu 10; Mon/Wed/Fri due Tue 8 sits on Fri 11 with offset +1.
        assertEquals(SeriesStart(date("2026-12-10"), date("2026-12-10"), 0, 0), seriesStart(daily, week("2026-12-07"), date("2026-12-10"), date("2026-12-08"), null))
        assertEquals(SeriesStart(date("2026-12-11"), date("2026-12-11"), 0, 1), seriesStart(monWedFri, week("2026-12-07"), date("2026-12-10"), date("2026-12-08"), null))
    }

    @Test
    fun aRestartIsRaisedToTheChainPosition() {
        // AC-TF28d: re-enabling on Wed 9 with the clock on Mon 7 starts on Wed 9, never Monday.
        assertEquals(
            SeriesStart(date("2026-12-09"), date("2026-12-09"), 0, null),
            seriesStart(monWedFri, week("2026-12-07"), date("2026-12-07"), null, position = date("2026-12-09")),
        )
    }

    @Test
    fun aWeekEntirelyBeforeTodayMovesToTheFirstSlotFromTodayByWholeWeeks() {
        // P-34 case c: the week of 23 Nov, today Thu 10 Dec: F is Fri 11, two weeks later, and the deadline Fri 27 Nov
        // moves to Fri 11 Dec.
        assertEquals(
            SeriesStart(date("2026-12-11"), date("2026-12-11"), 2, 0),
            seriesStart(monWedFri, week("2026-11-23"), date("2026-12-10"), date("2026-11-27"), null),
        )
    }
    // Split placement (plan revision 003 section B, decisions 003 and 004)

    private val tueThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))

    @Test
    fun aRenameOfARowMovedToALaterWeekAnchorsAtItsOccurrenceDate() {
        // Decision 004 M1: Daily Wed 2 Dec moved to the week of 7 Dec by Review, renamed with "This and following".
        assertEquals(
            SplitPlacement(anchor = date("2026-12-02"), slot = date("2026-12-02"), weekShift = 0, reminderBase = date("2026-12-02")),
            splitPlacement(date("2026-12-02"), daily, week("2026-12-07"), null, daily, week("2026-12-07"), null),
        )
        assertEquals(
            SplitPlacement(date("2026-12-02"), date("2026-12-02"), 0, reminderBase = date("2026-12-09")),
            splitPlacement(date("2026-12-02"), daily, week("2026-12-07"), date("2026-12-09"), daily, week("2026-12-07"), date("2026-12-09")),
        )
    }

    @Test
    fun aScheduleChangeOfAMovedRowFloorsAtItsOccurrenceDateAndNeverRelocates() {
        // MWF Mon 30 Nov moved to the week of 7 Dec (due Tue 8), changed to Tue/Thu: Mon 30 is no Tue/Thu slot, so
        // S = F = Tue 1 (decision 005 R1), k = 0, and the deadline Tue 8 is kept as entered.
        assertEquals(
            SplitPlacement(date("2026-12-01"), date("2026-12-01"), 0, date("2026-12-08")),
            splitPlacement(date("2026-11-30"), monWedFri, week("2026-12-07"), date("2026-12-08"), tueThu, week("2026-12-07"), date("2026-12-08")),
        )
        // Undated: S = F = Tue 1, outside the row's week, but the row is not moved because of its earlier move.
        assertEquals(
            SplitPlacement(date("2026-12-01"), date("2026-12-01"), 0, date("2026-12-01")),
            splitPlacement(date("2026-11-30"), monWedFri, week("2026-12-07"), null, tueThu, week("2026-12-07"), null),
        )
    }

    @Test
    fun aMovedRowWhoseDeadlineChangesStaysOnItsOccurrenceDate() {
        // Decision 005 R1: Daily Wed 2 moved to the week of 7 Dec, deadline Wed 9 changed to Thu 10.
        assertEquals(
            SplitPlacement(date("2026-12-02"), date("2026-12-02"), 0, reminderBase = date("2026-12-10")),
            splitPlacement(date("2026-12-02"), daily, week("2026-12-07"), date("2026-12-09"), daily, week("2026-12-07"), date("2026-12-10")),
        )
        // Choose days with D a slot of the new schedule: MWF Mon 30 Nov changed to Mon/Thu, deadline Tue 8 to Thu 10.
        val monThu = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        assertEquals(
            SplitPlacement(date("2026-11-30"), date("2026-11-30"), 0, date("2026-12-10")),
            splitPlacement(date("2026-11-30"), monWedFri, week("2026-12-07"), date("2026-12-08"), monThu, week("2026-12-07"), date("2026-12-10")),
        )
    }

    @Test
    fun aFridayChangeToTueThuMovesTheRowAWeekWithItsDeadline() {
        assertEquals(
            SplitPlacement(date("2026-12-15"), date("2026-12-15"), 1, date("2026-12-15")),
            splitPlacement(date("2026-12-11"), monWedFri, week("2026-12-07"), null, tueThu, week("2026-12-07"), null),
        )
        assertEquals(
            SplitPlacement(date("2026-12-15"), date("2026-12-15"), 1, reminderBase = date("2026-12-18")),
            splitPlacement(date("2026-12-11"), monWedFri, week("2026-12-07"), date("2026-12-11"), tueThu, week("2026-12-07"), date("2026-12-11")),
        )
    }

    @Test
    fun aSaveThatChangesTheWeekKeepsTheDecision003Rules() {
        // Forward: Fri 11 split into the week of 14 Dec anchors at that week's first slot.
        assertEquals(
            SplitPlacement(date("2026-12-14"), date("2026-12-14"), 0, date("2026-12-14")),
            splitPlacement(date("2026-12-11"), monWedFri, week("2026-12-07"), null, monWedFri, week("2026-12-14"), null),
        )
        // Earlier: Thu 10 moved back to the week of 30 Nov with a Tue 1 deadline anchors in that week.
        assertEquals(
            SplitPlacement(date("2026-11-30"), date("2026-12-01"), 0, date("2026-12-01")),
            splitPlacement(date("2026-12-10"), daily, week("2026-12-07"), date("2026-12-10"), daily, week("2026-11-30"), date("2026-12-01")),
        )
    }

    @Test
    fun onceAWeekSplitsKeepTheV6Anchor() {
        val weekly = RepeatSchedule(RepeatRule.WEEKLY)
        assertEquals(
            SplitPlacement(date("2026-12-11"), date("2026-12-11"), 0, date("2026-12-11")),
            splitPlacement(date("2026-12-11"), weekly, week("2026-12-07"), date("2026-12-11"), weekly, week("2026-12-07"), date("2026-12-11")),
        )
        assertEquals(
            SplitPlacement(date("2026-12-09"), date("2026-12-09"), 0, date("2026-12-09")),
            splitPlacement(date("2026-12-11"), weekly, week("2026-12-07"), date("2026-12-11"), weekly, week("2026-12-07"), date("2026-12-09")),
        )
    }

    // F001 FU1: the edited row's reminder

    private fun at(text: String) = LocalDateTime.parse(text)

    /** Fri 11 Dec's undated Daily row changed to Tue/Thu: S = Tue 15 in the week of 14 Dec, k = 1. */
    private val undatedFriday = splitPlacement(date("2026-12-11"), daily, week("2026-12-07"), null, tueThu, week("2026-12-07"), null)

    @Test
    fun anExplicitlyPickedSplitReminderIsKeptAsEntered() {
        val friday = date("2026-12-11")
        // Picked on the new day, stored without one or with another.
        assertEquals(at("2026-12-15T09:00"), splitReminder(undatedFriday, friday, null, at("2026-12-15T09:00"), null))
        assertEquals(at("2026-12-15T09:00"), splitReminder(undatedFriday, friday, null, at("2026-12-15T09:00"), at("2026-12-10T18:00")))
        // Picked on the old day: not moved a week.
        assertEquals(at("2026-12-11T09:00"), splitReminder(undatedFriday, friday, null, at("2026-12-11T09:00"), null))
        // Dated: kept too, not moved with the deadline (the template is then measured from the moved deadline).
        val dated = splitPlacement(friday, monWedFri, week("2026-12-07"), friday, tueThu, week("2026-12-07"), friday)
        assertEquals(1, dated.weekShift)
        assertEquals(at("2026-12-17T18:00"), splitReminder(dated, friday, friday, at("2026-12-17T18:00"), at("2026-12-10T18:00")))
        assertNull(splitReminder(undatedFriday, friday, null, null, at("2026-12-11T09:00")), "a removed reminder stays removed")
    }

    @Test
    fun anInheritedSplitReminderKeepsItsOffsetFromItsBase() {
        val friday = date("2026-12-11")
        // Undated: the base is the occurrence date, so it moves from D (Fri 11) to S (Tue 15), not a week.
        assertEquals(at("2026-12-15T09:00"), splitReminder(undatedFriday, friday, null, at("2026-12-11T09:00"), at("2026-12-11T09:00")))
        // Dated: the base is the deadline, which moves k weeks.
        val dated = splitPlacement(friday, monWedFri, week("2026-12-07"), friday, tueThu, week("2026-12-07"), friday)
        assertEquals(at("2026-12-17T18:00"), splitReminder(dated, friday, friday, at("2026-12-10T18:00"), at("2026-12-10T18:00")))
        // A split that leaves the row on D keeps it where it is.
        val unchanged = splitPlacement(friday, daily, week("2026-12-07"), null, daily, week("2026-12-07"), null)
        assertEquals(at("2026-12-11T09:00"), splitReminder(unchanged, friday, null, at("2026-12-11T09:00"), at("2026-12-11T09:00")))
        // Compared at minute precision: seconds in the draft do not make it explicit.
        assertEquals(
            at("2026-12-15T09:00"),
            splitReminder(undatedFriday, friday, null, LocalDateTime(2026, 12, 11, 9, 0, 30), at("2026-12-11T09:00")),
        )
    }

    @Test
    fun aSplitReminderWhoseTimeAloneChangedMovesItsDateAtTheNewTime() {
        val friday = date("2026-12-11")
        // R3: the date is the stored one, so it is inherited and moves D to S; the time is the one entered.
        assertEquals(at("2026-12-15T10:00"), splitReminder(undatedFriday, friday, null, at("2026-12-11T10:00"), at("2026-12-11T09:00")))
        // Dated: the inherited date moves k weeks with the deadline.
        val dated = splitPlacement(friday, monWedFri, week("2026-12-07"), friday, tueThu, week("2026-12-07"), friday)
        assertEquals(at("2026-12-17T19:30"), splitReminder(dated, friday, friday, at("2026-12-10T19:30"), at("2026-12-10T18:00")))
        // A different date with a different time is explicit: kept as entered.
        assertEquals(at("2026-12-11T10:00"), splitReminder(undatedFriday, friday, null, at("2026-12-11T10:00"), at("2026-12-10T09:00")))
    }

    @Test
    fun aSeriesStartReminderWhoseTimeAloneChangedMovesItsDateAtTheNewTime() {
        // Undated, the stored date with a new time: the date moves k weeks with the row, at the entered time.
        assertEquals(at("2026-12-18T10:00"), startReminder(1, null, at("2026-12-11T10:00"), at("2026-12-11T18:00")))
        // Dated: moves with the deadline, at the entered time.
        assertEquals(at("2026-12-17T07:15"), startReminder(1, date("2026-12-11"), at("2026-12-10T07:15"), at("2026-12-10T18:00")))
        // No stored reminder (a create): the date is explicit and kept.
        assertEquals(at("2026-12-11T10:00"), startReminder(1, null, at("2026-12-11T10:00"), null))
        // Without a move, only the time changes.
        assertEquals(at("2026-12-11T10:00"), startReminder(0, null, at("2026-12-11T10:00"), at("2026-12-11T18:00")))
    }

    @Test
    fun aSeriesStartKeepsAnExplicitUndatedReminderAndMovesTheOthersWithTheRow() {
        // Create (no stored reminder, so explicit) of an undated series that starts a week later: kept.
        assertEquals(at("2026-12-15T09:00"), startReminder(1, null, at("2026-12-15T09:00"), null))
        // A repeat added or restarted with the reminder changed in this save: kept.
        assertEquals(at("2026-12-15T09:00"), startReminder(1, null, at("2026-12-15T09:00"), at("2026-12-11T18:00")))
        // Undated and unchanged in this save: moves k weeks with the row, as before.
        assertEquals(at("2026-12-18T18:00"), startReminder(1, null, at("2026-12-11T18:00"), at("2026-12-11T18:00")))
        // Dated: moves k weeks with its deadline (plan revision 003 section A), changed in this save or not.
        assertEquals(at("2026-12-17T18:00"), startReminder(1, date("2026-12-11"), at("2026-12-10T18:00"), null))
        assertEquals(at("2026-12-17T18:00"), startReminder(1, date("2026-12-11"), at("2026-12-10T18:00"), at("2026-12-09T18:00")))
        assertEquals(at("2026-12-10T18:00"), startReminder(0, null, at("2026-12-10T18:00"), at("2026-12-10T18:00")))
        assertNull(startReminder(1, null, null, at("2026-12-10T18:00")))
    }
}
