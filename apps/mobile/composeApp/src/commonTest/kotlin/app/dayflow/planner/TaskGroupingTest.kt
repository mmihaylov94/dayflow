package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.WeekStart
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

class TaskGroupingTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val early = Instant.parse("2026-12-07T08:00:00Z")
    private val late = Instant.parse("2026-12-07T10:00:00Z")

    @Test
    fun alwaysReturnsSixGroupsInCatalogOrder() {
        val groups = groupByCategory(listOf(testTask("a", category = Category.FITNESS, weekStart = week)))

        assertEquals(
            listOf(
                Category.WORK_TASKS,
                Category.PERSONAL_DEVELOPMENT,
                Category.FITNESS,
                Category.EVENTS,
                Category.SHOPPING,
                Category.RANDOM,
            ),
            groups.map { it.category },
        )
        assertEquals(listOf("a"), groups[2].tasks.map { it.id.value })
        assertTrue(groups.filterIndexed { index, _ -> index != 2 }.all { it.tasks.isEmpty() })
    }

    @Test
    fun emptyInputGivesSixEmptyGroups() {
        val groups = groupByCategory(emptyList())

        assertEquals(Category.entries.size, groups.size)
        assertTrue(groups.all { it.tasks.isEmpty() })
    }

    @Test
    fun groupsKeepDisplayOrderIncompleteFirstThenCreatedAtThenId() {
        val doneEarly = testTask("d", weekStart = week, createdAt = early, completedAt = late)
        val openLate = testTask("c", weekStart = week, createdAt = late)
        val openEarlyB = testTask("b", weekStart = week, createdAt = early)
        val openEarlyA = testTask("a", weekStart = week, createdAt = early)

        val work = groupByCategory(listOf(doneEarly, openLate, openEarlyB, openEarlyA)).first()

        assertEquals(listOf("a", "b", "c", "d"), work.tasks.map { it.id.value })
    }

    @Test
    fun unsortedInputIsSortedWithinGroups() {
        val tasks = listOf(
            testTask("s2", category = Category.SHOPPING, weekStart = week, createdAt = late),
            testTask("w1", category = Category.WORK_TASKS, weekStart = week, createdAt = early),
            testTask("s1", category = Category.SHOPPING, weekStart = week, createdAt = early),
        )

        val forward = groupByCategory(tasks)
        val reversed = groupByCategory(tasks.reversed())

        assertEquals(forward, reversed)
        assertEquals(listOf("s1", "s2"), forward.single { it.category == Category.SHOPPING }.tasks.map { it.id.value })
    }
}
