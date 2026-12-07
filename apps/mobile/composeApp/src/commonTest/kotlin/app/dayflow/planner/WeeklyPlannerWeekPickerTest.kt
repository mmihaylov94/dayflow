package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus

/**
 * The Weekly header's week picker (AC-TF5, AC-TF6): it opens on the viewed week and its month, the month arrows only
 * browse, rows and the This week / Next week shortcuts select, Show week navigates and Cancel or Back keeps the week.
 * The grid crosses week 53 and the year rollover.
 */
class WeeklyPlannerWeekPickerTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.vm(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }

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
        vm.startNewTask(Category.WORK_TASKS)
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
}
