package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * The V2 plan order (V2 spec section 1, plan revision 002 section 1.3): planned day ascending (none last), priority High
 * to Low, time ascending (untimed last), occurrence date ascending (none last), then ID. Defined in Wave 1, not wired.
 */
class TaskPlanOrderTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val base = Instant.parse("2026-12-07T09:00:00Z")

    private fun at(minutes: Int): Instant = Instant.fromEpochMilliseconds(base.toEpochMilliseconds() + minutes * 60_000L)

    private fun task(
        id: String,
        day: String? = null,
        priority: TaskPriority = TaskPriority.MEDIUM,
        time: String? = null,
        occurrenceDate: String? = null,
        createdMinute: Int = 0,
    ) = Task(
        id = TaskId(id),
        title = "Task $id",
        categoryId = TestCategories.WORK_TASKS.id,
        notes = null,
        weekStart = week,
        createdAt = at(createdMinute),
        updatedAt = at(createdMinute),
        completedAt = null,
        dueDate = day?.let(LocalDate::parse),
        occurrence = occurrenceDate?.let {
            Occurrence(SeriesId("series-$id"), LocalDate.parse(it), RepeatRule.DAILY, seriesUntil = null)
        },
        priority = priority,
        plannedTime = time?.let(LocalTime::parse),
    )

    private fun List<Task>.ids() = sortedWith(TaskPlanOrder).map { it.id.value }

    @Test
    fun plannedDayComesFirstAndUndatedTasksSortLast() {
        val tasks = listOf(
            task("undated", priority = TaskPriority.HIGH, time = "06:00"),
            task("fri", day = "2026-12-11", priority = TaskPriority.LOW),
            task("mon", day = "2026-12-07", priority = TaskPriority.LOW),
        )

        assertEquals(listOf("mon", "fri", "undated"), tasks.ids())
    }

    @Test
    fun onTheSameDayPriorityGoesHighToLowBeforeTime() {
        // AC05: High 17:00 comes before Medium 09:00 on the same day.
        val tasks = listOf(
            task("low", day = "2026-12-09", priority = TaskPriority.LOW, time = "08:00"),
            task("medium0900", day = "2026-12-09", priority = TaskPriority.MEDIUM, time = "09:00"),
            task("high1700", day = "2026-12-09", priority = TaskPriority.HIGH, time = "17:00"),
        )

        assertEquals(listOf("high1700", "medium0900", "low"), tasks.ids())
    }

    @Test
    fun theSamePriorityOrdersByTimeWithUntimedLast() {
        val tasks = listOf(
            task("untimed", day = "2026-12-09"),
            task("evening", day = "2026-12-09", time = "18:30"),
            task("morning", day = "2026-12-09", time = "07:15"),
        )

        assertEquals(listOf("morning", "evening", "untimed"), tasks.ids())
    }

    @Test
    fun undatedOccurrencesStayInTheUndatedTailOrderedByOccurrenceDate() {
        // B7: an undated Daily occurrence on Monday has no planned day, so it sorts after a dated Friday task. Within the
        // undated tail the occurrence date is a tie-break before the ID; a task with no occurrence comes after.
        val tasks = listOf(
            task("a-plain"),
            task("b-wed", occurrenceDate = "2026-12-09"),
            task("c-mon", occurrenceDate = "2026-12-07"),
            task("fri", day = "2026-12-11"),
        )

        assertEquals(listOf("fri", "c-mon", "b-wed", "a-plain"), tasks.ids())
    }

    @Test
    fun theOccurrenceDateOnlyBreaksTiesAfterPriorityAndTime() {
        val tasks = listOf(
            task("earlyOccurrenceLow", day = "2026-12-09", priority = TaskPriority.LOW, occurrenceDate = "2026-12-07"),
            task("lateOccurrenceHigh", day = "2026-12-09", priority = TaskPriority.HIGH, occurrenceDate = "2026-12-09"),
            task("sameLateOccurrence", day = "2026-12-09", priority = TaskPriority.LOW, occurrenceDate = "2026-12-09"),
        )

        assertEquals(listOf("lateOccurrenceHigh", "earlyOccurrenceLow", "sameLateOccurrence"), tasks.ids())
    }

    @Test
    fun theIdIsTheLastTieBreakAndCreationTimeIsIgnored() {
        val tasks = listOf(
            task("b", day = "2026-12-09", createdMinute = 1),
            task("c", day = "2026-12-09", createdMinute = 0),
            task("a", day = "2026-12-09", createdMinute = 9),
        )

        assertEquals(listOf("a", "b", "c"), tasks.ids())
    }

    @Test
    fun thePlanSortDayIsThePlannedDayOnly() {
        assertEquals(LocalDate.parse("2026-12-09"), task("dated", day = "2026-12-09").planSortDay)
        assertNull(task("undatedOccurrence", occurrenceDate = "2026-12-07").planSortDay)
    }

    @Test
    fun orderIsIndependentOfInputOrder() {
        val tasks = listOf(
            task("1", day = "2026-12-08", priority = TaskPriority.LOW),
            task("2", day = "2026-12-08", priority = TaskPriority.HIGH, time = "12:00"),
            task("3", occurrenceDate = "2026-12-08"),
            task("4", day = "2026-12-08", priority = TaskPriority.HIGH),
            task("5"),
            task("6", day = "2026-12-07", priority = TaskPriority.LOW, time = "23:00"),
        )
        val expected = listOf("6", "2", "4", "1", "3", "5")
        val permutations = listOf(
            tasks,
            tasks.reversed(),
            listOf(tasks[3], tasks[0], tasks[5], tasks[1], tasks[4], tasks[2]),
            listOf(tasks[2], tasks[4], tasks[1], tasks[5], tasks[0], tasks[3]),
        )

        permutations.forEach { permutation -> assertEquals(expected, permutation.ids()) }
    }
}
