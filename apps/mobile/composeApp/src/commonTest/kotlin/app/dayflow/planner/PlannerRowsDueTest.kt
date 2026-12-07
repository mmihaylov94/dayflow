package app.dayflow.planner

import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/** The due overview's rows (O1, AC-23), built from its state alone. */
class PlannerRowsDueTest {

    private val monday = week("2026-12-07")

    private fun task(id: String) = testTask(id, weekStart = monday, dueDate = LocalDate.parse("2026-12-09"))

    private fun loaded(today: Int, overdue: Int) = DueOverviewState.Loaded(
        dueToday = (1..today).map { task("t$it") },
        overdue = (1..overdue).map { task("o$it") },
    )

    private fun rows(overview: DueOverviewState, todayExpanded: Boolean = false, overdueExpanded: Boolean = false) =
        dueOverviewRows(overview, todayExpanded, overdueExpanded)

    @Test
    fun nothingShowsWhileHiddenOrWhenBothSectionsAreEmpty() {
        assertEquals(emptyList(), rows(DueOverviewState.Hidden))
        assertEquals(emptyList(), rows(loaded(0, 0)))
    }

    @Test
    fun aFailedLoadIsOneRetryRow() {
        assertEquals(listOf<PlannerRow>(PlannerRow.DueFailed), rows(DueOverviewState.Failed, true, true))
    }

    @Test
    fun upToThreeTasksDueTodayAreListedWithoutShowAll() {
        listOf(1, 2, 3).forEach { count ->
            val result = rows(loaded(count, 0))

            assertEquals(PlannerRow.DueTodayHeader(count), result.first())
            assertEquals((1..count).map { "t$it" }, result.filterIsInstance<PlannerRow.DueItem>().map { it.task.id.value })
            assertEquals(count + 1, result.size, "header and $count tasks only")
        }
    }

    @Test
    fun moreThanThreeShowTheFirstThreeThenShowAllWithTheTotal() {
        val result = rows(loaded(5, 0))

        assertEquals(
            listOf(
                PlannerRow.DueTodayHeader(5),
                PlannerRow.DueItem(task("t1"), DueSection.TODAY),
                PlannerRow.DueItem(task("t2"), DueSection.TODAY),
                PlannerRow.DueItem(task("t3"), DueSection.TODAY),
                PlannerRow.DueTodayToggle(5, isExpanded = false),
            ),
            result,
        )
    }

    @Test
    fun expandingShowsEveryTaskDueTodayThenShowFewer() {
        val result = rows(loaded(5, 0), todayExpanded = true)

        assertEquals(5, result.count { it is PlannerRow.DueItem })
        assertEquals(
            listOf(
                PlannerRow.DueTodayHeader(5),
                PlannerRow.DueItem(task("t1"), DueSection.TODAY),
                PlannerRow.DueItem(task("t2"), DueSection.TODAY),
                PlannerRow.DueItem(task("t3"), DueSection.TODAY),
                PlannerRow.DueItem(task("t4"), DueSection.TODAY),
                PlannerRow.DueItem(task("t5"), DueSection.TODAY),
                PlannerRow.DueTodayToggle(5, isExpanded = true),
            ),
            result,
        )
    }

