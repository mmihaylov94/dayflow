package app.dayflow.planner

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** The weekly list's rows (plan 002 criteria 3.1 and 3.11) and locating a task's row for the reveal. */
class PlannerRowsTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val early = Instant.parse("2026-12-07T08:00:00Z")
    private val late = Instant.parse("2026-12-07T10:00:00Z")

    /** A loaded week built the way the ViewModel builds it from a repository emission. */
    private fun loaded(vararg tasks: Task) = WeekContent.Loaded(week, groupByCategory(tasks.toList(), TestCategories.all))

    private fun task(id: String, category: Category, createdAt: Instant = early, completedAt: Instant? = null) =
        testTask(id, category = category, weekStart = week, createdAt = createdAt, completedAt = completedAt)

    private fun header(category: Category, completed: Int, total: Int, expanded: Boolean) =
        PlannerRow.Header(category, completed, total, expanded)

    private fun state(content: WeekContent, choices: Map<WeekStart, Map<CategoryId, Boolean>>) = WeeklyPlannerUiState(
        selectedWeek = week,
        currentWeek = week,
        content = content,
        pendingCompletion = emptySet(),
        editor = null,
        message = null,
        isCategoryChooserOpen = false,
        expansionChoices = choices,
        pendingReveal = null,
    )

    // 3.1 and 3.11

    @Test
    fun emptyWeekHasOneEmptyWeekRowThenSixCollapsedHeadersInCatalogOrder() {
        val rows = plannerRows(loaded(), emptyMap())

        assertEquals(
            listOf(PlannerRow.EmptyWeek) + TestCategories.all.map { header(it, 0, 0, expanded = false) },
            rows,
        )
    }

    @Test
    fun expandedCategoriesListTheirTasksDirectlyUnderTheirHeaderAndEmptyOnesAddNoRows() {
        val w1 = task("w1", TestCategories.WORK_TASKS)
        val w2 = task("w2", TestCategories.WORK_TASKS, createdAt = late)
        val f = task("f", TestCategories.FITNESS)

        val rows = plannerRows(loaded(f, w2, w1), emptyMap())

        assertEquals(
            listOf(
                header(TestCategories.WORK_TASKS, 0, 2, expanded = true),
                PlannerRow.TaskItem(w1),
                PlannerRow.TaskItem(w2),
                header(TestCategories.PERSONAL_DEVELOPMENT, 0, 0, expanded = false),
                header(TestCategories.FITNESS, 0, 1, expanded = true),
                PlannerRow.TaskItem(f),
                header(TestCategories.EVENTS, 0, 0, expanded = false),
                header(TestCategories.SHOPPING, 0, 0, expanded = false),
                header(TestCategories.RANDOM, 0, 0, expanded = false),
            ),
            rows,
        )
        assertFalse(PlannerRow.EmptyWeek in rows, "a week with tasks has no empty-week row")
    }

    @Test
    fun collapsedCategoryContributesOnlyItsHeaderWithItsCounts() {
        val done = task("d", TestCategories.WORK_TASKS, completedAt = late)
        val open = task("o", TestCategories.WORK_TASKS)
        val s = task("s", TestCategories.SHOPPING)

        val rows = plannerRows(loaded(done, open, s), mapOf(TestCategories.WORK_TASKS.id to false))

        assertEquals(header(TestCategories.WORK_TASKS, 1, 2, expanded = false), rows[0])
        assertEquals(header(TestCategories.PERSONAL_DEVELOPMENT, 0, 0, expanded = false), rows[1])
        assertEquals(listOf(PlannerRow.TaskItem(s)), rows.filterIsInstance<PlannerRow.TaskItem>())
        assertEquals(TestCategories.all.toList(), rows.filterIsInstance<PlannerRow.Header>().map { it.category })
    }

    @Test
    fun manuallyExpandedEmptyCategoryShowsOnlyItsHeader() {
        val rows = plannerRows(loaded(), mapOf(TestCategories.EVENTS.id to true))

        assertEquals(
            listOf(PlannerRow.EmptyWeek) + TestCategories.all.map { header(it, 0, 0, expanded = it == TestCategories.EVENTS) },
            rows,
        )
    }

    @Test
    fun headersCountCompletedAndTotalTasksPerCategory() {
        val rows = plannerRows(
            loaded(
                task("w1", TestCategories.WORK_TASKS, completedAt = late),
                task("w2", TestCategories.WORK_TASKS),
                task("w3", TestCategories.WORK_TASKS),
                task("s1", TestCategories.SHOPPING, completedAt = late),
                task("s2", TestCategories.SHOPPING, completedAt = late),
            ),
            mapOf(TestCategories.SHOPPING.id to false),
        )

        val counts = rows.filterIsInstance<PlannerRow.Header>().associate { it.category to (it.completedCount to it.totalCount) }
        assertEquals(1 to 3, counts[TestCategories.WORK_TASKS])
        assertEquals(2 to 2, counts[TestCategories.SHOPPING], "a collapsed header still counts its tasks")
        listOf(TestCategories.PERSONAL_DEVELOPMENT, TestCategories.EVENTS, TestCategories.RANDOM, TestCategories.FITNESS)
            .forEach { assertEquals(0 to 0, counts[it], "$it") }
    }

    @Test
    fun tasksInsideAGroupFollowDisplayOrder() {
        val doneEarly = task("d", TestCategories.WORK_TASKS, createdAt = early, completedAt = late)
        val openLate = task("c", TestCategories.WORK_TASKS, createdAt = late)
        val openEarlyB = task("b", TestCategories.WORK_TASKS, createdAt = early)
        val openEarlyA = task("a", TestCategories.WORK_TASKS, createdAt = early)

        val rows = plannerRows(loaded(doneEarly, openLate, openEarlyB, openEarlyA), emptyMap())

        val order = rows.filterIsInstance<PlannerRow.TaskItem>().map { it.task.id.value }
        assertEquals(listOf("a", "b", "c", "d"), order, "incomplete first, then oldest, then id (D-15)")
    }

    @Test
    fun rowKeysAreUniqueWithinAWeek() {
        val rows = plannerRows(
            loaded(task("work_tasks", TestCategories.WORK_TASKS), task("fitness", TestCategories.FITNESS)),
            emptyMap(),
        )

        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        assertEquals(1 + TestCategories.all.size, plannerRows(loaded(), emptyMap()).map { it.key }.toSet().size)
    }

    // rowIndexOf

    @Test
    fun rowIndexOfFindsTheTaskRow() {
        val w = task("w", TestCategories.WORK_TASKS)
        val f = task("f", TestCategories.FITNESS)
        val rows = plannerRows(loaded(w, f), emptyMap())

        val index = rows.rowIndexOf(f.id)

        assertEquals(PlannerRow.TaskItem(f), index?.let(rows::get))
        assertEquals(1, rows.rowIndexOf(w.id))
    }

    @Test
    fun rowIndexOfIsNullForCollapsedOrAbsentTasks() {
        val w = task("w", TestCategories.WORK_TASKS)
        val rows = plannerRows(loaded(w), mapOf(TestCategories.WORK_TASKS.id to false))

        assertNull(rows.rowIndexOf(w.id), "a collapsed category's task has no row")
        assertNull(rows.rowIndexOf(TaskId("missing")))
        assertNull(plannerRows(loaded(), emptyMap()).rowIndexOf(w.id))
        assertNull(emptyList<PlannerRow>().rowIndexOf(w.id))
    }

    // The selected week's rows, as the screen reads them

    @Test
    fun stateRowsAreEmptyUntilTheWeekLoads() {
        assertTrue(state(WeekContent.Loading(week), emptyMap()).plannerRows().isEmpty())
        assertTrue(state(WeekContent.Failed(week), emptyMap()).plannerRows().isEmpty())
    }

    @Test
    fun stateRowsUseOnlyTheSelectedWeeksChoices() {
        val w = task("w", TestCategories.WORK_TASKS)
        val f = task("f", TestCategories.FITNESS)
        val choices = mapOf(
            week.next() to mapOf(TestCategories.WORK_TASKS.id to false),
            week to mapOf(TestCategories.FITNESS.id to false),
        )

        val rows = state(loaded(w, f), choices).plannerRows()

        val expanded = rows.filterIsInstance<PlannerRow.Header>().associate { it.category to it.isExpanded }
        assertEquals(true, expanded[TestCategories.WORK_TASKS], "another week's choice does not apply")
        assertEquals(false, expanded[TestCategories.FITNESS])
        assertEquals(1, rows.rowIndexOf(w.id))
        assertNull(rows.rowIndexOf(f.id))
    }
}
