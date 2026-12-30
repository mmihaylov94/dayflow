package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/**
 * The Weekly header's week picker (AC-TF5, AC-TF6): it opens on the viewed week and its month, the month arrows only
 * browse, rows and the This week / Next week shortcuts select, Show week navigates and Cancel or Back keeps the week.
 * The grid crosses week 53 and the year rollover. The date the picker outlines is the planner's own `today`: a new date
 * moves it without moving the shown month or the selection.
 */
class WeeklyPlannerWeekPickerTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private var zone: TimeZone = TimeZone.UTC

    private fun TestScope.vm(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { zone }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.picker get() = assertNotNull(uiState.weekPicker)

    // Grid (pure)

    @Test
    fun december2026ShowsWeeks49To53EndingInTheWeekThatCrossesTheYear() {
        val rows = weekPickerRows(YearMonth(2026, Month.DECEMBER))

        assertEquals(
            listOf("2026-11-30", "2026-12-07", "2026-12-14", "2026-12-21", "2026-12-28").map(::week),
            rows,
        )
        assertEquals(listOf(49, 50, 51, 52, 53), rows.map(::isoWeekNumber))
        assertEquals(LocalDate(2027, 1, 3), rows.last().endDate, "1–3 Jan are in the week-53 row")
    }

    @Test
    fun january2027StartsWithWeek53ThenWeek1() {
        val rows = weekPickerRows(YearMonth(2027, Month.JANUARY))

        assertEquals(week("2026-12-28"), rows.first())
        assertEquals(listOf(53, 1, 2, 3, 4), rows.map(::isoWeekNumber))
        assertEquals(week("2027-01-04"), rows[1])
    }

    @Test
    fun everyRowStartsOnMondayAndTheGridCoversTheWholeMonth() {
        var month = YearMonth(2020, Month.JANUARY)
        repeat(36) {
            val rows = weekPickerRows(month)
            assertEquals(true, rows.first().date <= month.firstDay, "$month starts in the first row")
            assertEquals(true, rows.last().endDate >= month.lastDay, "$month ends in the last row")
            assertEquals(rows.size, rows.distinct().size)
            rows.zipWithNext().forEach { (a, b) -> assertEquals(a.next(), b, "$month rows are consecutive") }
            month = month.plus(1, DateTimeUnit.MONTH)
        }
    }

    @Test
    fun weekNumbersOf2020Have53WeeksAnd2021Has52() {
        assertEquals(53, isoWeekNumber(week("2020-12-28")))
        assertEquals(1, isoWeekNumber(week("2021-01-04")))
        assertEquals(52, isoWeekNumber(week("2021-12-27")))
        assertEquals(1, isoWeekNumber(week("2022-01-03")))
    }

    @Test
    fun everyRowIsAMondayToSundayWeekAndTheEdgeRowsReachIntoTheNeighbouringMonths() {
        val rows = weekPickerRows(YearMonth(2026, Month.DECEMBER))

        rows.forEach {
            assertEquals(DayOfWeek.MONDAY, it.date.dayOfWeek, "$it starts on a Monday")
            assertEquals(DayOfWeek.SUNDAY, it.endDate.dayOfWeek, "$it ends on a Sunday")
        }
        assertEquals(LocalDate(2026, 11, 30), rows.first().date, "the first row starts in November")
        assertEquals(Month.NOVEMBER, rows.first().date.month)
        assertEquals(Month.JANUARY, rows.last().endDate.month, "the last row ends in January")
        assertEquals(5, rows.size)
    }

    @Test
    fun aMonthWhoseFirstDayIsMondayHasNoLeadingRowAndOneEndingOnSundayHasNoTrailingRow() {
        val february2027 = weekPickerRows(YearMonth(2027, Month.FEBRUARY)) // 1 Feb is a Monday; 28 Feb a Sunday

        assertEquals(LocalDate(2027, 2, 1), february2027.first().date)
        assertEquals(LocalDate(2027, 2, 28), february2027.last().endDate)
        assertEquals(4, february2027.size)
    }

    @Test
    fun theWeekNumbersMatchAnIndependentIsoCalculationFor2015To2035() {
        var monday = LocalDate(2015, 1, 5)
        while (monday.year < 2036) {
            val thursday = monday.plus(3, DateTimeUnit.DAY)
            val isoYear = thursday.year
            // Week 1 is the week with 4 January in it.
            val weekOne = WeekStart.containing(LocalDate(isoYear, 1, 4)).date
            val expected = weekOne.daysUntil(monday) / 7 + 1
            assertEquals(expected, isoWeekNumber(WeekStart.containing(monday)), "week of $monday")
            monday = monday.plus(7, DateTimeUnit.DAY)
        }
    }

    // ViewModel

    @Test
    fun itOpensOnTheViewedWeekAndItsMonth() = runTest {
        val vm = vm()
        vm.showNextWeek()
        vm.showNextWeek()
        vm.showNextWeek() // week of 28 Dec 2026
        runCurrent()

        vm.openWeekPicker()

        assertEquals(WeekPickerPurpose.Browse, vm.picker.purpose)
        assertEquals(week("2026-12-28"), vm.picker.selected)
        assertEquals(YearMonth(2026, Month.DECEMBER), vm.picker.month)
    }

    @Test
    fun monthArrowsOnlyChangeTheShownMonthAcrossTheYear() = runTest {
        val vm = vm()
        vm.openWeekPicker()

        vm.showPickerNextMonth()
        assertEquals(YearMonth(2027, Month.JANUARY), vm.picker.month)
        assertEquals(thisWeek, vm.picker.selected)
        vm.showPickerPreviousMonth()
        vm.showPickerPreviousMonth()
        assertEquals(YearMonth(2026, Month.NOVEMBER), vm.picker.month)
        assertEquals(thisWeek, vm.picker.selected)
        assertEquals(thisWeek, vm.uiState.selectedWeek, "browsing changes nothing on Weekly")
    }

    @Test
    fun aRowSelectsItsWeekIncludingAdjacentMonthDays() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.showPickerNextMonth() // January 2027: its first row is the week of 28 Dec 2026

        vm.selectPickerWeek(weekPickerRows(vm.picker.month).first())

        assertEquals(week("2026-12-28"), vm.picker.selected)
        assertEquals(YearMonth(2027, Month.JANUARY), vm.picker.month, "selecting does not move the month")
    }

    @Test
    fun thisWeekAndNextWeekSelectAndShowTheirMonth() = runTest {
        clock.now = Instant.parse("2026-12-30T09:00:00Z") // week 53
        val vm = vm()
        vm.openWeekPicker()
        vm.showPickerPreviousMonth()

        vm.selectPickerShortcut(next = true)
        assertEquals(week("2027-01-04"), vm.picker.selected, "next week from week 53 is week 1")
        assertEquals(YearMonth(2027, Month.JANUARY), vm.picker.month)

        vm.selectPickerShortcut(next = false)
        assertEquals(week("2026-12-28"), vm.picker.selected)
        assertEquals(YearMonth(2026, Month.DECEMBER), vm.picker.month)
    }

    @Test
    fun showWeekNavigatesToTheSelectedWeekAndCloses() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.showPickerNextMonth()
        vm.selectPickerWeek(week("2027-01-25"))

        vm.confirmWeekPicker()
        runCurrent()

        assertNull(vm.uiState.weekPicker)
        assertEquals(week("2027-01-25"), vm.uiState.selectedWeek)
        assertEquals(week("2027-01-25"), tasks.observedWeeks.last())
    }

    @Test
    fun cancelAndBackKeepTheOriginalWeek() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-02-01"))
        vm.dismissWeekPicker()
        assertNull(vm.uiState.weekPicker)
        assertEquals(thisWeek, vm.uiState.selectedWeek)

        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-02-01"))
        vm.navigateBack()
        assertNull(vm.uiState.weekPicker)
        assertEquals(PlannerDestination.Week, vm.uiState.destination, "Back only closes the picker")
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun itOpensOnlyOnWeeklyWithNothingElseOpen() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Inbox)
        vm.openWeekPicker()
        assertNull(vm.uiState.weekPicker, "not on the Inbox")

        vm.selectTab(PlannerTab.Week)
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.openWeekPicker()
        assertNull(vm.uiState.weekPicker, "not over the editor")
    }

    @Test
    fun changingTabsClosesThePickerAndKeepsTheWeek() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-02-01"))

        vm.selectTab(PlannerTab.Profile)

        assertNull(vm.uiState.weekPicker)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun itOpensOnAViewedWeekInAnotherMonthNotOnTheCurrentMonth() = runTest {
        val vm = vm()
        vm.showWeek(week("2027-02-15"))
        runCurrent()

        vm.openWeekPicker()

        assertEquals(week("2027-02-15"), vm.picker.selected)
        assertEquals(YearMonth(2027, Month.FEBRUARY), vm.picker.month, "the current week is in December")
    }

    @Test
    fun theMonthArrowsGoBackAcrossTheYearBoundaryToo() = runTest {
        val vm = vm()
        vm.showWeek(week("2027-01-04"))
        runCurrent()
        vm.openWeekPicker()
        assertEquals(YearMonth(2027, Month.JANUARY), vm.picker.month)

        vm.showPickerPreviousMonth()
        assertEquals(YearMonth(2026, Month.DECEMBER), vm.picker.month)
        repeat(12) { vm.showPickerPreviousMonth() }
        assertEquals(YearMonth(2025, Month.DECEMBER), vm.picker.month)
        repeat(13) { vm.showPickerNextMonth() }
        assertEquals(YearMonth(2027, Month.JANUARY), vm.picker.month)
        assertEquals(week("2027-01-04"), vm.picker.selected)
    }

    @Test
    fun theSelectedWeekSurvivesBrowsingToAnotherMonthAndIsWhatShowWeekNavigatesTo() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2026-12-21"))
        repeat(3) { vm.showPickerNextMonth() } // March 2027, which does not contain the selection

        vm.confirmWeekPicker()
        runCurrent()

        assertEquals(week("2026-12-21"), vm.uiState.selectedWeek)
    }

    @Test
    fun nextWeekFromWeek53ThenShowWeekNavigatesToWeek1() = runTest {
        clock.now = Instant.parse("2026-12-30T09:00:00Z") // week 53
        val vm = vm()
        vm.openWeekPicker()

        vm.selectPickerShortcut(next = true)
        vm.confirmWeekPicker()
        runCurrent()

        assertEquals(week("2027-01-04"), vm.uiState.selectedWeek)
        assertEquals(1, isoWeekNumber(vm.uiState.selectedWeek))
        assertEquals(week("2027-01-04"), tasks.observedWeeks.last())
    }

    @Test
    fun thisWeekReturnsFromAFarWeekToTheCurrentWeek() = runTest {
        val vm = vm()
        vm.showWeek(week("2027-06-07"))
        runCurrent()
        vm.openWeekPicker()
        assertEquals(YearMonth(2027, Month.JUNE), vm.picker.month)

        vm.selectPickerShortcut(next = false)
        assertEquals(thisWeek, vm.picker.selected)
        assertEquals(YearMonth(2026, Month.DECEMBER), vm.picker.month)
        vm.confirmWeekPicker()
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek)
    }

    @Test
    fun reopeningAfterCancelStartsFromTheViewedWeekNotTheDiscardedSelection() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-05-03"))
        vm.showPickerNextMonth()
        vm.dismissWeekPicker()

        vm.openWeekPicker()

        assertEquals(thisWeek, vm.picker.selected)
        assertEquals(YearMonth(2026, Month.DECEMBER), vm.picker.month)
    }

    @Test
    fun reopeningAfterShowWeekStartsFromTheNewWeek() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-03-15"))
        vm.confirmWeekPicker()
        runCurrent()

        vm.openWeekPicker()

        assertEquals(week("2027-03-15"), vm.picker.selected)
        assertEquals(YearMonth(2027, Month.MARCH), vm.picker.month)
    }

    @Test
    fun pickerActionsWithNoPickerOpenChangeNothing() = runTest {
        val vm = vm()
        val before = vm.uiState

        vm.showPickerNextMonth()
        vm.showPickerPreviousMonth()
        vm.selectPickerWeek(week("2027-03-15"))
        vm.selectPickerShortcut(next = true)
        vm.confirmWeekPicker()
        vm.dismissWeekPicker()
        runCurrent()

        assertEquals(before, vm.uiState)
    }

    @Test
    fun aSecondOpenWhileThePickerIsOpenKeepsItsSelection() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-03-15"))

        vm.openWeekPicker()

        assertEquals(week("2027-03-15"), vm.picker.selected)
    }

    @Test
    fun anOpenPickerHoldsTheViewWhenAMidnightMakesANewCurrentWeek() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        clock.now = Instant.parse("2026-12-14T00:30:00Z")

        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(thisWeek, vm.uiState.selectedWeek, "the view does not move under the open picker")
        assertNotNull(vm.uiState.weekPicker)
        assertEquals(thisWeek, vm.picker.selected)
    }

    // Today in the picker (V3 run 2)

    /** The weeks of [month]'s grid whose row name says that they hold today. */
    private fun WeeklyPlannerViewModel.weeksNamingToday(month: YearMonth = picker.month): List<WeekStart> =
        weekPickerRows(month).filter {
            ", today is " in weekPickerRowLabel(it, uiState.today, EnglishWeekRangeFormat, EnglishTaskDateFormat)
        }

    @Test
    fun oneRowOfTheShownGridHoldsTodayWhateverWeekIsSelected() = runTest {
        val vm = vm()
        vm.openWeekPicker()
        assertEquals(listOf(thisWeek), vm.weeksNamingToday())

        vm.selectPickerWeek(week("2026-12-21"))
        assertEquals(listOf(thisWeek), vm.weeksNamingToday(), "another week selected")
        vm.selectPickerShortcut(next = true)
        assertEquals(week("2026-12-14"), vm.picker.selected)
        assertEquals(listOf(thisWeek), vm.weeksNamingToday(), "Next week selected")

        repeat(2) { vm.showPickerNextMonth() }
        assertEquals(emptyList(), vm.weeksNamingToday(), "February does not show today")
        repeat(2) { vm.showPickerPreviousMonth() }
        assertEquals(listOf(thisWeek), vm.weeksNamingToday(), "back on today's month")
    }

    @Test
    fun aDayInTheWeekSharedByTwoMonthsIsNamedInBothGrids() = runTest {
        clock.now = Instant.parse("2027-01-02T09:00:00Z") // Saturday of week 53, which December's grid ends with
        val vm = vm()
        vm.openWeekPicker()

        listOf(YearMonth(2026, Month.DECEMBER), YearMonth(2027, Month.JANUARY)).forEach {
            assertEquals(listOf(week("2026-12-28")), vm.weeksNamingToday(it), "$it")
        }
        assertEquals(emptyList(), vm.weeksNamingToday(YearMonth(2027, Month.FEBRUARY)))
    }

    @Test
    fun midnightMovesTodayInTheOpenPickerButNotItsMonthOrSelection() = runTest {
        clock.now = Instant.parse("2026-12-13T23:59:30Z") // Sunday
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2026-12-21"))
        vm.showPickerNextMonth()
        val before = vm.picker

        clock.now = Instant.parse("2026-12-14T00:00:00Z")
        advanceTimeBy(30.seconds)
        runCurrent()

        assertEquals(LocalDate(2026, 12, 14), vm.uiState.today)
        assertEquals(before, vm.picker, "the same month and selection")
        assertEquals(listOf(week("2026-12-14")), vm.weeksNamingToday(YearMonth(2026, Month.DECEMBER)))
    }

    @Test
    fun resumeAndATimeZoneChangeMoveTodayInTheOpenPickerButNotItsMonthOrSelection() = runTest {
        clock.now = Instant.parse("2026-12-31T20:00:00Z")
        val vm = vm()
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2026-12-07"))
        val before = vm.picker

        zone = TimeZone.of("UTC+9") // already 1 January there
        vm.onDateMayHaveChanged()
        runCurrent()
        assertEquals(LocalDate(2027, 1, 1), vm.uiState.today)
        assertEquals(before, vm.picker)

        clock.now = Instant.parse("2027-01-20T09:00:00Z") // resumed weeks later
        vm.onDateMayHaveChanged()
        runCurrent()
        assertEquals(LocalDate(2027, 1, 20), vm.uiState.today)
        assertEquals(before, vm.picker)
        assertEquals(emptyList(), vm.weeksNamingToday(), "today left the shown grid")
    }

    @Test
    fun aNewDateKeepsTheEditorsPickerToo() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.openEditorWeekPicker()
        vm.selectPickerWeek(week("2026-12-21"))
        vm.showPickerNextMonth()
        val before = vm.picker

        clock.now = Instant.parse("2026-12-14T00:30:00Z")
        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(LocalDate(2026, 12, 14), vm.uiState.today)
        assertEquals(before, vm.picker)
        assertEquals(WeekPickerPurpose.Editor, vm.picker.purpose)
    }

    @Test
    fun withNoPickerOpenTheViewFollowsTheNewCurrentWeekAfterMidnight() = runTest {
        val vm = vm()
        clock.now = Instant.parse("2026-12-14T00:30:00Z")

        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(week("2026-12-14"), vm.uiState.selectedWeek)
    }
}
