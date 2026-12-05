package app.dayflow.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** Display order with deadlines (D4): per category, unfinished dated by date, then unfinished undated, then completed. */
class TaskOrderingDueDateTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val base = Instant.parse("2026-12-07T09:00:00Z")

    private fun at(minutes: Int): Instant = Instant.fromEpochMilliseconds(base.toEpochMilliseconds() + minutes * 60_000L)

    private fun task(
        id: String,
        due: String? = null,
        category: Category = Category.WORK_TASKS,
        createdMinute: Int = 0,
        completedMinute: Int? = null,
    ) = Task(
        id = TaskId(id),
        title = "Task $id",
        category = category,
        notes = null,
        weekStart = week,
        createdAt = at(createdMinute),
        updatedAt = at(createdMinute),
        completedAt = completedMinute?.let(::at),
        dueDate = due?.let(LocalDate::parse),
    )

    private fun List<Task>.ids() = sortedWith(TaskDisplayOrder).map { it.id.value }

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
    fun datedUnfinishedAreOrderedByEarliestDeadlineWhateverTheirCreationOrder() {
        val tasks = listOf(
            task("later", due = "2026-12-20", createdMinute = 1),
            task("overdue", due = "2026-11-30", createdMinute = 30),
            task("today", due = "2026-12-07", createdMinute = 15),
            task("nextYear", due = "2027-01-02", createdMinute = 0),
        )

        assertEquals(listOf("overdue", "today", "later", "nextYear"), tasks.ids())
    }

    @Test
    fun equalDeadlinesAreBrokenByCreatedAtThenById() {
        val tasks = listOf(
            task("b", due = "2026-12-10", createdMinute = 5),
            task("z-oldest", due = "2026-12-10", createdMinute = 1),
            task("a", due = "2026-12-10", createdMinute = 5),
            task("c", due = "2026-12-10", createdMinute = 5),
        )

        assertEquals(listOf("z-oldest", "a", "b", "c"), tasks.ids())
    }

    @Test
    fun undatedUnfinishedKeepTheCreatedAtThenIdOrder() {
        val tasks = listOf(
            task("b", createdMinute = 5),
            task("late", createdMinute = 9),
            task("a", createdMinute = 5),
            task("early", createdMinute = 1),
        )

        assertEquals(listOf("early", "a", "b", "late"), tasks.ids())
    }

    @Test
    fun aCompletedTaskWithAnOverdueDeadlineSortsWithTheCompletedNotAmongTheDatedUnfinished() {
        val tasks = listOf(
            task("doneOverdue", due = "2026-11-01", createdMinute = 0, completedMinute = 3),
            task("undated", createdMinute = 10),
            task("pending", due = "2026-12-24", createdMinute = 20),
        )

        assertEquals(listOf("pending", "undated", "doneOverdue"), tasks.ids())
    }

    @Test
    fun completedTasksKeepTheCreatedAtThenIdOrder() {
        val tasks = listOf(
            task("b", due = "2026-12-10", createdMinute = 5, completedMinute = 50),
            task("late", due = "2026-12-10", createdMinute = 9, completedMinute = 10),
            task("a", due = "2026-12-10", createdMinute = 5, completedMinute = 60),
            task("early", due = "2026-12-10", createdMinute = 1, completedMinute = 70),
        )

        assertEquals(listOf("early", "a", "b", "late"), tasks.ids())
    }

    @Test
    fun completedTasksIgnoreTheirDeadlineAndKeepCreationOrder() {
        val tasks = listOf(
            task("laterCreatedEarlierDue", due = "2026-11-01", createdMinute = 9, completedMinute = 10),
            task("earlierCreatedLaterDue", due = "2027-01-01", createdMinute = 1, completedMinute = 11),
            task("earlierCreatedUndated", createdMinute = 5, completedMinute = 12),
        )

        assertEquals(listOf("earlierCreatedLaterDue", "earlierCreatedUndated", "laterCreatedEarlierDue"), tasks.ids())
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
            task("fitnessDated", due = "2026-12-01", category = Category.FITNESS),
            task("workUndated", category = Category.WORK_TASKS, createdMinute = 9),
            task("workDone", due = "2026-12-01", category = Category.WORK_TASKS, completedMinute = 2),
            task("eventsDated", due = "2026-12-30", category = Category.EVENTS),
        )

        assertEquals(listOf("workUndated", "workDone", "eventsDated", "fitnessDated"), tasks.ids())
    }

    @Test
    fun orderIsIndependentOfInputOrder() {
        val tasks = listOf(
            task("1", due = "2026-12-12", createdMinute = 4),
            task("2", due = "2026-12-12", createdMinute = 2),
            task("3", createdMinute = 1),
            task("4", due = "2026-12-01", createdMinute = 8, completedMinute = 9),
            task("5", due = "2026-12-09", createdMinute = 7),
            task("6", category = Category.SHOPPING, due = "2026-12-01", createdMinute = 0),
        )
        val expected = listOf("5", "2", "1", "3", "4", "6")
        val permutations = listOf(
            tasks,
            tasks.reversed(),
            listOf(tasks[3], tasks[0], tasks[5], tasks[1], tasks[4], tasks[2]),
            listOf(tasks[2], tasks[4], tasks[1], tasks[5], tasks[0], tasks[3]),
        )

        permutations.forEach { permutation -> assertEquals(expected, permutation.ids()) }
    }
}
