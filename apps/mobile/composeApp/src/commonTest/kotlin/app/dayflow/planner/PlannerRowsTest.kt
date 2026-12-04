package app.dayflow.planner

import app.dayflow.task.Category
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
    private fun loaded(vararg tasks: Task) = WeekContent.Loaded(week, groupByCategory(tasks.toList()))

    private fun task(id: String, category: Category, createdAt: Instant = early, completedAt: Instant? = null) =
        testTask(id, category = category, weekStart = week, createdAt = createdAt, completedAt = completedAt)

    private fun header(category: Category, completed: Int, total: Int, expanded: Boolean) =
        PlannerRow.Header(category, completed, total, expanded)

    private fun state(content: WeekContent, choices: Map<WeekStart, Map<Category, Boolean>>) = WeeklyPlannerUiState(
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
            listOf(PlannerRow.EmptyWeek) + Category.entries.map { header(it, 0, 0, expanded = false) },
            rows,
        )
    }

    @Test
    fun expandedCategoriesListTheirTasksDirectlyUnderTheirHeaderAndEmptyOnesAddNoRows() {
        val w1 = task("w1", Category.WORK_TASKS)
        val w2 = task("w2", Category.WORK_TASKS, createdAt = late)
        val f = task("f", Category.FITNESS)

        val rows = plannerRows(loaded(f, w2, w1), emptyMap())

        assertEquals(
            listOf(
                header(Category.WORK_TASKS, 0, 2, expanded = true),
                PlannerRow.TaskItem(w1),
                PlannerRow.TaskItem(w2),
                header(Category.PERSONAL_DEVELOPMENT, 0, 0, expanded = false),
                header(Category.EVENTS, 0, 0, expanded = false),
                header(Category.SHOPPING, 0, 0, expanded = false),
                header(Category.RANDOM, 0, 0, expanded = false),
                header(Category.FITNESS, 0, 1, expanded = true),
                PlannerRow.TaskItem(f),
            ),
            rows,
        )
        assertFalse(PlannerRow.EmptyWeek in rows, "a week with tasks has no empty-week row")
    }

    @Test
    fun collapsedCategoryContributesOnlyItsHeaderWithItsCounts() {
        val done = task("d", Category.WORK_TASKS, completedAt = late)
        val open = task("o", Category.WORK_TASKS)
        val s = task("s", Category.SHOPPING)

        val rows = plannerRows(loaded(done, open, s), mapOf(Category.WORK_TASKS to false))

        assertEquals(header(Category.WORK_TASKS, 1, 2, expanded = false), rows[0])
        assertEquals(header(Category.PERSONAL_DEVELOPMENT, 0, 0, expanded = false), rows[1])
        assertEquals(listOf(PlannerRow.TaskItem(s)), rows.filterIsInstance<PlannerRow.TaskItem>())
        assertEquals(Category.entries.toList(), rows.filterIsInstance<PlannerRow.Header>().map { it.category })
    }

    @Test
    fun manuallyExpandedEmptyCategoryShowsOnlyItsHeader() {
        val rows = plannerRows(loaded(), mapOf(Category.EVENTS to true))

        assertEquals(
            listOf(PlannerRow.EmptyWeek) + Category.entries.map { header(it, 0, 0, expanded = it == Category.EVENTS) },
            rows,
        )
    }

    @Test
    fun headersCountCompletedAndTotalTasksPerCategory() {
        val rows = plannerRows(
            loaded(
                task("w1", Category.WORK_TASKS, completedAt = late),
                task("w2", Category.WORK_TASKS),
                task("w3", Category.WORK_TASKS),
                task("s1", Category.SHOPPING, completedAt = late),
                task("s2", Category.SHOPPING, completedAt = late),
            ),
            mapOf(Category.SHOPPING to false),
        )

        val counts = rows.filterIsInstance<PlannerRow.Header>().associate { it.category to (it.completedCount to it.totalCount) }
        assertEquals(1 to 3, counts[Category.WORK_TASKS])
        assertEquals(2 to 2, counts[Category.SHOPPING], "a collapsed header still counts its tasks")
        listOf(Category.PERSONAL_DEVELOPMENT, Category.EVENTS, Category.RANDOM, Category.FITNESS)
            .forEach { assertEquals(0 to 0, counts[it], "$it") }
    }

    @Test
    fun tasksInsideAGroupFollowDisplayOrder() {
        val doneEarly = task("d", Category.WORK_TASKS, createdAt = early, completedAt = late)
        val openLate = task("c", Category.WORK_TASKS, createdAt = late)
        val openEarlyB = task("b", Category.WORK_TASKS, createdAt = early)
        val openEarlyA = task("a", Category.WORK_TASKS, createdAt = early)

        val rows = plannerRows(loaded(doneEarly, openLate, openEarlyB, openEarlyA), emptyMap())

        val order = rows.filterIsInstance<PlannerRow.TaskItem>().map { it.task.id.value }
        assertEquals(listOf("a", "b", "c", "d"), order, "incomplete first, then oldest, then id (D-15)")
    }

    @Test
    fun rowKeysAreUniqueWithinAWeek() {
        val rows = plannerRows(
            loaded(task("work_tasks", Category.WORK_TASKS), task("fitness", Category.FITNESS)),
            emptyMap(),
        )

        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        assertEquals(1 + Category.entries.size, plannerRows(loaded(), emptyMap()).map { it.key }.toSet().size)
    }

    // rowIndexOf

    @Test
    fun rowIndexOfFindsTheTaskRow() {
        val w = task("w", Category.WORK_TASKS)
        val f = task("f", Category.FITNESS)
        val rows = plannerRows(loaded(w, f), emptyMap())

        val index = rows.rowIndexOf(f.id)

        assertEquals(PlannerRow.TaskItem(f), index?.let(rows::get))
        assertEquals(1, rows.rowIndexOf(w.id))
    }

    @Test
    fun rowIndexOfIsNullForCollapsedOrAbsentTasks() {
        val w = task("w", Category.WORK_TASKS)
        val rows = plannerRows(loaded(w), mapOf(Category.WORK_TASKS to false))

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
        val w = task("w", Category.WORK_TASKS)
        val f = task("f", Category.FITNESS)
        val choices = mapOf(
            week.next() to mapOf(Category.WORK_TASKS to false),
            week to mapOf(Category.FITNESS to false),
        )

        val rows = state(loaded(w, f), choices).plannerRows()

        val expanded = rows.filterIsInstance<PlannerRow.Header>().associate { it.category to it.isExpanded }
        assertEquals(true, expanded[Category.WORK_TASKS], "another week's choice does not apply")
        assertEquals(false, expanded[Category.FITNESS])
        assertEquals(1, rows.rowIndexOf(w.id))
        assertNull(rows.rowIndexOf(f.id))
    }
}
