package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

class TaskSearchQueryTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val created = Instant.parse("2026-12-07T09:00:00Z")

    private fun query(
        text: String = "",
        categories: Set<CategoryId> = emptySet(),
        priorities: Set<TaskPriority> = emptySet(),
        status: CompletionFilter = CompletionFilter.ALL,
        scheduling: SchedulingFilter = SchedulingFilter.All,
        plannedDay: PlannedDayFilter = PlannedDayFilter.ANY,
    ) = TaskSearchQuery(text, categories, priorities, status, scheduling, plannedDay)

    private fun task(
        id: String = "a",
        title: String = "Task",
        notes: String? = null,
        category: Category = TestCategories.WORK_TASKS,
        week: WeekStart? = this.week,
        due: String? = null,
        priority: TaskPriority = TaskPriority.MEDIUM,
        completed: Boolean = false,
    ) = Task(
        id = TaskId(id),
        title = title,
        categoryId = category.id,
        notes = notes,
        weekStart = week,
        createdAt = created,
        updatedAt = created,
        completedAt = if (completed) created else null,
        dueDate = due?.let(LocalDate::parse),
        priority = priority,
    )

    private fun matches(task: Task, query: TaskSearchQuery, vararg subtasks: String) = matchesSearch(task, subtasks.toList(), query)

    @Test
    fun theTextKeyIsTrimmedAndLowercase() {
        assertEquals("работа", query(text = "  РАБОТА ").textKey)
        assertEquals("hello world", query(text = "Hello World").textKey)
    }

    @Test
    fun aQueryIsUnfilteredOnlyWhenTheTextIsBlankAndNoFilterNarrowsIt() {
        assertTrue(query().isUnfiltered)
        assertTrue(query(text = "   ").isUnfiltered)
        assertFalse(query(text = "x").isUnfiltered)
        assertFalse(query(categories = setOf(TestCategories.FITNESS.id)).isUnfiltered)
        assertFalse(query(priorities = setOf(TaskPriority.HIGH)).isUnfiltered)
        assertFalse(query(status = CompletionFilter.COMPLETED).isUnfiltered)
        assertFalse(query(scheduling = SchedulingFilter.Backlog).isUnfiltered)
        assertFalse(query(plannedDay = PlannedDayFilter(null, undated = true)).isUnfiltered)
    }

    @Test
    fun blankTextMatchesEveryTask() {
        assertTrue(matches(task(title = "Anything"), query(text = "  ")))
    }

    @Test
    fun textMatchesTitleNotesOrAnySubtaskCaseInsensitively() {
        val t = task(title = "Pay Rent", notes = "Landlord: Иван")
        assertTrue(matches(t, query(text = "RENT")))
        assertTrue(matches(t, query(text = "иван")))
        assertTrue(matches(t, query(text = "ИВАН")))
        assertTrue(matches(t, query(text = "bank"), "Call the BANK"))
        assertFalse(matches(t, query(text = "bank")))
    }

    @Test
    fun theQueryTextIsTrimmedBeforeMatching() {
        assertTrue(matches(task(title = "Pay rent"), query(text = "  rent  ")))
    }

    @Test
    fun specialCharactersAreLiteral() {
        assertTrue(matches(task(title = "100% sure"), query(text = "%")))
        assertFalse(matches(task(title = "plain"), query(text = "%")))
        assertTrue(matches(task(title = "a_b"), query(text = "a_b")))
        assertFalse(matches(task(title = "axb"), query(text = "a_b")))
        assertTrue(matches(task(title = "it's"), query(text = "'")))
        assertTrue(matches(task(title = "c:\\dir"), query(text = "\\")))
    }

    @Test
    fun categoriesAndPrioritiesMatchAnyValueOfTheirGroup() {
        val t = task(category = TestCategories.FITNESS, priority = TaskPriority.HIGH)
        assertTrue(matches(t, query(categories = setOf(TestCategories.FITNESS.id, TestCategories.EVENTS.id))))
        assertFalse(matches(t, query(categories = setOf(TestCategories.EVENTS.id))))
        assertTrue(matches(t, query(priorities = setOf(TaskPriority.HIGH, TaskPriority.LOW))))
        assertFalse(matches(t, query(priorities = setOf(TaskPriority.LOW))))
    }

    @Test
    fun groupsCombineWithAnd() {
        val t = task(title = "Run", category = TestCategories.FITNESS, priority = TaskPriority.HIGH)
        val both = query(text = "run", categories = setOf(TestCategories.FITNESS.id), priorities = setOf(TaskPriority.HIGH))
        assertTrue(matches(t, both))
        assertFalse(matches(t, both.copy(priorities = setOf(TaskPriority.LOW))))
        assertFalse(matches(t, both.copy(text = "swim")))
    }

    @Test
    fun statusFilters() {
        val done = task(completed = true)
        val open = task()
        assertTrue(matches(done, query(status = CompletionFilter.COMPLETED)))
        assertFalse(matches(open, query(status = CompletionFilter.COMPLETED)))
        assertTrue(matches(open, query(status = CompletionFilter.INCOMPLETE)))
        assertFalse(matches(done, query(status = CompletionFilter.INCOMPLETE)))
        assertTrue(matches(done, query(status = CompletionFilter.ALL)) && matches(open, query(status = CompletionFilter.ALL)))
    }

    @Test
    fun schedulingFilters() {
        val inWeek = task(week = week)
        val backlog = task(week = null)
        assertTrue(matches(inWeek, query(scheduling = SchedulingFilter.Week(week))))
        assertFalse(matches(inWeek, query(scheduling = SchedulingFilter.Week(week.next()))))
        assertFalse(matches(backlog, query(scheduling = SchedulingFilter.Week(week))))
        assertTrue(matches(backlog, query(scheduling = SchedulingFilter.Backlog)))
        assertFalse(matches(inWeek, query(scheduling = SchedulingFilter.Backlog)))
    }

    @Test
    fun plannedDayRangeIsInclusiveAndUndatedIsAnAlternative() {
        val range = LocalDate.parse("2026-12-08")..LocalDate.parse("2026-12-10")
        val filter = PlannedDayFilter(range, undated = false)
        assertTrue(matches(task(due = "2026-12-08"), query(plannedDay = filter)))
        assertTrue(matches(task(due = "2026-12-10"), query(plannedDay = filter)))
        assertFalse(matches(task(due = "2026-12-07"), query(plannedDay = filter)))
        assertFalse(matches(task(due = "2026-12-11"), query(plannedDay = filter)))
        assertFalse(matches(task(due = null), query(plannedDay = filter)))

        val either = PlannedDayFilter(range, undated = true)
        assertTrue(matches(task(due = null), query(plannedDay = either)))
        assertTrue(matches(task(due = "2026-12-09"), query(plannedDay = either)))
        assertFalse(matches(task(due = "2026-12-11"), query(plannedDay = either)))

        val onlyUndated = PlannedDayFilter(null, undated = true)
        assertTrue(matches(task(due = null), query(plannedDay = onlyUndated)))
        assertFalse(matches(task(due = "2026-12-09"), query(plannedDay = onlyUndated)))
    }

    @Test
    fun searchOrderPutsTheBacklogFirstThenWeeksNewestFirstThenCategoryOrder() {
        val positions = TestCategories.all.categoryPositions()
        val tasks = listOf(
            task(id = "old-week", week = week),
            task(id = "new-week-events", week = week.next(), category = TestCategories.EVENTS),
            task(id = "new-week-work", week = week.next(), category = TestCategories.WORK_TASKS),
            task(id = "backlog", week = null),
        )

        assertEquals(
            listOf("backlog", "new-week-work", "new-week-events", "old-week"),
            tasks.sortedWith(taskSearchOrder(positions)).map { it.id.value },
        )
    }

    @Test
    fun theBacklogIsOrderedUnfinishedFirstAndUnknownCategoriesSortLast() {
        val positions = TestCategories.all.categoryPositions()
        val unknown = Category(CategoryId("gone"), "Gone", CategoryIcon.LABEL, 99)
        val tasks = listOf(
            task(id = "done", week = null, completed = true),
            task(id = "open", week = null),
            task(id = "z-unknown", week = week, category = unknown),
            task(id = "a-known", week = week, category = TestCategories.RANDOM),
        )

        assertEquals(listOf("open", "done", "a-known", "z-unknown"), tasks.sortedWith(taskSearchOrder(positions)).map { it.id.value })
    }
}
