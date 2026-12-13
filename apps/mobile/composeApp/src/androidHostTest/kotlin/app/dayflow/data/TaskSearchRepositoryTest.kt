package app.dayflow.data

import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.CompletionFilter
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.RepeatRule
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TASK_SEARCH_LIMIT
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.TaskSearchResult
import app.dayflow.task.WeekStart
import app.dayflow.task.categoryPositions
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.taskSearchOrder
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * `TaskRepository.observeSearch` on a real file (V2 section 3, AC-CS19 to AC-CS31): text matching over titles, notes and
 * subtasks, the filters, the order, the 300-task cap and the live refresh. The harness clock starts on Sat 5 Dec 2026;
 * [week1] is the week of Mon 7 Dec and [week2] the week of Mon 14 Dec.
 */
@RunWith(RobolectricTestRunner::class)
class TaskSearchRepositoryTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val categories get() = CategoryRepository(harness.database, harness.clock)
    private val week1 = weekOf("2026-12-07")
    private val week2 = weekOf("2026-12-14")
    private var counter = 0

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun query(
        text: String = "",
        categories: Set<String> = emptySet(),
        priorities: Set<TaskPriority> = emptySet(),
        status: CompletionFilter = CompletionFilter.ALL,
        scheduling: SchedulingFilter = SchedulingFilter.All,
        plannedDay: PlannedDayFilter = PlannedDayFilter.ANY,
    ) = TaskSearchQuery(text, categories.mapTo(linkedSetOf(), ::CategoryId), priorities, status, scheduling, plannedDay)

    private suspend fun search(query: TaskSearchQuery): TaskSearchResult = awaitMatching(repository.observeSearch(query)) { true }

    private suspend fun titles(query: TaskSearchQuery): List<String> = search(query).tasks.map { it.title }

    private suspend fun found(text: String): Set<String> = titles(query(text = text)).toSet()

    /** A task of [title]; a null [week] puts it in the Backlog. Ids increase with creation order. */
    private suspend fun make(
        title: String,
        notes: String? = null,
        category: String = "random",
        priority: TaskPriority = TaskPriority.MEDIUM,
        week: WeekStart? = week1,
        due: String? = null,
        time: LocalTime? = null,
        items: List<String> = emptyList(),
        done: Boolean = false,
        repeat: RepeatRule? = null,
    ): Task {
        val base = TaskDraft(
            title = title,
            categoryId = CategoryId(category),
            notes = notes,
            weekStart = week,
            dueDate = due?.let(::date),
            repeat = repeat?.let(::repeatSchedule),
            priority = priority,
            plannedTime = time,
        )
        val draft = if (items.isEmpty()) base else base.withChecklist(*items.toTypedArray()).copy(notes = null)
        val id = TaskId("00000000-0000-4000-8000-" + (++counter).toString().padStart(12, '0'))
        val created = harness.repository.createTask(draft, harness.clock.today(), id)
        val task = (created as app.dayflow.task.TaskCreated).task
        if (done) harness.repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
        return checkNotNull(harness.repository.getTask(task.id))
    }

    private fun repeatSchedule(rule: RepeatRule) = app.dayflow.task.RepeatSchedule(rule)

    // Text

    @Test
    fun aTextMatchesTheTitleTheNotesOrASubtaskTitle() = runTest {
        make("Pay the rent")
        make("Call", notes = "ask about the rent deposit")
        make("Groceries", items = listOf("Milk", "Rent a car"))
        make("Unrelated", notes = "nothing", items = listOf("Bread"))

        assertEquals(setOf("Pay the rent", "Call", "Groceries"), found("rent"))
        assertEquals(setOf("Groceries"), found("milk"))
        assertEquals(setOf("Call"), found("deposit"))
    }

    @Test
    fun theMatchIsASubstringAnywhereInTheField() = runTest {
        make("Understanding Kotlin")

        assertEquals(setOf("Understanding Kotlin"), found("stand"))
        assertEquals(setOf("Understanding Kotlin"), found("kotlin"))
        assertEquals(emptySet(), found("kotlins"))
    }

    @Test
    fun theMatchIgnoresCaseForEnglishAndBulgarian() = runTest {
        make("Pay Rent", notes = "LANDLORD")
        make("Купи ХЛЯБ", notes = "Пекарна")
        make("План", items = listOf("Писма ДО банката"))

        assertEquals(setOf("Pay Rent"), found("RENT"))
        assertEquals(setOf("Pay Rent"), found("landlord"))
        assertEquals(setOf("Купи ХЛЯБ"), found("хляб"))
        assertEquals(setOf("Купи ХЛЯБ"), found("ХЛЯБ"))
        assertEquals(setOf("Купи ХЛЯБ"), found("ПЕКАРНА"))
        assertEquals(setOf("План"), found("до БАНКАТА"))
    }

    @Test
    fun theQueryIsTrimmedAndABlankQueryFindsEveryTask() = runTest {
        make("Alpha")
        make("Beta")

        assertEquals(setOf("Alpha"), found("   alpha \t"))
        assertEquals(setOf("Alpha", "Beta"), found(""))
        assertEquals(setOf("Alpha", "Beta"), found("    "))
    }

    @Test
    fun aTaskWithSeveralMatchingFieldsAndSubtasksIsOneResult() = runTest {
        make("Trip plan", notes = "trip notes", items = listOf("Book trip", "Pack for the TRIP", "Trip insurance"))
        make("Trip two", notes = "no more")

        val result = search(query(text = "trip"))

        assertEquals(listOf("Trip plan", "Trip two"), result.tasks.map { it.title }.sorted())
        assertEquals(2, result.tasks.size)
        assertFalse(result.truncated)
    }

    @Test
    fun percentUnderscoreQuoteAndBackslashAreLiteral() = runTest {
        make("100% done")
        make("a_b")
        make("axb")
        make("it's here")
        make("c:\\dir")
        make("plain")
        make("Sub", items = listOf("50% off"))

        assertEquals(setOf("100% done", "Sub"), found("%"))
        assertEquals(setOf("a_b"), found("_"))
        assertEquals(setOf("a_b"), found("a_b"))
        assertEquals(setOf("it's here"), found("'"))
        assertEquals(setOf("c:\\dir"), found("\\"))
        assertEquals(setOf("it's here"), found("it's"))
        assertEquals(setOf("100% done"), found("100%"))
        assertEquals(emptySet(), found("%%"))
    }

    @Test
    fun aSqlInjectionLookingQueryIsJustText() = runTest {
        make("Safe")

        assertEquals(emptySet(), found("'; DROP TABLE tasks; --"))
        assertEquals(setOf("Safe"), found("safe"))
        assertEquals(1, harness.database.count("tasks"))
    }

    @Test
    fun aSearchWithNoMatchReturnsAnEmptyResultThatIsNotTruncated() = runTest {
        make("Alpha")

        assertEquals(TaskSearchResult(emptyList(), truncated = false), search(query(text = "zzz")))
    }

    @Test
    fun aSearchOnAnEmptyDatabaseIsEmpty() = runTest {
        assertEquals(TaskSearchResult(emptyList(), truncated = false), search(query()))
    }

    // Filters

    private suspend fun filterFixture() {
        make("A work high", category = "work_tasks", priority = TaskPriority.HIGH, due = "2026-12-07")
        make("B work low done", category = "work_tasks", priority = TaskPriority.LOW, due = "2026-12-08", done = true)
        make("C fitness high", category = "fitness", priority = TaskPriority.HIGH, due = "2026-12-10")
        make("D fitness medium", category = "fitness", priority = TaskPriority.MEDIUM, due = "2026-12-13")
        make("E events low", category = "events", priority = TaskPriority.LOW, week = week2, due = "2026-12-15")
        make("F events high undated", category = "events", priority = TaskPriority.HIGH, week = week2)
        make("G backlog medium", category = "shopping", week = null)
        make("H backlog high done", category = "random", priority = TaskPriority.HIGH, week = null, done = true)
    }

    private suspend fun names(query: TaskSearchQuery) = titles(query).map { it.substringBefore(' ') }.toSet()

    @Test
    fun theCategoryFilterMatchesAnyOfTheChosenCategories() = runTest {
        filterFixture()

        assertEquals(setOf("A", "B"), names(query(categories = setOf("work_tasks"))))
        assertEquals(setOf("A", "B", "C", "D"), names(query(categories = setOf("work_tasks", "fitness"))))
        assertEquals(emptySet(), names(query(categories = setOf("personal_development"))))
        assertEquals(emptySet(), names(query(categories = setOf("no-such-category"))))
    }

    @Test
    fun thePriorityFilterMatchesAnyOfTheChosenPriorities() = runTest {
        filterFixture()

        assertEquals(setOf("A", "C", "F", "H"), names(query(priorities = setOf(TaskPriority.HIGH))))
        assertEquals(setOf("B", "E"), names(query(priorities = setOf(TaskPriority.LOW))))
        assertEquals(setOf("A", "B", "C", "E", "F", "H"), names(query(priorities = setOf(TaskPriority.HIGH, TaskPriority.LOW))))
    }

    @Test
    fun theStatusFilterSplitsCompletedFromUnfinished() = runTest {
        filterFixture()

        assertEquals(setOf("B", "H"), names(query(status = CompletionFilter.COMPLETED)))
        assertEquals(setOf("A", "C", "D", "E", "F", "G"), names(query(status = CompletionFilter.INCOMPLETE)))
        assertEquals(8, titles(query(status = CompletionFilter.ALL)).size)
    }

    @Test
    fun theSchedulingFilterSelectsOneWeekTheBacklogOrEverything() = runTest {
        filterFixture()

        assertEquals(setOf("A", "B", "C", "D"), names(query(scheduling = SchedulingFilter.Week(week1))))
        assertEquals(setOf("E", "F"), names(query(scheduling = SchedulingFilter.Week(week2))))
        assertEquals(emptySet(), names(query(scheduling = SchedulingFilter.Week(week2.next()))))
        assertEquals(setOf("G", "H"), names(query(scheduling = SchedulingFilter.Backlog)))
        assertEquals(8, titles(query(scheduling = SchedulingFilter.All)).size)
    }

    @Test
    fun thePlannedDayRangeIsInclusiveAtBothEnds() = runTest {
        filterFixture()
        fun range(from: String, to: String) = query(plannedDay = PlannedDayFilter(date(from)..date(to), undated = false))

        assertEquals(setOf("B", "C"), names(range("2026-12-08", "2026-12-10")), "both boundary days are in")
        assertEquals(setOf("B"), names(range("2026-12-08", "2026-12-08")), "a single day")
        assertEquals(setOf("A"), names(range("2026-12-01", "2026-12-07")))
        assertEquals(setOf("D", "E"), names(range("2026-12-13", "2026-12-15")))
        assertEquals(emptySet(), names(range("2026-12-11", "2026-12-12")))
    }

    @Test
    fun undatedFindsTasksWithoutAPlannedDayAndCombinesWithARangeAsAnAlternative() = runTest {
        filterFixture()
        val undated = PlannedDayFilter(null, undated = true)
        val both = PlannedDayFilter(date("2026-12-08")..date("2026-12-08"), undated = true)

        assertEquals(setOf("F", "G", "H"), names(query(plannedDay = undated)))
        assertEquals(setOf("B", "F", "G", "H"), names(query(plannedDay = both)))
    }

    @Test
    fun filtersCombineWithAndAcrossGroupsAndWithTheText() = runTest {
        filterFixture()

        assertEquals(
            setOf("C"),
            names(query(categories = setOf("fitness", "events"), priorities = setOf(TaskPriority.HIGH), scheduling = SchedulingFilter.Week(week1))),
        )
        assertEquals(setOf("F"), names(query(text = "undated", categories = setOf("events"), priorities = setOf(TaskPriority.HIGH))))
        assertEquals(
            setOf("H"),
            names(query(priorities = setOf(TaskPriority.HIGH), status = CompletionFilter.COMPLETED, scheduling = SchedulingFilter.Backlog)),
        )
        assertEquals(emptySet(), names(query(text = "work", categories = setOf("fitness"))))
        assertEquals(
            setOf("A"),
            names(query(text = "WORK", status = CompletionFilter.INCOMPLETE, plannedDay = PlannedDayFilter(date("2026-12-07")..date("2026-12-10"), false))),
        )
    }

    @Test
    fun aSubtaskMatchStillHonoursTheFilters() = runTest {
        make("Shopping run", category = "shopping", items = listOf("Oat milk"))
        make("Cafe", category = "events", items = listOf("Oat latte"))

        assertEquals(setOf("Shopping run", "Cafe"), found("oat"))
        assertEquals(listOf("Shopping run"), titles(query(text = "oat", categories = setOf("shopping"))))
        assertEquals(listOf("Cafe"), titles(query(text = "oat", categories = setOf("events"))))
    }

    // Order and cap

    private suspend fun allTasks(): List<Task> {
        val weeks = listOf(week1, week2, week2.next())
        return weeks.flatMap { awaitMatching(repository.observeWeek(it)) { true } } + awaitMatching(repository.observeInbox()) { true }
    }

    private suspend fun mixedFixture() {
        make("m1", category = "random", week = null, due = null)
        make("m2", category = "work_tasks", week = null, priority = TaskPriority.HIGH, done = true)
        make("m3", category = "events", week = null, priority = TaskPriority.LOW)
        make("m4", category = "fitness", week = week1, due = "2026-12-09", time = LocalTime(9, 0))
        make("m5", category = "fitness", week = week1, due = "2026-12-09", time = LocalTime(8, 0), priority = TaskPriority.HIGH)
        make("m6", category = "fitness", week = week1, due = null, done = true)
        make("m7", category = "work_tasks", week = week1, due = "2026-12-12", priority = TaskPriority.LOW)
        make("m8", category = "shopping", week = week2, due = "2026-12-14")
        make("m9", category = "personal_development", week = week2, due = null, priority = TaskPriority.HIGH)
        make("m10", category = "random", week = week2, due = "2026-12-20", done = true)
        make("m11", category = "events", week = week2.next(), due = "2026-12-22")
        make("m12", category = "work_tasks", week = week2, due = "2026-12-14", priority = TaskPriority.LOW)
        make("series", category = "events", week = week1, due = "2026-12-08", repeat = RepeatRule.DAILY)
        harness.prepare("2026-12-07", "2026-12-20")
    }

    private suspend fun expectedOrder(): List<String> {
        val catalog = categories.observeCategories().first()
        return allTasks().sortedWith(taskSearchOrder(catalog.categoryPositions())).map { it.id.value }
    }

    @Test
    fun theOrderEqualsTheKotlinSearchOrderOnAMixedFixture() = runTest {
        mixedFixture()

        val actual = search(query()).tasks.map { it.id.value }

        assertTrue(actual.size > 20, "the fixture is populated: ${actual.size}")
        assertEquals(expectedOrder(), actual)
    }

    @Test
    fun theBacklogComesFirstInInboxOrderThenWeeksNewestFirstInDisplayOrder() = runTest {
        mixedFixture()
        val catalog = categories.observeCategories().first()
        val positions = catalog.categoryPositions()
        val all = allTasks()
        val result = search(query()).tasks

        val backlog = result.takeWhile { it.weekStart == null }
        assertEquals(all.filter { it.weekStart == null }.sortedWith(TaskInboxOrder).map { it.id }, backlog.map { it.id })
        val weeks = result.drop(backlog.size).groupBy { it.weekStart }
        assertEquals(listOf(week2.next(), week2, week1), weeks.keys.toList())
        weeks.forEach { (week, tasks) ->
            val expected = all.filter { it.weekStart == week }.sortedWith(taskDisplayOrder(positions)).map { it.id }
            assertEquals(expected, tasks.map { it.id }, "week $week")
        }
    }

    @Test
    fun theOrderFollowsTheCatalogAfterAReorderAndAnUnknownCategorySortsLast() = runTest {
        mixedFixture()
        categories.moveCategory(CategoryId("events"), 0)
        categories.moveCategory(CategoryId("work_tasks"), 5)
        val ghost = make("ghost task", category = "shopping", week = week1)
        harness.database.rawExecute("UPDATE tasks SET category_id = 'ghost' WHERE id = '${ghost.id.value}'")

        val result = search(query()).tasks

        assertEquals(expectedOrder(), result.map { it.id.value })
        val inWeek1 = result.filter { it.weekStart == week1 }
        assertEquals("ghost task", inWeek1.last().title, "an unknown category is last within its week")
        assertEquals(CategoryId("events"), inWeek1.first().categoryId, "events is now first in the catalog")
    }

    @Test
    fun aFilteredSearchKeepsTheSameRelativeOrder() = runTest {
        mixedFixture()
        val everything = search(query()).tasks.map { it.id }
        val high = search(query(priorities = setOf(TaskPriority.HIGH))).tasks.map { it.id }

        assertEquals(everything.filter { it in high.toSet() }, high)
    }

    private suspend fun fillMatching(count: Int, week: WeekStart? = week1) {
        repeat(count) { harness.idFactory = { TaskId("10000000-0000-4000-8000-" + (++counter).toString().padStart(12, '0')) }
            val task = harness.create(harness.draft(title = "bulk $counter", week = week ?: week1).copy(weekStart = week))
            assertNotNull(task)
        }
    }

    @Test
    fun exactlyThreeHundredMatchesAreNotTruncated() = runTest {
        fillMatching(TASK_SEARCH_LIMIT)

        val result = search(query(text = "bulk"))

        assertEquals(TASK_SEARCH_LIMIT, result.tasks.size)
        assertFalse(result.truncated)
    }

    @Test
    fun aThreeHundredAndFirstMatchDropsTheLastTaskInOrderAndMarksTheResultTruncated() = runTest {
        fillMatching(TASK_SEARCH_LIMIT)
        val before = search(query(text = "bulk")).tasks.map { it.id }

        // A Backlog match sorts before every week, so it enters the first 300 and pushes the last one out.
        fillMatching(1, week = null)
        val result = search(query(text = "bulk"))

        assertEquals(TASK_SEARCH_LIMIT, result.tasks.size)
        assertTrue(result.truncated)
        assertEquals(null, result.tasks.first().weekStart)
        assertEquals(before.dropLast(1), result.tasks.drop(1).map { it.id }, "the previously last task is the one dropped")
        assertFalse(before.last() in result.tasks.map { it.id })
    }

    @Test
    fun aThreeHundredAndFirstMatchThatSortsLastIsTheOneDropped() = runTest {
        fillMatching(TASK_SEARCH_LIMIT)
        val before = search(query(text = "bulk")).tasks.map { it.id }

        harness.idFactory = { TaskId("ffffffff-0000-4000-8000-000000000001") }
        harness.create(harness.draft(title = "bulk last", week = week1))
        val result = search(query(text = "bulk"))

        assertTrue(result.truncated)
        assertEquals(before, result.tasks.map { it.id })
        assertFalse(result.tasks.any { it.title == "bulk last" })
    }

    @Test
    fun aFilterThatNarrowsBelowTheCapIsNotTruncatedEvenWithManyTasksStored() = runTest {
        fillMatching(TASK_SEARCH_LIMIT + 5)

        val result = search(query(text = "bulk 3"))

        assertFalse(result.truncated)
        assertTrue(result.tasks.size < TASK_SEARCH_LIMIT)
        assertTrue(result.tasks.all { "bulk 3" in it.title })
    }

    // Reads only

    @Test
    fun aSearchNeverGeneratesOccurrencesOrWritesAnyRow() = runTest {
        harness.create(harness.draft(title = "Daily habit", due = "2026-12-07", repeat = RepeatRule.DAILY))
        val tasksBefore = harness.database.rawRows("SELECT * FROM tasks ORDER BY id")
        val seriesBefore = harness.database.rawRows("SELECT * FROM task_series ORDER BY id")
        harness.clock.advanceBy(kotlin.time.Duration.parse("72h"))

        search(query(text = "habit"))
        search(query(plannedDay = PlannedDayFilter(date("2026-12-20")..date("2027-02-01"), false)))
        search(query())

        assertEquals(tasksBefore, harness.database.rawRows("SELECT * FROM tasks ORDER BY id"))
        assertEquals(seriesBefore, harness.database.rawRows("SELECT * FROM task_series ORDER BY id"))
    }

    @Test
    fun aSearchFindsTasksOfEveryWeekWhateverWeekThePlannerShows() = runTest {
        make("Far past", week = weekOf("2025-03-03"))
        make("Far future", week = weekOf("2028-01-03"))
        make("Backlog one", week = null)

        assertEquals(setOf("Far past", "Far future", "Backlog one"), titles(query()).toSet())
    }

    // Live refresh

    private class TaskSearchResultRecorder(private val recorder: FlowRecorder<TaskSearchResult>) {
        suspend fun until(predicate: (TaskSearchResult) -> Boolean): TaskSearchResult = recorder.awaitMatching(predicate)
        fun cancel() = recorder.cancel()
    }

    private fun record(scope: kotlinx.coroutines.CoroutineScope, query: TaskSearchQuery) =
        TaskSearchResultRecorder(FlowRecorder(scope, repository.observeSearch(query)))

    @Test
    fun theSearchRefreshesAfterCreateEditCompleteReopenAndDelete() = runTest {
        val live = record(this, query(text = "gym", status = CompletionFilter.INCOMPLETE))
        try {
            live.until { it.tasks.isEmpty() }
            val task = make("Gym session")
            live.until { it.tasks.map { t -> t.title } == listOf("Gym session") }

            val draft = draftOf(task).copy(title = "Gym evening")
            repository.editTask(task.id, draft, ChangeScope.THIS_OCCURRENCE, harness.clock.today())
            live.until { it.tasks.map { t -> t.title } == listOf("Gym evening") }

            repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
            live.until { it.tasks.isEmpty() }

            repository.reopenTask(task.id)
            live.until { it.tasks.map { t -> t.title } == listOf("Gym evening") }

            repository.deleteTask(task.id)
            live.until { it.tasks.isEmpty() }
        } finally {
            live.cancel()
        }
    }

    @Test
    fun theSearchRefreshesWhenASubtaskIsEdited() = runTest {
        val task = make("Trip", items = listOf("Passport"))
        val live = record(this, query(text = "visa"))
        try {
            live.until { it.tasks.isEmpty() }

            val draft = harness.checklistDraftOf(task)
            repository.editTask(
                task.id,
                draft.copy(checklist = draft.checklist.map { it.copy(title = "Visa form") }),
                ChangeScope.THIS_OCCURRENCE,
                harness.clock.today(),
            )
            live.until { it.tasks.map { t -> t.title } == listOf("Trip") }

            val item = harness.checklist(task.id).single()
            repository.deleteChecklistItem(item.id)
            live.until { it.tasks.isEmpty() }
        } finally {
            live.cancel()
        }
    }

    @Test
    fun theSearchRefreshesWhenACategoryIsReorderedRenamedOrDeleted() = runTest {
        val work = make("Alpha work", category = "work_tasks")
        val events = make("Alpha events", category = "events")
        val live = record(this, query(text = "alpha"))
        try {
            live.until { r -> r.tasks.map { it.id } == listOf(work.id, events.id) }

            categories.moveCategory(CategoryId("events"), 0)
            live.until { r -> r.tasks.map { it.id } == listOf(events.id, work.id) }

            categories.renameCategory(CategoryId("events"), "Parties")
            categories.moveCategory(CategoryId("events"), 5)
            live.until { r -> r.tasks.map { it.id } == listOf(work.id, events.id) }

            categories.deleteCategoryAsShown(CategoryId("events"), CategoryId("work_tasks"))
            val after = live.until { r -> r.tasks.all { it.categoryId == CategoryId("work_tasks") } && r.tasks.size == 2 }
            assertEquals(setOf(work.id, events.id), after.tasks.map { it.id }.toSet())
        } finally {
            live.cancel()
        }
    }

    @Test
    fun aCategoryFilterFollowsADeleteThatReassignsTasks() = runTest {
        val task = make("Beta", category = "shopping")
        val live = record(this, query(categories = setOf("random")))
        try {
            live.until { it.tasks.isEmpty() }

            categories.deleteCategoryAsShown(CategoryId("shopping"), CategoryId("random"))

            live.until { r -> r.tasks.map { it.id } == listOf(task.id) }
        } finally {
            live.cancel()
        }
    }

    @Test
    fun eachCollectionReadsTheCurrentDataFromScratch() = runTest {
        make("Gamma")
        val first = repository.observeSearch(query(text = "gamma")).first()
        make("Gamma two")

        val second = repository.observeSearch(query(text = "gamma")).first()

        assertEquals(1, first.tasks.size)
        assertEquals(2, second.tasks.size)
    }
}
