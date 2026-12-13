package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * Display order with planned days (V2, B19 and owner decision U1): per category, unfinished before completed, each in
 * [TaskPlanOrder] (planned day, priority, time, occurrence date, ID). Creation time no longer orders anything.
 */
class TaskOrderingDueDateTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val base = Instant.parse("2026-12-07T09:00:00Z")

    private fun at(minutes: Int): Instant = Instant.fromEpochMilliseconds(base.toEpochMilliseconds() + minutes * 60_000L)

    private fun task(
        id: String,
        due: String? = null,
        category: Category = TestCategories.WORK_TASKS,
        createdMinute: Int = 0,
        completedMinute: Int? = null,
        priority: TaskPriority = TaskPriority.MEDIUM,
        time: String? = null,
    ) = Task(
        id = TaskId(id),
        title = "Task $id",
        categoryId = category.id,
        notes = null,
        weekStart = week,
        createdAt = at(createdMinute),
        updatedAt = at(createdMinute),
        completedAt = completedMinute?.let(::at),
        dueDate = due?.let(LocalDate::parse),
        priority = priority,
        plannedTime = time?.let(LocalTime::parse),
    )

    private fun List<Task>.ids() = sortedWith(taskDisplayOrder(TestCategories.all.categoryPositions())).map { it.id.value }

    @Test
    fun datedUnfinishedComeBeforeUndatedUnfinishedBeforeCompleted() {
        val tasks = listOf(
            task("done", due = "2026-12-01", createdMinute = 0, completedMinute = 5),
            task("undated", createdMinute = 1),
            task("dated", due = "2027-03-01", createdMinute = 9),
        )

        assertEquals(listOf("dated", "undated", "done"), tasks.ids())
    }

    @Test
    fun datedUnfinishedAreOrderedByEarliestPlannedDayWhateverTheirCreationOrder() {
        val tasks = listOf(
            task("later", due = "2026-12-20", createdMinute = 1),
            task("overdue", due = "2026-11-30", createdMinute = 30),
            task("today", due = "2026-12-07", createdMinute = 15),
            task("nextYear", due = "2027-01-02", createdMinute = 0),
        )

        assertEquals(listOf("overdue", "today", "later", "nextYear"), tasks.ids())
    }

    @Test
    fun equalPlannedDaysGoByPriorityThenTimeThenId() {
        val tasks = listOf(
            task("b", due = "2026-12-10", createdMinute = 5),
            task("z-oldest", due = "2026-12-10", createdMinute = 1),
            task("a", due = "2026-12-10", createdMinute = 5),
            task("high-evening", due = "2026-12-10", priority = TaskPriority.HIGH, time = "17:00"),
            task("medium-morning", due = "2026-12-10", time = "09:00"),
            task("low", due = "2026-12-10", priority = TaskPriority.LOW),
        )

        assertEquals(listOf("high-evening", "medium-morning", "a", "b", "z-oldest", "low"), tasks.ids())
    }

    @Test
    fun completedTasksFollowThePlanOrderToo() {
        // U1: completed after unfinished, then the same plan order; completion time plays no part.
        val tasks = listOf(
            task("undatedDone", createdMinute = 5, completedMinute = 12),
            task("laterDone", due = "2027-01-01", createdMinute = 1, completedMinute = 11),
            task("earlierDone", due = "2026-11-01", createdMinute = 9, completedMinute = 10),
            task("pending"),
        )

        assertEquals(listOf("pending", "earlierDone", "laterDone", "undatedDone"), tasks.ids())
    }

    @Test
    fun completingATaskMovesItBehindTheUnfinishedAndReopeningRestoresItsPlace() {
        val open = listOf(
            task("first", due = "2026-12-08", createdMinute = 1),
            task("second", due = "2026-12-09", createdMinute = 2),
            task("third", createdMinute = 3),
        )
        val firstDone = open.map { if (it.id.value == "first") it.copy(completedAt = at(100)) else it }

        assertEquals(listOf("first", "second", "third"), open.ids())
        assertEquals(listOf("second", "third", "first"), firstDone.ids())
        assertEquals(open.ids(), firstDone.map { it.copy(completedAt = null) }.ids())
    }

    @Test
    fun categoryOrderStillComesFirst() {
        val tasks = listOf(
            task("fitnessDated", due = "2026-12-01", category = TestCategories.FITNESS),
            task("workUndated", category = TestCategories.WORK_TASKS, createdMinute = 9),
            task("workDone", due = "2026-12-01", category = TestCategories.WORK_TASKS, completedMinute = 2),
            task("eventsDated", due = "2026-12-30", category = TestCategories.EVENTS),
        )

        assertEquals(listOf("workUndated", "workDone", "fitnessDated", "eventsDated"), tasks.ids())
    }

    @Test
    fun theBacklogOrderIsUnfinishedFirstThenThePlanOrder() {
        val tasks = listOf(
            task("done", due = "2026-12-01", completedMinute = 3),
            task("undated"),
            task("lowSoon", due = "2026-12-08", priority = TaskPriority.LOW),
            task("highSoon", due = "2026-12-08", priority = TaskPriority.HIGH),
            task("doneUndated", completedMinute = 1),
        )

        assertEquals(
            listOf("highSoon", "lowSoon", "undated", "done", "doneUndated"),
            tasks.sortedWith(TaskInboxOrder).map { it.id.value },
        )
    }

    @Test
    fun theDueOverviewOrderIsThePlanOrder() {
        val tasks = listOf(
            task("b", due = "2026-12-08"),
            task("a", due = "2026-12-08", time = "08:00"),
            task("pastHigh", due = "2026-12-01", priority = TaskPriority.HIGH),
        )

        assertEquals(tasks.sortedWith(TaskPlanOrder), tasks.sortedWith(TaskDueOrder))
        assertEquals(listOf("pastHigh", "a", "b"), tasks.sortedWith(TaskDueOrder).map { it.id.value })
    }

    @Test
    fun orderIsIndependentOfInputOrder() {
        val tasks = listOf(
            task("1", due = "2026-12-12", createdMinute = 4),
            task("2", due = "2026-12-12", createdMinute = 2),
            task("3", createdMinute = 1),
            task("4", due = "2026-12-01", createdMinute = 8, completedMinute = 9),
            task("5", due = "2026-12-09", createdMinute = 7),
            task("6", category = TestCategories.SHOPPING, due = "2026-12-01", createdMinute = 0),
        )
        val expected = listOf("5", "1", "2", "3", "4", "6")
        val permutations = listOf(
            tasks,
            tasks.reversed(),
            listOf(tasks[3], tasks[0], tasks[5], tasks[1], tasks[4], tasks[2]),
            listOf(tasks[2], tasks[4], tasks[1], tasks[5], tasks[0], tasks[3]),
        )

        permutations.forEach { permutation -> assertEquals(expected, permutation.ids()) }
    }
}
