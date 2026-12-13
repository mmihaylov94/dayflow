package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

class TaskOrderingTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val base = Instant.parse("2026-12-07T09:00:00Z")

    private fun at(minutes: Int): Instant = Instant.fromEpochMilliseconds(base.toEpochMilliseconds() + minutes * 60_000L)

    private fun task(
        id: String,
        category: Category = TestCategories.WORK_TASKS,
        createdMinute: Int = 0,
        completedMinute: Int? = null,
    ) = Task(
        id = TaskId(id),
        title = "Task $id",
        categoryId = category.id,
        notes = null,
        weekStart = week,
        createdAt = at(createdMinute),
        updatedAt = at(createdMinute),
        completedAt = completedMinute?.let(::at),
    )

    private fun List<Task>.ids() = sortedWith(taskDisplayOrder(TestCategories.all.categoryPositions())).map { it.id.value }

    @Test
    fun ordersByCategoryCatalogOrder() {
        val tasks = TestCategories.all.reversed().mapIndexed { index, category ->
            task(id = "id-${category.id}", category = category, createdMinute = index)
        }
        assertEquals(
            TestCategories.all.map { it.id },
            tasks.sortedWith(taskDisplayOrder(TestCategories.all.categoryPositions())).map { it.categoryId },
        )
    }

    @Test
    fun ordersIncompleteBeforeCompleteWithinCategory() {
        val tasks = listOf(
            task("a", createdMinute = 0, completedMinute = 5),
            task("b", createdMinute = 10),
            task("c", category = TestCategories.EVENTS, createdMinute = 1),
        )
        assertEquals(listOf("b", "a", "c"), tasks.ids())
    }

    @Test
    fun undatedTasksOfOnePriorityAreOrderedByIdNotCreationTimeWithinCompletionGroup() {
        // V2 (B19): the creation-time tie-break is gone; the ID decides.
        val tasks = listOf(
            task("late", createdMinute = 30),
            task("early", createdMinute = 1),
            task("middle", createdMinute = 15),
            task("doneLate", createdMinute = 20, completedMinute = 40),
            task("doneEarly", createdMinute = 2, completedMinute = 50),
        )
        assertEquals(listOf("early", "late", "middle", "doneEarly", "doneLate"), tasks.ids())
    }

    @Test
    fun completedTasksAreOrderedByIdNotCompletedAt() {
        val tasks = listOf(
            task("createdFirstCompletedLast", createdMinute = 1, completedMinute = 100),
            task("createdLastCompletedFirst", createdMinute = 2, completedMinute = 3),
        )
        assertEquals(listOf("createdFirstCompletedLast", "createdLastCompletedFirst"), tasks.ids())
    }

    @Test
    fun breaksTiesById() {
        val tasks = listOf(
            task("c0000000-0000-4000-8000-000000000000"),
            task("a0000000-0000-4000-8000-000000000000"),
            task("b0000000-0000-4000-8000-000000000000"),
        )
        assertEquals(
            listOf(
                "a0000000-0000-4000-8000-000000000000",
                "b0000000-0000-4000-8000-000000000000",
                "c0000000-0000-4000-8000-000000000000",
            ),
            tasks.ids(),
        )
    }

    @Test
    fun orderIsIndependentOfInputOrder() {
        val tasks = listOf(
            task("1", TestCategories.FITNESS, createdMinute = 3),
            task("2", TestCategories.WORK_TASKS, createdMinute = 5, completedMinute = 6),
            task("3", TestCategories.WORK_TASKS, createdMinute = 5),
            task("4", TestCategories.WORK_TASKS, createdMinute = 5),
            task("5", TestCategories.SHOPPING, createdMinute = 0, completedMinute = 1),
            task("6", TestCategories.SHOPPING, createdMinute = 9),
        )
        val expected = listOf("3", "4", "2", "1", "6", "5")
        val permutations = listOf(
            tasks,
            tasks.reversed(),
            listOf(tasks[3], tasks[0], tasks[5], tasks[1], tasks[4], tasks[2]),
            listOf(tasks[2], tasks[4], tasks[1], tasks[5], tasks[0], tasks[3]),
        )
        permutations.forEach { permutation -> assertEquals(expected, permutation.ids()) }
    }
}