    @Test
    fun fourDueTodayShowThreeAndTheCollapsedToggleThenFourAndTheExpandedToggle() {
        val collapsed = rows(loaded(4, 0))
        val expanded = rows(loaded(4, 0), todayExpanded = true)

        assertEquals(3, collapsed.count { it is PlannerRow.DueItem })
        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = false), collapsed.last())
        assertEquals(4, expanded.count { it is PlannerRow.DueItem })
        assertEquals(PlannerRow.DueTodayToggle(4, isExpanded = true), expanded.last())
        // Collapsing again restores the same preview, so "Show fewer" returns to the three-row list.
        assertEquals(collapsed, rows(loaded(4, 0), todayExpanded = false))
    }

    @Test
    fun threeOrFewerDueTodayHaveNoToggleEvenWhenTheFlagIsSet() {
        listOf(1, 2, 3).forEach { count ->
            listOf(false, true).forEach { expanded ->
                val result = rows(loaded(count, 0), todayExpanded = expanded)

                assertTrue(result.none { it is PlannerRow.DueTodayToggle }, "$count due, expanded=$expanded")
                assertEquals(count, result.count { it is PlannerRow.DueItem })
            }
        }
    }

    @Test
    fun theToggleKeepsOneStableKeyWhenItFlips() {
        val collapsed = rows(loaded(4, 0)).filterIsInstance<PlannerRow.DueTodayToggle>().single()
        val expanded = rows(loaded(4, 0), todayExpanded = true).filterIsInstance<PlannerRow.DueTodayToggle>().single()

        assertEquals("due-toggle", collapsed.key)
        assertEquals("due-toggle", expanded.key)
        assertEquals("due-toggle", PlannerRow.DueTodayToggle(9, isExpanded = true).key)
    }

    @Test
    fun theToggleLabelsAreShowAllWithTheTotalAndShowFewer() {
        assertEquals("Show all 4", PlannerText.showAllDue(4))
        assertEquals("Show fewer", PlannerText.SHOW_FEWER)
    }

    // The "Due today" subtitle (prompt 002 item 4)

    @Test
    fun theDateStyleIsWeekdayOnCategoryRowsDateWhenOverdueAndNoneUnderDueToday() {
        val t = task("t")

        assertTrue(RowDateStyle.WEEKDAY == PlannerRow.TaskItem(t).dateStyle())
        assertTrue(RowDateStyle.DATE == PlannerRow.DueItem(t, DueSection.OVERDUE).dateStyle())
        assertEquals(RowDateStyle.NONE, PlannerRow.DueItem(t, DueSection.TODAY).dateStyle())
    }

    @Test
    fun overdueIsOneCollapsedRowUntilExpanded() {
        assertEquals(listOf<PlannerRow>(PlannerRow.OverdueHeader(2, isExpanded = false)), rows(loaded(0, 2)))

        assertEquals(
            listOf(
                PlannerRow.OverdueHeader(2, isExpanded = true),
                PlannerRow.DueItem(task("o1"), DueSection.OVERDUE),
                PlannerRow.DueItem(task("o2"), DueSection.OVERDUE),
            ),
            rows(loaded(0, 2), overdueExpanded = true),
        )
    }

    @Test
    fun dueTodayComesBeforeOverdueAndTheFlagsAreIndependent() {
        val result = rows(loaded(4, 1), todayExpanded = false, overdueExpanded = true)

        assertEquals(
            listOf("due-today-header", "due-t1", "due-t2", "due-t3", "due-toggle", "overdue-header", "overdue-o1"),
            result.map { it.key },
        )
    }

    @Test
    fun overviewKeysNeverCollideWithTheSameTasksCategoryRow() {
        val same = task("both")
        val keys = listOf(
            PlannerRow.DueItem(same, DueSection.TODAY),
            PlannerRow.DueItem(same, DueSection.OVERDUE),
            PlannerRow.TaskItem(same),
        ).map { it.key }

        assertEquals(3, keys.toSet().size)
        assertTrue(keys[0].startsWith("due-"))
        assertTrue(keys[1].startsWith("overdue-"))
    }

    @Test
    fun rowIndexOfMatchesOnlyTheCategoryRowNotTheOverviewRow() {
        val same = task("both")
        val list = listOf(PlannerRow.DueItem(same, DueSection.TODAY), PlannerRow.TaskItem(same))

        assertEquals(1, list.rowIndexOf(same.id))
        assertEquals(null, listOf<PlannerRow>(PlannerRow.DueItem(same, DueSection.TODAY)).rowIndexOf(same.id))
    }
}
